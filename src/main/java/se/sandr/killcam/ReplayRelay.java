package se.sandr.killcam;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Publishes one compact record and long-polls for new records from other players. */
final class ReplayRelay implements AutoCloseable {
  private static final MediaType EVENTS = MediaType.parse("application/octet-stream");
  private static final String CURSOR = "HCW-Cursor";
  private final OkHttpClient http;
  private final HttpUrl endpoint;
  private final String previewToken;
  private final Consumer<byte[]> receive;
  private final String session = UUID.randomUUID().toString();
  private Call listening;
  private Call sending;
  private long cursor = -1, retryAt;
  private long retryDelay = 1500;
  private boolean closed;
  private volatile boolean connected;

  ReplayRelay(OkHttpClient http, HttpUrl endpoint, String previewToken, Consumer<byte[]> receive) {
    this.http = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).followRedirects(false).followSslRedirects(false)
        .readTimeout(25, TimeUnit.SECONDS).retryOnConnectionFailure(false).build();
    this.endpoint = endpoint;
    this.previewToken = previewToken;
    this.receive = receive;
  }

  boolean connected() { return connected; }

  synchronized void poll(long now) {
    if (closed || listening != null || now < retryAt) return;
    HttpUrl url = endpoint.newBuilder().addQueryParameter("session", session)
        .addQueryParameter("after", Long.toString(cursor)).build();
    Request request = request(url).build();
    listening = http.newCall(request);
    listening.enqueue(new Callback() {
      @Override public void onFailure(Call call, IOException e) {
        complete(call, -1, null);
      }

      @Override public void onResponse(Call call, Response response) {
        try (Response value = response) {
          if (!endpoint.equals(value.request().url().newBuilder().query(null).build()))
            throw new IOException("Unexpected relay redirect");
          String header = value.header(CURSOR);
          if (header == null || !value.isSuccessful()) throw new IOException("Relay rejected subscription");
          long next = Long.parseLong(header);
          if (next < 0) throw new IOException("Invalid relay cursor");
          ResponseBody body = value.body();
          byte[] bytes = null;
          if (value.code() == 200) {
            if (body == null) throw new IOException("Missing replay response body");
            bytes = body.byteStream().readNBytes(ReplayCodec.LIMIT + 1);
            if (bytes.length == 0 || bytes.length > ReplayCodec.LIMIT) throw new IOException("Invalid relay payload");
          } else if (value.code() != 204) {
            throw new IOException("Unexpected replay response");
          }
          complete(call, next, bytes);
        } catch (IOException | NumberFormatException e) {
          complete(call, -1, null);
        }
      }
    });
  }

  private synchronized void complete(Call call, long next, byte[] bytes) {
    if (closed || listening != call) return;
    listening = null;
    connected = next >= 0;
    if (connected) {
      cursor = next;
      retryDelay = 1500;
      retryAt = KillCamRuntime.now() + 50;
      if (bytes != null) receive.accept(bytes);
    } else {
      retryAt = KillCamRuntime.now() + retryDelay + ThreadLocalRandom.current().nextLong(500);
      retryDelay = Math.min(60_000, retryDelay * 2);
    }
  }

  synchronized boolean publish(byte[] bytes, Consumer<Boolean> result) {
    if (closed || sending != null) return false;
    HttpUrl url = endpoint.newBuilder().addQueryParameter("session", session).build();
    Request request = request(url)
        .post(RequestBody.create(EVENTS, bytes)).build();
    sending = http.newCall(request);
    sending.enqueue(new Callback() {
      @Override public void onFailure(Call call, IOException e) {
        sent(call, false, result);
      }

      @Override public void onResponse(Call call, Response response) {
        try (Response value = response) {
          sent(call, value.isSuccessful() && url.equals(value.request().url()), result);
        }
      }
    });
    return true;
  }

  private Request.Builder request(HttpUrl url) {
    Request.Builder request = new Request.Builder().url(url).header("Cache-Control", "no-store");
    if (previewToken != null) request.header("Authorization", "Bearer " + previewToken);
    return request;
  }

  private synchronized void sent(Call call, boolean ok, Consumer<Boolean> result) {
    if (!closed && sending == call) {
      sending = null;
      result.accept(ok);
    }
  }

  @Override public synchronized void close() {
    closed = true;
    connected = false;
    if (listening != null) listening.cancel();
    if (sending != null) sending.cancel();
  }
}
