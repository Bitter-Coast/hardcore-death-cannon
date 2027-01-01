package io.github.deathcannon;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

final class CacheFont
{
    private static final Charset CP1252 = Charset.forName("windows-1252");
    private static final int CELL = 24;
    private final BufferedImage mask;
    private final byte[] metrics;
    private final Map<Color, BufferedImage> colors = new HashMap<>();
    // Animated cards reuse the same native lines at different display scales.
    private final Map<Color, Map<String, BufferedImage>> lines = new HashMap<>();

    CacheFont(String name)
    {
        mask = DeathCannonOverlay.load("font-" + name + ".png");
        try (InputStream stream = CacheFont.class.getResourceAsStream("font-" + name + ".bin"))
        {
            if (stream == null)
            {
                throw new IOException("Missing font metrics");
            }
            metrics = stream.readAllBytes();
            if (metrics.length != 257 + 256 * 4)
            {
                throw new IOException("Invalid font metrics");
            }
        }
        catch (IOException ex)
        {
            throw new IllegalStateException("Could not load cache font " + name, ex);
        }
    }

    int width(String text)
    {
        return width(text.getBytes(CP1252));
    }

    private int width(byte[] text)
    {
        int width = 0;
        for (byte code : text)
        {
            width += Byte.toUnsignedInt(metrics[Byte.toUnsignedInt(code)]);
        }
        return width;
    }

    int drawWidth(Graphics2D graphics, String text, double scale, int maxWidth)
    {
        int width = width(text);
        return (int) Math.round(width * pixelScale(graphics, width, scale, maxWidth)
            / graphics.getTransform().getScaleX());
    }

    private static double pixelScale(Graphics2D graphics, int width, double scale, int maxWidth)
    {
        double zoom = graphics.getTransform().getScaleX();
        double fit = Math.floor(maxWidth * zoom) / Math.max(1, width);
        return fit < 1 ? fit : Math.min(Math.max(1, scale * zoom), fit);
    }

    void draw(Graphics2D graphics, Color color, String value, int x, int y, double scale, int maxWidth,
        boolean centered)
    {
        BufferedImage line = nativeLine(color, value);
        if (line == null) { return; }
        int width = line.getWidth();
        AffineTransform transform = graphics.getTransform();
        double size = pixelScale(graphics, width, scale, maxWidth);
        int left = (int) Math.round(transform.getTranslateX() + x * transform.getScaleX()
            - (centered ? width * size / 2 : 0));
        int baseline = (int) Math.round(transform.getTranslateY() + y * transform.getScaleY());
        Graphics2D g = (Graphics2D) graphics.create();
        try
        {
            g.setTransform(new AffineTransform());
            // Scale the complete line so glyphs share the same baseline and spacing.
            int ascent = Byte.toUnsignedInt(metrics[256]);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(line, left, baseline - (int) Math.round(ascent * size),
                (int) Math.round(width * size), (int) Math.round(CELL * size), null);
        }
        finally
        {
            g.dispose();
        }
    }

    private BufferedImage nativeLine(Color color, String value)
    {
        Map<String, BufferedImage> cache = lines.computeIfAbsent(color, ignored -> new LinkedHashMap<>());
        BufferedImage cached = cache.get(value);
        if (cached != null) { return cached; }
        byte[] text = value.getBytes(CP1252);
        int width = width(text);
        if (width == 0) { return null; }
        BufferedImage atlas = colors.computeIfAbsent(color, this::tint);
        BufferedImage line = new BufferedImage(width, CELL, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D ink = line.createGraphics();
        try
        {
            int pen = 0;
            for (byte code : text)
            {
                int id = Byte.toUnsignedInt(code);
                int offset = 257 + id * 4;
                int dx = pen + Byte.toUnsignedInt(metrics[offset]);
                int dy = Byte.toUnsignedInt(metrics[offset + 1]);
                int w = Byte.toUnsignedInt(metrics[offset + 2]);
                int h = Byte.toUnsignedInt(metrics[offset + 3]);
                int sx = id % 16 * CELL;
                int sy = id / 16 * CELL;
                ink.drawImage(atlas, dx, dy, dx + w, dy + h, sx, sy, sx + w, sy + h, null);
                pen += Byte.toUnsignedInt(metrics[id]);
            }
        }
        finally
        {
            ink.dispose();
        }
        if (width <= 320)
        {
            if (cache.size() >= 12) { cache.remove(cache.keySet().iterator().next()); }
            cache.put(value, line);
        }
        return line;
    }

    private BufferedImage tint(Color color)
    {
        BufferedImage tinted = new BufferedImage(mask.getWidth(), mask.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = tinted.createGraphics();
        try
        {
            g.drawImage(mask, 0, 0, null);
            g.setComposite(AlphaComposite.SrcIn);
            g.setColor(color);
            g.fillRect(0, 0, tinted.getWidth(), tinted.getHeight());
        }
        finally
        {
            g.dispose();
        }
        return tinted;
    }
}
