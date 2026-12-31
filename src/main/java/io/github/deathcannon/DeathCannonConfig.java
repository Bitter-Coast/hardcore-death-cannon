package io.github.deathcannon;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;

@ConfigGroup("hardcoreDeathCannon")
public interface DeathCannonConfig extends Config
{
    @Range(min = 0, max = 2376)
    @ConfigItem(keyName = "threshold", name = "Total level threshold",
        description = "Play for broadcasts with a total level strictly above this value.", position = 0)
    default int threshold()
    {
        return 250;
    }

    @Range(min = 0, max = 100)
    @ConfigItem(keyName = "volume", name = "Volume",
        description = "Volume for the built-in cues. Custom cues use this when game sound effects are muted. Set to 0 for silence.", position = 1)
    default int volume()
    {
        return 45;
    }

    @Range(min = 1, max = 15)
    @ConfigItem(keyName = "popupSeconds", name = "Popup duration (seconds)",
        description = "How long each memorial stays on screen.", position = 2)
    default int popupSeconds()
    {
        return 5;
    }

    @Range(min = 50, max = 150)
    @ConfigItem(keyName = "popupScale", name = "Popup scale (%)",
        description = "Size of the memorial. Hold Alt and drag a visible popup to move it.", position = 3)
    default int popupScale()
    {
        return 71;
    }

    @ConfigItem(keyName = "compactPopup", name = "Compact gravestone",
        description = "Show the player name, total level, and any clanmate label on the gravestone.", position = 4)
    default boolean compactPopup()
    {
        return false;
    }

    @ConfigItem(keyName = "cannonSound", name = "Cannon sound",
        description = "Play the cannon blast when a memorial starts.", position = 5)
    default boolean cannonSound()
    {
        return true;
    }

    @ConfigItem(keyName = "memorialMusic", name = "Memorial music",
        description = "Play the original memorial cue, or the softer cue for top-ten players. A custom sound ID overrides both.", position = 6)
    default boolean memorialMusic()
    {
        return true;
    }

    @Range(min = -1, max = 65535)
    @ConfigItem(keyName = "cannonSoundId", name = "Cannon sound ID",
        description = "OSRS sound effect ID. Set to -1 for the built-in cannon sound.", position = 7)
    default int cannonSoundId()
    {
        return -1;
    }

    @Range(min = -1, max = 65535)
    @ConfigItem(keyName = "memorialSoundId", name = "Memorial sound ID",
        description = "OSRS sound effect ID. Set to -1 for the built-in memorial music.", position = 8)
    default int memorialSoundId()
    {
        return -1;
    }

    @ConfigItem(keyName = "clanOnly", name = "Clan only",
        description = "Only show death memorials for members of your own clan.", position = 9)
    default boolean clanOnly()
    {
        return false;
    }

    @ConfigItem(keyName = "wikiImages", name = "OSRS Wiki NPC images and styles",
        description = "Fetch and cache monster images and attack styles from oldschool.runescape.wiki using the NPC name.", position = 10)
    default boolean wikiImages()
    {
        return true;
    }

    @ConfigItem(keyName = "background", name = "Memorial background",
        description = "Choose a full memorial frame or a scroll from the game cache.", position = 11)
    default MemorialBackground background()
    {
        return MemorialBackground.CLUE;
    }
}
