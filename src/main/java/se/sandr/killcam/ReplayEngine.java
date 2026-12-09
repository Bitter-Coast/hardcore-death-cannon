package se.sandr.killcam;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import net.runelite.api.Model;
import net.runelite.client.util.Filepath;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Owns capture, playback and rendering on a single JVM worker thread. */
final class ReplayEngine implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(ReplayEngine.class);
  private static final int MAX_PENDING = 8;
  private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1, task -> {
    Thread t = new Thread(task, "hcw-kill-cam");
    t.setDaemon(true);
    return t;
  });
  private final AtomicInteger tasks = new AtomicInteger();
  private final ReplayRecorder recorder = new ReplayRecorder();
  private final ReplayRaster raster = new ReplayRaster();
  private final RecentDeaths recent = new RecentDeaths();
  private final Deque<PendingReplay> pending = new ArrayDeque<>();
  private final Listener listener;
  private final KillCamRuntime.PluginDirectory directory;
  private final ReplayRelay relay;
  private final boolean playDevDeathSound;
  private volatile boolean closed;
  private volatile ReplayScene scene;
  private ReplayPlayback playback;
  private int sceneId;
  private long preparing, sceneExpiresAt, nextExpirySweep;
  private boolean dirty;

  private static final class PendingReplay {
    final ReplayClip clip;
    final long expiresAt;
    final long receivedAt;
    byte[] receivedData;
    CompletableFuture<Boolean> visibility;
    boolean announced;

    PendingReplay(ReplayClip clip, CompletableFuture<Boolean> visibility) {
      this(clip, visibility, KillCamRuntime.now() + RecentDeaths.RETENTION_MS, 0, null);
    }

    PendingReplay(ReplayClip clip, CompletableFuture<Boolean> visibility,
        long expiresAt, long receivedAt, byte[] receivedData) {
      this.clip = clip;
      this.visibility = visibility;
      this.expiresAt = expiresAt;
      this.receivedAt = receivedAt;
      this.receivedData = receivedData;
    }
  }

  interface Listener {
    CompletableFuture<Boolean> showIncoming(ReplayClip clip);
    void loadAssets(Assets assets, CacheRequest request, ReplayClip clip);
    void open(int id, ReplayClip replay, boolean cached);
    void frame(byte[] frame);
    void end();
    void death();
    void notice(String message);
  }

  ReplayEngine(OkHttpClient http, HttpUrl endpoint, String previewToken,
      KillCamRuntime.PluginDirectory directory, Listener listener,
      boolean playDevDeathSound) {
    this.directory = directory;
    this.listener = listener;
    this.playDevDeathSound = playDevDeathSound;
    relay = endpoint == null ? null : new ReplayRelay(http, endpoint, previewToken,
        data -> submit(() -> receive(data)));
    worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    worker.scheduleWithFixedDelay(this::tick, 0, 20, TimeUnit.MILLISECONDS);
  }

  boolean connected() { return relay != null && relay.connected(); }

  boolean hasRecentDeaths() { return !closed && recent.available(); }

  RecentDeaths.Death findDeath(String player, long announcedAt, int revision) {
    return recent.find(player, announcedAt, revision, KillCamRuntime.now());
  }

  void playRecentDeath(long id) {
    submit(() -> {
      RecentDeaths.Death death = recent.get(id, KillCamRuntime.now());
      if (death == null) return;
      try {
        ReplayClip clip = ReplayCodec.decode(death.data);
        if (death.incoming) {
          checkIncoming(clip).thenAccept(allowed -> {
            if (allowed) submit(() -> playAgain(id, clip));
          });
        } else {
          playAgain(id, clip);
        }
      } catch (IOException e) {
        LOG.debug("Could not replay the selected HCW death", e);
      }
    });
  }

  private void playAgain(long id, ReplayClip clip) {
    RecentDeaths.Death death = recent.get(id, KillCamRuntime.now());
    if (death == null) return;
    if (scene != null) end();
    if (pending.size() >= MAX_PENDING) pending.removeLast();
    pending.addFirst(new PendingReplay(clip, null, death.expiresAt, 0, null));
  }

  boolean observe(long now, KillCamRuntime.Sample sample) {
    return submit(() -> {
      recorder.sample(now, sample);
      finish(now);
    });
  }

  void pulse(long now) { submit(() -> finish(now)); }

  boolean confirm(long now, long death) {
    return submit(() -> {
      recorder.confirm(now, death);
      finish(now);
    });
  }

  void leave(long now) {
    submit(() -> {
      recorder.leave(now);
      finish(now);
    });
  }

  void arm(long now) {
    submit(() -> {
      if (recorder.arm(now)) listener.notice("Test armed. Fight and move the camera for fifteen seconds.");
    });
  }

  void open(String filename) {
    submit(() -> {
      try {
        enqueue(readClip(directory.get().joinSegment(filename)), null);
      } catch (IOException | IllegalArgumentException e) {
        LOG.warn("Could not open HCW replay", e);
        listener.notice("Could not read the saved HCW replay.");
      }
    });
  }

  void playRandomDeath(int revision) {
    submit(() -> {
      try {
        Filepath root = directory.get();
        List<Filepath> clips = new ArrayList<>();
        for (String folder : List.of("test-deaths", "events")) {
          Filepath library = root.joinSegment(folder);
          if (!library.isDirectory()) continue;
          try (Stream<Filepath> files = library.walk(1)) {
            files.filter(path -> path.getFileName().endsWith(".hcw"))
                .filter(Filepath::isFile).forEach(clips::add);
          }
        }
        Collections.shuffle(clips);
        for (Filepath file : clips) {
          ReplayClip clip;
          try {
            if ("events".equals(file.getParent().getFileName())
                && ReplayFiles.expired(file, System.currentTimeMillis())) continue;
            clip = readClip(file);
          } catch (IOException e) {
            LOG.debug("Skipping unreadable HCW replay {}", file.getFileName(), e);
            continue;
          }
          if (clip.test || clip.revision != revision) continue;
          if (scene != null) end();
          if (pending.size() >= MAX_PENDING) pending.removeLast();
          pending.addFirst(new PendingReplay(clip, null));
          listener.death();
          return;
        }
        listener.notice("No saved death replays for this game revision.");
      } catch (IOException e) {
        LOG.warn("Could not read the local HCW death library", e);
        listener.notice("Could not read the saved death replays.");
      }
    });
  }

  private static ReplayClip readClip(Filepath file) throws IOException {
    try (InputStream input = file.openInputStream()) {
      return ReplayCodec.decode(input.readNBytes(ReplayCodec.LIMIT + 1));
    }
  }

  void publishDemo(ReplayClip clip) { submit(() -> publish(clip)); }

  void refreshIncomingFilters() {
    submit(() -> {
      for (PendingReplay replay : pending) {
        if (replay.visibility != null) replay.visibility = checkIncoming(replay.clip);
      }
    });
  }

  void control(int id, char op, int a, int b) {
    submit(() -> {
      if (scene == null || id != sceneId || playback == null) return;
      if (op == 'x') {
        end();
      } else {
        playback.control(op, a, b, scene, KillCamRuntime.now());
        dirty = true;
      }
    });
  }

  private boolean submit(Runnable task) {
    if (closed) return false;
    if (tasks.incrementAndGet() > 256) {
      tasks.decrementAndGet();
      return false;
    }
    try {
      worker.execute(() -> {
        try {
          if (!closed) task.run();
        } catch (RuntimeException e) {
          LOG.warn("Could not process HCW replay event", e);
        } finally {
          tasks.decrementAndGet();
        }
      });
      return true;
    } catch (RejectedExecutionException closedWorker) {
      tasks.decrementAndGet();
      return false;
    }
  }

  private void finish(long now) {
    ReplayClip clip = recorder.finish(now);
    if (clip == null) return;
    publish(clip);
    enqueue(clip, null);
  }

  private void publish(ReplayClip clip) {
    byte[] data;
    try {
      data = ReplayCodec.encode(clip);
    } catch (IOException e) {
      listener.notice("HCW replay: " + e.getMessage());
      return;
    }
    recent.remember(clip, data, System.currentTimeMillis(),
        KillCamRuntime.now() + RecentDeaths.RETENTION_MS, false);
    if (relay == null) return;
    if (!relay.publish(data, ok -> submit(() -> {
      if (ok) {
        LOG.info("Replay sent: {} application bytes, {} event samples", data.length, clip.frames.size());
        listener.notice("HCW replay sent: " + data.length + " event bytes, " + clip.frames.size() + " samples.");
      } else {
        listener.notice("HCW replay could not be uploaded.");
      }
    }))) listener.notice("HCW replay relay upload is busy.");
  }

  private void receive(byte[] data) {
    try {
      ReplayClip clip = ReplayCodec.decode(data);
      LOG.info("Replay received: {} application bytes", data.length);
      enqueue(new PendingReplay(clip, checkIncoming(clip),
          KillCamRuntime.now() + RecentDeaths.RETENTION_MS, System.currentTimeMillis(), data));
    } catch (IOException e) {
      LOG.warn("Discarded invalid HCW replay: {}", e.getMessage());
    }
  }

  private CompletableFuture<Boolean> checkIncoming(ReplayClip clip) {
    return listener.showIncoming(clip).exceptionally(error -> false);
  }

  private void enqueue(ReplayClip clip, CompletableFuture<Boolean> visibility) {
    enqueue(new PendingReplay(clip, visibility));
  }

  private void enqueue(PendingReplay replay) {
    if (pending.size() >= MAX_PENDING) pending.removeFirst();
    pending.addLast(replay);
    if (replay.visibility == null) announce(replay.clip);
  }

  private void announce(ReplayClip clip) {
    if (!clip.test || (clip.normalWorld && playDevDeathSound)) listener.death();
  }

  private PendingReplay nextReplay(long now) {
    pending.removeIf(replay -> {
      if (replay.expiresAt <= now) return true;
      if (replay.visibility == null || !replay.visibility.isDone()) return false;
      if (!Boolean.TRUE.equals(replay.visibility.getNow(false))) return true;
      if (!replay.announced) {
        replay.announced = true;
        if (replay.receivedData != null) {
          recent.remember(replay.clip, replay.receivedData, replay.receivedAt, replay.expiresAt, true);
          replay.receivedData = null;
        }
        announce(replay.clip);
      }
      return false;
    });
    PendingReplay next = pending.peekFirst();
    return next != null && (next.visibility == null || next.visibility.isDone()) ? next : null;
  }

  private void tick() {
    if (closed) return;
    try {
      long now = KillCamRuntime.now();
      if (relay != null) relay.poll(now);
      if (now >= nextExpirySweep) {
        recent.expire(now);
        nextExpirySweep = now + 1000;
      }
      if (scene != null && sceneExpiresAt <= now) end();
      PendingReplay ready = nextReplay(now);
      if (playback != null && playback.finished && ready != null) end();
      if (scene == null && ready != null) {
        pending.removeFirst();
        ReplayScene next = new ReplayScene(ready.clip);
        scene = next;
        sceneExpiresAt = ready.expiresAt;
        sceneId++;
        preparing = now;
        listener.loadAssets(new Assets(next), next.assets(), next.clip);
      }
      if (scene == null) return;
      if (playback == null && now - preparing > 25000) startPlaying(now);
      if (playback == null) return;
      boolean wasPlaying = playback.playing;
      playback.advance(now);
      if (playback.expired(now)) {
        LOG.info("Replay closed after reaching {} ms", playback.duration);
        end();
      } else if (wasPlaying || dirty) {
        dirty = false;
        listener.frame(scene.render(raster, sceneId, playback.time(now), playback));
      }
    } catch (RuntimeException e) {
      LOG.warn("Could not display HCW replay", e);
      end();
    }
  }

  private void startPlaying(long now) {
    if (playback != null) return;
    scene.prepareFlights();
    boolean cached = scene.cached();
    LOG.info("Viewer opened: cache_3d={}, meshes={}, textures={}, maps={}, sprites={}, hitsplat_styles={}, projectile_poses={}",
        cached, scene.meshes.size(), scene.textures.size(), scene.ground.length, scene.sprites.size(),
        scene.hitsplats.size(), scene.meshes.keySet().stream().filter(key -> key < 0).count());
    playback = new ReplayPlayback(scene.clip, now);
    dirty = true;
    listener.open(sceneId, scene.clip, cached);
  }

  private void end() {
    playback = null;
    scene = null;
    Arrays.fill(raster.rgb, 0);
    listener.end();
  }

  @Override public void close() {
    closed = true;
    recent.close();
    if (relay != null) relay.close();
    worker.shutdown();
  }

  final class Assets {
    private final ReplayScene target;

    Assets(ReplayScene target) { this.target = target; }

    boolean active() { return !closed && scene == target; }

    private boolean accept(Runnable task) {
      if (!active()) return true;
      return submit(() -> {
        if (scene == target) task.run();
      });
    }

    boolean ready() { return accept(() -> startPlaying(KillCamRuntime.now())); }

    boolean land(ReplayLand.Terrain map) {
      return accept(() -> target.ground[map.index] = new ReplayGround(map, target.clip.location(map.index)));
    }

    boolean style(ReplaySprites.Style style) {
      return accept(() -> target.hitsplats.put(style.id, style));
    }

    boolean sprite(int id, int width, int height, int x, int y, int advance, int[] pixels) {
      if (!active()) return true;
      ReplayDecoration.Sprite sprite = new ReplayDecoration.Sprite(width, height, x, y, advance, pixels);
      return accept(() -> target.sprites.put(id, sprite));
    }

    boolean texture(int id, int side, int[] pixels) {
      return accept(() -> target.textures.put(id, new ReplayMesh.Texture(side, pixels)));
    }

    boolean model(int id, Model model) {
      if (!active() || model == null) return true;
      int n = model.getVerticesCount(), f = model.getFaceCount();
      if (n > 65536 || f > 100000) return true;
      ByteArrayOutputStream bytes = new ByteArrayOutputStream(8 + n * 12 + f * 28);
      try {
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(n);
        out.writeInt(f);
        float[] x = model.getVerticesX(), y = model.getVerticesY(), z = model.getVerticesZ();
        for (int i = 0; i < n; i++) {
          out.writeFloat(x[i]);
          out.writeFloat(y[i]);
          out.writeFloat(z[i]);
        }
        int[] a = model.getFaceIndices1(), b = model.getFaceIndices2(), c = model.getFaceIndices3();
        int[] p = model.getFaceColors1(), q = model.getFaceColors2(), r = model.getFaceColors3();
        byte[] alpha = model.getFaceTransparencies(), mapping = model.getTextureFaces();
        short[] tex = model.getFaceTextures();
        int[] ta = model.getTexIndices1(), tb = model.getTexIndices2(), tc = model.getTexIndices3();
        for (int i = 0; i < f; i++) {
          out.writeInt(a[i]);
          out.writeInt(b[i]);
          out.writeInt(c[i]);
          out.writeInt(p[i]);
          out.writeInt(q[i]);
          out.writeInt(r[i]);
          int material = tex == null || tex[i] == -1 ? 0 : (tex[i] & 65535) + 1;
          out.writeInt((alpha == null ? 0 : alpha[i] & 255) | (material << 8));
          if (material == 0) continue;
          int t = mapping == null || mapping[i] == -1 ? -1 : mapping[i] & 255;
          boolean mapped = t >= 0 && ta != null && tb != null && tc != null
              && t < ta.length && t < tb.length && t < tc.length;
          out.writeInt(mapped ? ta[t] : a[i]);
          out.writeInt(mapped ? tb[t] : b[i]);
          out.writeInt(mapped ? tc[t] : c[i]);
        }
      } catch (IOException impossible) {
        throw new IllegalStateException(impossible);
      }
      byte[] payload = bytes.toByteArray();
      return accept(() -> target.meshes.put(id, new ReplayMesh(ByteBuffer.wrap(payload))));
    }
  }
}
