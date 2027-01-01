package io.github.deathcannon;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Comparator;
import net.runelite.api.Client;
import net.runelite.api.ModelData;

/** Project the flat interface models along their Y axis once, outside the per-frame draw path. */
final class ScrollArt
{
    final MemorialBackground style;
    private final BufferedImage paper;
    private final BufferedImage rosette;

    private ScrollArt(MemorialBackground style, BufferedImage paper, BufferedImage rosette)
    {
        this.style = style;
        this.paper = paper;
        this.rosette = rosette;
    }

    static ScrollArt load(Client client, MemorialBackground style)
    {
        ModelData model = client.loadModelData(style.model);
        ModelData medal = style == MemorialBackground.QUEST ? client.loadModelData(3037) : null;
        if (model == null || (style == MemorialBackground.QUEST && medal == null)) { return null; }
        BufferedImage sheet = project(model, style == MemorialBackground.REWARD);
        if (style == MemorialBackground.MAP || style == MemorialBackground.REWARD || style == MemorialBackground.QUETZAL)
        {
            Graphics2D tint = sheet.createGraphics();
            tint.setComposite(AlphaComposite.SrcAtop);
            tint.setColor(style == MemorialBackground.MAP ? new Color(200, 160, 92, 178) : new Color(12, 12, 22, 111));
            tint.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
            tint.dispose();
        }
        return new ScrollArt(style, sheet, medal == null ? null : project(medal, false));
    }

    int height(int contentHeight)
    {
        if (style == MemorialBackground.ARRAV || style == MemorialBackground.TAI_BWO)
        {
            return (int) Math.round(contentHeight * 1.32);
        }
        return contentHeight;
    }

    void draw(Graphics2D g, int height)
    {
        g.drawImage(paper, 0, 0, 320, height, null);
        if (rosette != null) { g.drawImage(rosette, 263, height / 7, 16, 32, null); }
    }

    void positionContent(Graphics2D g, int height, int contentHeight)
    {
        double center = 0.5;
        double scale = 0.86;
        double width = 0.90;
        switch (style)
        {
            case QUEST: scale = 0.74; center = 0.51; break;
            case ARRAV: center = 0.39; scale = 0.60; width = 0.85; break;
            case TAI_BWO: scale = 0.59; width = 0.78; break;
            case MAP: scale = 0.80; width = 0.86; break;
            case REWARD: width = 0.81; scale = 0.80; break;
            case LOVAKENGJ: scale = 0.80; width = 0.86; break;
            default: break;
        }
        g.translate(160, height * center);
        g.scale(width, scale * height / contentHeight);
        g.translate(-160, -contentHeight / 2.0);
    }

    private static BufferedImage project(ModelData mesh, boolean reverse)
    {
        int count = mesh.getVerticesCount();
        float[] x = mesh.getVerticesX(), y = mesh.getVerticesY(), z = mesh.getVerticesZ();
        float left = x[0], right = left, top = z[0], bottom = top;
        for (int i = 1; i < count; i++)
        {
            left = Math.min(left, x[i]);
            right = Math.max(right, x[i]);
            top = Math.min(top, z[i]);
            bottom = Math.max(bottom, z[i]);
        }
        int width = 640;
        int height = Math.max(1, Math.min(640, Math.round(width * (bottom - top) / (right - left))));
        int[] px = new int[count], py = new int[count];
        for (int i = 0; i < count; i++)
        {
            px[i] = Math.round(width * (reverse ? right - x[i] : x[i] - left) / (right - left));
            py[i] = Math.round(height * (reverse ? z[i] - top : bottom - z[i]) / (bottom - top));
        }
        int[] a = mesh.getFaceIndices1(), b = mesh.getFaceIndices2(), c = mesh.getFaceIndices3();
        short[] colours = mesh.getFaceColors();
        byte[] transparency = mesh.getFaceTransparencies();
        Integer[] order = new Integer[mesh.getFaceCount()];
        for (int i = 0; i < order.length; i++) { order[i] = i; }
        Arrays.sort(order, Comparator.comparingDouble(i -> -(y[a[i]] + y[b[i]] + y[c[i]])));
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = image.createGraphics();
        try
        {
            for (int face : order)
            {
                int i = a[face], j = b[face], k = c[face];
                int alpha = transparency == null ? 255 : 255 - Byte.toUnsignedInt(transparency[face]);
                double ux = x[j] - x[i], uy = y[j] - y[i], uz = z[j] - z[i];
                double vx = x[k] - x[i], vy = y[k] - y[i], vz = z[k] - z[i];
                double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
                double length = Math.max(1, Math.sqrt(nx * nx + ny * ny + nz * nz));
                double light = 0.68 + (0.4 * Math.abs(ny) + Math.signum(ny) * (0.37 * nx - 0.22 * nz)) / length;
                int hsl = Short.toUnsignedInt(colours[face]);
                int shade = (hsl & 0xff80) | Math.max(1, Math.min(126, (int) ((hsl & 127) * light)));
                g.setColor(PlayerPortrait.faceColor(shade, 0, -1, false, alpha));
                g.fillPolygon(new int[]{px[i], px[j], px[k]}, new int[]{py[i], py[j], py[k]}, 3);
            }
        }
        finally
        {
            g.dispose();
        }
        return image;
    }
}
