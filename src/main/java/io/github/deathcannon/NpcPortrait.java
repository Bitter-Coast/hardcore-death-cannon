package io.github.deathcannon;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.AnimationController;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import net.runelite.api.NPCComposition;

/** Kill Cam's model assembly and lighting, reduced to one portrait on the client thread. */
final class NpcPortrait
{
    private NpcPortrait() {}

    static BufferedImage render(Client client, NPCComposition npc)
    {
        Model model = build(client, npc);
        return model == null ? null : idlePortrait(client, npc.getId(), model);
    }

    static BufferedImage idlePortrait(Client client, int id, Model model)
    {
        return PlayerPortrait.renderNpc(pose(client, id, model));
    }

    // Invisible hitboxes share a placeholder mesh. Match both IDs before drawing
    // their visible counterparts from the same cache, never a generic replacement.
    static int[] visibleModels(int npc, int[] models)
    {
        if (models == null || models.length != 1) { return models; }
        switch (models[0])
        {
            case 10302: // Stronghold door heads, in floor order
                if (npc >= 2494 && npc <= 2497)
                {
                    int[] heads = {15913, 15911, 15912, 15910};
                    return new int[]{heads[npc - 2494]};
                }
                break;
            case 214:
                if (npc == 3853) { return new int[]{56440}; } // flying macaw
                break;
            case 26050:
                if (npc == 5121) { return new int[]{26105, 26107, 26103, 26106, 26104, 26109}; }
                break;
            case 6318:
                if (npc == 5946) { return new int[]{49225}; } // splash effect 2448
                break;
            case 59436:
                if (npc == 15688) { return new int[]{58886}; } // wreckage object 60472
                break;
            case 32709: // Olm's visible head and claws are scenery, not NPCs.
                switch (npc)
                {
                    case 7553: return new int[]{32516}; // object 29887, excluding cave
                    case 7554: return new int[]{32523, 41459}; // 29881
                    case 7555: return new int[]{32526}; // 29884
                }
                break;
            case 32530:
                switch (npc)
                {
                    case 13485: return new int[]{52530, 56306}; // Blood Moon 13011
                    case 13486: return new int[]{52534, 56306}; // Blue Moon 13013
                    case 13487: return new int[]{52529, 56306}; // Eclipse Moon 13012
                    case 14017: return new int[]{54471}; // Hueycoatl body, object 55243
                    case 14786: case 14787: return new int[]{53207}; // giant chests 56378/56380
                    case 14811: case 14812: return new int[]{41393}; // pirate chests 60511/60514
                }
                break;
            case 32999:
                if (npc == 7709) { return new int[]{33046}; } // Rocky support 7710
                break;
            case 2214: // Museum chathead dummies, visible versions 1913/1919/1922/1914
                switch (npc)
                {
                    case 1923: return new int[]{25798, 25799, 25800};
                    case 1924: return new int[]{56095, 56190, 25843, 56089};
                    case 1925: return new int[]{25793, 25794, 25795, 25796, 25797};
                    case 1926: return new int[]{25847, 25845, 25844};
                }
                break;
        }
        return models;
    }

    static Model build(Client client, NPCComposition npc)
    {
        int[] original = npc.getModels();
        // The fake player's definition only contains a floor marker.
        if (npc.getId() == 12235 && original != null && original.length == 1 && original[0] == 6318)
        {
            return CharacterModel.build(client, Appearance.starter(0));
        }
        int[] ids = visibleModels(npc.getId(), original);
        return assemble(client, npc, ids, ids == original);
    }

    static Model openChest(Client client, NPCComposition npc)
    {
        if (PropMotion.forModel(npc.getId(), npc.getModels()) != PropMotion.CHEST) { return null; }
        // Open variants of scenery 56378/56380 and 60511/60514.
        int mesh = npc.getId() == 14786 || npc.getId() == 14787 ? 53206 : 41385;
        return assemble(client, npc, new int[]{mesh}, false);
    }

