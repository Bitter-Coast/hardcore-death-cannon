package io.github.deathcannon;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.runelite.api.ColorTextureOverride;
import net.runelite.api.PlayerComposition;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.util.Filepath;
import okhttp3.OkHttpClient;

final class StorageChecks
{
    static void run(boolean live) throws Exception
    {
        checkLegacyMigration();
        Random random = new Random(231);
        for (int pool : new int[]{128, 35000})
        {
            var outfits = new HashMap<String, Appearance>();
            for (int i = 0; i < EquipmentStore.LIMIT; i++)
            {
                short[] slots = new short[12];
                for (int slot : new int[]{0, 1, 2, 3, 4, 5, 7, 9, 10})
                {
                    slots[slot] = (short) (random.nextInt(pool) + PlayerComposition.ITEM_OFFSET);
                }
                String name = Long.toString(1000000000L + i, 36) + Integer.toString(10000 + random.nextInt(36000), 36);
                outfits.put(name, new Appearance(1798000000000L + i * 7123L, slots,
                    new byte[]{(byte) random.nextInt(30), (byte) random.nextInt(29), (byte) random.nextInt(29),
                        (byte) random.nextInt(6), (byte) random.nextInt(14)}, random.nextBoolean(), null));
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            EquipmentStore.write(outfits, bytes);
            byte[] data = bytes.toByteArray();
            int raw = new GZIPInputStream(new ByteArrayInputStream(data)).readAllBytes().length;
            var restored = EquipmentStore.read(new ByteArrayInputStream(data));
            assert restored.size() == EquipmentStore.LIMIT;
            for (var entry : outfits.entrySet())
            {
                var out = restored.get(entry.getKey());
                assert out.seen == entry.getValue().seen && out.matches(entry.getValue());
            }
            System.out.println("100k outfits, pool=" + pool + ", raw=" + raw + ", gzip=" + data.length);
        }

        String html = "<table class=\"infobox-monster\"><td class=\"infobox-image\"><img src=\"/images/Goblin.png?a\" /></td></table>";
        assert WikiPortraits.imageUrl(html).host().equals("oldschool.runescape.wiki");
        assert WikiPortraits.imageUrl(html.replace("/images/", "https://example.org/")) == null;
        assert WikiPortraits.imageUrl(html.replace("monster", "item")) == null;
        assert WikiPortraits.imageUrl(html.replace("/images/", "/images/../")) == null;
        Path dir = Files.createDirectories(Path.of("build", "preview").toAbsolutePath());
        Filepath root = Filepath.Unchecked.getRooted(dir);
        checkSightings(root.createTempDir("sightings-"));
        var equipmentRoot = root.createTempDir("gear-");
        var store = new EquipmentStore();
        short[] dye = {Short.MIN_VALUE, -1, 0, Short.MAX_VALUE};
        short[] texture = {12, 31};
        ColorTextureOverride[] overrides = new ColorTextureOverride[12];
        overrides[3] = new ColorTextureOverride()
        {
            public short[] getColorToReplaceWith() { return dye; }
            public short[] getTextureToReplaceWith() { return texture; }
        };
        var composition = (net.runelite.api.PlayerComposition) java.lang.reflect.Proxy.newProxyInstance(
            StorageChecks.class.getClassLoader(), new Class<?>[]{net.runelite.api.PlayerComposition.class},
            (proxy, method, args) -> {
                switch (method.getName())
                {
                    case "getEquipmentIds": return new int[]{0,0,0,36048,274,0,282,292,256,289,298,266};
                    case "getColors": return new int[]{1,2,3,4,5};
                    case "getGender": return 1;
                    case "getColorTextureOverrides": return overrides;
                    case "getTransformedNpcId": return -1;
                    default: return null;
                }
            });
        store.observe("too long to save", composition);
        assert !store.dirty();
        store.observe("example", composition);
        dye[0] = 123;
        texture[0] = 42;
        assert store.dirty();
        store.flush(equipmentRoot);
        assert !store.dirty();
        var reopened = new EquipmentStore();
        reopened.restore(equipmentRoot);
        assert reopened.get("unknown") == null;
        assert Short.toUnsignedInt(reopened.get("example").slots[3]) == 36048;
        assert reopened.get("example").slots[0] == 0;
        Appearance saved = reopened.get("example");
        assert saved.matches(store.get("example")) && saved.female;
        assert java.util.Arrays.equals(saved.colours, new byte[]{1,2,3,4,5});
        assert saved.overrides[6][0] == Short.MIN_VALUE && saved.overrides[7][0] == 12;
        assert saved.overrides[5] == null && saved.overrides[8] == null;
        store.observe("example", composition);
        reopened.observe("other", composition);
        store.flush(equipmentRoot);
        reopened.flush(equipmentRoot);
        var merged = new EquipmentStore();
        merged.restore(equipmentRoot);
        assert merged.get("example").overrides[6][0] == 123;
        assert merged.get("other").overrides[7][0] == 42;
        var offline = new OkHttpClient.Builder().addInterceptor(chain -> {
            throw new AssertionError("Unexpected network request on disk hit");
        }).build();
        checkNameFilter(root);
        checkWikiStyle(root.createTempDir("style-"), offline);
        if (live)
        {
            var requests = new java.util.concurrent.atomic.AtomicInteger();
            var http = new OkHttpClient.Builder().addInterceptor(chain -> {
                requests.incrementAndGet();
                System.out.println("GET " + chain.request().url());
                return chain.proceed(chain.request());
            }).build();
            WikiPortraits remote = new WikiPortraits(http, root);
            WikiPortraits local = new WikiPortraits(offline, root);
            try
            {
                for (String npc : new String[]{"Goblin", "Skeleton", "Zulrah"})
                {
                    DeathBroadcast first = DeathBroadcast.preview("Example", 900);
                    DeathBroadcast second = DeathBroadcast.preview("Other", 900);
                    remote.request(npc, first);
                    remote.request(npc, second);
                    for (int i = 0; i < 150 && second.killerPortrait == null; i++) { Thread.sleep(100); }
                    assert first.killerPortrait != null && first.killerPortrait == second.killerPortrait : npc;
                    assert local.lookup(npc).getWidth() == first.killerPortrait.getWidth();
                }
                System.out.println("Wiki hits " + requests.get() + ", all three disk replays offline");
            }
            finally
            {
                remote.close();
                local.close();
                http.connectionPool().evictAll();
                http.dispatcher().executorService().shutdownNow();
            }
        }
    }

    private static void checkSightings(Filepath root) throws Exception
    {
        SightingStore store = new SightingStore(root);
        BufferedImage image = new BufferedImage(PlayerPortrait.SIZE, PlayerPortrait.SIZE, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(1, 2, 0x80abcdef);
        WorldPoint tile = new WorldPoint(3200, 3200, 0);
        PlayerSighting recent = new PlayerSighting(image, Instant.ofEpochMilli(99), 301, tile);
        PlayerSighting old = new PlayerSighting(image, Instant.ofEpochMilli(10), 302, null);
        if (!store.save(Map.of("example", recent)) || !store.save(Map.of("example", old, "other", old)))
        {
            throw new AssertionError("Could not save sightings");
        }
        var restored = store.load();
        assert restored.size() == 2 && restored.get("other").tile == null;
        assert restored.get("other").displayLocation().equals("Unknown location");
        PlayerSighting example = restored.get("example");
        assert example.world == 301 && example.time.equals(recent.time) && example.tile.equals(tile);
        assert example.portrait.getRGB(1, 2) == 0x80abcdef;
        if (!store.save(restored)) { throw new AssertionError("Could not resave sightings"); }
        assert store.load().size() == 2;

        Filepath file = root.join("sightings.dat.gz");
        byte[] corrupt;
        try (var in = file.openInputStream()) { corrupt = in.readAllBytes(); }
        corrupt[corrupt.length - 8] ^= 1; // Damage only the gzip CRC, after all records.
        try (var out = file.openOutputStream()) { out.write(corrupt); }
        if (store.save(Map.of("other", recent))) { throw new AssertionError("Overwrote damaged cache"); }
        try (var in = file.openInputStream()) { assert java.util.Arrays.equals(corrupt, in.readAllBytes()); }
    }

    private static void checkLegacyMigration() throws Exception
    {
        ByteArrayOutputStream old = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(old)))
        {
            out.writeInt(0x48434501);
            out.writeInt(2);
            for (String name : new String[]{"legacy", "unarmed"})
            {
                out.writeUTF(name);
                out.writeLong(123456L);
                for (int i = 0; i < 12; i++)
                {
                    // Version one stored item ID plus one, with zero meaning empty.
                    out.writeShort(name.equals("unarmed") ? 0 : i == 3 ? 34001 : i == 4 ? 1128 : 0);
                }
            }
        }
        var records = EquipmentStore.read(new ByteArrayInputStream(old.toByteArray()));
        Appearance legacy = records.get("legacy");
        assert legacy.seen == 123456L && !legacy.female && legacy.overrides == null;
        assert Short.toUnsignedInt(legacy.slots[3]) == PlayerComposition.ITEM_OFFSET + 34000;
        assert legacy.slots[4] == PlayerComposition.ITEM_OFFSET + 1127;
        assert legacy.slots[8] == PlayerComposition.KIT_OFFSET;
        assert records.get("unarmed").slots[3] == 0;
        assert records.get("unarmed").slots[4] == PlayerComposition.KIT_OFFSET + 18;
        ByteArrayOutputStream updated = new ByteArrayOutputStream();
        EquipmentStore.write(records, updated);
        var restored = EquipmentStore.read(new ByteArrayInputStream(updated.toByteArray()));
        records.forEach((name, look) -> {
            assert look.matches(restored.get(name)) && look.seen == restored.get(name).seen;
        });
    }

