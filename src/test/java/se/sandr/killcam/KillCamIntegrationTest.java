package se.sandr.killcam;

import com.google.gson.Gson;
import io.github.deathcannon.DeathCannonConfig;
import io.github.deathcannon.DeathCannonPlugin;
import java.awt.Canvas;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import net.runelite.api.Client;
import net.runelite.client.account.SessionManager;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigClient;
import net.runelite.client.config.ConfigDescriptor;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ProfileManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.util.Filepath;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import org.junit.Test;
import static org.junit.Assert.*;

public class KillCamIntegrationTest {
  @Test public void consentAndSettingsBelongToOnePlugin() throws Exception {
    assertTrue(Plugin.class.isAssignableFrom(DeathCannonPlugin.class));
    assertFalse(Plugin.class.isAssignableFrom(KillCamRuntime.class));
    ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    try {
      ConfigManager settings = configManager(executor);
      DeathCannonConfig config = settings.getConfig(DeathCannonConfig.class);
      settings.setDefaultConfiguration(config, false);
      assertFalse(config.shareDeathReplays());
      assertEquals(20, config.soundVolume());
      assertEquals(45, config.volume());
      assertEquals(250, config.threshold());
      assertEquals("ICE_BARRAGE",
          settings.getConfiguration(DeathCannonConfig.GROUP, DeathCannonConfig.REPLAY_SOUND_KEY));
      assertEquals("20",
          settings.getConfiguration(DeathCannonConfig.GROUP, DeathCannonConfig.SOUND_VOLUME_KEY));
      ConfigDescriptor descriptor = settings.getConfigDescriptor(config);
      assertTrue(descriptor.getSections().stream().anyMatch(section -> DeathCannonConfig.KILL_CAM_SECTION.equals(section.getKey())));
      assertTrue(descriptor.getItems().stream().anyMatch(item ->
          KillCamRuntime.CONSENT_KEY.equals(item.getItem().keyName())
              && DeathCannonConfig.KILL_CAM_SECTION.equals(item.getItem().section())));

      LinkedBlockingQueue<HttpUrl> requests = new LinkedBlockingQueue<>();
      OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain -> {
        requests.add(chain.request().url());
        return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(204).message("No content").header("HCW-Cursor", "1")
            .body(okhttp3.ResponseBody.create(null, new byte[0])).build();
      }).build();
      Path path = Files.createTempDirectory("cannon-consent-");
      KillCamRuntime replay = new KillCamRuntime();
      try {
        inject(replay, "config", config);
        inject(replay, "settings", settings);
        inject(replay, "executor", executor);
        inject(replay, "http", http);
        inject(replay, "client", Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class},
            (proxy, method, args) -> method.getName().equals("getCanvas") ? new Canvas() : null));
        inject(replay, "game", new ClientThread() {
          @Override public void invokeLater(Runnable action) {}
          @Override public void invokeLater(java.util.function.BooleanSupplier action) {}
        });
        replay.start(() -> Filepath.Unchecked.getRooted(path));
        Field engine = KillCamRuntime.class.getDeclaredField("engine");
        engine.setAccessible(true);
        assertNull(engine.get(replay));
        assertNull(requests.poll(200, TimeUnit.MILLISECONDS));
        ConfigChanged change = new ConfigChanged();
        change.setGroup(DeathCannonConfig.GROUP);
        change.setKey(KillCamRuntime.CONSENT_KEY);
        settings.setConfiguration(DeathCannonConfig.GROUP, KillCamRuntime.CONSENT_KEY, true);
        replay.onConfigChanged(change);
        assertNotNull(engine.get(replay));
        HttpUrl request = requests.poll(3, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("hcw.sandr.se", request.host());
        assertEquals("/api/killcam/events", request.encodedPath());
        settings.setConfiguration(DeathCannonConfig.GROUP, KillCamRuntime.CONSENT_KEY, false);
        replay.onConfigChanged(change);
        assertNull(engine.get(replay));
      } finally {
        replay.stop();
        http.dispatcher().executorService().shutdown();
        http.connectionPool().evictAll();
        Files.deleteIfExists(path);
      }
    } finally {
      executor.shutdownNow();
    }
  }

  @Test public void cachedDataExpiresAtOneHourAndClearsOnClose() throws Exception {
    ReplayClip clip = ReplayFixture.clip(243);
    byte[] data = ReplayCodec.encode(clip);
    RecentDeaths recent = new RecentDeaths();
    long wall = System.currentTimeMillis();
    long expiresAt = 50 + KillCamRuntime.RETENTION_MS;
    recent.remember(clip, data, wall, expiresAt, true);
    assertEquals(TimeUnit.HOURS.toMillis(1), KillCamRuntime.RETENTION_MS);
    RecentDeaths.Death found = recent.find("hcw_demo", wall - 7000, 243, expiresAt - 1);
    assertNotNull(found);
    assertTrue(found.incoming);
    assertArrayEquals(data, found.data);
    assertNull(recent.get(found.id, expiresAt));
    recent.remember(clip, data, wall, expiresAt + 1, true);
    recent.close();
    assertFalse(recent.available());
    recent.remember(clip, data, wall, expiresAt + 1, true);
    assertFalse(recent.available());
  }

  /** Opt-in smoke test for the protected VPS. The credential stays in the test process. */
  public static void main(String[] args) throws Exception {
    String token = System.getenv("HCW_REPLAY_PREVIEW_TOKEN");
    if (token == null || !token.matches("[0-9a-f]{64}")) throw new AssertionError("Preview credential is unavailable");
    HttpUrl endpoint = HttpUrl.get("https://hcw.sandr.se/api/killcam/events");
    OkHttpClient http = new OkHttpClient();
    LinkedBlockingQueue<byte[]> one = new LinkedBlockingQueue<>();
    LinkedBlockingQueue<byte[]> two = new LinkedBlockingQueue<>();
    Path directory = Files.createTempDirectory("cannon-killcam-smoke-");
    try (ReplayRelay first = new ReplayRelay(http, endpoint, token, one::add);
        ReplayRelay second = new ReplayRelay(http, endpoint, token, two::add);
        ReplayEngine engine = new ReplayEngine(http, endpoint, token,
            () -> Filepath.Unchecked.getRooted(directory), new TestListener(), false)) {
      first.poll(KillCamRuntime.now());
      second.poll(KillCamRuntime.now());
      long deadline = KillCamRuntime.now() + 7000;
      while ((!first.connected() || !second.connected() || !engine.connected()) && KillCamRuntime.now() < deadline)
        Thread.sleep(25);
      if (!first.connected() || !second.connected() || !engine.connected())
        throw new AssertionError("Protected VPS viewers did not connect");

      String player = "Relay " + Long.toHexString(System.nanoTime()).substring(0, 5);
      long start = KillCamRuntime.now();
      for (int time = 0; time <= ReplayFixture.DEATH + ReplayClip.AFTER; time += 100) {
        KillCamRuntime.Sample sample = ReplayFixture.sample(time, 243);
        sample.name = player;
        if (!engine.observe(start + time, sample)) throw new AssertionError("Recorder rejected a sample");
      }
      long unconfirmedUntil = KillCamRuntime.now() + 350;
      while (KillCamRuntime.now() < unconfirmedUntil) {
        first.poll(KillCamRuntime.now());
        second.poll(KillCamRuntime.now());
        if (one.poll(25, TimeUnit.MILLISECONDS) != null || two.poll() != null)
          throw new AssertionError("Unconfirmed death was uploaded");
      }
      engine.confirm(start + ReplayFixture.DEATH + ReplayClip.AFTER + 500, start + ReplayFixture.DEATH);
      byte[] a = null, b = null;
      deadline = KillCamRuntime.now() + 12_000;
      while ((a == null || b == null) && KillCamRuntime.now() < deadline) {
        if (a == null) {
          first.poll(KillCamRuntime.now());
          a = one.poll(25, TimeUnit.MILLISECONDS);
        }
        if (b == null) {
          second.poll(KillCamRuntime.now());
          b = two.poll(25, TimeUnit.MILLISECONDS);
        }
      }
      assertNotNull(a);
      assertArrayEquals(a, b);
      ReplayClip clip = ReplayCodec.decode(a);
      assertEquals(player, clip.name);
      assertEquals(14_000, clip.duration);
      assertEquals(ReplayFixture.BANK, clip.bank.gp);
      assertFalse(Files.exists(directory.resolve("events")));
      assertNotNull(engine.findDeath(player, System.currentTimeMillis() - 7000, 243));
      System.out.printf("Confirmed automatic upload via HTTPS: %d bytes reached each of two clients.%n", a.length);
    } finally {
      http.dispatcher().executorService().shutdown();
      http.connectionPool().evictAll();
      Files.deleteIfExists(directory);
    }
  }

  private static final class TestListener implements ReplayEngine.Listener {
    @Override public CompletableFuture<Boolean> showIncoming(ReplayClip clip) {
      return CompletableFuture.completedFuture(true);
    }
    @Override public void loadAssets(ReplayEngine.Assets assets, CacheRequest request, ReplayClip clip) {}
    @Override public void open(int id, ReplayClip clip, boolean cached) {}
    @Override public void frame(byte[] frame) {}
    @Override public void end() {}
    @Override public void death() {}
    @Override public void notice(String notice) {}
  }

  private static ConfigManager configManager(ScheduledExecutorService executor) throws Exception {
    Constructor<ConfigManager> ctor = ConfigManager.class.getDeclaredConstructor(String.class,
        ScheduledExecutorService.class, EventBus.class, Client.class, Gson.class,
        ConfigClient.class, ProfileManager.class, SessionManager.class);
    ctor.setAccessible(true);
    Client client = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class},
        (proxy, method, args) -> null);
    ConfigManager manager = ctor.newInstance(null, executor, new EventBus(), client, new Gson(), null, null, null);
    Class<?> configData = Class.forName("net.runelite.client.config.ConfigData");
    Constructor<?> dataCtor = configData.getDeclaredConstructor(File.class);
    dataCtor.setAccessible(true);
    Field field = ConfigManager.class.getDeclaredField("configProfile");
    field.setAccessible(true);
    field.set(manager, dataCtor.newInstance(new File("build/killcam-config-test.properties")));
    return manager;
  }

  private static void inject(KillCamRuntime runtime, String name, Object value) throws Exception {
    Field field = KillCamRuntime.class.getDeclaredField(name);
    field.setAccessible(true);
    field.set(runtime, value);
  }
}
