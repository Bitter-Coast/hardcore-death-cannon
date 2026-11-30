package io.github.deathcannon;

import com.google.inject.Provides;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import net.runelite.api.MenuAction;
import net.runelite.api.Point;
import net.runelite.api.events.MenuOpened;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.hiscore.HiscorePlugin;
import net.runelite.client.plugins.hiscore.HiscorePanel;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.game.SpriteManager;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.WorldType;
import net.runelite.api.WorldView;
import net.runelite.api.clan.ClanSettings;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.CommandExecuted;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.PlayerChanged;
import net.runelite.api.events.PlayerDespawned;
import net.runelite.api.events.PlayerSpawned;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.audio.AudioPlayer;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ClientShutdown;
import net.runelite.client.hiscore.HiscoreClient;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.input.MouseAdapter;
import net.runelite.client.input.MouseManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.overlay.OverlayManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@PluginDescriptor(name = "Hardcore Death Cannon",
    internalName = "hardcore-death-cannon",
    description = "Hardcore death memorials with clan broadcast backup and Hiscore lookups.",
    tags = {"hardcore", "death", "broadcast"})
public final class DeathCannonPlugin extends Plugin
{
    private static final long SAVE_INTERVAL = TimeUnit.SECONDS.toNanos(30);
    private static final int CAPTURES_PER_FRAME = 2;
    private static final Logger LOG = LoggerFactory.getLogger(DeathCannonPlugin.class);

    @Inject private Client client;
    @Inject private DeathCannonConfig config;
    @Inject private OverlayManager overlayManager;
    @Inject private DeathCannonOverlay overlay;
    @Inject private ScheduledExecutorService executor;
    @Inject private AudioPlayer audioPlayer;
    @Inject private HiscoreClient hiscores;
    @Inject private ClientThread clientThread;
    @Inject private MouseManager mouseManager;

    @Inject private PluginManager pluginManager;
    @Inject private ClientToolbar clientToolbar;
    @Inject private SpriteManager spriteManager;
    private NavigationButton lookupButton;
    private HiscorePanel lookupPanel;
    private final DeathBroadcastRouter router = new DeathBroadcastRouter();
    private final DeathBroadcastRouter testRouter = new DeathBroadcastRouter();
    private DeathBroadcast testMain;
    private long testMainDue;

    private final ArrayDeque<DeathBroadcast> pending = new ArrayDeque<>();
    private final Map<String, DeathBroadcast> replays = new LinkedHashMap<>();
    private final MouseAdapter replayClicks = new MouseAdapter()
    {
        @Override
        public MouseEvent mouseClicked(MouseEvent event)
        {
            if (event.getButton() == MouseEvent.BUTTON1 && event.getModifiersEx() == 0)
            {
                int x = event.getX();
                int y = event.getY();
                clientThread.invokeLater(() -> replayAt(x, y));
            }
            return event;
        }
    };
    private final Map<String, Player> portraitRequests = new LinkedHashMap<>();
    private final Map<String, PlayerSighting> sightings = new LinkedHashMap<>(16, 0.75f, true);
    private final AtomicLong savedVersion = new AtomicLong();
    private long sightingVersion;
    private long submittedVersion;
    private long lastSaveAttempt;
    private Future<?> pendingSave;
    private boolean loadedSightings;
    private boolean seedPortraits;
    private volatile CannonAudio audio;
    private volatile DeathBroadcast active;
    private volatile long startedAt;
    private volatile long durationMs;

    @Provides
    DeathCannonConfig provideConfig(ConfigManager configManager)
    {
        return configManager.getConfig(DeathCannonConfig.class);
    }

    @Override
    protected synchronized void startUp()
    {
        audio = new CannonAudio(audioPlayer);
        if (!loadedSightings)
        {
            loadedSightings = true;
            executor.execute(this::loadSightings);
        }
        lastSaveAttempt = System.nanoTime();
        seedPortraits = true;
        overlayManager.add(overlay);
        overlay.loadGravestone();
        mouseManager.registerMouseListener(replayClicks);
    }

