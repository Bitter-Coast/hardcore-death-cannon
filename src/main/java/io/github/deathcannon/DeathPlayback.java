package io.github.deathcannon;

import java.awt.image.BufferedImage;
import net.runelite.api.AnimationController;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.gameval.AnimationID;

/** Only the visible memorial holds a model. Never retain the client's temporary posed mesh. */
final class DeathPlayback
{
    private final Model base;
    private final AnimationController controller;
    private final int count;
    private long interval;
    private int frame;
    private long due;

    DeathPlayback(Client client, Model base, long remainingMs)
    {
        this.base = base;
        var animation = client.loadAnimation(AnimationID.HUMAN_DEATH);
        count = animation == null ? 0 : animation.getNumFrames();
        controller = count == 0 ? null : new AnimationController(client, animation);
        interval = Math.max(20, Math.min(110, remainingMs * 4 / 5 / Math.max(1, count - 1)));
    }

    // Display frame zero while waiting, then advance to the first reaction on contact.
    BufferedImage ready()
    {
        BufferedImage image = advance(0);
        due = 0;
        return image;
    }

    void fitRemaining(long remainingMs)
    {
        // Round down to a client cycle so quantisation cannot add a tick to every frame.
        long budget = remainingMs * 3 / 4 / Math.max(1, count - frame - 1);
        if (budget < interval) { interval = Math.max(20, budget / 20 * 20); }
    }

    boolean finished()
    {
        return frame >= count;
    }

    BufferedImage advance(long now)
    {
        if (finished() || now < due) { return null; }
        Model posed = controller.setFrame(frame).animate(base);
        BufferedImage image = PlayerPortrait.renderDeath(posed);
        if (image == null) { throw new IllegalStateException("Missing death pose"); }
        frame++;
        due = now + interval;
        return image;
    }
}
