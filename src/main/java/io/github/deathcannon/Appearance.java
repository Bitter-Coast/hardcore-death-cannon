package io.github.deathcannon;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import net.runelite.api.PlayerComposition;

import static net.runelite.api.PlayerComposition.ITEM_OFFSET;
import static net.runelite.api.PlayerComposition.KIT_OFFSET;

final class Appearance
{
    static final int SLOTS = 12;
    private static final int[] BASIC = {0, 0, 0, 0, 18, 0, 26, 36, 0, 33, 42, 10};
    final long seen;
    final short[] slots;
    final byte[] colours;
    final boolean female;
    final short[][] overrides;

    Appearance(long seen, short[] slots, byte[] colours, boolean female, short[][] overrides)
    {
        this.seen = seen;
        this.slots = slots;
        this.colours = colours;
        this.female = female;
        this.overrides = overrides;
    }

    static Appearance capture(PlayerComposition body)
    {
        int[] raw = body.getEquipmentIds();
        int[] choices = body.getColors();
        if (raw == null || raw.length < SLOTS || choices == null || choices.length < 5) { return null; }
        short[] slots = new short[SLOTS];
        byte[] colours = new byte[5];
        for (int i = 0; i < SLOTS; i++)
        {
            if (raw[i] > 65535) { return null; }
            slots[i] = (short) Math.max(0, raw[i]);
        }
        for (int i = 0; i < 5; i++) { colours[i] = (byte) choices[i]; }
        var changes = body.getColorTextureOverrides();
        short[][] overrides = null;
        if (changes != null)
        {
            for (int i = 0; i < Math.min(changes.length, SLOTS); i++)
            {
                if (changes[i] == null) { continue; }
                short[] dye = changes[i].getColorToReplaceWith();
                short[] texture = changes[i].getTextureToReplaceWith();
                if ((dye == null || dye.length == 0) && (texture == null || texture.length == 0)) { continue; }
                if ((dye != null && dye.length > 255) || (texture != null && texture.length > 255)) { return null; }
                if (overrides == null) { overrides = new short[2 * SLOTS][]; }
                if (dye != null && dye.length > 0) { overrides[2 * i] = dye.clone(); }
                if (texture != null && texture.length > 0) { overrides[2 * i + 1] = texture.clone(); }
            }
        }
        return new Appearance(System.currentTimeMillis(), slots, colours, body.getGender() == 1, overrides);
    }

    boolean matches(Appearance other)
    {
        return female == other.female && Arrays.equals(slots, other.slots)
            && Arrays.equals(colours, other.colours) && Arrays.deepEquals(overrides, other.overrides);
    }

    private static short[] base(boolean female)
    {
        short[] slots = new short[SLOTS];
        int[] kits = female ? new int[]{0, 0, 0, 0, 56, 0, 61, 70, 45, 67, 79, -1} : BASIC;
        for (int i : new int[]{4, 6, 7, 8, 9, 10, 11})
        {
            if (kits[i] >= 0) { slots[i] = (short) (KIT_OFFSET + kits[i]); }
        }
        return slots;
    }

    static Appearance starter(int style)
    {
        boolean female = style == 1 || style == 3;
        short[] slots = base(female);
        byte[] colours;
        switch (style)
        {
            case 0:
                slots[3] = ITEM_OFFSET + 1277; // Bronze sword and wooden shield
                slots[5] = ITEM_OFFSET + 1171;
                colours = new byte[]{0, 0, 0, 0, 0};
                break;
            case 1:
                slots[3] = ITEM_OFFSET + 841; // Shortbow
                colours = new byte[]{2, 4, 1, 2, 2};
                break;
            case 2:
                slots[3] = ITEM_OFFSET + 1351; // Bronze axe
                slots[8] = KIT_OFFSET + 3;
                colours = new byte[]{1, 8, 3, 0, 1};
                break;
            default:
                slots[3] = ITEM_OFFSET + 1379; // Staff
                slots[8] = KIT_OFFSET + 48;
                colours = new byte[]{4, 6, 5, 3, 3};
        }
        return new Appearance(0, slots, colours, female, null);
    }

    void write(DataOutputStream out) throws IOException
    {
        out.writeLong(seen);
        for (short slot : slots) { out.writeShort(slot); }
        out.write(colours);
        out.writeByte((female ? 1 : 0) | (overrides != null ? 2 : 0));
        if (overrides != null)
        {
            for (short[] values : overrides)
            {
                if (values != null && values.length > 255) { throw new IOException("Too many appearance overrides"); }
                out.writeByte(values == null ? 0 : values.length);
                if (values != null) { for (short value : values) { out.writeShort(value); } }
            }
        }
    }

    static Appearance read(DataInputStream in, boolean legacy) throws IOException
    {
        long seen = in.readLong();
        short[] slots = legacy ? base(false) : new short[SLOTS];
        for (int i = 0; i < SLOTS; i++)
        {
            int value = in.readUnsignedShort();
            if (!legacy) { slots[i] = (short) value; }
            else if (value != 0 && value <= 65536 - ITEM_OFFSET) { slots[i] = (short) (value - 1 + ITEM_OFFSET); }
        }
        byte[] colours = new byte[5];
        if (legacy) { return new Appearance(seen, slots, colours, false, null); }
        in.readFully(colours);
        int flags = in.readUnsignedByte();
        if ((flags & ~3) != 0) { throw new IOException("Unknown appearance flags"); }
        short[][] overrides = null;
        if ((flags & 2) != 0)
        {
            overrides = new short[SLOTS * 2][];
            for (int i = 0; i < overrides.length; i++)
            {
                int count = in.readUnsignedByte();
                if (count == 0) { continue; }
                overrides[i] = new short[count];
                for (int j = 0; j < count; j++) { overrides[i][j] = in.readShort(); }
            }
        }
        return new Appearance(seen, slots, colours, (flags & 1) != 0, overrides);
    }
}