    private static void checkWikiStyle(Filepath root, OkHttpClient offline) throws Exception
    {
        String html = "<table class='infobox-monster'><th><a>Attack style</a></th>"
            + "<td colspan='16'><a>Ranged</a>, <a>Slash</a></td></table>";
        assert WikiStyle.parse(html) == WikiStyle.RANGED;
        assert WikiStyle.parse(html.replace("Ranged", "Crush")) == WikiStyle.MELEE;
        assert WikiStyle.parse(html.replace("Ranged", "Magic")) == WikiStyle.MAGIC;
        assert WikiStyle.parse(html.replace("monster", "item")) == WikiStyle.UNKNOWN;
        assert WikiStyle.parse(html.replace("Ranged", "65535").replace("Slash", "42")) == WikiStyle.UNKNOWN;
        assert NpcAttack.sequence(2984, WikiStyle.RANGED) == 2989;
        assert NpcAttack.sequence(2984, WikiStyle.UNKNOWN) == 2985;
        assert NpcAttack.sequence(6181, WikiStyle.MAGIC) == 6185;
        assert NpcAttack.sequence(-1, WikiStyle.RANGED) == -1;
        var count = new java.util.concurrent.atomic.AtomicInteger();
        var fake = new OkHttpClient.Builder().addInterceptor(chain -> {
            count.incrementAndGet();
            assert "Skeletal Wyvern".equals(chain.request().url().queryParameter("page"));
            String json = new com.google.gson.Gson().toJson(java.util.Map.of("parse", java.util.Map.of("text", html)));
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK").body(okhttp3.ResponseBody.create(okhttp3.MediaType.parse("application/json"), json))
                .build();
        }).build();
        String npc = "Skeletal Wyvern";
        WikiPortraits remote = new WikiPortraits(fake, root);
        WikiPortraits local = new WikiPortraits(offline, root);
        try
        {
            // No PNG in this infobox. Metadata must still be reusable after restart.
            assert remote.lookup(npc) == null;
            assert remote.style(npc) == WikiStyle.RANGED && count.get() == 1;
            for (int i = 0; i < 100 && local.style(npc) == null; i++) { Thread.sleep(10); }
            assert local.style(npc) == WikiStyle.RANGED;
        }
        finally
        {
            remote.close();
            local.close();
        }
    }