    private void loadSightings()
    {
        try
        {
            Map<String, PlayerSighting> restored = new SightingStore(getPluginDirectory()).load();
            synchronized (this)
            {
                sightings.forEach((key, sighting) -> restored.merge(key, sighting, SightingStore::newest));
                sightings.clear();
                restored.entrySet().stream()
                    .sorted(Map.Entry.comparingByValue((a, b) -> a.time.compareTo(b.time)))
                    .skip(Math.max(0, restored.size() - SightingStore.LIMIT))
                    .forEach(entry -> sightings.put(entry.getKey(), entry.getValue()));
            }
        }
        catch (IOException ex)
        {
            LOG.warn("Could not open the Hardcore Death Cannon cache directory", ex);
        }
    }

    @Override
    protected synchronized void shutDown()
    {
        saveSightings();
        pending.clear();
        replays.clear();
        router.clear();
        testRouter.clear();
        testMain = null;
        SwingUtilities.invokeLater(() ->
        {
            if (lookupButton != null) { clientToolbar.removeNavigation(lookupButton); }
            lookupButton = null;
            lookupPanel = null;
        });
        portraitRequests.clear();
        active = null;
        overlayManager.remove(overlay);
        mouseManager.unregisterMouseListener(replayClicks);
        audio.close();
        audio = null;
    }

    @Subscribe
    public synchronized void onClientShutdown(ClientShutdown event)
    {
        Future<?> save = saveSightings();
        if (save != null)
        {
            event.waitFor(save);
        }
    }

    private Future<?> saveSightings()
    {
        if (sightingVersion <= savedVersion.get()
            || (submittedVersion == sightingVersion && pendingSave != null && !pendingSave.isDone()))
        {
            return pendingSave;
        }
        long version = sightingVersion;
        Map<String, PlayerSighting> snapshot = new LinkedHashMap<>(sightings);
        pendingSave = executor.submit(() ->
        {
            try
            {
                if (new SightingStore(getPluginDirectory()).save(snapshot))
                {
                    savedVersion.accumulateAndGet(version, Math::max);
                }
            }
            catch (IOException ex)
            {
                LOG.warn("Could not open the Hardcore Death Cannon cache directory", ex);
            }
        });
        submittedVersion = version;
        lastSaveAttempt = System.nanoTime();
        return pendingSave;
    }

    @Subscribe
    public synchronized void onChatMessage(ChatMessage event)
    {
        if (audio == null || client.getGameState() != GameState.LOGGED_IN
            || !client.getWorldType().contains(WorldType.HARDCORE_MAIN))
        {
            return;
        }

        boolean clan = event.getType() == ChatMessageType.CLAN_MESSAGE;
        if (!clan && event.getType() != ChatMessageType.BROADCAST && event.getType() != ChatMessageType.GAMEMESSAGE)
        {
            return;
        }
        DeathBroadcast death = DeathBroadcast.parse(event.getMessage());
        if (death == null) { return; }
        death = death.withClanmate(clan || isClanmate(death.player));
        rememberReplay(event.getMessage(), death);
        if (router.offer(death, clan, monotonicMs())) { enqueueDeath(death); }
    }

    private static long monotonicMs() { return System.nanoTime() / 1_000_000; }

    private void enqueueDeath(DeathBroadcast death)
    {
        if (death.level <= config.threshold() || (config.clanOnly() && !death.clanmate)) { return; }
        showDeath(death);
    }

    private void showDeath(DeathBroadcast death)
    {
        PlayerSighting current = captureSighting(findPlayer(death.player));
        if (current != null)
        {
            remember(nameKey(death.player), current);
        }
        DeathBroadcast memorial = current != null ? death.withSighting(current, false)
            : death.withSighting(sightings.get(nameKey(death.player)), true);
        pending.add(memorial);
        playNext();
        replays.replaceAll((line, previous) -> nameKey(previous.player).equals(nameKey(memorial.player)) ? memorial : previous);
        if (config.compactPopup())
        {
            return;
        }
        hiscores.lookupAsync(death.player.replace('_', ' '), HiscoreEndpoint.HARDCORE_MAIN)
            .whenComplete((result, error) ->
            {
                if (error == null)
                {
                    memorial.topSkill = TopSkill.fromHiscores(result);
                }
                else
                {
                    LOG.debug("Could not look up the Hardcore Worlds top skill", error);
                }
            });
    }

    private void rememberReplay(String originalMessage, DeathBroadcast memorial)
    {
        String line = DeathBroadcast.plainText(originalMessage);
        replays.remove(line);
        replays.put(line, memorial);
        if (replays.size() > 100)
        {
            replays.remove(replays.keySet().iterator().next());
        }
    }

