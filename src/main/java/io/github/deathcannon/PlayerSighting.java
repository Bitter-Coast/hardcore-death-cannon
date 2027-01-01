package io.github.deathcannon;

import java.awt.image.BufferedImage;
import java.time.Instant;
import net.runelite.api.coords.WorldPoint;

final class PlayerSighting
{
    final BufferedImage portrait;
    final Instant time;
    final int world;
    final WorldPoint tile;
    private volatile String location;

    PlayerSighting(BufferedImage portrait, Instant time, int world, WorldPoint tile)
    {
        this.portrait = portrait;
        this.time = time;
        this.world = world;
        this.tile = tile;
    }

    String displayLocation()
    {
        if (location == null) { location = WorldMapLabels.nearest(tile); }
        return location;
    }
}
