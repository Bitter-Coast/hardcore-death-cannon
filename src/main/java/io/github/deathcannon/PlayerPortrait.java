package io.github.deathcannon;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import net.runelite.api.JagexColor;
import net.runelite.api.Model;

final class PlayerPortrait
{
    static final int SIZE = 82;
    private static final double YAW = Math.toRadians(18);
    private static final double PITCH = Math.toRadians(9);

    private PlayerPortrait()
    {
    }

    // Draw a small, flat-shaded snapshot without changing the game's model or rasterizer.
    static BufferedImage render(Model model)
    {
        return render(model, YAW, SIZE, false, null);
    }

    static BufferedImage renderNpc(Model model)
    {
        return render(model, -Math.toRadians(32), SIZE * 2, false, null);
    }

    static BufferedImage renderDeath(Model model)
    {
        return render(model, YAW, SIZE * 2, true, null);
    }

    static final class Framing
    {
        double extent;
        double center;
        double floor;
    }

    static BufferedImage renderAttack(Model model, Framing framing)
    {
        return render(model, -Math.toRadians(62), SIZE * 2, true, framing);
    }

    private static BufferedImage render(Model model, double yaw, int size, boolean grounded, Framing framing)
    {
        return render(model, yaw, size, grounded, framing, PITCH, 0);
    }

    static BufferedImage renderProp(Model model, Framing framing, double turn, double tilt, int lift)
    {
        return render(model, -Math.toRadians(32) + turn, SIZE * 2, true, framing, PITCH + tilt, lift);
    }

    private static BufferedImage render(Model model, double yaw, int size, boolean grounded, Framing framing,
                                        double pitch, int lift)
    {
        if (model == null || model.getVerticesCount() == 0 || model.getFaceCount() == 0)
        {
            return null;
        }

        double cos = Math.cos(yaw), sin = Math.sin(yaw);
        double pitchCos = Math.cos(pitch), pitchSin = Math.sin(pitch);
        int vertexCount = model.getVerticesCount();
        float[] x = model.getVerticesX();
        float[] y = model.getVerticesY();
        float[] z = model.getVerticesZ();
        double[] horizontal = new double[vertexCount];
        double[] vertical = new double[vertexCount];
        double[] depth = new double[vertexCount];
        double left = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY;
        double top = Double.POSITIVE_INFINITY;
        double bottom = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < vertexCount; i++)
        {
            double forward = z[i] * cos - x[i] * sin;
            horizontal[i] = x[i] * cos + z[i] * sin;
            vertical[i] = y[i] * pitchCos - forward * pitchSin;
            depth[i] = forward * pitchCos + y[i] * pitchSin;
        }

        int[] a = model.getFaceIndices1();
        int[] b = model.getFaceIndices2();
        int[] c = model.getFaceIndices3();
        int[] colors = model.getFaceColors1();
        int[] second = model.getFaceColors2();
        int[] third = model.getFaceColors3();
        byte[] transparency = model.getFaceTransparencies();
        short[] textures = model.getFaceTextures();
        List<Integer> faces = new ArrayList<>(model.getFaceCount());
        for (int face = 0; face < model.getFaceCount(); face++)
        {
            if (third[face] != -2 && (transparency == null || Byte.toUnsignedInt(transparency[face]) < 245))
            {
                int p = a[face], q = b[face], r = c[face];
                double area = (horizontal[q] - horizontal[p]) * (vertical[r] - vertical[p])
                    - (vertical[q] - vertical[p]) * (horizontal[r] - horizontal[p]);
                // Several rigs collapse unused body variants onto points far outside the pose.
                if (Math.abs(area) > 1e-6) { faces.add(face); }
            }
        }
        if (faces.isEmpty())
        {
            return null;
        }

        if (framing != null || !grounded && size > SIZE)
        {
            excludeDetachedLayers(faces, a, b, c, y);
        }
        for (int face : faces)
        {
            int p = a[face], q = b[face], r = c[face];
            left = Math.min(left, Math.min(horizontal[p], Math.min(horizontal[q], horizontal[r])));
            right = Math.max(right, Math.max(horizontal[p], Math.max(horizontal[q], horizontal[r])));
            top = Math.min(top, Math.min(vertical[p], Math.min(vertical[q], vertical[r])));
            bottom = Math.max(bottom, Math.max(vertical[p], Math.max(vertical[q], vertical[r])));
        }

