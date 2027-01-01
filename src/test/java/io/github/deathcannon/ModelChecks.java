package io.github.deathcannon;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.IndexDataBase;
import net.runelite.api.ModelData;
import net.runelite.api.NPCComposition;
import net.runelite.api.PlayerComposition;

final class ModelChecks
{
    private ModelChecks() {}

    static void run()
    {
        assert NpcPortrait.idleSequence(new byte[]{12, 1, 14, 0, 5, 13, 0, 9, 13, 1, 2, 0}) == 258;
        assert NpcPortrait.idleSequence(new byte[]{13, -1, -1, 0}) == -1;
        assert NpcPortrait.idleSequence(new byte[]{61, 2, 1, 2, 3}) == -1;
        assert NpcPortrait.idleSequence(new byte[]{13, 1}) == -1;
        assert NpcPortrait.idleSequence(null) == -1;
        checkCombatVariant();
        checkRigSelection();
        checkBackgrounds();
        // Distinct inventory mesh, three worn meshes per body type, plus hair and beard masks.
        byte[] helmet = {1, 0, 7, 14, 8, 27, 11, 23, 0, 20, 3, 24, 0, 21, 78, 0, 22,
            48, 0, 1, 0, 0, 5, 49, 0, 1, 0, 1, 50, 0, 1, 0, 2, 0};
        Wearable male = Wearable.item(helmet, false);
        Wearable female = Wearable.item(helmet, true);
        assert Arrays.equals(male.models, new int[]{20, 21, 22}) && male.offset == 3;
        assert Arrays.equals(female.models, new int[]{65536, 65537, 65538}) && female.offset == 5;
        assert female.hideA == 8 && female.hideB == 11;
        assert Arrays.equals(Wearable.kit(new byte[]{5, 1, 0, 1, 0, 9, 0}).models, new int[]{65545});

        List<Integer> requests = new ArrayList<>();
        var index = (IndexDataBase) Proxy.newProxyInstance(ModelChecks.class.getClassLoader(),
            new Class<?>[]{IndexDataBase.class}, (proxy, method, args) -> {
                assert method.getName().equals("loadData");
                if ((int) args[0] == 10)
                {
                    assert (int) args[1] == 30000;
                    return helmet;
                }
                assert (int) args[0] == 3;
                return new byte[]{2, 1, 0, ((Integer) args[1]).byteValue(), 0};
            });
        var client = (Client) Proxy.newProxyInstance(ModelChecks.class.getClassLoader(),
            new Class<?>[]{Client.class}, (proxy, method, args) -> {
                if (method.getName().equals("getIndexConfig")) { return index; }
                assert method.getName().equals("loadModelData") : "Do not merge incomplete meshes";
                requests.add((Integer) args[0]);
                return null;
            });
        Appearance look = Appearance.starter(0);
        look.slots[0] = PlayerComposition.ITEM_OFFSET + 30000;
        look.slots[3] = 0;
        look.slots[5] = 0;
        assert CharacterModel.build(client, look) == null;
        assert requests.equals(List.of(20, 21, 22, 18, 26, 36, 33, 42)) : requests;

        // Player-specific dyes and textures supersede the item's standard replacements.
        List<String> operations = new ArrayList<>();
        var mesh = (ModelData) Proxy.newProxyInstance(ModelChecks.class.getClassLoader(),
            new Class<?>[]{ModelData.class}, (proxy, method, args) -> {
                if (method.getName().equals("getFaceTextures")) { return new short[]{40}; }
                operations.add(method.getName() + Arrays.toString(args));
                return proxy;
            });
        Wearable.item(new byte[]{23, 0, 1, 3, 40, 1, 0, 10, 0, 11, 41, 1, 0, 40, 0, 41, 0}, false)
            .apply(mesh, new short[]{12}, new short[]{42});
        assert operations.equals(List.of("translate[0, 3, 0]", "recolor[10, 12]", "retexture[40, 42]")) : operations;
    }

    private static NPCComposition definition(int id, String name, int... models)
    {
        return (NPCComposition) Proxy.newProxyInstance(ModelChecks.class.getClassLoader(),
            new Class<?>[]{NPCComposition.class}, (proxy, method, args) -> {
                switch (method.getName())
                {
                    case "getId": return id;
                    case "getName": return name;
                    case "getCombatLevel": return 10;
                    case "getModels": return models;
                    default: throw new AssertionError(method.getName());
                }
            });
    }

