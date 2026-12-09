package se.sandr.killcam;

import io.github.deathcannon.DeathCannonConfig;
import java.awt.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import javax.inject.Inject;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import net.runelite.api.*;
import net.runelite.api.clan.ClanSettings;
import net.runelite.api.coords.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.SpriteID;
import net.runelite.cache.IndexType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.util.Filepath;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

/** Owns the optional 3D replay feature within Hardcore Death Cannon. */
public final class KillCamRuntime {
  static final boolean DEV_BUNDLE = KillCamRuntime.class.getResource("/hcw-dev-bundle") != null;
  private static final HttpUrl LIVE_RELAY = HttpUrl.get("https://hcw.sandr.se/api/killcam/events");
  static final String CONFIG_GROUP = DeathCannonConfig.GROUP;
  static final String CONSENT_KEY = DeathCannonConfig.CONSENT_KEY;
  private static final String CONSENT_ASKED_KEY = "deathSharingPromptSeen";
  public static final long RETENTION_MS = RecentDeaths.RETENTION_MS;
  static final String POSITION_KEY = "replayLocation";
  private static final String LEGACY_DEATHS_FILTER_KEY = "deathsFilter";
  private static final String CUSTOM_SOUND_FILE_KEY = "customReplaySoundFile";
  @Inject private Client client;
  @Inject private ClientThread game;
  @Inject private DeathCannonConfig config;
  @Inject private ConfigManager settings;
  @Inject private OkHttpClient http;
  @Inject private ReplayProfile profiles;
  @Inject private LocalBankValue bankValue;
  @Inject private ScheduledExecutorService executor;
  private PluginDirectory directory;
  private final boolean fileOnly = DEV_BUNDLE && System.getProperty("hcw.openEventFile") != null;
  private final String devRelay = DEV_BUNDLE ? System.getProperty("hcw.javaRelay", "") : "";
  private final boolean localRelay = devRelay.matches("127\\.0\\.0\\.1:[0-9]{1,5}");
  private final boolean testOrdinaryDeaths = localRelay && Boolean.getBoolean("hcw.devTestOrdinaryDeaths");
  private volatile ReplayEngine engine;
  private volatile ReplayWindow window;
  private volatile CustomReplaySound customSound;
  private ScheduledFuture<?> replayFileCleanup;
  private boolean updatingDeathFilters;
  private NPC opponent;
  private ActorData lastPlayer, lastOpponent;
  private OverheadData lastOverheads;
  private int lastOpponentId = -1;
  private final IdentityHashMap<Projectile, Integer> shots = new IdentityHashMap<>();
  private String pendingDeathPlayer;
  private long pendingDeathAt;
  private String recordingDeathPlayer;
  private long recordingDeathUntil;
  private long manualUntil, lastPulse, lastCamera;
  private int yaw = -1, pitch = -1, zoom = -1;

  static long now() {
    return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
  }

