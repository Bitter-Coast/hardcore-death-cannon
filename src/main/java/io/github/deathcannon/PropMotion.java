package io.github.deathcannon;

import java.awt.image.BufferedImage;
import net.runelite.api.Model;

/** Local rigid-body choreography for props without a usable skeletal sequence. */
enum PropMotion
{
    CHEST(12, 8, 10),
    SLAM(16, 13, 16),
    TUMBLE(105, 36, 23),
    SWING(34, 8, 5);

    private final double turn;
    private final double tilt;
    private final int lift;

    PropMotion(int turn, int tilt, int lift)
    {
        this.turn = Math.toRadians(turn);
        this.tilt = Math.toRadians(tilt);
        this.lift = lift;
    }

    static PropMotion forModel(int id, int[] models)
    {
        if (models == null || models.length != 1) { return null; }
        int mesh = models[0];
        switch (id)
        {
            case 2188: return mesh == 1390 ? SLAM : null;
            case 2706: return mesh == 2635 ? TUMBLE : null;
            case 4770: return mesh == 4065 ? SWING : null;
            case 12112: return mesh == 28261 ? TUMBLE : null;
            case 14786: case 14787: case 14811: case 14812: return mesh == 32530 ? CHEST : null;
            case 15160: return mesh == 2387 ? TUMBLE : null;
            case 15161: return mesh == 57608 ? TUMBLE : null;
            default: return null;
        }
    }

    BufferedImage pose(Model model, PlayerPortrait.Framing framing, int frame)
    {
        // Wind up, land on frame 10, settle with damped recoil. Heights are in portrait pixels.
        double t = (frame - 10) / 10.0;
        double arc = t < 0 ? -4 * t * (1 + t) : Math.sin(t * Math.PI) * (1 - t) * 0.32;
        double twist = t < 0 ? (1 + t) * (1 + t) - 0.45 * arc
            : Math.cos(t * Math.PI * 2) * (1 - t) * (1 - t);
        return PlayerPortrait.renderProp(model, framing, turn * twist, tilt * (arc - twist),
            (int) Math.round(lift * arc));
    }
}
