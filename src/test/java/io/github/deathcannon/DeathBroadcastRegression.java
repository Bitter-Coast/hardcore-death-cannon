package io.github.deathcannon;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.awt.Rectangle;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.WorldType;
import net.runelite.api.MenuEntry;
import net.runelite.api.MenuAction;
import net.runelite.api.Point;
import net.runelite.api.widgets.Widget;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.MenuOpened;

/** Standalone regression checks; run with the same classpath as the test launcher. */
public final class DeathBroadcastRegression
{
    private static int checks;

    public static void main(String[] args) throws Exception
    {
        String line = "<img=42>Skeleton killed HCW Brian(997) with a 1 damage hit in Misthalin.";
        DeathBroadcast death = DeathBroadcast.parse(line);
        check(death != null && death.player.equals("HCW Brian") && death.level == 997, "screenshot parsing");
        check(death.cause.equals("Skeleton (1 damage)"), "screenshot killer");
        check(DeathBroadcast.parse("[Hard Homies] " + line).cause.equals(death.cause), "clan prefix");
        check(DeathBroadcast.parse("Goblin killed Test User (1.2k) with an 11 damage hit.").level == 1200, "compact total");
        check(DeathBroadcast.parse("Test User(999) was killed by a 4 damage hit.") != null, "unnamed killer");
        check(DeathBroadcast.parse("Nothing happened") == null, "unrelated text");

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
        Map<String, Object> menuValues = new HashMap<>();
        MenuEntry entry = (MenuEntry) Proxy.newProxyInstance(MenuEntry.class.getClassLoader(), new Class<?>[]{MenuEntry.class},
            (proxy, method, values) ->
            {
                menuValues.put(method.getName(), values == null ? null : values[0]);
                return proxy;
            });
        Widget child = (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(), new Class<?>[]{Widget.class},
            (proxy, method, values) ->
            {
                switch (method.getName())
                {
                    case "isHidden": return false;
                    case "getBounds": return new Rectangle(0, 0, 100, 100);
                    case "getText": return "[23:00] [Hard Homies] " + line;
                    default: return null;
                }
            });
        Widget scroll = (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(), new Class<?>[]{Widget.class},
            (proxy, method, values) ->
            {
                switch (method.getName())
                {
                    case "isHidden": return false;
                    case "getBounds": return new Rectangle(0, 0, 100, 100);
                    case "getDynamicChildren": return new Widget[]{child};
                    default: return null;
                }
            });
        Client client = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class},
            (proxy, method, values) ->
            {
                if (method.getName().equals("getGameState")) { return GameState.LOGGED_IN; }
                if (method.getName().equals("getWorldType")) { return EnumSet.of(WorldType.HARDCORE_MAIN); }
                if (method.getName().equals("getMouseCanvasPosition")) { return new Point(10, 10); }
                if (method.getName().equals("getWidget")) { return scroll; }
                if (method.getName().equals("createMenuEntry")) { return entry; }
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
        plugin.onMenuOpened(new MenuOpened());
        check("Lookup".equals(menuValues.get("setOption")), "lookup entry added");
        check("<col=ffffff>HCW Brian".equals(menuValues.get("setTarget")), "lookup victim rather than killer or clan");
        check(menuValues.get("setType") == MenuAction.RUNELITE && menuValues.get("onClick") != null,
            "lookup uses local menu callback");
        audio.close();
        System.out.println("Passed " + checks + " death broadcast regression checks.");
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
