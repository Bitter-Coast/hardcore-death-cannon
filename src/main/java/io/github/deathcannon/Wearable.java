package io.github.deathcannon;

import java.nio.ByteBuffer;
import net.runelite.api.ModelData;

/** Reads body kits (config group 3) and worn models (group 10), never inventory meshes. */
final class Wearable
{
    int[] models = {-1, -1, -1};
    int offset;
    int hideA = -1;
    int hideB = -1;
    private short[] colours;
    private short[] textures;

    private static int u8(ByteBuffer in) { return Byte.toUnsignedInt(in.get()); }
    private static int u16(ByteBuffer in) { return Short.toUnsignedInt(in.getShort()); }
    private static void skip(ByteBuffer in, int bytes) { in.position(in.position() + bytes); }
    private static void string(ByteBuffer in) { while (in.get() != 0) { /* zero-terminated */ } }

    private void mappings(ByteBuffer in, int op)
    {
        short[] pairs = new short[2 * u8(in)];
        for (int i = 0; i < pairs.length; i++) { pairs[i] = in.getShort(); }
        if (op == 40) { colours = pairs; }
        else { textures = pairs; }
    }

    static Wearable kit(byte[] bytes)
    {
        ByteBuffer in = ByteBuffer.wrap(bytes);
        Wearable part = new Wearable();
        for (int op; (op = u8(in)) != 0;)
        {
            if (op == 1) { in.get(); }
            else if (op == 2 || op == 5)
            {
                part.models = new int[u8(in)];
                for (int i = 0; i < part.models.length; i++) { part.models[i] = op == 2 ? u16(in) : in.getInt(); }
            }
            else if (op == 40 || op == 41) { part.mappings(in, op); }
            else if (op >= 60 && op < 80) { skip(in, op < 70 ? 2 : 4); }
            else if (op != 3) { throw new IllegalArgumentException("Unknown kit field " + op); }
        }
        return part;
    }

    static Wearable item(byte[] bytes, boolean female)
    {
        ByteBuffer in = ByteBuffer.wrap(bytes);
        Wearable part = new Wearable();
        for (int op; (op = u8(in)) != 0;)
        {
            if (op >= 100 && op < 110) { skip(in, 4); continue; }
            switch (op)
            {
                case 23: case 25: case 45: case 48:
                    int primary = op < 45 ? u16(in) : in.getInt();
                    int offset = u8(in);
                    if (female == (op == 25 || op == 48))
                    {
                        part.models[0] = primary;
                        part.offset = offset;
                    }
                    break;
                case 24: case 26: case 78: case 79:
                    int model = u16(in);
                    if (female == (op == 26 || op == 79)) { part.models[op < 78 ? 1 : 2] = model; }
                    break;
                case 46: case 47: case 49: case 50:
                    int large = in.getInt();
                    if (female == (op >= 49)) { part.models[op == 46 || op == 49 ? 1 : 2] = large; }
                    break;
                case 14: part.hideA = in.get(); break;
                case 27: part.hideB = in.get(); break;
                case 40: case 41: part.mappings(in, op); break;
                case 11: case 15: case 16: case 65: case 160: case 251: break;
                case 13: case 42: case 113: case 114: case 115: skip(in, 1); break;
                case 1: case 4: case 5: case 6: case 7: case 8: case 75:
                case 90: case 91: case 92: case 93: case 94: case 95: case 97: case 98: case 99:
                case 110: case 111: case 112: case 139: case 140: case 148: case 149: skip(in, 2); break;
                case 12: case 44: case 51: case 52: case 53: case 54: skip(in, 4); break;
                case 2: case 3: case 9: case 30: case 31: case 32: case 33: case 34:
                case 35: case 36: case 37: case 38: case 39: string(in); break;
                case 43:
                    skip(in, 1);
                    while (u8(in) != 0) { string(in); }
                    break;
                case 161: skip(in, 2 * u16(in)); break;
                case 200: case 201: case 202:
                    skip(in, op == 200 ? 2 : op == 201 ? 13 : 15);
                    string(in);
                    break;
                case 249:
                    for (int left = u8(in); left > 0; left--)
                    {
                        int type = u8(in);
                        skip(in, 3);
                        if (type == 1) { string(in); }
                        else { skip(in, type == 2 ? 8 : 4); }
                    }
                    break;
                default: throw new IllegalArgumentException("Unknown item field " + op);
            }
        }
        return part;
    }

    void apply(ModelData model, short[] dyes, short[] overrides)
    {
        if (offset != 0) { model.translate(0, offset, 0); }
        if (colours != null)
        {
            for (int i = 0; i < colours.length; i += 2)
            {
                model.recolor(colours[i], dyes != null && i / 2 < dyes.length ? dyes[i / 2] : colours[i + 1]);
            }
        }
        if (textures != null && model.getFaceTextures() != null)
        {
            for (int i = 0; i < textures.length; i += 2)
            {
                model.retexture(textures[i], overrides != null && i / 2 < overrides.length ? overrides[i / 2] : textures[i + 1]);
            }
        }
    }
}