    private synchronized void replayAt(int x, int y)
    {
        if (audio == null || replays.isEmpty() || client.getGameState() != GameState.LOGGED_IN)
        {
            return;
        }
        DeathBroadcast memorial = memorialAt(x, y);
        if (memorial != null && memorial.level > config.threshold() && (!config.clanOnly() || memorial.clanmate))
        {
            active = null;
            pending.addFirst(memorial);
            playNext();
        }
    }

    private DeathBroadcast memorialAt(int x, int y)
    {
        Widget scroll = client.getWidget(InterfaceID.Chatbox.SCROLLAREA);
        if (scroll == null || scroll.isHidden() || !scroll.getBounds().contains(x, y))
        {
            return null;
        }
        Widget[] children = scroll.getDynamicChildren();
        if (children == null)
        {
            return null;
        }
        for (Widget child : children)
        {
            if (child != null && !child.isHidden() && child.getBounds().contains(x, y))
            {
                String value = child.getText();
                if (value == null)
                {
                    continue;
                }
                String text = DeathBroadcast.plainText(value);
                DeathBroadcast memorial = replays.get(text);
                if (memorial == null)
                {
                    // Chat timestamp plugins can prefix the displayed message.
                    for (Map.Entry<String, DeathBroadcast> replay : replays.entrySet())
                    {
                        String original = replay.getKey();
                        if (text.endsWith(" " + original) || text.endsWith("]" + original))
                        {
                            memorial = replay.getValue();
                            break;
                        }
                    }
                }
                if (memorial != null) { return memorial; }
            }
        }
        return null;
    }

    @Subscribe
    public synchronized void onMenuOpened(MenuOpened event)
    {
        if (audio == null || client.getGameState() != GameState.LOGGED_IN) { return; }
        Point mouse = client.getMouseCanvasPosition();
        DeathBroadcast death = memorialAt(mouse.getX(), mouse.getY());
        if (death == null && active != null && elapsedMs() < durationMs && overlay.getBounds().contains(mouse.getX(), mouse.getY()))
        {
            death = active;
        }
        if (death == null) { return; }
        final String player = death.player;
        client.createMenuEntry(-1).setOption("Lookup").setTarget("<col=ffffff>" + player)
            .setType(MenuAction.RUNELITE).onClick(entry -> openHiscores(player));
    }

    private void openHiscores(String player)
    {
        HiscorePlugin hiscore = pluginManager.getPlugins().stream()
            .filter(p -> p instanceof HiscorePlugin && pluginManager.isPluginEnabled(p))
            .map(p -> (HiscorePlugin) p).findFirst().orElse(null);
        if (hiscore == null)
        {
            clientThread.invokeLater(() -> client.addChatMessage(ChatMessageType.CONSOLE, "",
                "Enable RuneLite's HiScore plugin to use death lookups.", null));
            return;
        }
        spriteManager.getSpriteAsync(8920, 0, icon -> SwingUtilities.invokeLater(() ->
        {
            if (audio == null) { return; }
            if (lookupPanel == null)
            {
                lookupPanel = hiscore.getInjector().getInstance(HiscorePanel.class);
                lookupButton = NavigationButton.builder().tooltip("Death Hiscores").icon(icon)
                    .priority(6).panel(lookupPanel).build();
                clientToolbar.addNavigation(lookupButton);
            }
            SwingUtilities.invokeLater(() ->
            {
                if (lookupButton == null) { return; }
                clientToolbar.openPanel(lookupButton);
                lookupPanel.lookup(player.replace('_', ' '), HiscoreEndpoint.HARDCORE_MAIN);
            });
        }));
    }

