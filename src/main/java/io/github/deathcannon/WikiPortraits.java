package io.github.deathcannon;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import net.runelite.client.util.Filepath;
import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class WikiPortraits
{
    private static final Logger LOG = LoggerFactory.getLogger(WikiPortraits.class);
    private static final HttpUrl BASE = HttpUrl.get("https://oldschool.runescape.wiki");
    private static final int PNG_LIMIT = 768_000;
    private static final Pattern IMAGE = Pattern.compile(
        "<td[^>]*class=\"infobox-image[^\"]*\"[^>]*>(?:(?!</td>).)*?<img [^>]*?src=\"(/images/[^\"]+)\"", Pattern.DOTALL);
    private final Cache<String, WikiStyle> styles = CacheBuilder.newBuilder().maximumSize(512).build();
    // A scene NPC can request its style before the incremental name scan requests its image.
    private final Cache<String, Optional<HttpUrl>> imageLinks = CacheBuilder.newBuilder().maximumSize(128)
        .expireAfterWrite(15, TimeUnit.MINUTES).build();
    private final Cache<String, Boolean> styleRequests = CacheBuilder.newBuilder().maximumSize(256)
        .expireAfterWrite(15, TimeUnit.MINUTES).build();
    private final Cache<String, BufferedImage> memory = CacheBuilder.newBuilder()
        .maximumWeight(16L * 1024 * 1024)
        .weigher((String key, BufferedImage image) -> Math.max(256 * 1024, image.getWidth() * image.getHeight() * 4))
        .build();
    private final Cache<String, Boolean> misses = CacheBuilder.newBuilder().maximumSize(256)
        .expireAfterWrite(15, TimeUnit.MINUTES).build();
    private final Map<String, List<DeathBroadcast>> pending = new HashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "Death Cannon Wiki");
        thread.setDaemon(true);
        return thread;
    });
    private final OkHttpClient http;
    private final Filepath directory;
    private long retryAfter;
    private boolean enabled = true;
    private long generation;
    private Call activeCall;

    WikiPortraits(OkHttpClient http, Filepath directory)
    {
        this.http = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).followRedirects(false)
            .followSslRedirects(false).callTimeout(6, TimeUnit.SECONDS).build();
        this.directory = directory.join("npc-images");
    }

    synchronized void request(String npc, DeathBroadcast death)
    {
        if (!enabled) { return; }
        BufferedImage hit = memory.getIfPresent(npc);
        if (hit != null)
        {
            death.killerPortrait = hit;
            return;
        }
        if (worker.isShutdown() || misses.getIfPresent(npc) != null) { return; }
        List<DeathBroadcast> waiting = pending.computeIfAbsent(npc, key -> new ArrayList<>());
        waiting.add(death);
        if (waiting.size() == 1)
        {
            long session = generation;
            worker.execute(() -> load(npc, session));
        }
    }

    synchronized void setEnabled(boolean value)
    {
        if (enabled == value || worker.isShutdown()) { return; }
        enabled = value;
        generation++;
        pending.clear();
        styleRequests.invalidateAll();
        if (activeCall != null) { activeCall.cancel(); }
    }

    synchronized void close()
    {
        setEnabled(false);
        worker.shutdownNow();
    }

    private synchronized boolean current(long session)
    {
        return enabled && session == generation;
    }

    private void load(String npc, long session)
    {
        if (!current(session)) { return; }
        BufferedImage image = null;
        try
        {
            image = lookup(npc, session);
        }
        catch (IOException | RuntimeException ex)
        {
            LOG.debug("NPC portrait unavailable", ex);
        }
        synchronized (this)
        {
            if (!current(session)) { return; }
            List<DeathBroadcast> waiting = pending.remove(npc);
            if (waiting == null) { return; }
            if (image == null)
            {
                misses.put(npc, true);
                return;
            }
            memory.put(npc, image);
            for (DeathBroadcast death : waiting) { death.killerPortrait = image; }
        }
    }

    // Called only for a client-confirmed combat definition with multiple allowed sequences.
    synchronized WikiStyle style(String npc)
    {
        if (!enabled || npc == null) { return WikiStyle.UNKNOWN; }
        WikiStyle result = styles.getIfPresent(npc);
        if (result != null || worker.isShutdown()) { return result; }
        if (styleRequests.asMap().putIfAbsent(npc, true) == null)
        {
            // Same serial worker as portraits. A queued article request normally supplies both.
            long session = generation;
            worker.execute(() -> {
                if (!current(session) || styles.getIfPresent(npc) != null || readStyle(npc)
                    || misses.getIfPresent(npc) != null) { return; }
                try { article(npc, session); }
                catch (IOException | RuntimeException ex) { LOG.debug("NPC style unavailable", ex); }
            });
        }
        return null;
    }

    private static String key(String npc)
    {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(npc.getBytes(StandardCharsets.UTF_8));
    }

    private boolean readStyle(String npc)
    {
        Filepath file = directory.join("npc-" + key(npc) + ".style");
        if (!file.isFile()) { return false; }
        try (var in = file.openInputStream())
        {
            WikiStyle value = WikiStyle.valueOf(new String(in.readNBytes(16), StandardCharsets.US_ASCII));
            styles.put(npc, value);
            return true;
        }
        catch (IOException | IllegalArgumentException badEntry)
        {
            return false;
        }
    }

    BufferedImage lookup(String npc) throws IOException
    {
        long session;
        synchronized (this) { session = generation; }
        return lookup(npc, session);
    }

    private BufferedImage lookup(String npc, long session) throws IOException
    {
        String key = key(npc);
        Filepath file = directory.join("npc-" + key + ".png");
        if (file.isFile())
        {
            try (var in = file.openInputStream())
            {
                return decode(in.readNBytes(PNG_LIMIT + 1));
            }
            catch (IOException ex)
            {
                LOG.debug("Refreshing unreadable NPC portrait", ex);
            }
        }
        Optional<HttpUrl> cached = imageLinks.getIfPresent(npc);
        HttpUrl url = cached == null ? article(npc, session) : cached.orElse(null);
        if (url == null || Thread.currentThread().isInterrupted()) { return null; }
        byte[] png = fetch(url, PNG_LIMIT, session);
        BufferedImage image = decode(png);
        save(file, png);
        return image;
    }

    private HttpUrl article(String npc, long session) throws IOException
    {
        if (System.currentTimeMillis() < retryAfter) { return null; }
        HttpUrl api = BASE.newBuilder().addPathSegment("api.php").addQueryParameter("action", "parse")
            .addQueryParameter("page", npc).addQueryParameter("prop", "text").addQueryParameter("redirects", "1")
            .addQueryParameter("format", "json").addQueryParameter("formatversion", "2").build();
        String json = new String(fetch(api, 8_000_000, session), StandardCharsets.UTF_8);
        var parse = new JsonParser().parse(json).getAsJsonObject().getAsJsonObject("parse");
        if (parse == null) { return null; }
        String html = parse.get("text").getAsString();
        WikiStyle style = WikiStyle.parse(html);
        styles.put(npc, style);
        if (style != WikiStyle.UNKNOWN)
        {
            save(directory.join("npc-" + key(npc) + ".style"), style.name().getBytes(StandardCharsets.US_ASCII));
        }
        HttpUrl url = imageUrl(html);
        imageLinks.put(npc, Optional.ofNullable(url));
        return url;
    }

    private void save(Filepath file, byte[] bytes)
    {
        try
        {
            directory.createDirectories();
            Filepath tmp = directory.createTempFile("npc-", ".tmp");
            try
            {
                tmp.write(bytes);
                tmp.moveTo(file, StandardCopyOption.REPLACE_EXISTING);
            }
            finally
            {
                tmp.deleteIfExists();
            }
        }
        catch (IOException ex)
        {
            LOG.debug("Could not cache NPC data", ex);
        }
    }

    static HttpUrl imageUrl(String html)
    {
        int start = html.indexOf("infobox-monster");
        if (start < 0) { return null; }
        int end = html.indexOf("</table>", start);
        Matcher image = IMAGE.matcher(html).region(start, end < 0 ? html.length() : end);
        if (!image.find()) { return null; }
        HttpUrl url = BASE.resolve(image.group(1));
        return url != null && url.isHttps() && url.host().equals(BASE.host()) && url.port() == 443
            && url.encodedPath().startsWith("/images/") && url.encodedPath().endsWith(".png") ? url : null;
    }

    private static BufferedImage decode(byte[] data) throws IOException
    {
        if (data.length < 24 || data.length > PNG_LIMIT) { throw new IOException("Invalid PNG size"); }
        var header = java.nio.ByteBuffer.wrap(data);
        int width = header.getInt(16);
        int height = header.getInt(20);
        if (header.getLong() != 0x89504e470d0a1a0aL || width < 1 || height < 1 || width > 2048 || height > 2048)
        {
            throw new IOException("Invalid NPC image");
        }
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(data));
        if (image == null) { throw new IOException("Unreadable NPC image"); }
        return image;
    }

    private byte[] fetch(HttpUrl url, int limit, long session) throws IOException
    {
        Request request = new Request.Builder().url(url)
            .header("User-Agent", "HardcoreDeathCannon/0.1 (https://github.com/Bitter-Coast/hardcore-death-cannon)").build();
        Call call = http.newCall(request);
        synchronized (this)
        {
            if (!current(session)) { throw new IOException("Wiki lookup disabled"); }
            activeCall = call;
        }
        try (Response response = call.execute())
        {
            if (response.code() == 429) { retryAfter = System.currentTimeMillis() + 60_000; }
            var body = response.body();
            if (!response.isSuccessful() || body == null || body.contentLength() > limit || body.source().request(limit + 1L))
            {
                throw new IOException("Wiki response unavailable or too large");
            }
            return body.bytes();
        }
        finally
        {
            synchronized (this)
            {
                if (activeCall == call) { activeCall = null; }
            }
        }
    }
}