        double extent = Math.max(right - left, bottom - top);
        if (extent <= 0)
        {
            return null;
        }
        double center = (left + right) / 2;
        if (framing != null)
        {
            // Reserve room for the swing without magnifying the body on every crouch.
            if (framing.extent == 0)
            {
                // Flat shadows can rise into full-height creatures. Tiny rigs also have
                // proportionately large attack arcs. Otherwise keep most of the canvas.
                double reserve = bottom - top < extent * 0.18 ? 2.4
                    : Math.min(1.65, Math.max(1.25, 1.95 - extent / 250));
                framing.extent = extent * reserve;
                framing.floor = bottom;
                framing.center = center;
            }
            // Only widen when a pose would be clipped. Never zoom back in mid-swing.
            framing.extent = Math.max(extent, framing.extent);
            extent = framing.extent;
            bottom = Math.max(bottom, Math.min(framing.floor, Math.min(top + extent, bottom + extent * 0.19)));
            center = Math.max(right - extent / 2, Math.min(left + extent / 2, framing.center));
        }
        else if (grounded) { extent = Math.max(220, extent); }
        double scale = (size - 8) / extent;
        double originY = grounded ? size - 4 - bottom * scale : size / 2.0 - (top + bottom) / 2 * scale;
        originY -= Math.min(lift, Math.max(0, originY + top * scale - 4));
        int[] px = new int[vertexCount];
        int[] py = new int[vertexCount];
        for (int i = 0; i < vertexCount; i++)
        {
            px[i] = (int) Math.round(size / 2.0 + (horizontal[i] - center) * scale);
            py[i] = (int) Math.round(originY + vertical[i] * scale);
        }

        faces.sort(Comparator.<Integer>comparingDouble(
            face -> depth[a[face]] + depth[b[face]] + depth[c[face]]).reversed());
        BufferedImage portrait = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = portrait.createGraphics();
        try
        {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int[] faceX = new int[3];
            int[] faceY = new int[3];
            for (int face : faces)
            {
                faceX[0] = px[a[face]];
                faceX[1] = px[b[face]];
                faceX[2] = px[c[face]];
                faceY[0] = py[a[face]];
                faceY[1] = py[b[face]];
                faceY[2] = py[c[face]];
                int alpha = transparency == null ? 255 : 255 - Byte.toUnsignedInt(transparency[face]);
                boolean textured = textures != null && textures[face] != -1;
                g.setColor(faceColor(colors[face], second[face], third[face], textured, alpha));
                g.fillPolygon(faceX, faceY, 3);
            }
        }
        finally
        {
            g.dispose();
        }
        return portrait;
    }

    // Separate floating effects and distant floor shadows only across empty space.
    // Count face corners rather than vertices so isolated rig controls cannot bias the bounds.
    private static void excludeDetachedLayers(List<Integer> faces, int[] a, int[] b, int[] c, float[] y)
    {
        float[] heights = new float[faces.size() * 3];
        int i = 0;
        for (int face : faces)
        {
            heights[i++] = y[a[face]];
            heights[i++] = y[b[face]];
            heights[i++] = y[c[face]];
        }
        Arrays.sort(heights);
        int last = heights.length - 1;
        double gap = (heights[last - last / 10] - heights[last / 10]) * 0.3;
        if (gap <= 0) { return; }
        float low = heights[0], high = heights[last];
        for (i = 1; i <= last / 10; i++)
        {
            if (heights[i] - heights[i - 1] > gap) { low = heights[i]; }
            if (heights[last - i + 1] - heights[last - i] > gap) { high = heights[last - i]; }
        }
        if (low == heights[0] && high == heights[last]) { return; }
        for (int face : faces)
        {
            float min = Math.min(y[a[face]], Math.min(y[b[face]], y[c[face]]));
            float max = Math.max(y[a[face]], Math.max(y[b[face]], y[c[face]]));
            if (min < low && max >= low) { low = heights[0]; }
            if (max > high && min <= high) { high = heights[last]; }
        }
        final float upper = low, lower = high;
        faces.removeIf(face -> y[a[face]] < upper || y[a[face]] > lower);
    }

    static Color faceColor(int first, int second, int third, boolean textured, int alpha)
    {
        int light = first & 127;
        if (third >= 0)
        {
            light = (light + (second & 127) + (third & 127)) / 3;
        }
        double luminance = (light + 0.5) / 128;
        double hue = (JagexColor.unpackHue((short) first) + 0.5) / 64;
        double saturation = textured ? 0 : (JagexColor.unpackSaturation((short) first) + 0.5) / 8;
        double amplitude = saturation * Math.min(luminance, 1 - luminance);
        return new Color(channel(0, hue, luminance, amplitude), channel(8, hue, luminance, amplitude),
            channel(4, hue, luminance, amplitude), alpha);
    }

    private static int channel(int offset, double hue, double luminance, double amplitude)
    {
        double k = (offset + hue * 12) % 12;
        double value = luminance - amplitude * Math.max(-1, Math.min(1, Math.min(k - 3, 9 - k)));
        return (int) Math.round(255 * value);
    }
}