    private static Model assemble(Client client, NPCComposition npc, int[] ids, boolean original)
    {
        if (ids == null || ids.length == 0) { return null; }
        List<ModelData> parts = new ArrayList<>();
        boolean ready = true;
        for (int id : ids)
        {
            if (id < 0) { continue; }
            ModelData data = client.loadModelData(id);
            if (data == null) { ready = false; }
            else { parts.add(data); }
        }
        if (!ready || parts.isEmpty()) { return null; }
        ModelData merged = parts.size() == 1 ? parts.get(0) : client.mergeModels(parts.toArray(new ModelData[0]));
        ModelData copy = merged.shallowCopy().cloneVertices().cloneColors();
        short[] from = npc.getColorToReplace();
        short[] to = npc.getColorToReplaceWith();
        if (!original && npc.getId() == 14786)
        {
            from = new short[]{6558, 7700, 8099, 8086, -32733, -32742, -32750};
            to = new short[]{9630, 9754, 12195, 12184, 17571, 17566, 17562};
        }
        if (from != null && to != null)
        {
            for (int i = 0; i < Math.min(from.length, to.length); i++) { copy.recolor(from[i], to[i]); }
        }
        // Dummy hitboxes can be deliberately flattened (7709 has width scale 1).
        if (original) { copy.scale(npc.getWidthScale(), npc.getHeightScale(), npc.getWidthScale()); }
        return copy.light(64, 850, -30, -50, -30);
    }

    private static Model pose(Client client, int id, Model base)
    {
        try
        {
            int idle = idleSequence(client.getIndexConfig().loadData(9, id));
            if (idle >= 0)
            {
                var animation = client.loadAnimation(idle);
                if (animation != null && animation.getNumFrames() > 0)
                {
                    Model posed = new AnimationController(client, animation).setFrame(0).animate(base);
                    if (posed != null) { return posed; }
                }
            }
        }
        catch (RuntimeException unavailable)
        {
            // The client may have the mesh before the sequence or skeleton is loaded.
        }
        return base;
    }

    // RuneLite exposes the model but not the idle sequence. Later idle fields supersede earlier ones.
    static int idleSequence(byte[] data)
    {
        if (data == null) { return -1; }
        ByteBuffer in = ByteBuffer.wrap(data);
        int idle = -1;
        while (in.hasRemaining())
        {
            int op = Byte.toUnsignedInt(in.get());
            int skip;
            switch (op)
            {
                case 13:
                    if (in.remaining() < 2) { return -1; }
                    int id = Short.toUnsignedInt(in.getShort());
                    idle = id == 65535 ? -1 : id;
                    continue;
                case 12: case 100: case 101: skip = 1; break;
                case 14: case 15: case 16: case 18: case 74: case 75: case 76: case 77: case 78: case 79:
                case 95: case 97: case 98: case 103: case 114: case 116: case 124: case 126: case 146: case 42: skip = 2; break;
                case 17: case 115: case 117: skip = 8; break;
                case 93: case 99: case 107: case 109: case 122: case 123: case 129: case 130: case 145: case 147: skip = 0; break;
                case 1: case 60: case 40: case 41: case 61: case 62:
                    if (!in.hasRemaining()) { return -1; }
                    skip = Byte.toUnsignedInt(in.get()) * (op == 1 || op == 60 ? 2 : 4);
                    break;
                case 251: case 252: case 253:
                    int header = op == 251 ? 2 : op == 252 ? 13 : 15;
                    if (in.remaining() < header) { return -1; }
                    in.position(in.position() + header);
                    while (in.hasRemaining() && in.get() != 0) { /* option */ }
                    continue;
                case 2: case 30: case 31: case 32: case 33: case 34:
                    while (in.hasRemaining() && in.get() != 0) { /* zero-terminated */ }
                    continue;
                default: return idle;
            }
            if (skip > in.remaining()) { return -1; }
            in.position(in.position() + skip);
        }
        return idle;
    }
}
