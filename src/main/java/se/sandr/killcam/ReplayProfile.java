package se.sandr.killcam;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.gson.Gson;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.Reader;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.inject.Inject;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.hiscore.HiscoreResult;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.HiscoreSkillType;
import net.runelite.client.hiscore.Skill;
import net.runelite.client.util.AsyncBufferedImage;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Enriches a replay using the HCW VPS's public Hiscores lookup. */
final class ReplayProfile {
  private static final HttpUrl HISCORES = HttpUrl.parse("https://hcw.sandr.se/api/hiscores");
  private static final HttpUrl ORDINARY_HISCORES =
      HttpUrl.get("https://secure.runescape.com/m=hiscore_oldschool/index_lite.json");
  private static final long MAX_RESPONSE = 128 * 1024;
  private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9 _-]{1,12}");
  private static final Map<String, HiscoreSkill> HISCORE_NAMES = Arrays.stream(HiscoreSkill.values())
      .collect(Collectors.toUnmodifiableMap(HiscoreSkill::getName, Function.identity()));
  private static final Comparator<Skill> SKILL_ORDER =
      Comparator.comparingInt(Skill::getLevel).thenComparingLong(Skill::getExperience);
  private static final Comparator<Skill> BOSS_ORDER =
      Comparator.comparingInt((Skill row) -> -row.getRank()).thenComparingInt(Skill::getLevel);
  static final Stats MISSING = new Stats(0, null, 0, null, 0, 0);

  private final OkHttpClient http;
  private final Gson gson;
  private final ClientThread game;
  private final SpriteManager sprites;
  private final ItemManager items;
  private final Cache<String, Stats> recent =
      CacheBuilder.newBuilder().maximumSize(128).expireAfterWrite(5, TimeUnit.MINUTES).build();

  @Inject
  ReplayProfile(OkHttpClient http, Gson gson, ClientThread game, SpriteManager sprites,
      ItemManager items) {
    this.http = http.newBuilder().cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false).followSslRedirects(false).callTimeout(15, TimeUnit.SECONDS).build();
    this.gson = gson;
    this.game = game;
    this.sprites = sprites;
    this.items = items;
  }

  CompletableFuture<Stats> lookup(String name, boolean normalWorld) {
    String player = name.replace('\u00a0', ' ').strip();
    if (!USERNAME.matcher(player).matches()
        || (normalWorld && !(KillCamRuntime.DEV_BUNDLE && Boolean.getBoolean("hcw.devTestOrdinaryProfiles")))) {
      return CompletableFuture.completedFuture(MISSING);
    }
    String key = (normalWorld ? "normal:" : "hcw:") + player.toLowerCase(Locale.ROOT);
    Stats previous = recent.getIfPresent(key);
    if (previous != null) return CompletableFuture.completedFuture(previous);

    HttpUrl endpoint = normalWorld ? ORDINARY_HISCORES : HISCORES;
    CompletableFuture<Stats> found = fetch(player, endpoint);
    return found
        .thenApply(stats -> {
          recent.put(key, stats);
          return stats;
        })
        .exceptionally(error -> MISSING);
  }

  private CompletableFuture<Stats> fetch(String name, HttpUrl endpoint) {
    CompletableFuture<Stats> result = new CompletableFuture<>();
    Request.Builder request = new Request.Builder()
        .url(endpoint.newBuilder().addQueryParameter("player", name).build())
        .header("Accept", "application/json");
    if (endpoint.equals(HISCORES)) {
      request.header("User-Agent", "HCW Kill Cam by SANDR (https://hcw.sandr.se/)");
    }
    http.newCall(request.build()).enqueue(new Callback() {
      @Override public void onFailure(Call call, IOException error) {
        result.completeExceptionally(error);
      }

      @Override public void onResponse(Call call, Response response) {
        try (Response received = response) {
          if (received.code() == 404) {
            result.complete(MISSING);
            return;
          }
          ResponseBody body = received.body();
          if (!received.isSuccessful() || body == null || body.contentLength() > MAX_RESPONSE
              || body.source().request(MAX_RESPONSE + 1)) {
            throw new IOException("Hiscores unavailable: " + received.code());
          }
          result.complete(readHiscores(gson, name, body.charStream()));
        } catch (IOException | RuntimeException error) {
          result.completeExceptionally(error);
        }
      }
    });
    return result;
  }

  static Stats readHiscores(Gson gson, String name, Reader json) throws IOException {
    PublicHiscores data = gson.fromJson(json, PublicHiscores.class);
    if (data == null || data.skills == null || data.activities == null) {
      throw new IOException("Invalid HCW Hiscores response");
    }
    Map<HiscoreSkill, Skill> entries = new EnumMap<>(HiscoreSkill.class);
    for (HiscoreRow row : data.skills) {
      HiscoreSkill skill = HISCORE_NAMES.get(row.name);
      if (skill != null && skill.getType() != HiscoreSkillType.BOSS) {
        entries.put(skill, new Skill(row.rank, row.level, row.xp));
      }
    }
    for (HiscoreRow row : data.activities) {
      HiscoreSkill boss = HISCORE_NAMES.get(row.name);
      if (boss != null && boss.getType() == HiscoreSkillType.BOSS && row.score >= 0
          && row.score <= Integer.MAX_VALUE) {
        entries.put(boss, new Skill(row.rank, (int) row.score, -1));
      }
    }
    return summarize(new HiscoreResult(name, entries));
  }

  private static final class PublicHiscores {
    HiscoreRow[] skills, activities;
  }

  private static final class HiscoreRow {
    String name;
    int rank, level;
    long xp, score;
  }

  void icons(Stats stats, BiConsumer<BufferedImage, BufferedImage> receive) {
    game.invokeLater(() -> receive.accept(icon(stats.skill), icon(stats.boss)));
  }

  void coinIcon(Consumer<BufferedImage> receive) {
    AsyncBufferedImage icon = items.getImage(ItemID.COINS, 10_000, false);
    icon.onLoaded(() -> receive.accept(icon));
  }

  private BufferedImage icon(HiscoreSkill entry) {
    return entry == null || entry.getSpriteId() < 0 ? null : sprites.getSprite(entry.getSpriteId(), 0);
  }

  static Stats summarize(HiscoreResult result) {
    if (result == null) return MISSING;
    Skill overall = result.getSkill(HiscoreSkill.OVERALL);
    HiscoreSkill highest = null, bestBoss = null;
    Skill top = null, boss = null;
    for (HiscoreSkill type : HiscoreSkill.values()) {
      Skill row = result.getSkill(type);
      if (row == null || row.getLevel() <= 0) continue;
      switch (type.getType()) {
        case SKILL:
          if (top == null || SKILL_ORDER.compare(row, top) > 0) {
            highest = type;
            top = row;
          }
          break;
        case BOSS:
          if (row.getRank() > 0 && (boss == null || BOSS_ORDER.compare(row, boss) > 0)) {
            bestBoss = type;
            boss = row;
          }
          break;
        default:
          break;
      }
    }
    return new Stats(
        overall == null ? 0 : overall.getLevel(),
        highest, top == null ? 0 : top.getLevel(), bestBoss,
        boss == null ? 0 : boss.getLevel(), boss == null ? 0 : boss.getRank());
  }

  static final class Stats {
    final int total, level, kc, rank;
    final HiscoreSkill skill, boss;

    Stats(int total, HiscoreSkill skill, int level, HiscoreSkill boss, int kc, int rank) {
      this.total = total;
      this.skill = skill;
      this.level = level;
      this.boss = boss;
      this.kc = kc;
      this.rank = rank;
    }
  }
}