    @Subscribe
    public synchronized void onCommandExecuted(CommandExecuted event)
    {
        if (audio != null && "deathcannon".equalsIgnoreCase(event.getCommand())
            && client.getGameState() == GameState.LOGGED_IN)
        {
            Player local = client.getLocalPlayer();
            if (local == null || local.getName() == null)
            {
                return;
            }
            String[] args = event.getArguments();
            if (args.length > 0)
            {
                String mode = args[0].toLowerCase(Locale.ROOT);
                if (!mode.equals("clan") && !mode.equals("both") && !mode.equals("main-first") && !mode.equals("late-main"))
                {
                    client.addChatMessage(ChatMessageType.CONSOLE, "", "Tests: ::deathcannon clan | both | main-first | late-main", null);
                    return;
                }
                testRouter.clear();
                testMain = null;
                String line = "Goblin killed " + local.getName() + "(" + client.getTotalLevel()
                    + ") with a 12 damage hit in Lumbridge.";
                DeathBroadcast test = DeathBroadcast.parse(line).withClanmate(true)
                    .withSighting(captureSighting(local), false);
                test.topSkill = TopSkill.fromLocalPlayer(client);
                rememberReplay(line, test);
                client.addChatMessage(ChatMessageType.CONSOLE, "", line, null);
                long now = monotonicMs();
                boolean clanFirst = !mode.equals("main-first");
                if (testRouter.offer(test, clanFirst, now)) { showTest(test); }
                if (mode.equals("main-first")) { testRouter.offer(test, true, now); }
                else if (!mode.equals("clan"))
                {
                    testMain = test;
                    testMainDue = now + (mode.equals("late-main") ? 4000 : 1000);
                }
                client.addChatMessage(ChatMessageType.CONSOLE, "", "Death Cannon test: " + mode
                    + ". Expect exactly one memorial; right-click the test death line to Lookup.", null);
                return;
            }
            DeathBroadcast preview = DeathBroadcast.preview(local.getName(), client.getTotalLevel())
                .withClanmate(isClanmate(local.getName()))
                .withSighting(captureSighting(local), false);
            preview.topSkill = TopSkill.fromLocalPlayer(client);
            pending.add(preview);
            playNext();
        }
    }

    private void showTest(DeathBroadcast test)
    {
        pending.add(test);
        playNext();
    }

    private Player findPlayer(String name)
    {
        Player local = client.getLocalPlayer();
        if (local == null)
        {
            return null;
        }
        String key = nameKey(name);
        if (key.equals(nameKey(local.getName())))
        {
            return local;
        }
        WorldView view = local.getWorldView();
        if (view != null)
        {
            for (Player player : view.players())
            {
                if (key.equals(nameKey(player.getName())))
                {
                    return player;
                }
            }
        }
        return null;
    }

    private boolean isClanmate(String name)
    {
        ClanSettings clan = client.getClanSettings();
        String key = nameKey(name);
        return clan != null && clan.getMembers().stream().anyMatch(member -> key.equals(nameKey(member.getName())));
    }

    private static String nameKey(String name)
    {
        return name == null ? "" : name.replace('\u00a0', ' ').replace('_', ' ').trim().toLowerCase(Locale.ROOT);
    }

    @Subscribe
    public synchronized void onPlayerSpawned(PlayerSpawned event)
    {
        requestPortrait(event.getPlayer());
    }

    @Subscribe
    public synchronized void onPlayerChanged(PlayerChanged event)
    {
        requestPortrait(event.getPlayer());
    }

    @Subscribe
    public synchronized void onPlayerDespawned(PlayerDespawned event)
    {
        Player player = event.getPlayer();
        if (audio == null || client.getGameState() != GameState.LOGGED_IN
            || !client.getWorldType().contains(WorldType.HARDCORE_MAIN))
        {
            return;
        }
        String key = nameKey(player.getName());
        PlayerSighting previous = sightings.get(key);
        if (previous != null)
        {
            WorldPoint tile = sightingTile(player);
            if (tile != null)
            {
                remember(key, new PlayerSighting(previous.portrait, Instant.now(), client.getWorld(), tile));
            }
        }
    }

    private void requestPortrait(Player player)
    {
        if (audio != null && client.getWorldType().contains(WorldType.HARDCORE_MAIN))
        {
            String key = nameKey(player.getName());
            if (!key.isEmpty())
            {
                portraitRequests.put(key, player);
            }
        }
    }

