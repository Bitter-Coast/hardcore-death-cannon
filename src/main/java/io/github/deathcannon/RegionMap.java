package io.github.deathcannon;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import javax.imageio.ImageIO;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;

/** Surface overview in the client's world map archive. Only read on a cache miss. */
final class RegionMap
{
    static final int SIZE = 64;
    private CompletableFuture<BufferedImage> atlas;

    void request(Client client, Executor executor, WorldPoint center, DeathBroadcast death)
    {
        if (atlas == null)
        {
            byte[] data;
            try
            {
                var index = client.getIndex(19);
                data = index == null ? null : index.loadData(2, 0);
            }
            catch (RuntimeException unavailable)
            {
                return;
            }
            if (data == null) { return; } // The next game tick can retry a cold cache.
            atlas = CompletableFuture.supplyAsync(() -> decode(data), executor);
        }
        if (death.mapRequested) { return; }
        death.mapRequested = true;
        atlas.thenAccept(image -> {
            if (image != null) { death.emblem = badge(image, center); }
        });
    }

    private static BufferedImage decode(byte[] data)
    {
        try
        {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(data));
            return image != null && image.getWidth() == 768 && image.getHeight() == 544 ? image : null;
        }
        catch (IOException | RuntimeException unavailable)
        {
            return null;
        }
    }

    static BufferedImage badge(BufferedImage image, WorldPoint center)
    {
        // Surface regions 15..62 west to east, 32..65 south to north. Four tiles per pixel.
        int x = (center.getX() - 960) / 4;
        int y = (4223 - center.getY()) / 4;
        BufferedImage icon = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        var g = icon.createGraphics();
        try
        {
            g.setColor(new Color(53, 32, 13));
            g.fillOval(0, 0, 64, 64);
            g.setColor(new Color(239, 193, 98));
            g.fillOval(1, 1, 62, 61);
            g.setColor(new Color(111, 69, 25));
            g.fillOval(2, 3, 60, 59);
            g.setColor(new Color(39, 29, 17));
            g.fillOval(3, 3, 58, 58);
            g.setClip(new java.awt.geom.Ellipse2D.Double(4, 4, 56, 56));
            g.drawImage(image, 32 - x, 32 - y, null);
        }
        finally
        {
            g.dispose();
        }
        return icon;
    }
}
