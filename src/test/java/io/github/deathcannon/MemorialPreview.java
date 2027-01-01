package io.github.deathcannon;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import javax.imageio.ImageIO;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;

final class MemorialPreview
{
    private MemorialPreview() {}

    static void render() throws Exception
    {
        Path dir = Files.createDirectories(Path.of("build", "preview"));
        BufferedImage grave = ImageIO.read(Path.of("icon.png").toFile());
        var cache = net.runelite.client.util.Filepath.Unchecked.getRooted(dir.toAbsolutePath());
        var offline = new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            throw new java.io.IOException("Offline preview");
        }).build();
        var wiki = new WikiPortraits(offline, cache);
        MemorialFrame frame = new MemorialFrame();
        for (int id : MemorialFrame.IDS)
        {
            Path file = dir.resolve("sprite-" + id + ".png");
            if (Files.exists(file)) { frame.put(id, ImageIO.read(file.toFile())); }
        }
        PlayerSighting sighting = new PlayerSighting(null, Instant.parse("2026-12-28T12:00:00Z"),
            345, new WorldPoint(3222, 3218, 0));
        DeathBroadcast ranked = DeathBroadcast.preview("Hard Ah", 1357).withClanmate(true).withSighting(sighting, true);
        ranked.rank = 5;
        ranked.topSkill = new TopSkill(Skill.FISHING, 92, 0);
        ranked.killerPortrait = cached(wiki, ranked.killer);
        DeathBroadcast ordinary = DeathBroadcast.parse("Skeleton killed HCW Brian(997) with a 1 damage hit.");
        ordinary.killerPortrait = cached(wiki, ordinary.killer);
        DeathBroadcast unknown = DeathBroadcast.parse("WWWWWWWWWWWW(1.2k) was killed by an 11 damage hit.");
        DeathBroadcast visible = DeathBroadcast.parse("Zulrah killed Long Name 12(2376) with a 39 damage hit.").withSighting(sighting, false);
        visible.killerPortrait = cached(wiki, visible.killer);
        wiki.close();
        DeathBroadcast[] cases = {ranked, ordinary, visible, unknown};
        int[] npcs = {655, 70, 2042, -1};
        for (int i = 0; i < cases.length; i++)
        {
            Path npc = dir.resolve("npc-" + npcs[i] + ".png");
            if (Files.exists(npc)) { cases[i].npcPortrait = ImageIO.read(npc.toFile()); }
            Path file = dir.resolve("model-" + i + ".png");
            if (Files.exists(file)) { cases[i].rebuiltPortrait = ImageIO.read(file.toFile()); }
        }
        for (int w : new int[]{160, 227, 320, 480})
        {
            int h = Math.max(204, w);
            DeathBroadcast longName = DeathBroadcast.parse(
                "Witch's experiment (second form) (hard) killed Example(1357) with a 12 damage hit.");
            for (boolean footer : new boolean[]{false, true})
            {
                var demo = footer ? longName.withSighting(sighting, true) : longName;
                var card = DeathCannonOverlay.renderCard(demo, grave, w, frame);
                if (card.getHeight() != Math.round(h * (footer ? 276 : 228) / 320f))
                {
                    throw new AssertionError("Long killer name must reserve one extra line");
                }
            }
            for (int rank : new int[]{0, 1, 10, 11})
            {
                var demo = DeathBroadcast.preview("Example", 1357);
                demo.rank = rank;
                var card = DeathCannonOverlay.renderCard(demo, grave, w, frame);
                boolean banner = rank == 1 || rank == 10;
                if (card.getHeight() != Math.round(h * (banner ? 240 : 204) / 320f)
                    || (banner && (card.getRGB(w / 2, 3) >>> 24) == 0))
                {
                    throw new AssertionError("Unexpected banner for rank " + rank);
                }
            }
            BufferedImage sheet = new BufferedImage(2 * w + 48, 8 * h / 5 + 48, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = sheet.createGraphics();
            g.setColor(new Color(42, 38, 34));
            g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
            for (int i = 0; i < cases.length; i++)
            {
                BufferedImage card = DeathCannonOverlay.renderCard(cases[i], grave, w, frame);
                if (card.getWidth() != w || card.getHeight() != Math.round(h * (i == 0 ? 288 : 204) / 320f))
                {
                    throw new AssertionError("card size");
                }
                g.drawImage(card, 16 + (i % 2) * (w + 16), 16 + (i / 2) * (h * 9 / 10 + 16), null);
            }
            g.dispose();
            ImageIO.write(sheet, "png", dir.resolve("cards-" + w + ".png").toFile());
        }
        Files.write(dir.resolve("memorial.wav"), CannonAudio.encodeWave(CannonAudio.synthesize(true, true, false), 45, 5));
    }

    private static BufferedImage cached(WikiPortraits wiki, String npc)
    {
        try { return wiki.lookup(npc); }
        catch (java.io.IOException absent) { return null; }
    }
}