    private void capturePortraits()
    {
        if (audio == null || client.getGameState() != GameState.LOGGED_IN
            || !client.getWorldType().contains(WorldType.HARDCORE_MAIN))
        {
            return;
        }
        if (seedPortraits)
        {
            Player local = client.getLocalPlayer();
            if (local != null && local.getWorldView() != null)
            {
                local.getWorldView().players().forEach(this::requestPortrait);
                seedPortraits = false;
            }
        }

        Iterator<Map.Entry<String, Player>> requests = portraitRequests.entrySet().iterator();
        for (int i = 0; i < CAPTURES_PER_FRAME && requests.hasNext(); i++)
        {
            Map.Entry<String, Player> request = requests.next();
            String key = request.getKey();
            PlayerSighting sighting = captureSighting(request.getValue());
            requests.remove();
            if (sighting != null)
            {
                remember(key, sighting);
            }
        }
    }

    private void remember(String key, PlayerSighting sighting)
    {
        sightings.put(key, sighting);
        sightingVersion++;
        if (sightings.size() > SightingStore.LIMIT)
        {
            sightings.remove(sightings.keySet().iterator().next());
        }
    }

    private PlayerSighting captureSighting(Player player)
    {
        BufferedImage portrait = capture(player);
        return portrait == null ? null : new PlayerSighting(portrait, Instant.now(), client.getWorld(),
            sightingTile(player));
    }

    private static WorldPoint sightingTile(Player player)
    {
        WorldPoint tile = player.getWorldLocation();
        WorldView view = player.getWorldView();
        if (tile != null && view != null && view.isInstance() && player.getLocalLocation() != null)
        {
            return WorldPoint.fromLocalInstance(view.getScene(), player.getLocalLocation(), tile.getPlane());
        }
        return tile;
    }

    @Subscribe
    public synchronized void onGameTick(GameTick event)
    {
        if (sightingVersion > savedVersion.get() && System.nanoTime() - lastSaveAttempt >= SAVE_INTERVAL)
        {
            saveSightings();
        }
    }

    private static BufferedImage capture(Player player)
    {
        if (player != null)
        {
            try
            {
                return PlayerPortrait.render(player.getModel());
            }
            catch (RuntimeException ex)
            {
                LOG.debug("Could not draw a Hardcore Death Cannon portrait", ex);
            }
        }
        return null;
    }

    @Subscribe
    public synchronized void onClientTick(ClientTick event)
    {
        if (audio == null) { return; }
        long now = monotonicMs();
        if (testMain != null && now >= testMainDue)
        {
            if (testRouter.offer(testMain, false, now)) { showTest(testMain); }
            testMain = null;
        }
        for (DeathBroadcast death : router.drain(now)) { enqueueDeath(death); }
        for (DeathBroadcast death : testRouter.drain(now)) { showTest(death); }
        capturePortraits();
        playNext();
    }

    @Subscribe
    public synchronized void onGameStateChanged(GameStateChanged event)
    {
        if (audio == null)
        {
            return;
        }
        switch (event.getGameState())
        {
            case HOPPING:
            case LOGIN_SCREEN:
            case CONNECTION_LOST:
                pending.clear();
                router.clear();
                testRouter.clear();
        testMain = null;
                portraitRequests.clear();
                seedPortraits = true;
                active = null;
                break;
            default:
                break;
        }
    }

    private void playNext()
    {
        if (active != null && elapsedMs() < durationMs)
        {
            return;
        }

        DeathBroadcast next = pending.poll();
        if (next != null)
        {
            int popupSeconds = Math.max(1, Math.min(15, config.popupSeconds()));
            durationMs = TimeUnit.SECONDS.toMillis(popupSeconds);
            startedAt = System.nanoTime();
            playMemorialSounds(popupSeconds);
        }
        active = next;
    }

    private void playMemorialSounds(int popupSeconds)
    {
        int volume = Math.min(100, config.volume());
        if (volume <= 0)
        {
            return;
        }
        int fallbackVolume = Math.max(1, volume * 127 / 100);
        int cannon = config.cannonSoundId();
        int memorial = config.memorialSoundId();
        audio.play(volume, config.cannonSound() && cannon < 0, config.memorialMusic() && memorial < 0, popupSeconds);
        if (config.cannonSound() && cannon >= 0)
        {
            client.playSoundEffect(cannon, fallbackVolume);
        }
        if (config.memorialMusic() && memorial >= 0)
        {
            client.playSoundEffect(memorial, fallbackVolume);
        }
    }

    long durationMs()
    {
        return durationMs;
    }

    DeathBroadcast active()
    {
        return active;
    }

    long elapsedMs()
    {
        return (System.nanoTime() - startedAt) / 1_000_000;
    }
}
