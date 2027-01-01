package io.github.deathcannon;

import com.google.inject.Provides;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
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
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.NPC;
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
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.input.MouseAdapter;
import net.runelite.client.input.MouseManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.overlay.OverlayManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@PluginDescriptor(name = "Hardcore Death Cannon",
    internalName = "hardcore-death-cannon",
    description = "Hardcore death memorials with clan broadcast backup and local portraits.",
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
    @Inject private ClientThread clientThread;
    @Inject private MouseManager mouseManager;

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
    private long lastSaveAttempt;
    private Future<?> pendingSave;
    @Inject private okhttp3.OkHttpClient http;
    private WikiPortraits wiki;
    private final NpcNames npcNames = new NpcNames();
    private final EquipmentStore equipment = new EquipmentStore();
    private volatile Map<String, Integer> ranks = Map.of();
    private boolean loadedSightings;
    private boolean seedPortraits;
    private volatile CannonAudio audio;
    private CombatPlayback playback;
    private long retryModelsAt;
    private DeathBroadcast waitingForName;
    private long nameDeadline;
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
        ranks = Map.of();
        executor.execute(this::loadRanks);
        try
        {
            wiki = new WikiPortraits(http, getPluginDirectory());
            wiki.setEnabled(config.wikiImages());
        }
        catch (IOException ex)
        {
            LOG.warn("NPC cache directory unavailable", ex);
        }
        if (!loadedSightings)
        {
            loadedSightings = true;
            executor.execute(this::loadSightings);
            executor.execute(() -> {
                try { equipment.restore(getPluginDirectory()); }
                catch (IOException ex) { LOG.warn("Equipment cache unavailable", ex); }
            });
        }
        lastSaveAttempt = System.nanoTime();
        seedPortraits = true;
        overlayManager.add(overlay);
        overlay.loadGravestone();
        mouseManager.registerMouseListener(replayClicks);
    }

    @Subscribe
    public synchronized void onConfigChanged(ConfigChanged event)
    {
        if (wiki != null && "hardcoreDeathCannon".equals(event.getGroup()) && "wikiImages".equals(event.getKey()))
        {
            wiki.setEnabled(config.wikiImages());
        }
    }

    private void loadRanks()
    {
        try
        {
            var file = getPluginDirectory().join("top10.txt");
            if (file.isFile())
            {
                try (var reader = file.openBufferedReader())
                {
                    ranks = readRanks(reader);
                }
            }
            else
            {
                ranks = Map.of();
            }
        }
        catch (IOException ex)
        {
            ranks = Map.of();
            LOG.warn("Could not read local top ten", ex);
        }
    }

    static Map<String, Integer> readRanks(BufferedReader reader) throws IOException
    {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (int rank = 1; rank <= 10; rank++)
        {
            String line = reader.readLine();
            if (line == null) { break; }
            String key = nameKey(line);
            if (rank == 1 && key.startsWith("\ufeff")) { key = key.substring(1).trim(); }
            if (key.matches("[a-z0-9 -]{1,12}"))
            {
                result.merge(key, rank, (first, duplicate) -> 0);
            }
        }
        return Map.copyOf(result);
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
        if (wiki != null) { wiki.close(); wiki = null; }
        npcNames.clear();
        pending.clear();
        waitingForName = null;
        replays.clear();
        router.clear();
        testRouter.clear();
        testMain = null;
        portraitRequests.clear();
        active = null;
        playback = null;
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
        if (sightingVersion <= savedVersion.get() && !equipment.dirty())
        {
            return pendingSave;
        }
        long version = sightingVersion;
        Map<String, PlayerSighting> snapshot = new LinkedHashMap<>(sightings);
        pendingSave = executor.submit(() ->
        {
            try
            {
                if (version > savedVersion.get() && new SightingStore(getPluginDirectory()).save(snapshot))
                {
                    savedVersion.accumulateAndGet(version, Math::max);
                }
                equipment.flush(getPluginDirectory());
            }
            catch (IOException ex)
            {
                LOG.warn("Could not open the Hardcore Death Cannon cache directory", ex);
            }
        });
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
        enrich(memorial);
        pending.add(memorial);
        playNext();
        replays.replaceAll((line, previous) -> previous.player.equalsIgnoreCase(memorial.player) ? memorial : previous);
    }

    private void enrich(DeathBroadcast death)
    {
        if (death.sighting == null || death.lastSeen)
        {
            death.appearance = equipment.get(nameKey(death.player));
            if (death.appearance == null && death.sighting == null)
            {
                death.appearance = Appearance.starter(death.starterStyle);
            }
        }
        else
        {
            Player player = findPlayer(death.player);
            var body = player == null ? null : player.getPlayerComposition();
            if (body != null && body.getTransformedNpcId() < 0) { death.appearance = Appearance.capture(body); }
        }
        death.prepared = true;
        death.rank = ranks.getOrDefault(nameKey(death.player), 0);
        Player local = client.getLocalPlayer();
        if (local != null && nameKey(death.player).equals(nameKey(local.getName())))
        {
            death.topSkill = TopSkill.fromLocalPlayer(client);
        }
        prepareKiller(death, local);
    }

    private void prepareKiller(DeathBroadcast death, Player local)
    {
        if (death.killer == null || death.explicitPlayerKill() || config.compactPopup()) { return; }
        npcNames.request(death, config.wikiImages() ? wiki : null);
        if (local == null || local.getWorldView() == null) { return; }
        // A broadcast gives a name, not an NPC id. Only use an exact local match.
        try
        {
            for (NPC npc : local.getWorldView().npcs())
            {
                if (matchesKiller(death.killer, npc.getName()) && npc.getCombatLevel() > 0)
                {
                    death.sceneNpcId = npc.getId();
                    death.scenePortrait = PlayerPortrait.renderNpc(npc.getModel());
                    if (death.scenePortrait != null) { break; }
                }
            }
        }
        catch (RuntimeException ex)
        {
            LOG.debug("Could not draw the killer portrait", ex);
        }
    }

    static boolean matchesKiller(String killer, String name)
    {
        return name != null && killer != null
            && killer.equalsIgnoreCase(name.indexOf('<') < 0 ? name : DeathBroadcast.plainText(name));
    }

    private void rememberReplay(String originalMessage, DeathBroadcast memorial)
    {
        String line = DeathBroadcast.plainText(originalMessage);
        // The same death can reach chat twice. Keep the already enriched replay for either text.
        for (DeathBroadcast previous : replays.values())
        {
            if (previous.prepared && previous.player.equalsIgnoreCase(memorial.player)
                && previous.level == memorial.level && previous.damage.equals(memorial.damage))
            {
                memorial = previous;
                break;
            }
        }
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
            playback = null;
            if (!memorial.prepared) { enrich(memorial); }
            else if (memorial.npcId < 0 && memorial.sceneNpcId < 0)
            {
                prepareKiller(memorial, client.getLocalPlayer());
            }
            pending.remove(memorial);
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
            String mode = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            if (mode.equals("npc") && args.length > 1)
            {
                String name = String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)).replace('_', ' ');
                DeathBroadcast test = DeathBroadcast.parse(name + " killed " + local.getName()
                    + "(" + client.getTotalLevel() + ") with a 12 damage hit.");
                if (test != null)
                {
                    test = test.withSighting(captureSighting(local), false);
                    enrich(test);
                    showTest(test);
                }
                return;
            }
            if (mode.equals("noob") || mode.equals("rebuild"))
            {
                DeathBroadcast preview = DeathBroadcast.preview(local.getName(), client.getTotalLevel());
                enrich(preview);
                if (mode.equals("noob"))
                {
                    preview.appearance = Appearance.starter(preview.starterStyle);
                }
                else
                {
                    var composition = local.getPlayerComposition();
                    if (composition == null || composition.getTransformedNpcId() >= 0
                        || (preview.appearance = Appearance.capture(composition)) == null)
                    {
                        client.addChatMessage(ChatMessageType.CONSOLE, "", "No player appearance available.", null);
                        return;
                    }
                }
                showTest(preview);
                return;
            }
            boolean top = mode.equals("top");
            if (!mode.isEmpty() && !top)
            {
                if (!mode.equals("clan") && !mode.equals("both") && !mode.equals("main-first") && !mode.equals("late-main"))
                {
                    client.addChatMessage(ChatMessageType.CONSOLE, "", "Tests: ::deathcannon npc Goblin | top | noob | rebuild | clan | both | main-first | late-main", null);
                    return;
                }
                testRouter.clear();
                testMain = null;
                String line = "Goblin killed " + local.getName() + "(" + client.getTotalLevel()
                    + ") with a 12 damage hit in Lumbridge.";
                DeathBroadcast test = DeathBroadcast.parse(line).withClanmate(true)
                    .withSighting(captureSighting(local), false);
                enrich(test);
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
                    + ". Expect exactly one memorial.", null);
                return;
            }
            DeathBroadcast preview = DeathBroadcast.preview(local.getName(), client.getTotalLevel())
                .withClanmate(isClanmate(local.getName()))
                .withSighting(captureSighting(local), false);
            enrich(preview);
            if (top) { preview.rank = 5; }
            showTest(preview);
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
        portraitRequests.remove(key, player);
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
                if (key.length() <= 12) { equipment.observe(key, player.getPlayerComposition()); }
                portraitRequests.put(key, player);
            }
        }
    }

    private void capturePortraits()
    {
        if (client.getGameState() != GameState.LOGGED_IN) { return; }
        if (!client.getWorldType().contains(WorldType.HARDCORE_MAIN))
        {
            seedPortraits = false;
            portraitRequests.clear();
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
            Player player = request.getValue();
            requests.remove();
            if (!key.equals(nameKey(player.getName()))) { continue; }
            PlayerSighting sighting = captureSighting(player);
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
        if (active != null)
        {
            overlay.prepareBackground();
            prepareEmblem(active);
        }

        if ((sightingVersion > savedVersion.get() || equipment.dirty()) && System.nanoTime() - lastSaveAttempt >= SAVE_INTERVAL)
        {
            saveSightings();
        }
    }

    private void prepareEmblem(DeathBroadcast death)
    {
        if (!config.compactPopup() && death.npcId < 0 && death.sceneNpcId < 0 && !npcNames.resolving(death))
        {
            overlay.prepareEmblem(death, npcNames.likelyPlayerKill(death), executor);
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
        if (npcNames.pending())
        {
            npcNames.tick(client, config.wikiImages() ? wiki : null);
            if (active != null && active.npcId >= 0 && active.npcAttempts == 0) { retryModelsAt = now; }
        }
        if (playback != null)
        {
            // Retry cold cache models during the wind-up, before the next game tick.
            if (now >= retryModelsAt)
            {
                rebuildNpc(active);
                rebuildPortrait(active);
                retryModelsAt = now + (elapsedMs() < 600 ? 100 : 400);
            }
            playback.advance((int) elapsedMs());
        }
        if (seedPortraits || !portraitRequests.isEmpty()) { capturePortraits(); }
        if (active != null || !pending.isEmpty()) { playNext(); }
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
            case LOGGED_IN:
                seedPortraits = client.getWorldType().contains(WorldType.HARDCORE_MAIN);
                break;
            case HOPPING:
            case LOGIN_SCREEN:
            case CONNECTION_LOST:
                pending.clear();
                waitingForName = null;
                router.clear();
                testRouter.clear();
                testMain = null;
                npcNames.clear();
                portraitRequests.clear();
                seedPortraits = true;
                active = null;
                playback = null;
                break;
            default:
                break;
        }
    }

    private void rebuildNpc(DeathBroadcast death)
    {
        if (death == null || playback == null || death.npcAttempts >= 8 || death.npcPortrait != null
            || config.compactPopup()) { return; }
        int id = death.sceneNpcId >= 0 ? death.sceneNpcId : death.npcId;
        if (id < 0) { return; }
        death.npcAttempts++;
        try
        {
            var npc = client.getNpcDefinition(id);
            if (npc != null && matchesKiller(death.killer, npc.getName()))
            {
                npc = NpcAttack.combatForm(client, npc);
                id = npc.getId();
                var model = NpcPortrait.build(client, npc);
                if (model == null) { return; }
                if (!playback.attachNpc(client, model, id, (int) elapsedMs(),
                    config.wikiImages() ? wiki : null, DeathBroadcast.plainText(npc.getName())))
                {
                    if (death.scenePortrait == null) { death.npcPortrait = NpcPortrait.idlePortrait(client, id, model); }
                    else { death.npcAttempts = 8; }
                }
            }
        }
        catch (RuntimeException ex)
        {
            death.npcAttempts = 8;
            LOG.debug("Cannot reconstruct NPC portrait", ex);
        }
    }

    private void rebuildPortrait(DeathBroadcast death)
    {
        if (death == null || playback == null || death.appearance == null || death.rebuiltPortrait != null
            || death.modelAttempts >= 16 || config.compactPopup()) { return; }
        death.modelAttempts++;
        try
        {
            var model = CharacterModel.build(client, death.appearance);
            if (model != null) { playback.attachPlayer(client, model, (int) elapsedMs()); }
        }
        catch (RuntimeException ex)
        {
            death.modelAttempts = 16;
            LOG.debug("Cannot reconstruct character", ex);
        }
    }

    private void playNext()
    {
        if (active != null && elapsedMs() < durationMs)
        {
            return;
        }

        DeathBroadcast next = pending.peek();
        // On the first lookup a late NPC id can arrive after the fallback strike.
        // Bound the wait and keep the configured display duration intact.
        if (next != null && !config.compactPopup() && npcNames.resolving(next))
        {
            long now = monotonicMs();
            if (waitingForName != next)
            {
                waitingForName = next;
                nameDeadline = now + 1200;
            }
            if (now < nameDeadline)
            {
                active = null;
                playback = null;
                return;
            }
        }
        waitingForName = null;
        pending.poll();
        if (next != null)
        {
            int popupSeconds = Math.max(1, Math.min(15, config.popupSeconds()));
            durationMs = TimeUnit.SECONDS.toMillis(popupSeconds);
            startedAt = System.nanoTime();
            overlay.prepareBackground();
            prepareEmblem(next);
            playMemorialSounds(popupSeconds, next.isTopTen());
        }
        playback = next == null || config.compactPopup() ? null : new CombatPlayback(next, (int) durationMs);
        active = next;
        retryModelsAt = monotonicMs() + 100;
        rebuildNpc(next);
        rebuildPortrait(next);
    }

    private void playMemorialSounds(int popupSeconds, boolean topTen)
    {
        int volume = Math.min(100, config.volume());
        if (volume <= 0)
        {
            return;
        }
        int fallbackVolume = Math.max(1, volume * 127 / 100);
        int cannon = config.cannonSoundId();
        int memorial = config.memorialSoundId();
        audio.play(volume, config.cannonSound() && cannon < 0,
            config.memorialMusic() && memorial < 0, topTen, popupSeconds);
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
