package io.github.deathcannon;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.EnumSet;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.Animation;
import net.runelite.api.Model;
import net.runelite.api.IndexDataBase;
import net.runelite.api.GameState;
import net.runelite.api.WorldType;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.widgets.Widget;
import java.io.BufferedReader;
import java.io.StringReader;

/** Standalone regression checks; run with the same classpath as the test launcher. */
public final class DeathBroadcastRegression
{
    private static int checks;

    public static void main(String[] args) throws Exception
    {
        String line = "<img=42>Skeleton killed HCW Brian(997) with a 1 damage hit in Misthalin.";
        DeathBroadcast death = DeathBroadcast.parse(line);
        check(death != null && death.player.equals("HCW Brian") && death.level == 997, "screenshot parsing");
        check("Skeleton".equals(death.killer) && "1".equals(death.damage), "screenshot killer");
        check(DeathBroadcast.parse("[Hard Homies] " + line).killer.equals(death.killer), "clan prefix");
        check(DeathBroadcast.parse("Goblin killed Test User (1.2k) with an 11 damage hit.").level == 1200, "compact total");
        check(DeathBroadcast.parse("Test User(999) was killed by a 4 damage hit.") != null, "unnamed killer");
        check("Misthalin".equals(death.withClanmate(true).region), "clan retains the death region");
        var wild = DeathBroadcast.parse("Test User(999) was killed by a 4 damage hit in the Wilderness.");
        var names = new NpcNames();
        check(wild.wilderness() && !names.likelyPlayerKill(wild), "Wilderness alone is not a PK");
        var player = DeathBroadcast.parse("Test Ranger killed Test User(999) with a 53 damage hit in Wilderness.");
        check(!names.likelyPlayerKill(player), "pending NPC search cannot imply PK");
        check(names.likelyPlayerKill(DeathBroadcast.parse("A player killed Test User(999) with a 53 damage hit.")),
            "explicit player kill");
        var desert = DeathBroadcast.parse("Test User(999) was killed by an 11 damage hit in <col=aaaaaa>the Kharidian Desert</col>.");
        check("Kharidian Desert".equals(desert.region), "multi-word region");
        check(WorldMapLabels.surface("misthalin").getX() == 3217 && WorldMapLabels.surface(desert.region).getY() == 2930,
            "surface centers");
        check(WorldMapLabels.surface("Nowhere") == null && WorldMapLabels.surface(null) == null, "unmapped region");
        var atlas = new java.awt.image.BufferedImage(768, 544, java.awt.image.BufferedImage.TYPE_INT_RGB);
        atlas.setRGB(564, 225, 0xabcdef);
        var badge = RegionMap.badge(atlas, WorldMapLabels.surface("Misthalin"));
        check(badge.getRGB(32, 32) == 0xffabcdef && badge.getRGB(0, 0) == 0, "north-up crop and transparent corners");
        check(DeathBroadcast.parse(null) == null, "null chat");
        check(DeathCannonPlugin.matchesKiller("Rocky support", "<col=00ffff>Rocky support</col>"), "tagged NPC");
        check(!DeathCannonPlugin.matchesKiller("Rocky support", null), "missing NPC name");
        check(DeathBroadcast.parse("Nothing happened") == null, "unrelated text");

        int[] placeholder = {32709};
        check(java.util.Arrays.equals(NpcPortrait.visibleModels(7554, placeholder), new int[]{32523, 41459}),
            "scenery supplies visible head");
        check(NpcPortrait.visibleModels(655, placeholder) == placeholder, "different NPC keeps its model");
        int[] revised = {42};
        check(NpcPortrait.visibleModels(7554, revised) == revised, "updated model wins over scenery");
        check(NpcAttack.contactFrame(5387, new int[15]) == 10, "sampled strike overrides midpoint");
        check(NpcAttack.contactFrame(5387, new int[]{0, 60, 80, 100}) == 1, "changed sequence uses midpoint");
        new CombatPlayback(death, 3000).advance(600);
        check(death.lunge == 8 && death.hitAge == 0, "missing portrait keeps strike timing");
        DeathBroadcast unnamed = DeathBroadcast.parse("Test User(999) was killed by a 4 damage hit.");
        new CombatPlayback(unnamed, 3000).advance(600);
        check(unnamed.lunge == 0, "no invented attacker");

        DeathBroadcastRouter router = new DeathBroadcastRouter();
        check(!router.offer(death, true, 0), "clan waits");
        check(router.drain(2499).isEmpty(), "no early fallback");
        check(router.drain(2500).size() == 1, "clan fallback delivered");
        check(router.drain(3000).isEmpty(), "fallback once");
        check(!router.offer(death, false, 4000), "late main suppressed");
        router.clear();
        router.offer(death, true, 0);
        check(router.offer(death, false, 1000), "main takes priority");
        check(router.drain(2500).isEmpty(), "main cancels fallback");
        check(!router.offer(death, false, 3000), "repeated main suppressed");
        router.clear();
        check(router.offer(death, false, 0), "main immediate");
        router.offer(death, true, 1000);
        check(router.drain(4000).isEmpty(), "main-first clan suppressed");
        router.clear();
        router.offer(death, true, 0);
        router.offer(death, true, 2000);
        check(router.drain(2500).size() == 1, "repeated clan does not delay timer");
        router.clear();
        router.offer(death, true, 0);
        router.offer(DeathBroadcast.preview("Other User", 800), true, 10);
        check(router.drain(2510).size() == 2, "independent victims");
        router.clear();
        check(router.drain(9000).isEmpty(), "clear cancels pending");

        // Verify real chat type gating, so ordinary player clan chat cannot trigger a memorial.
        DeathCannonPlugin plugin = new DeathCannonPlugin();
        Client client = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class},
            (proxy, method, values) ->
            {
                if (method.getName().equals("getGameState")) { return GameState.LOGGED_IN; }
                if (method.getName().equals("getWorldType")) { return EnumSet.of(WorldType.HARDCORE_MAIN); }
                return null;
            });
        set(plugin, "client", client);
        CannonAudio audio = new CannonAudio(null);
        set(plugin, "audio", audio);
        Field field = DeathCannonPlugin.class.getDeclaredField("router");
        field.setAccessible(true);
        DeathBroadcastRouter realRouter = (DeathBroadcastRouter) field.get(plugin);
        plugin.onChatMessage(new ChatMessage(null, ChatMessageType.CLAN_CHAT, "Someone", line, "Clan", 0));
        check(realRouter.drain(Long.MAX_VALUE).isEmpty(), "ignore player clan chat");
        plugin.onChatMessage(new ChatMessage(null, ChatMessageType.CLAN_MESSAGE, "", line, "Clan", 0));
        check(realRouter.drain(Long.MAX_VALUE).size() == 1, "accept clan system death");
        audio.close();
        checkReplay();

        var ranks = DeathCannonPlugin.readRanks(new BufferedReader(new StringReader(
            "Alpha\n\nTest_User\nAlpha\nHCW Brian\n\n\n\n\nTenth\nEleventh")));
        check(ranks.get("hcw brian") == 5 && ranks.get("test user") == 3, "rank gaps and names");
        check(ranks.get("alpha") == 0, "ambiguous rank suppressed");
        check(ranks.get("tenth") == 10 && !ranks.containsKey("eleventh"), "top ten only");
        check(DeathBroadcast.parse("Test User(999) was killed by a 4 damage hit.").killer == null, "anonymous hit");
        CannonAudio cues = new CannonAudio(null);
        var preview = DeathBroadcast.preview("Example", 1357);
        short[] original = cues.samples(true, true, preview.isTopTen());
        preview.rank = 1;
        short[] ranked = cues.samples(true, true, preview.isTopTen());
        check(!java.util.Arrays.equals(original, ranked), "top player gets a different memorial");
        preview.rank = 10;
        check(cues.samples(true, true, preview.isTopTen()) == ranked, "rank ten shares the top cue");
        preview.rank = 11;
        check(cues.samples(true, true, preview.isTopTen()) == original, "ordinary cue restored after top ten");
        check(cues.samples(true, false, true) == cues.samples(true, false, false), "same cannon across ranks");
        check(cues.samples(false, true, true)[6000] != 0 && cues.samples(false, true, false)[6000] == 0,
            "music without cannon keeps the earlier onset exclusive to top ten");
        cues.close();
        byte[] wav = CannonAudio.encodeWave(original, 45, 1);
        check(wav.length == 44144 && wav[wav.length - 1] == 0 && wav[wav.length - 2] == 0, "short cue fades");
        for (short sample : CannonAudio.synthesize(false, false, false))
        {
            if (sample != 0) { throw new AssertionError("mute"); }
        }
        checkPlayback();
        ModelChecks.run();
        WikiChecks.run();
        StorageChecks.run(args.length > 0 && args[0].equals("wiki"));
        MemorialPreview.render();
        System.out.println("Passed " + checks + " death broadcast regression checks.");
    }

    private static void checkReplay() throws Exception
    {
        String line = "Goblin killed Example(1357) with a 12 damage hit.";
        String duplicate = "[Clan] " + line;
        var loader = Client.class.getClassLoader();
        Widget scroll = (Widget) Proxy.newProxyInstance(loader, new Class<?>[]{Widget.class},
            (obj, method, args) -> {
                switch (method.getName())
                {
                    case "isHidden": return false;
                    case "getBounds": return new java.awt.Rectangle(0, 0, 100, 100);
                    case "getDynamicChildren": return new Widget[]{(Widget) obj};
                    case "getText": return "[12:34] " + duplicate;
                    default: return null;
                }
            });
        Client client = (Client) Proxy.newProxyInstance(loader, new Class<?>[]{Client.class},
            (obj, method, args) -> {
                switch (method.getName())
                {
                    case "getGameState": return GameState.LOGGED_IN;
                    case "getWorldType": return EnumSet.of(WorldType.HARDCORE_MAIN);
                    case "getWidget": return scroll;
                    default: return null;
                }
            });
        var config = new DeathCannonConfig()
        {
            boolean compact = true;
            public boolean compactPopup() { return compact; }
            public boolean wikiImages() { return false; }
            public int volume() { return 0; }
            public MemorialBackground background() { return MemorialBackground.IRON; }
        };
        var plugin = new DeathCannonPlugin();
        var audio = new CannonAudio(null);
        set(plugin, "client", client);
        set(plugin, "audio", audio);
        set(plugin, "config", config);
        set(plugin, "overlay", new DeathCannonOverlay(client, plugin, config));
        plugin.onChatMessage(new ChatMessage(null, ChatMessageType.BROADCAST, "", line, "", 0));
        var first = plugin.active();
        check(first != null && first.appearance != null, "compact death retains starter");
        plugin.onChatMessage(new ChatMessage(null, ChatMessageType.CLAN_MESSAGE, "", duplicate, "Clan", 0));
        config.compact = false;
        var replay = DeathCannonPlugin.class.getDeclaredMethod("replayAt", int.class, int.class);
        replay.setAccessible(true);
        replay.invoke(plugin, 10, 10);
        var field = DeathCannonPlugin.class.getDeclaredField("npcNames");
        field.setAccessible(true);
        var names = (NpcNames) field.get(plugin);
        check(plugin.active() == null && names.resolving(first), "duplicate replay waits for the same NPC");
        first.npcId = 655;
        plugin.onClientTick(null);
        check(plugin.active() == first, "replay starts with retained appearance after lookup");
        audio.close();
    }

    private static void checkPlayback()
    {
        var loader = DeathBroadcastRegression.class.getClassLoader();
        var frames = new java.util.ArrayList<Integer>();
        Animation sequence = (Animation) Proxy.newProxyInstance(loader, new Class<?>[]{Animation.class},
            (obj, method, args) -> method.getName().equals("getNumFrames") ? 10 : null);
        Model triangle = (Model) Proxy.newProxyInstance(loader, new Class<?>[]{Model.class},
            (obj, method, args) -> {
                switch (method.getName())
                {
                    case "getVerticesCount": return 3;
                    case "getVerticesX": return new float[]{-30, 30, 0};
                    case "getVerticesY": return new float[]{0, 0, -160};
                    case "getVerticesZ": return new float[3];
                    case "getFaceCount": return 1;
                    case "getFaceIndices1": return new int[]{0};
                    case "getFaceIndices2": return new int[]{1};
                    case "getFaceIndices3": return new int[]{2};
                    case "getFaceColors1":
                    case "getFaceColors2":
                    case "getFaceColors3": return new int[]{50};
                    default: return null;
                }
            });
        Client client = (Client) Proxy.newProxyInstance(loader, new Class<?>[]{Client.class},
            (obj, method, args) -> {
                if (method.getName().equals("loadAnimation")) { return sequence; }
                if (method.getName().equals("applyTransformations"))
                {
                    frames.add((int) args[2]);
                    return triangle;
                }
                return null;
            });
        var playback = new DeathPlayback(client, triangle, 1000);
        check(playback.advance(0) != null && playback.advance(1) == null, "first pose held");
        for (int time = 20; time <= 1000; time += 20) { playback.advance(time); }
        check(frames.equals(java.util.List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)), "one pass on short popup");
        check(playback.finished() && playback.advance(15000) == null, "final pose never replaced");
        new DeathPlayback(client, triangle, 5000).advance(0);
        check(frames.size() == 11 && frames.get(10) == 0, "fresh replay");

        check(PropMotion.forModel(14811, new int[]{32530}) == PropMotion.CHEST, "chest matched");
        check(PropMotion.forModel(14811, new int[]{32530, 2}) == null, "changed chest excluded");
        check(PropMotion.forModel(111, new int[]{32530}) == null, "shared marker excluded");
        var prop = new NpcAttack(triangle, PropMotion.CHEST, null, 0, 3000);
        check(prop.advance(0) != null && prop.impact == 600, "cold chest works without open model");
        check(prop.advance(1800) != null && !prop.finished(), "late tick still shows contact");
        check(prop.advance(1820) != null && prop.finished(), "prop settles after impact");
        checkVisibleFrames(triangle);
        var attackFrames = new java.util.ArrayList<Integer>();
        var attack = (Animation) Proxy.newProxyInstance(loader, new Class<?>[]{Animation.class},
            (obj, method, args) -> {
                switch (method.getName())
                {
                    case "getNumFrames": return 12;
                    case "getFrameLengths": return new int[]{3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3};
                    case "getId": return 6185;
                    case "isMayaAnim": return false;
                    default: return null;
                }
            });
        IndexDataBase index = (IndexDataBase) Proxy.newProxyInstance(loader, new Class<?>[]{IndexDataBase.class},
            (obj, method, args) -> new byte[]{13, 24, 37, 0}); // Goblin idle 6181
        Client scene = (Client) Proxy.newProxyInstance(loader, new Class<?>[]{Client.class},
            (obj, method, args) -> {
                switch (method.getName())
                {
                    case "getIndexConfig": return index;
                    case "loadAnimation": return (int) args[0] == 6185 ? attack : sequence;
                    case "applyTransformations":
                        (args[1] == attack ? attackFrames : frames).add((int) args[2]);
                        return triangle;
                    default: return null;
                }
            });
        var death = DeathBroadcast.preview("Example", 1400);
        var combat = new CombatPlayback(death, 5000);
        frames.clear();
        check(combat.attachNpc(scene, triangle, 655, 0), "idle maps to attack");
        combat.attachPlayer(scene, triangle, 0);
        combat.advance(599);
        check(death.hitAge == -1 && frames.equals(java.util.List.of(0)), "no fall during wind-up");
        combat.advance(600);
        check(death.hitAge == 0 && frames.get(1) == 1 && attackFrames.get(2) == 6, "contact, damage and fall coincide");
        check(!combat.attachNpc(scene, triangle, 655, 620), "late NPC cannot restart attack");
        for (int time = 620; time < 3000; time += 20) { combat.advance(time); }
        check(death.hitAge == -1 && frames.size() == 10 && attackFrames.get(attackFrames.size() - 1) == 11,
            "splat clears and both actors finish");
        var held = death.rebuiltPortrait;
        combat.advance(4999);
        check(held == death.rebuiltPortrait, "combat holds last pose");
        combat = new CombatPlayback(death, 1000);
        check(!death.attackPose && death.npcPortrait == null && death.rebuiltPortrait == null, "replay clears both actors");
        frames.clear();
        combat.attachPlayer(scene, triangle, 0);
        combat.attachNpc(scene, triangle, 655, 240);
        for (int time = 240; time < 1000; time += 20) { combat.advance(time); }
        check(frames.size() == 10, "cold attack fits one-second popup");
        combat = new CombatPlayback(death, 5000);
        death.killerPortrait = held;
        combat.advance(480);
        check(NpcAttack.sequence(-1) == -1 && death.lunge != 0 && death.hitAge == -1, "unknown rig winds up");
        combat.advance(600);
        check(death.lunge == 8 && death.hitAge == 0, "fallback strikes on cue");
        combat.advance(1300);
        check(death.lunge == 0 && death.hitAge == -1, "fallback recovers");
    }

    // RuneLite hides the tail before emergence and removes Void effects after detonation.
    private static void checkVisibleFrames(Model base)
    {
        ClassLoader loader = Client.class.getClassLoader();
        for (int[] spec : new int[][]{
            {11722, 210, 7, 209}, {12133, 30, 0, 24},
            {14895, 18, 0, 12}, {14899, 18, 0, 12}, {14903, 18, 0, 12}})
        {
            var poses = new java.util.ArrayList<Integer>();
            var animation = (Animation) Proxy.newProxyInstance(loader, new Class<?>[]{Animation.class},
                (proxy, method, args) -> {
                    switch (method.getName())
                    {
                        case "getNumFrames": return spec[1];
                        case "getId": return NpcAttack.sequence(spec[0]);
                        case "isMayaAnim": return spec[1] > 18;
                        default: return null;
                    }
                });
            Client client = (Client) Proxy.newProxyInstance(loader, new Class<?>[]{Client.class},
                (proxy, method, args) -> {
                    if ("loadAnimation".equals(method.getName())) { return animation; }
                    if ("applyTransformations".equals(method.getName()))
                    {
                        poses.add((int) args[2]);
                        return base;
                    }
                    return null;
                });
            NpcAttack attack = NpcAttack.create(client, base, spec[0], WikiStyle.UNKNOWN, 0, 5000);
            for (int ms = 0; ms <= 5000; ms += 20) { attack.advance(ms); }
            check(attack.finished() && poses.get(0) == spec[2] && poses.get(poses.size() - 1) == spec[3],
                "visible bounds for idle " + spec[0]);
            check(poses.contains(attack.contact) && (spec[1] != 18 || !poses.contains(7)),
                "visible strike for idle " + spec[0]);
        }
    }

    private static void set(Object target, String name, Object value) throws Exception
    {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void check(boolean success, String label)
    {
        if (!success) { throw new AssertionError(label); }
        checks++;
    }
}