    private static void checkNameFilter(Filepath root) throws Exception
    {
        ClassLoader loader = StorageChecks.class.getClassLoader();
        var index = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[]{net.runelite.api.IndexDataBase.class},
            (obj, method, args) -> new int[]{123});
        var npc = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[]{net.runelite.api.NPCComposition.class},
            (obj, method, args) -> {
                switch (method.getName())
                {
                    case "getName": return "Goblin";
                    case "getModels": return new int[]{10};
                    case "getCombatLevel": return 5;
                    default: return null;
                }
            });
        var client = (net.runelite.api.Client) java.lang.reflect.Proxy.newProxyInstance(loader,
            new Class<?>[]{net.runelite.api.Client.class},
            (obj, method, args) -> method.getName().equals("getIndexConfig") ? index : npc);
        var urls = new java.util.concurrent.CopyOnWriteArrayList<okhttp3.HttpUrl>();
        var fake = new OkHttpClient.Builder().addInterceptor(chain -> {
            urls.add(chain.request().url());
            throw new java.io.IOException("Test server offline");
        }).build();
        var wiki = new WikiPortraits(fake, root.createTempDir("npc-filter-"));
        try
        {
            NpcNames names = new NpcNames();
            names.request(DeathBroadcast.parse("Other Player killed Example(900) with a 10 damage hit."), wiki);
            names.request(DeathBroadcast.parse("goblin killed Example(900) with a 10 damage hit."), wiki);
            names.tick(client, wiki);
            for (int i = 0; i < 100 && urls.isEmpty(); i++) { Thread.sleep(10); }
            assert urls.size() == 1 && "Goblin".equals(urls.get(0).queryParameter("page"));
            assert !urls.get(0).toString().contains("Example");
        }
        finally
        {
            wiki.close();
        }
    }
}
