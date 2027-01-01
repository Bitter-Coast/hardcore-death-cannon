package io.github.deathcannon;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Properties;
import net.runelite.api.Animation;
import net.runelite.api.AnimationController;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.NPCComposition;

/** A single attack on an independently assembled NPC model. Times are relative to the card. */
final class NpcAttack
{
    private static final Properties PAIRS = load("attacks.properties");
    private static final Properties CONTACTS = load("attack-contact.properties");
    private final Model base;
    private final AnimationController controller;
    private final PlayerPortrait.Framing framing = new PlayerPortrait.Framing();
    private final PropMotion prop;
    private final Model open;
    private final int[] starts;
    private int frame = -1;
    private int firstVisible;
    private int lastVisible;
    private boolean splitBurst;
    final int impact;
    final int contact;

    private static Properties load(String file)
    {
        Properties pairs = new Properties();
        try (var in = NpcAttack.class.getResourceAsStream(file))
        {
            if (in != null) { pairs.load(in); }
        }
        catch (IOException ignored)
        {
            pairs.clear();
        }
        return pairs;
    }

    static NPCComposition combatForm(Client client, NPCComposition npc)
    {
        // A dormant shadow becomes the corresponding combat shade when disturbed.
        int source = npc.getId();
        if (source == 1276 || source == 1279 || source == 1285 || source == 6143)
        {
            NPCComposition shade = client.getNpcDefinition(source == 6143 ? 10589 : source + 1);
            if (shade != null && shade.getCombatLevel() > 0 && npc.getName() != null
                && npc.getName().endsWith(" Shadow")
                && npc.getName().replace(" Shadow", " Shade").equals(shade.getName())
                && java.util.Arrays.equals(npc.getModels(), new int[]{4143})
                && java.util.Arrays.equals(shade.getModels(), new int[]{4140})) { return shade; }
        }
        String variant = PAIRS.getProperty("form." + npc.getId());
        if (variant == null) { return npc; }
        NPCComposition other = client.getNpcDefinition(Integer.parseInt(variant));
        if (other == null || other.getCombatLevel() <= 0 || npc.getName() == null
            || !npc.getName().equalsIgnoreCase(other.getName())) { return npc; }
        int[] models = other.getModels();
        return models != null && models.length > 0 ? other : npc;
    }

    static int resolveIdle(Client client, int id)
    {
        int idle = NpcPortrait.idleSequence(client.getIndexConfig().loadData(9, id));
        if (idle >= 0 && id != 15688 && id != 16944) { return idle; }
        NPCComposition npc = client.getNpcDefinition(id);
        int[] models = npc == null ? null : npc.getModels();
        if (models == null) { return idle; }
        StringBuilder key = new StringBuilder("rig.").append(id);
        for (int model : models) { key.append('.').append(model); }
        return Integer.parseInt(PAIRS.getProperty(key.toString(), Integer.toString(idle)));
    }

    static int sequence(int idle)
    {
        return Integer.parseInt(PAIRS.getProperty(Integer.toString(idle), "-1"));
    }

    static boolean hasOptions(int idle)
    {
        return PAIRS.containsKey(idle + ".RANGED") || PAIRS.containsKey(idle + ".MAGIC");
    }

    static int sequence(int idle, WikiStyle style)
    {
        String selected = PAIRS.getProperty(idle + "." + style);
        return selected == null ? sequence(idle) : Integer.parseInt(selected);
    }

    static NpcAttack create(Client client, Model model, int idle, WikiStyle style, int elapsed, int duration)
    {
        int id = sequence(idle, style);
        if (id < 0) { return null; }
        Animation animation = client.loadAnimation(id);
        if (animation == null || animation.getNumFrames() < 2 || animation.getNumFrames() > 512) { return null; }
        return new NpcAttack(client, model, animation, elapsed, duration);
    }

    NpcAttack(Model model, PropMotion prop, Model open, int elapsed, int duration)
    {
        base = model;
        controller = null;
        this.prop = prop;
        this.open = open;
        starts = new int[21];
        lastVisible = starts.length - 1;
        contact = 10;
        int lead = Math.max(elapsed, Math.min(200, duration / 10));
        int step = Math.min(40, Math.max(1, (duration / 3 - lead) / contact));
        for (int i = 0; i < starts.length; i++) { starts[i] = lead + step * i; }
        impact = starts[contact];
    }

    private NpcAttack(Client client, Model model, Animation animation, int elapsed, int duration)
    {
        base = model;
        prop = null;
        open = null;
        controller = new AnimationController(client, animation);
        int count = animation.getNumFrames();
        int[] lengths = animation.isMayaAnim() ? null : animation.getFrameLengths();
        starts = new int[count];
        for (int i = 1; i < count; i++)
        {
            int ticks = lengths == null || i > lengths.length ? 1 : lengths[i - 1];
            starts[i] = starts[i - 1] + Math.max(1, Math.min(20, ticks)) * 20;
        }
        // The game hides geometry during spawn/despawn. Preserve the timeline but hold a
        // visible pose across those gaps. Only apply ranges measured for this frame count.
        int id = animation.getId();
        lastVisible = count - 1;
        if (id == 11720 && count == 210) { firstVisible = 7; } // Hueycoatl tail
        if (id == 12136 && count == 30) { lastVisible = 24; } // Void Flare
        splitBurst = count == 18 && (id == 14898 || id == 14902 || id == 14906);
        if (splitBurst) { lastVisible = 12; }
        contact = contactFrame(id, starts);
        int lead = Math.max(elapsed, Math.min(240, duration / 10));
        int budget = Math.max(60, Math.min(1400, (duration - lead) * 2 / 5));
        double speed = Math.min(1.0, (double) budget / starts[contact]);
        for (int i = 0; i < count; i++) { starts[i] = lead + (int) Math.round(starts[i] * speed); }
        impact = starts[contact];
    }

    // A changed frame count invalidates the sampled pose. Fall back to the time midpoint.
    static int contactFrame(int id, int[] starts)
    {
        String pose = CONTACTS.getProperty(id + "." + starts.length);
        if (pose != null)
        {
            int sampled = Integer.parseInt(pose);
            if (sampled > 0 && sampled < starts.length) { return sampled; }
        }
        int i = 1;
        while (starts[i] * 2 < starts[starts.length - 1]) { i++; }
        return i;
    }

    BufferedImage advance(int elapsed)
    {
        int next = Math.max(firstVisible, frame);
        while (next < lastVisible && starts[next + 1] <= elapsed) { next++; }
        if (splitBurst && next == 7) { next = 6; }
        // Even when a client tick is late, show the strike on the same tick as the hit.
        if (frame < contact && next >= contact) { next = contact; }
        if (next == frame) { return null; }
        frame = next;
        Model mesh = open != null && frame >= 4 && frame < contact ? open : base;
        BufferedImage image = prop == null
            ? PlayerPortrait.renderAttack(controller.setFrame(frame).animate(base), framing)
            : prop.pose(mesh, framing, frame);
        if (image == null) { throw new IllegalStateException("Missing NPC pose"); }
        return image;
    }

    boolean finished()
    {
        return frame == lastVisible;
    }
}
