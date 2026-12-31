package io.github.deathcannon;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.TexturePaint;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.runelite.client.game.SpriteManager;

/** Native dialog texture, iron rivets, swords and rank stars from the game sprite index. */
final class MemorialFrame
{
    static final int[] IDS = {297, 301, 302, 310, 311, 312, 313, 314, 315, 445, 7530};
    private static final List<Integer> IRON = List.of(310, 311, 312, 313, 314, 315);
    private final Map<Integer, BufferedImage> sprites = new ConcurrentHashMap<>();

    void load(SpriteManager manager)
    {
        for (int id : IDS) { manager.getSpriteAsync(id, 0, image -> put(id, image)); }
    }

    void put(int id, BufferedImage image)
    {
        sprites.put(id, image);
    }

    int loadedCount() { return sprites.size(); }

    boolean ready() { return sprites.containsKey(297); }

    private void tile(Graphics2D g, int id, int x, int y, int w, int h)
    {
        BufferedImage image = sprites.get(id);
        if (image == null) { return; }
        g.setPaint(new TexturePaint(image, new Rectangle(x, y, image.getWidth(), image.getHeight())));
        g.fillRect(x, y, w, h);
    }

    void draw(Graphics2D g, int height, boolean ranked)
    {
        tile(g, 297, 3, 3, 314, height - 6);
        if (ranked)
        {
            tile(g, 445, 5, 5, 310, 40);
            tile(g, 314, 5, 43, 310, 6);
            BufferedImage star = sprites.get(7530);
            if (star != null)
            {
                g.drawImage(star, 39, 19, null);
                g.drawImage(star, 269, 19, null);
            }
        }
        else if (sprites.containsKey(301) && sprites.containsKey(302))
        {
            g.drawImage(sprites.get(301), 73, 22, null);
            g.drawImage(sprites.get(302), 190, 22, null);
        }
        if (!sprites.keySet().containsAll(IRON)) { return; }
        tile(g, 314, 20, 0, 280, 6);
        tile(g, 315, 314, 25, 6, height - 50);
        Graphics2D flipped = (Graphics2D) g.create();
        flipped.translate(320, height);
        flipped.scale(-1, -1);
        tile(flipped, 314, 20, 0, 280, 6);
        tile(flipped, 315, 314, 25, 6, height - 50);
        flipped.dispose();
        g.drawImage(sprites.get(310), 0, 0, null);
        g.drawImage(sprites.get(311), 295, 0, null);
        g.drawImage(sprites.get(312), 0, height - 30, null);
        g.drawImage(sprites.get(313), 295, height - 30, null);
    }
}