  public void start(PluginDirectory pluginDirectory) {
    directory = pluginDirectory;
    replayFileCleanup = executor.scheduleWithFixedDelay(
        () -> ReplayFiles.prune(directory, System.currentTimeMillis()), 0, 1, TimeUnit.MINUTES);
    migrateDeathsFilter();
    boolean socialFilter = config.friendsDeaths() || config.clanDeaths();
    if (config.allDeaths() == socialFilter) {
      settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.ALL_DEATHS_KEY, !socialFilter);
    }
    String savedSound = settings.getConfiguration(CONFIG_GROUP, DeathCannonConfig.REPLAY_SOUND_KEY);
    boolean hasCustomSound = settings.getConfiguration(CONFIG_GROUP, CUSTOM_SOUND_FILE_KEY) != null;
    if ("CHOOSE_FILE".equals(savedSound)
        || (DeathCannonConfig.ReplaySound.CUSTOM_FILE.name().equals(savedSound) && !hasCustomSound)) {
      settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.REPLAY_SOUND_KEY,
          hasCustomSound ? DeathCannonConfig.ReplaySound.CUSTOM_FILE : DeathCannonConfig.ReplaySound.ICE_BARRAGE);
    }
    customSound = new CustomReplaySound(directory);
    window =
        new ReplayWindow(
            client.getCanvas(),
            profiles,
            settings.getConfiguration(CONFIG_GROUP, POSITION_KEY, Point.class),
            position -> {
              if (position == null) settings.unsetConfiguration(CONFIG_GROUP, POSITION_KEY);
              else settings.setConfiguration(CONFIG_GROUP, POSITION_KEY, position);
            },
            area -> settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.REPLAY_AREA_KEY, area),
            (id, op, a, b) -> {
              ReplayEngine worker = engine;
              if (worker != null) worker.control(id, op, a, b);
            });
    ReplayWindow viewer = window;
    viewer.setReplayArea(config.replayArea());
    game.invokeLater(() -> viewer.setFixed(!client.isResized()));
    if (config.shareDeathReplays()) {
      connect(viewer);
    } else if (settings.getConfiguration(CONFIG_GROUP, CONSENT_ASKED_KEY) == null) {
      viewer.askToUse(accepted -> {
        if (window != viewer) return;
        settings.setConfiguration(CONFIG_GROUP, CONSENT_ASKED_KEY, true);
        if (!accepted) return;
        settings.setConfiguration(CONFIG_GROUP, CONSENT_KEY, true);
        connect(viewer);
      });
    }
  }

  @FunctionalInterface
  public interface PluginDirectory {
    Filepath get() throws java.io.IOException;
  }

  private void migrateDeathsFilter() {
    String previous = settings.getConfiguration(CONFIG_GROUP, LEGACY_DEATHS_FILTER_KEY);
    if (previous == null) return;
    boolean friends = "FRIENDS".equals(previous);
    boolean clan = "CLAN".equals(previous);
    settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.ALL_DEATHS_KEY, !friends && !clan);
    settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.FRIENDS_DEATHS_KEY, friends);
    settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.CLAN_DEATHS_KEY, clan);
    settings.unsetConfiguration(CONFIG_GROUP, LEGACY_DEATHS_FILTER_KEY);
  }

  private synchronized void connect(ReplayWindow viewer) {
    if (window != viewer || engine != null || !config.shareDeathReplays()) return;
    HttpUrl endpoint = fileOnly ? null : localRelay ? HttpUrl.parse("http://" + devRelay + "/events") : LIVE_RELAY;
    String previewToken = DEV_BUNDLE && LIVE_RELAY.equals(endpoint)
        ? System.getenv("HCW_REPLAY_PREVIEW_TOKEN") : null;
    if (previewToken != null && !previewToken.matches("[0-9a-f]{64}")) previewToken = null;
    engine = new ReplayEngine(http, endpoint, previewToken, directory, new ReplayEngine.Listener() {
      private CompletableFuture<ReplayProfile.Stats> profile;

      @Override public CompletableFuture<Boolean> showIncoming(ReplayClip clip) {
        return showIncomingDeath(clip);
      }

      @Override public void loadAssets(ReplayEngine.Assets assets, CacheRequest request, ReplayClip clip) {
        profile = profiles.lookup(clip.name, clip.normalWorld);
        AssetJob job = new AssetJob(client, assets, request);
        game.invokeLater(() -> window != viewer || !assets.active() || job.getAsBoolean());
      }

      @Override public void open(int id, ReplayClip clip, boolean cached) {
        viewer.open(id, clip, cached, profile);
      }

      @Override public void frame(byte[] frame) { viewer.frame(frame); }
      @Override public void end() { viewer.end(); }
      @Override public void death() { queueDeathSound(viewer); }

      @Override public void notice(String notice) {
        game.invokeLater(() -> {
          if (window == viewer && client.getGameState() == GameState.LOGGED_IN)
            client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", notice, null);
        });
      }
    }, testOrdinaryDeaths);
    if (testOrdinaryDeaths && !fileOnly) {
      org.slf4j.LoggerFactory.getLogger(getClass()).info("HCW ordinary-world death test enabled");
    }
    String file = DEV_BUNDLE ? System.getProperty(fileOnly ? "hcw.openEventFile" : "hcw.initialEventFile") : null;
    if (file != null) {
      ReplayEngine target = engine;
      game.invokeLater(
          () -> {
            if (engine != target) return true;
            GameState state = client.getGameState();
            if ((state != GameState.LOGIN_SCREEN && state != GameState.LOGGED_IN)
                || client.getIndexConfig() == null) return false;
            target.open(file);
            return true;
          });
    }
  }

  public synchronized void stop() {
    if (replayFileCleanup != null) {
      replayFileCleanup.cancel(false);
      replayFileCleanup = null;
    }
    ReplayWindow viewer = window;
    window = null;
    disconnect();
    CustomReplaySound sound = customSound;
    customSound = null;
    if (sound != null) sound.close();
    if (viewer != null) viewer.close();
  }

  private synchronized void disconnect() {
    ReplayEngine old = engine;
    engine = null;
    if (old != null) old.close();
    CustomReplaySound sound = customSound;
    if (sound != null) sound.stop();
    game.invokeLater(() -> {
      bankValue.stop();
      manualUntil = 0;
      pendingDeathPlayer = null;
      recordingDeathPlayer = null;
      shots.clear();
      opponent = null;
      lastPlayer = null;
      lastOpponent = null;
      lastOverheads = null;
      lastOpponentId = -1;
    });
  }

  private void queueDeathSound(ReplayWindow target) {
    int volume = Math.max(0, Math.min(100, config.soundVolume()));
    if (volume == 0) return;
    DeathCannonConfig.ReplaySound selection = config.replaySound();
    if (selection == DeathCannonConfig.ReplaySound.CUSTOM_FILE) {
      CustomReplaySound custom = customSound;
      if (window == target && custom != null) {
        custom.play(settings.getConfiguration(CONFIG_GROUP, CUSTOM_SOUND_FILE_KEY), volume);
      }
      return;
    }
    int sound = selection.soundId();
    if (sound < 0) return;
    int gameVolume = Math.max(1, Math.round(SoundEffectVolume.HIGH * volume / 100f));
    long deadline = now() + 3000;
    game.invokeLater(() -> {
      if (window != target || now() >= deadline) return true;
      IndexDataBase archive = client.getIndex(IndexType.SOUNDEFFECTS.getNumber());
      if (archive == null || archive.loadData(sound, 0) == null) {
        return false;
      }
      Preferences preferences = client.getPreferences();
      int originalVolume = preferences.getSoundEffectVolume();
      // The client takes the current nonzero preference when it creates the sound stream.
      preferences.setSoundEffectVolume(gameVolume);
      try {
        client.playSoundEffect(sound, gameVolume);
      } finally {
        preferences.setSoundEffectVolume(originalVolume);
      }
      return true;
    });
  }

  private void chooseSoundFile(ReplayWindow target, String previous) {
    SwingUtilities.invokeLater(() -> {
      CustomReplaySound sound = customSound;
      if (window != target || sound == null || config.replaySound() != DeathCannonConfig.ReplaySound.CUSTOM_FILE) return;
      String fallback = previous == null || "CHOOSE_FILE".equals(previous)
          ? DeathCannonConfig.ReplaySound.ICE_BARRAGE.name() : previous;
      List<Filepath> files = new Filepath.Chooser()
          .setIsOpen().setAcceptsFiles().setDialogTitle("Choose replay sound")
          .addExtensionFilter("Audio files (WAV, AIFF, AU)", "wav", "wave", "aiff", "aif", "au")
          .showDialog(client.getCanvas());
      if (window != target || config.replaySound() != DeathCannonConfig.ReplaySound.CUSTOM_FILE) return;
      if (files == null || files.isEmpty()) {
        settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.REPLAY_SOUND_KEY, fallback);
        return;
      }
      sound.importFile(files.get(0)).whenComplete((saved, error) -> SwingUtilities.invokeLater(() -> {
        if (window != target || config.replaySound() != DeathCannonConfig.ReplaySound.CUSTOM_FILE) return;
        if (error == null) {
          settings.setConfiguration(CONFIG_GROUP, CUSTOM_SOUND_FILE_KEY, saved);
        } else {
          settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.REPLAY_SOUND_KEY, fallback);
          JOptionPane.showMessageDialog(client.getCanvas(), "Choose a readable WAV, AIFF or AU sound file.",
              "HCW Kill Cam", JOptionPane.WARNING_MESSAGE);
        }
      }));
    });
  }

  private void updateDeathFilters(String key, boolean enabled) {
    if (updatingDeathFilters) return;
    updatingDeathFilters = true;
    try {
      if (enabled && DeathCannonConfig.ALL_DEATHS_KEY.equals(key)) {
        settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.FRIENDS_DEATHS_KEY, false);
        settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.CLAN_DEATHS_KEY, false);
      } else if (enabled && config.allDeaths()) {
        settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.ALL_DEATHS_KEY, false);
      } else if (!config.allDeaths() && !config.friendsDeaths() && !config.clanDeaths()) {
        settings.setConfiguration(CONFIG_GROUP, DeathCannonConfig.ALL_DEATHS_KEY, true);
      }
    } finally {
      updatingDeathFilters = false;
    }
    refreshIncomingFilters();
  }

  private void refreshIncomingFilters() {
    ReplayEngine worker = engine;
    if (worker != null) worker.refreshIncomingFilters();
  }

  private CompletableFuture<Boolean> showIncomingDeath(ReplayClip clip) {
    if (!localRelay && (clip.test || clip.normalWorld)) return CompletableFuture.completedFuture(false);
    boolean friends = config.friendsDeaths();
    boolean clan = config.clanDeaths();
    boolean allDeaths = config.allDeaths() && !friends && !clan;
    if (!allDeaths && !friends && !clan) return CompletableFuture.completedFuture(false);
    int minimum = config.minimumTotalLevel();
    CompletableFuture<Boolean> audience = CompletableFuture.completedFuture(true);
    if (!allDeaths) {
      audience = new CompletableFuture<>();
      CompletableFuture<Boolean> result = audience;
      String name = clip.name.replace('\u00a0', ' ').strip();
      game.invokeLater(() -> {
        if (result.isDone()) return;
        if (client.getGameState() != GameState.LOGGED_IN || name.isEmpty()) {
          result.complete(false);
        } else if (friends && client.isFriended(name, false)) {
          result.complete(true);
        } else if (clan) {
          ClanSettings settings = client.getClanSettings();
          result.complete(settings != null && settings.findMember(name) != null);
        } else {
          result.complete(false);
        }
      });
      audience.completeOnTimeout(false, 3, TimeUnit.SECONDS);
    }
    if (minimum <= 0) return audience;
    return audience.thenCompose(allowed -> allowed
        ? profiles.lookup(clip.name, clip.normalWorld).thenApply(profile -> profile.total >= minimum)
        : CompletableFuture.completedFuture(false));
  }

  @Subscribe
  public void onConfigChanged(ConfigChanged e) {
    if (!CONFIG_GROUP.equals(e.getGroup())) return;
    ReplayWindow viewer = window;
    if (viewer == null) return;
    String key = e.getKey();
    if (DeathCannonConfig.REPLAY_AREA_KEY.equals(key)) {
      viewer.setReplayArea(config.replayArea());
    } else if (DeathCannonConfig.MINIMUM_TOTAL_LEVEL_KEY.equals(key)) {
      refreshIncomingFilters();
    } else if (DeathCannonConfig.ALL_DEATHS_KEY.equals(key) || DeathCannonConfig.FRIENDS_DEATHS_KEY.equals(key)
        || DeathCannonConfig.CLAN_DEATHS_KEY.equals(key)) {
      updateDeathFilters(key, Boolean.parseBoolean(e.getNewValue()));
    } else if (DeathCannonConfig.REPLAY_SOUND_KEY.equals(key)) {
      CustomReplaySound sound = customSound;
      if (sound != null) sound.stop();
      if (DeathCannonConfig.ReplaySound.CUSTOM_FILE.name().equals(e.getNewValue())) {
        chooseSoundFile(viewer, e.getOldValue());
      }
    } else if (DeathCannonConfig.SOUND_VOLUME_KEY.equals(key) && config.soundVolume() == 0) {
      CustomReplaySound sound = customSound;
      if (sound != null) sound.stop();
    } else if (CONSENT_KEY.equals(key)) {
      if (config.shareDeathReplays()) connect(viewer);
      else {
        disconnect();
        viewer.end();
      }
    }
  }

  @Subscribe
  public void onItemContainerChanged(ItemContainerChanged event) {
    if (event.getContainerId() != InventoryID.BANK || engine == null || fileOnly
        || client.getGameState() != GameState.LOGGED_IN) return;
    boolean hcw = client.getWorldType().contains(WorldType.HARDCORE_MAIN);
    if (!hcw && !testOrdinaryDeaths) return;
    Player player = client.getLocalPlayer();
    if (player != null && player.getName() != null) {
      bankValue.remember(player.getName(), event.getItemContainer(), hcw);
    }
  }

  @Subscribe
  public void onResizeableChanged(ResizeableChanged event) {
    if (window != null) window.setFixed(!event.isResized());
  }

  public void addChatReplayMenu(String player, long announcedAt) {
    ReplayEngine worker = engine;
    if (worker == null) return;
    RecentDeaths.Death death = worker.findDeath(player, announcedAt, client.getRevision());
    if (death == null) return;
    long id = death.id;
    Menu menu = client.getMenu();
    int index = Math.max(0, menu.getMenuEntries().length - 1);
    menu.createMenuEntry(index)
        .setOption("Play Kill Cam")
        .setType(MenuAction.RUNELITE)
        .onClick(entry -> {
          if (engine == worker) worker.playRecentDeath(id);
        });
  }

  public boolean hasRecentReplays() {
    ReplayEngine worker = engine;
    return worker != null && worker.hasRecentDeaths();
  }

  boolean connected() {
    ReplayEngine worker = engine;
    return worker != null && worker.connected();
  }

  private boolean eligible() {
    Player player = client.getLocalPlayer();
    long time = now();
    return engine != null
        && !fileOnly
        && client.getGameState() == GameState.LOGGED_IN
        && player != null
        && (testOrdinaryDeaths || time <= manualUntil
            || (time <= recordingDeathUntil && recordingDeathPlayer != null
                && recordingDeathPlayer.equals(player.getName()))
            || client.getWorldType().contains(WorldType.HARDCORE_MAIN));
  }

  @Subscribe
  public void onCommandExecuted(CommandExecuted e) {
    if (!localRelay) return;
    if ("deathtest".equalsIgnoreCase(e.getCommand())) {
      ReplayEngine worker = engine;
      if (worker == null) {
        client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "Accept the HCW Kill Cam prompt to get started.", null);
      } else {
        worker.playRandomDeath(client.getRevision());
      }
      return;
    }
    if (!"killcamtest".equalsIgnoreCase(e.getCommand()) || client.getLocalPlayer() == null) return;
    if (fileOnly || !connected()) {
      String notice = engine == null ? "Accept the HCW Kill Cam prompt to get started."
          : fileOnly ? "This window is playing a saved replay. Use a live client to record."
          : "HCW Kill Cam is waiting for its relay connection.";
      client.addChatMessage(
          ChatMessageType.GAMEMESSAGE,
          "",
          notice,
          null);
      return;
    }
    long t = now();
    manualUntil = t + 16_000;
    ReplayEngine worker = engine;
    if (worker == null) return;
    worker.arm(t);
    observe(null, null, false);
  }

  static class ActorData {
    int x, y, yaw, seq, frame;

    static ActorData from(Actor a) {
      ActorData d = new ActorData();
      WorldPoint p = renderedTile(a);
      d.x = p.getX();
      d.y = p.getY();
      d.yaw = a.getCurrentOrientation() & 2047;
      int seq = a.getAnimation();
      d.seq = seq >= 0 ? seq : a.getPoseAnimation();
      d.frame = Math.max(0, seq >= 0 ? a.getAnimationFrame() : a.getPoseAnimationFrame());
      return d;
    }

    boolean changedFrom(ActorData previous) {
      return previous == null || x != previous.x || y != previous.y || seq != previous.seq;
    }
  }

  private static WorldPoint renderedTile(Actor actor) {
    WorldPoint server = actor.getWorldLocation();
    LocalPoint point = actor.getLocalLocation();
    WorldView view = actor.getWorldView();
    return point == null || view == null
        ? server
        : WorldPoint.fromLocal(view, point.getX(), point.getY(), server.getPlane());
  }

  static class NpcData {
    int id, hp, scale;
    ActorData actor;
  }

  static class ShotData {
    int id, dx, dy, delay, duration;
    boolean outgoing;
  }

  static class State {
    ActorData actor;
    NpcData npc;
    int[] camera;
    int hp, max_hp;
    int[] hit;
    ShotData shot;
    boolean visible = true;
  }

  static class Sample {
    int world, plane, revision;
    int[] chunks;
    String name;
    CacheRequest.Look look;
    State state;
    OverheadData overheads;
    LocalBankValue.Report bank;
    boolean hcw, death, dev_death_test;
  }

  static class OverheadData {
    private static final int[][] EMPTY = new int[0][];
    int[][] player, npc;
    boolean player_bar;

    static OverheadData capture(Player player, NPC opponent) {
      OverheadData data = new OverheadData();
      HeadIcon prayer = player.getOverheadIcon();
      int skull = player.getSkullIcon();
      List<int[]> head = new ArrayList<>(2);
      if (prayer != null) head.add(new int[] {SpriteID.HEADICONS_PRAYER, prayer.ordinal()});
      if (skull >= 0 && skull <= 255) head.add(new int[] {SpriteID.HEADICONS_PK, skull});
      data.player = head.isEmpty() ? EMPTY : head.toArray(EMPTY);
      data.player_bar = player.getHealthRatio() >= 0;
      data.npc = EMPTY;
      if (opponent != null) {
        int[] archives = opponent.getOverheadArchiveIds();
        short[] frames = opponent.getOverheadSpriteIds();
        if (archives != null && frames != null) {
          List<int[]> icons = new ArrayList<>();
          for (int i = 0; i < Math.min(archives.length, frames.length) && icons.size() < 8; i++) {
            if (archives[i] >= 0 && archives[i] <= 65535 && frames[i] >= 0 && frames[i] <= 255)
              icons.add(new int[] {archives[i], frames[i]});
          }
          if (!icons.isEmpty()) data.npc = icons.toArray(EMPTY);
        }
      }
      return data;
    }

    boolean changedFrom(OverheadData previous) {
      return previous == null
          || player_bar != previous.player_bar
          || !Arrays.deepEquals(player, previous.player)
          || !Arrays.deepEquals(npc, previous.npc);
    }
  }

  // RuneLite exposes camera angles in JAU14. Actor headings and the replay format use JAU11.
  static int replayAngle(int angle14) {
    return (angle14 & 16383) >>> 3;
  }

  private int distance(Player p) {
    LocalPoint xy = p.getLocalLocation();
    if (xy == null || client.getScale() <= 0) return 2000;
    double d =
        Math.hypot(client.getCameraX() - xy.getX(), client.getCameraY() - xy.getY())
            / Math.max(.15, Math.cos(client.getCameraPitch() * Math.PI / 8192));
    // The .hcw format uses the focal length of the original 272-pixel reference viewport.
    d = d * 595 * client.getViewportHeight() / (client.getScale() * 272.0);
    return (int) Math.round(Math.max(640, Math.min(8000, d)) / 16) * 16;
  }

  private int[] chunks(Player p) {
    WorldView v = p.getWorldView();
    if (v == null || !v.isInstance()) return null;
    WorldPoint pos = p.getWorldLocation();
    int[][] map = v.getInstanceTemplateChunks()[pos.getPlane()];
    int bx = (pos.getX() - v.getBaseX()) >> 3, by = (pos.getY() - v.getBaseY()) >> 3;
    int[] out = new int[25];
    for (int i = 0; i < 5; i++)
      for (int j = 0; j < 5; j++) {
        int x = bx + i - 2, y = by + j - 2;
        out[i * 5 + j] = x >= 0 && x < map.length && y >= 0 && y < map[x].length ? map[x][y] : -1;
      }
    return out;
  }

  private void observe(int[] hit, ShotData shot, boolean death) {
    if (!eligible()) return;
    Player p = client.getLocalPlayer();
    if (p.getPlayerComposition() == null) return;
    if (p.getInteracting() instanceof NPC) opponent = (NPC) p.getInteracting();
    if (opponent != null && p.getWorldLocation().distanceTo(opponent.getWorldLocation()) > 24)
      opponent = null;
    if (opponent == null && p.getWorldView() != null)
      for (NPC n : p.getWorldView().npcs())
        if (n.getInteracting() == p) {
          opponent = n;
          break;
        }
    Sample s = new Sample();
    s.name = p.getName();
    if (s.name == null) return;
    s.world = client.getWorld();
    s.revision = client.getRevision();
    s.plane = p.getWorldLocation().getPlane();
    s.chunks = chunks(p);
    s.hcw = client.getWorldType().contains(WorldType.HARDCORE_MAIN);
    s.dev_death_test = testOrdinaryDeaths && !s.hcw;
    s.bank = s.hcw || s.dev_death_test ? bankValue.reportFor(s.name, s.hcw) : null;
    s.death = death;
    s.look = CacheRequest.Look.from(p.getPlayerComposition());
    State d = new State();
    s.state = d;
    d.actor = ActorData.from(p);
    d.hp = Math.max(0, client.getBoostedSkillLevel(Skill.HITPOINTS));
    d.max_hp = client.getRealSkillLevel(Skill.HITPOINTS);
    yaw = replayAngle(client.getCameraYaw());
    pitch = replayAngle(client.getCameraPitch());
    zoom = distance(p);
    d.camera = new int[] {yaw, pitch, zoom};
    d.hit = hit;
    d.shot = shot;
    s.overheads = OverheadData.capture(p, opponent);
    if (opponent != null) {
      NpcData n = new NpcData();
      n.id = opponent.getId();
      n.hp = opponent.getHealthRatio();
      n.scale = opponent.getHealthScale();
      n.actor = ActorData.from(opponent);
      d.npc = n;
    }
    long t = now();
    ReplayEngine worker = engine;
    if (worker != null && worker.observe(t, s)) {
      if (s.death && (s.hcw || s.dev_death_test)) {
        recordingDeathPlayer = s.name;
        recordingDeathUntil = t + ReplayClip.AFTER;
      }
      if (s.death && s.hcw) {
        pendingDeathPlayer = s.name;
        pendingDeathAt = t;
      }
      lastPlayer = d.actor;
      lastOverheads = s.overheads;
      lastOpponent = d.npc == null ? null : d.npc.actor;
      lastOpponentId = d.npc == null ? -1 : d.npc.id;
    }
  }

  @Subscribe
  public void onGameTick(GameTick e) {
    shots.values().removeIf(t -> t < client.getGameCycle());
    observe(null, null, false);
  }

  @Subscribe
  public void onClientTick(ClientTick e) {
    long t = now();
    ReplayEngine worker = engine;
    if (worker == null) return;
    if (eligible()) {
      Player player = client.getLocalPlayer();
      if (ActorData.from(player).changedFrom(lastPlayer)
          || OverheadData.capture(player, opponent).changedFrom(lastOverheads)
          || (opponent != null
              && (opponent.getId() != lastOpponentId
                  || ActorData.from(opponent).changedFrom(lastOpponent)))) {
        observe(null, null, false);
      }
    }
    if (t - lastPulse < 80) return;
    lastPulse = t;
    if (eligible() && t - lastCamera >= 100) {
      lastCamera = t;
      Player p = client.getLocalPlayer();
      if (yaw != replayAngle(client.getCameraYaw())
          || pitch != replayAngle(client.getCameraPitch())
          || zoom != distance(p)) observe(null, null, false);
    }
    worker.pulse(t);
  }

  @Subscribe
  public void onAnimationChanged(AnimationChanged e) {
    if (e.getActor() == client.getLocalPlayer() || e.getActor() == opponent)
      observe(null, null, false);
  }

  @Subscribe
  public void onHitsplatApplied(HitsplatApplied e) {
    if (!eligible()) return;
    Actor a = e.getActor();
    Player p = client.getLocalPlayer();
    if (a == p) observe(hit(0, e.getHitsplat()), null, false);
    else if (a instanceof NPC && (a == opponent || a == p.getInteracting())) {
      opponent = (NPC) a;
      observe(hit(1, e.getHitsplat()), null, false);
    }
  }

  private static int[] hit(int target, Hitsplat hit) {
    int amount = hit.getAmount();
    int type = hit.getHitsplatType();
    int standard = amount == 0 ? ReplaySprites.BLOCK_ME : ReplaySprites.DAMAGE_ME;
    if (type == standard || type < 0 || type > 32765) return new int[] {target, amount};
    // Keep 0/1 compatible with old files. Use the other signed values for type and target.
    return new int[] {target == 0 ? type + 2 : -type - 1, amount};
  }

  @Subscribe
  public void onProjectileMoved(ProjectileMoved e) {
    if (!eligible()) return;
    Projectile proj = e.getProjectile();
    Player p = client.getLocalPlayer();
    if (shots.containsKey(proj)) return;
    boolean outgoing = proj.getSourceActor() == p;
    Actor n = outgoing ? proj.getTargetActor() : proj.getSourceActor();
    if (!(n instanceof NPC) || (!outgoing && proj.getTargetActor() != p)) return;
    WorldPoint other = renderedTile(n), pos = renderedTile(p);
    if (pos.distanceTo(other) > 24) return;
    ShotData shot = new ShotData();
    shot.id = proj.getId();
    shot.dx = other.getX() - pos.getX();
    shot.dy = other.getY() - pos.getY();
    shot.outgoing = outgoing;
    shot.delay = (proj.getStartCycle() - client.getGameCycle()) * 20;
    shot.duration = (proj.getEndCycle() - proj.getStartCycle()) * 20;
    if (shot.duration <= 0 || shot.duration > 5000 || Math.abs(shot.delay) > 5000) return;
    shots.put(proj, proj.getEndCycle());
    opponent = (NPC) n;
    observe(null, shot, false);
  }

  @Subscribe
  public void onNpcDespawned(NpcDespawned e) {
    if (e.getNpc() == opponent) opponent = null;
  }

  @Subscribe
  public void onActorDeath(ActorDeath e) {
    if (e.getActor() == client.getLocalPlayer()) {
      pendingDeathPlayer = null;
      observe(null, null, true);
    }
  }

  @Subscribe
  public void onWidgetLoaded(WidgetLoaded e) {
    ReplayEngine worker = engine;
    Player player = client.getLocalPlayer();
    if (e.getGroupId() != InterfaceID.HC_DEATH_CHOICE || worker == null || player == null
        || pendingDeathPlayer == null || !pendingDeathPlayer.equals(player.getName())) return;
    if (worker.confirm(now(), pendingDeathAt)) pendingDeathPlayer = null;
  }

  @Subscribe
  public void onGameStateChanged(GameStateChanged e) {
    GameState gs = e.getGameState();
    if (gs == GameState.LOGIN_SCREEN) pendingDeathPlayer = null;
    if (gs == GameState.HOPPING
        || gs == GameState.CONNECTION_LOST
        || gs == GameState.LOGIN_SCREEN
        || gs == GameState.LOADING) {
      manualUntil = 0;
      opponent = null;
      lastPlayer = null;
      lastOverheads = null;
      lastOpponent = null;
      lastOpponentId = -1;
      shots.clear();
      ReplayEngine worker = engine;
      if (worker != null) worker.leave(now());
    }
  }
}