    private static void checkRigSelection()
    {
        var loader = ModelChecks.class.getClassLoader();
        var index = Proxy.newProxyInstance(loader, new Class<?>[]{IndexDataBase.class},
            (proxy, method, args) -> new byte[]{0});
        var definitions = new java.util.HashMap<Integer, NPCComposition>();
        Client client = (Client) Proxy.newProxyInstance(loader, new Class<?>[]{Client.class},
            (proxy, method, args) -> method.getName().equals("getIndexConfig") ? index : definitions.get(args[0]));
        var shadow = definition(1276, "Loar Shadow", 4143);
        definitions.put(1277, definition(1277, "Loar Shade", 4140));
        assert NpcAttack.combatForm(client, shadow).getId() == 1277;
        definitions.put(1277, definition(1277, "Phrin Shade", 4140));
        assert NpcAttack.combatForm(client, shadow) == shadow;
        definitions.put(15688, definition(15688, "Pirate wreckage", 59436));
        assert NpcAttack.sequence(NpcAttack.resolveIdle(client, 15688)) == 13614;
        assert NpcAttack.sequence(13204) == -1;
        var walking = definition(8610, "Wyrm", 1);
        assert NpcAttack.combatForm(client, walking) == walking;
        definitions.put(8611, definition(8611, "Other", 2));
        assert NpcAttack.combatForm(client, walking) == walking;
        definitions.put(8611, definition(8611, "Wyrm", 2));
        assert NpcAttack.combatForm(client, walking).getId() == 8611;
        definitions.put(14201, definition(14201, "Jim", 19982));
        assert NpcAttack.resolveIdle(client, 14201) == 171;
        definitions.put(14201, definition(14201, "Jim", 19982, 2));
        assert NpcAttack.resolveIdle(client, 14201) == -1;
        assert NpcAttack.sequence(4675) == 4679;
        assert NpcAttack.sequence(10874) == 10882;
        assert NpcAttack.sequence(7002) == 7008;
        assert NpcAttack.sequence(8266) == -1;
    }

    private static void checkCombatVariant()
    {
        ClassLoader loader = ModelChecks.class.getClassLoader();
        var index = Proxy.newProxyInstance(loader, new Class<?>[]{IndexDataBase.class},
            (obj, method, args) -> new int[]{8026, 8060});
        var client = (Client) Proxy.newProxyInstance(loader, new Class<?>[]{Client.class},
            (obj, method, args) -> {
                if (method.getName().equals("getIndexConfig")) { return index; }
                int id = (int) args[0];
                return Proxy.newProxyInstance(loader, new Class<?>[]{net.runelite.api.NPCComposition.class},
                    (proxy, call, values) -> {
                        switch (call.getName())
                        {
                            case "getName": return "Vorkath";
                            case "getCombatLevel": return id == 8060 ? 392 : 0;
                            case "getModels": return new int[]{1};
                            default: throw new AssertionError(call.getName());
                        }
                    });
            });
        NpcNames names = new NpcNames();
        var death = DeathBroadcast.parse("Vorkath killed Test(900) with a 10 damage hit.");
        names.request(death, null);
        names.tick(client, null);
        names.tick(client, null);
        assert death.npcId == 8060;
        var replay = DeathBroadcast.parse("vorkath killed Second(900) with a 10 damage hit.");
        names.request(replay, null);
        assert replay.npcId == 8060;
        var wiki = new java.awt.image.BufferedImage(1, 1, 2);
        var local = new java.awt.image.BufferedImage(2, 2, 2);
        death.killerPortrait = wiki;
        assert death.killerImage() == wiki;
        death.npcPortrait = local;
        assert death.killerImage() == local;
    }

    private static void checkBackgrounds()
    {
        ClassLoader loader = ModelChecks.class.getClassLoader();
        List<Integer> models = new ArrayList<>();
        var client = (Client) Proxy.newProxyInstance(loader, new Class<?>[]{Client.class},
            (obj, method, args) -> {
                assert method.getName().equals("loadModelData");
                models.add((int) args[0]);
                return null;
            });
        assert new DeathCannonConfig() {}.background() == MemorialBackground.CLUE;
        for (MemorialBackground style : MemorialBackground.values())
        {
            if (style != MemorialBackground.IRON) { assert ScrollArt.load(client, style) == null; }
        }
        assert models.equals(List.of(3395, 3032, 3037, 25720, 8949, 49521, 31920, 15271, 26445, 36237, 51193));
    }
}
