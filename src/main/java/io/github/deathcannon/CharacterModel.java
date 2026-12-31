package io.github.deathcannon;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import net.runelite.api.PlayerComposition;

final class CharacterModel
{
    private static final short[][] PALETTE = palette();

    private CharacterModel() {}

    // Always work on copies. The client owns the original mesh and the player's composition.
    static Model build(Client client, Appearance look)
    {
        var index = client.getIndexConfig();
        if (index == null) { return null; }
        Wearable[] parts = new Wearable[Appearance.SLOTS];
        boolean[] hidden = new boolean[Appearance.SLOTS];
        for (int i = 0; i < parts.length; i++)
        {
            int raw = Short.toUnsignedInt(look.slots[i]);
            if (raw < PlayerComposition.KIT_OFFSET) { continue; }
            boolean item = raw >= PlayerComposition.ITEM_OFFSET;
            int id = raw - (item ? PlayerComposition.ITEM_OFFSET : PlayerComposition.KIT_OFFSET);
            byte[] data = index.loadData(item ? 10 : 3, id);
            if (data == null) { return null; }
            Wearable part = item ? Wearable.item(data, look.female) : Wearable.kit(data);
            parts[i] = part;
            if (part.hideA >= 0 && part.hideA < hidden.length) { hidden[part.hideA] = true; }
            if (part.hideB >= 0 && part.hideB < hidden.length) { hidden[part.hideB] = true; }
        }

        List<ModelData> meshes = new ArrayList<>();
        boolean ready = true;
        for (int i = 0; i < parts.length; i++)
        {
            Wearable part = parts[i];
            if (part == null || hidden[i]) { continue; }
            for (int id : part.models)
            {
                if (id < 0) { continue; }
                ModelData original = client.loadModelData(id);
                if (original == null)
                {
                    ready = false;
                    continue;
                }
                ModelData copy = original.shallowCopy().cloneVertices().cloneColors();
                if (copy.getFaceTextures() != null) { copy.cloneTextures(); }
                part.apply(copy, look.overrides == null ? null : look.overrides[2 * i],
                    look.overrides == null ? null : look.overrides[2 * i + 1]);
                meshes.add(copy);
            }
        }
        if (!ready || meshes.isEmpty()) { return null; }
        ModelData body = client.mergeModels(meshes.toArray(new ModelData[0]));
        for (int row = 0; row < PALETTE.length; row++)
        {
            int choice = Byte.toUnsignedInt(look.colours[row % 5]) + 1;
            short[] colours = PALETTE[row];
            if (choice < colours.length) { body.recolor(colours[0], colours[choice]); }
        }
        return body.light(64, 850, -30, -50, -30);
    }

    private static short[][] palette()
    {
        Properties data = new Properties();
        try (var stream = CharacterModel.class.getResourceAsStream("body-colours.properties"))
        {
            data.load(stream);
        }
        catch (IOException ex)
        {
            throw new IllegalStateException("Cannot load character palette", ex);
        }
        String[] keys = {"hair", "torso", "legs", "feet", "skin", "hair.secondary", "torso.secondary"};
        short[][] result = new short[keys.length][];
        for (int i = 0; i < keys.length; i++)
        {
            String[] values = data.getProperty(keys[i]).split(",");
            result[i] = new short[values.length];
            for (int j = 0; j < values.length; j++) { result[i][j] = Short.parseShort(values[j].trim()); }
        }
        return result;
    }
}
