package io.github.deathcannon;

import com.google.gson.Gson;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.NPCComposition;
import net.runelite.client.util.Filepath;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Intercepts every request locally, including requests made by the background worker. */
final class WikiChecks
{
    static void run() throws Exception
    {
        var root = Filepath.Unchecked.getRooted(Files.createDirectories(Path.of("build", "preview").toAbsolutePath()));
        var calls = new CopyOnWriteArrayList<String>();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        String html = "<table class=\"infobox-monster\"><td class=\"infobox-image\"><img src=\"/images/sample.png\"></td>"
            + "<th><a>Attack style</a></th><td>Magic</td></table>";
        String article = new Gson().toJson(Map.of("parse", Map.of("text", html)));
        var png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", png);
        var http = new OkHttpClient.Builder().addInterceptor(chain -> {
            var url = chain.request().url();
            String page = url.queryParameter("page");
            calls.add(page == null ? url.encodedPath() : page);
            if ("Cancelled".equals(page))
            {
                started.countDown();
                try { release.await(3, TimeUnit.SECONDS); }
                catch (InterruptedException ex) { throw new java.io.IOException(ex); }
            }
            var body = page == null ? ResponseBody.create(MediaType.parse("image/png"), png.toByteArray())
                : ResponseBody.create(MediaType.parse("application/json"), article);
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body).build();
        }).build();
        WikiPortraits wiki = new WikiPortraits(http, root.createTempDir("wiki-test-"));
        try
        {
            wiki.request("Cancelled", DeathBroadcast.preview("Test", 900));
            assert started.await(3, TimeUnit.SECONDS);
            wiki.request("Queued", DeathBroadcast.preview("Test", 900));
            wiki.setEnabled(false);
            wiki.request("Disabled", DeathBroadcast.preview("Test", 900));
            assert wiki.style("Disabled") == WikiStyle.UNKNOWN;
            wiki.setEnabled(true);
            release.countDown();

            var names = new NpcNames();
            var death = DeathBroadcast.parse("Rocky support killed Test(900) with a 10 damage hit.");
            names.request(DeathBroadcast.parse("Bystander killed Test(900) with a 10 damage hit."), wiki);
            names.request(death, wiki);
            wiki.style("Rocky support");
            Client client = definitions();
            for (int i = 0; i < 10 && death.npcId < 0; i++) { names.tick(client, wiki); }
            assert death.npcId == 7709;
            var pk = DeathBroadcast.parse("Test Ranger killed Test(900) with a 10 damage hit in the Wilderness.");
            var npc = DeathBroadcast.parse("Rocky support killed Test(900) with a 10 damage hit in the Wilderness.");
            names.request(pk, wiki);
            names.request(npc, wiki);
            for (int i = 0; i < 10 && names.pending(); i++) { names.tick(client, wiki); }
            assert names.likelyPlayerKill(pk);
            assert !names.likelyPlayerKill(npc);
            for (int i = 0; i < 300 && death.killerPortrait == null; i++) { Thread.sleep(10); }
            assert death.killerPortrait != null;
            assert wiki.style("Rocky support") == WikiStyle.MAGIC;
            assert calls.equals(List.of("Cancelled", "Rocky support", "/images/sample.png")) : calls;
        }
        finally
        {
            release.countDown();
            wiki.close();
        }
    }

    private static Client definitions()
    {
        ClassLoader loader = WikiChecks.class.getClassLoader();
        var index = Proxy.newProxyInstance(loader, new Class<?>[]{IndexDataBase.class},
            (obj, method, args) -> new int[]{1, 7709});
        return (Client) Proxy.newProxyInstance(loader, new Class<?>[]{Client.class}, (obj, method, args) -> {
            if (method.getName().equals("getIndexConfig")) { return index; }
            boolean fighter = (int) args[0] == 7709;
            return Proxy.newProxyInstance(loader, new Class<?>[]{NPCComposition.class}, (npc, call, ignored) -> {
                switch (call.getName())
                {
                    case "getName": return fighter ? "<col=00ffff>Rocky support</col>" : "Bystander";
                    case "getCombatLevel": return fighter ? 10 : 0;
                    case "getModels": return new int[]{32999};
                    default: throw new AssertionError(call.getName());
                }
            });
        });
    }
}
