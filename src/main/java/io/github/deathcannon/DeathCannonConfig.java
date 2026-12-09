package io.github.deathcannon;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;
import net.runelite.api.gameval.SoundEffectID;

@ConfigGroup(DeathCannonConfig.GROUP)
public interface DeathCannonConfig extends Config
{
    String GROUP = "hardcoreDeathCannon";

    @ConfigSection(name = "3D Kill Cam", description = "Recording, automatic sharing and playback settings.",
        position = 12)
    String KILL_CAM_SECTION = "killCam";

    @Range(min = 0, max = 2376)
    @ConfigItem(keyName = "threshold", name = "Total level threshold",
        description = "Play for broadcasts with a total level strictly above this value.", position = 0)
    default int threshold()
    {
        return 250;
    }

    @Range(min = 0, max = 100)
    @ConfigItem(keyName = "volume", name = "Volume",
        description = "Volume for the original cues. Custom cues use this when game sound effects are muted. Set to 0 for silence.", position = 1)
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
        description = "Play the fanfare when a memorial starts.", position = 6)
    default boolean memorialMusic()
    {
        return true;
    }

    @Range(min = -1, max = 65535)
    @ConfigItem(keyName = "cannonSoundId", name = "Cannon sound ID",
        description = "OSRS sound effect ID. Set to -1 for the original cannon sound.", position = 7)
    default int cannonSoundId()
    {
        return -1;
    }

    @Range(min = -1, max = 65535)
    @ConfigItem(keyName = "memorialSoundId", name = "Memorial sound ID",
        description = "OSRS sound effect ID. Set to -1 for the original memorial music.", position = 8)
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

    String CONSENT_KEY = "automaticDeathSharingAccepted";
    String REPLAY_AREA_KEY = "replayArea";
    String MINIMUM_TOTAL_LEVEL_KEY = "minimumTotalLevel";
    String ALL_DEATHS_KEY = "allDeaths";
    String FRIENDS_DEATHS_KEY = "friendsDeaths";
    String CLAN_DEATHS_KEY = "clanDeaths";
    String REPLAY_SOUND_KEY = "replaySound";
    String SOUND_VOLUME_KEY = "soundVolume";

    @ConfigItem(
            keyName = CONSENT_KEY,
            name = "Automatic death replay sharing",
            description = "Share your HCW death replay, name, gear, location and estimated bank value with connected viewers.",
            warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers",
            section = KILL_CAM_SECTION, position = 0)
    default boolean shareDeathReplays() {
        return false;
    }

    @Range(min = 0, max = 100)
    @ConfigItem(
            keyName = REPLAY_AREA_KEY,
            name = "Replay size (% of game area)",
            section = KILL_CAM_SECTION, position = 1,
            description =
                    "0 uses automatic sizing, capped at 20% of the visible game canvas. Set 1–100 to choose"
                            + " your own size.")
    default int replayArea() {
        return 0;
    }

    @Range(min = 0)
    @ConfigItem(
            keyName = MINIMUM_TOTAL_LEVEL_KEY,
            name = "Minimum total for kill cams",
            description = "Only show incoming death replays from players at or above this total level. Set 0 for no minimum.",
            section = KILL_CAM_SECTION, position = 2)
    default int minimumTotalLevel() {
        return 0;
    }

    @ConfigItem(
            keyName = ALL_DEATHS_KEY,
            name = "All deaths",
            description = "Show all incoming death replays that meet the minimum total level.",
            section = KILL_CAM_SECTION, position = 3)
    default boolean allDeaths() {
        return true;
    }

    @ConfigItem(
            keyName = FRIENDS_DEATHS_KEY,
            name = "Friends",
            description = "Show deaths from your friends list. Turn off All deaths to limit replays.",
            section = KILL_CAM_SECTION, position = 4)
    default boolean friendsDeaths() {
        return false;
    }

    @ConfigItem(
            keyName = CLAN_DEATHS_KEY,
            name = "Clan",
            description = "Show deaths from your clan. Turn off All deaths to limit replays.",
            section = KILL_CAM_SECTION, position = 5)
    default boolean clanDeaths() {
        return false;
    }

    @ConfigItem(
            keyName = REPLAY_SOUND_KEY,
            name = "Replay sound",
            description = "Choose a game sound or a local WAV, AIFF or AU file to play when a death replay arrives.",
            section = KILL_CAM_SECTION, position = 6)
    default ReplaySound replaySound() {
        return ReplaySound.ICE_BARRAGE;
    }

    @Range(min = 0, max = 100)
    @ConfigItem(
            keyName = SOUND_VOLUME_KEY,
            name = "Sound volume",
            description = "Volume for game sounds and custom replay audio. Set 0 to mute.",
            section = KILL_CAM_SECTION, position = 7)
    default int soundVolume() {
        return 20;
    }

    enum ReplaySound {
        ICE_BARRAGE("Ice Barrage", SoundEffectID.ICE_BARRAGE_IMPACT),
        COW_MOO("Cow Moo", SoundEffectID.COW_ATMOSPHERIC),
        EVIL_CHICKEN("Evil Chicken", SoundEffectID.EVIL_CHICKEN_ATTACK),
        DEATH("Death sound", SoundEffectID.HUMAN_DEATH),
        RUBBER_CHICKEN("Rubber chicken", SoundEffectID.RUBBER_CHICKEN_CLUCK),
        TELEPORT("Teleport", SoundEffectID.TELEPORT_ALL),
        PRAYER_RECHARGE("Prayer recharge", SoundEffectID.PRAYER_RECHARGE),
        CREAKY_DOOR("Creaky door", SoundEffectID.CREAKYDOOR_OPEN),
        CUSTOM_FILE("Custom file…", -1),
        OFF("Off", -1);

        final int id;
        private final String label;

        ReplaySound(String label, int id) {
            this.label = label;
            this.id = id;
        }

        public int soundId() { return id; }

        @Override public String toString() {
            return label;
        }
    }
}
