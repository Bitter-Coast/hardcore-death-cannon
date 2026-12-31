package io.github.deathcannon;

import java.awt.image.BufferedImage;
import net.runelite.api.Client;
import net.runelite.api.Model;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One clock for both portraits and the hitsplat. Only the active card owns models. */
final class CombatPlayback
{
    private static final Logger LOG = LoggerFactory.getLogger(CombatPlayback.class);
    private final DeathBroadcast death;
    private final int duration;
    private DeathPlayback player;
    private NpcAttack attack;
    private int impact;
    private boolean struck;
    private PendingAttack pending;

    private static final class PendingAttack
    {
        final Client client;
        final Model model;
        final int idle;
        final String name;
        final WikiPortraits wiki;

        PendingAttack(Client client, Model model, int idle, String name, WikiPortraits wiki)
        {
            this.client = client;
            this.model = model;
            this.idle = idle;
            this.name = name;
            this.wiki = wiki;
        }
    }

    CombatPlayback(DeathBroadcast death, int duration)
    {
        this.death = death;
        this.duration = duration;
        impact = Math.min(600, duration / 3);
        death.attackPose = false;
        death.deathPose = false;
        death.hitAge = -1;
        death.lunge = 0;
        death.npcPortrait = null;
        death.rebuiltPortrait = null;
        death.modelAttempts = 0;
        death.npcAttempts = 0;
    }

    boolean attachNpc(Client client, Model base, int id, int elapsed)
    {
        return attachNpc(client, base, id, elapsed, null, null);
    }

    boolean attachNpc(Client client, Model base, int id, int elapsed, WikiPortraits wiki, String name)
    {
        if (struck || elapsed >= impact || elapsed > duration / 4) { return false; }
        try
        {
            int idle = NpcAttack.resolveIdle(client, id);
            if (NpcAttack.sequence(idle) < 0)
            {
                var npc = client.getNpcDefinition(id);
                PropMotion prop = npc == null ? null : PropMotion.forModel(id, npc.getModels());
                if (prop == null) { return false; }
                Model open = prop == PropMotion.CHEST ? NpcPortrait.openChest(client, npc) : null;
                return begin(new NpcAttack(base, prop, open, elapsed, duration), elapsed);
            }
            WikiStyle style = wiki != null && NpcAttack.hasOptions(idle) ? wiki.style(name) : WikiStyle.UNKNOWN;
            if (style == null && elapsed < Math.min(200, duration / 10))
            {
                death.npcPortrait = NpcPortrait.idlePortrait(client, id, base);
                pending = new PendingAttack(client, base, idle, name, wiki);
                return true;
            }
            return startAttack(client, base, idle, style, elapsed);
        }
        catch (RuntimeException unavailable)
        {
            LOG.debug("Cannot prepare NPC attack", unavailable);
            return false;
        }
    }

    private boolean startAttack(Client client, Model base, int idle, WikiStyle style, int elapsed)
    {
        try
        {
            return begin(NpcAttack.create(client, base, idle, style, elapsed, duration), elapsed);
        }
        catch (RuntimeException unavailable)
        {
            attack = null;
            LOG.debug("Cannot pose NPC attack", unavailable);
            return false;
        }
    }

    private boolean begin(NpcAttack next, int elapsed)
    {
        if (next == null) { return false; }
        BufferedImage first = next.advance(elapsed);
        attack = next;
        impact = attack.impact;
        death.lunge = 0;
        death.attackPose = true;
        death.npcPortrait = first;
        return true;
    }

    void attachPlayer(Client client, Model base, int elapsed)
    {
        try
        {
            player = new DeathPlayback(client, base, duration - Math.max(elapsed, impact));
            BufferedImage first = player.ready();
            if (first != null)
            {
                death.deathPose = true;
                death.rebuiltPortrait = first;
                return;
            }
        }
        catch (RuntimeException unavailable)
        {
            LOG.debug("Cannot load death sequence", unavailable);
        }
        player = null;
        death.rebuiltPortrait = PlayerPortrait.render(base);
    }

    void advance(int elapsed)
    {
        if (pending != null)
        {
            WikiStyle style = pending.wiki.style(pending.name);
            if (style != null || elapsed >= Math.min(200, duration / 10))
            {
                PendingAttack ready = pending;
                pending = null;
                if (elapsed < impact) { startAttack(ready.client, ready.model, ready.idle, style, elapsed); }
            }
        }
        if (attack != null)
        {
            try
            {
                BufferedImage image = attack.advance(elapsed);
                if (image != null) { death.npcPortrait = image; }
                if (attack.finished()) { attack = null; }
            }
            catch (RuntimeException unavailable)
            {
                attack = null;
                death.attackPose = false;
                LOG.debug("Cannot advance NPC attack", unavailable);
            }
        }
        int age = elapsed - impact;
        if (!death.attackPose && death.killer != null)
        {
            death.lunge = lunge(age);
        }
        if (age < 0) { return; }
        if (!struck)
        {
            struck = true;
            impact = elapsed;
            if (player != null) { player.fitRemaining(duration - elapsed); }
            age = 0;
        }
        int step = age < 640 ? age / 40 * 40 : -1;
        if (death.hitAge != step) { death.hitAge = step; }
        if (player == null) { return; }
        try
        {
            BufferedImage image = player.advance(age);
            if (image != null) { death.rebuiltPortrait = image; }
            if (player.finished()) { player = null; }
        }
        catch (RuntimeException unavailable)
        {
            player = null;
            LOG.debug("Cannot advance death sequence", unavailable);
        }
    }

    // Unknown skeletons and Wiki stills get a short anticipation, strike and recovery.
    private static int lunge(int age)
    {
        if (age < -280 || age >= 240) { return 0; }
        if (age < -120) { return ease(0, -4, age + 280, 160); }
        if (age < 0) { return ease(-4, 8, age + 120, 120); }
        return ease(8, 0, age, 240);
    }

    private static int ease(int from, int to, int elapsed, int duration)
    {
        double t = (double) elapsed / duration;
        return from + (int) Math.round((to - from) * t * t * (3 - 2 * t));
    }
}
