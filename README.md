# Hardcore Death Cannon

When RuneLite receives a Hardcore Worlds death broadcast above your total-level threshold, it plays the original cannon blast and memorial fanfare. The memorial uses a rolled parchment, gravestone sprite 8920 frame 0, and skill icons from the Old School game cache. Qualifying announcements play in order.

## Run locally

1. Open a terminal at the project root.
2. Set `JAVA_HOME` to JDK 17 and run `./gradlew run` or `gradlew.bat run` on Windows. The launcher uses `build/dev-home` as its own client profile.
3. In the client, enable **Hardcore Death Cannon**. The default total level threshold is **250**, the volume is **45%**, and the popup stays up for **5 seconds** at **71%** scale. Choose a duration from **1 to 15 seconds** and a scale from **50% to 150%**. The popup shrinks to fit smaller game viewports. The default threshold triggers at total level 251 and above. Volume 0 leaves the animation on.
4. While logged in, enter `::deathcannon` in game chat to preview the effect with your own character model and highest skill on any world. Hold **Alt** and drag the visible popup to move it. RuneLite saves the position. Actual broadcasts trigger on Hardcore Worlds.

Turn on **Compact gravestone** to show the player name, total level, and any clanmate label on the cache gravestone sprite. **Cannon sound** and **Memorial music** are separate switches. Choose the cues by entering OSRS cache sound effect IDs in **Cannon sound ID** and **Memorial sound ID**. Set either ID to `-1` to use the original cue. Custom cues use your in-game sound effects volume when it is audible and the plugin volume when that setting is muted. Set the plugin volume to 0 to mute both cues. Use the preview command to try your selections.

Memorials mark players on your own clan roster as **Clanmate**. Turn on **Clan only** to limit announcements and replays to clanmates. The same total-level threshold applies.

The full memorial shows the killer and final hit when the broadcast names the killer, or the final hit alone otherwise. Click the original death broadcast in chat to replay the memorial using your current settings. The chat can replay up to 100 recent memorials during the plugin session, each for up to one hour.

For a Jagex Account, open **Jagex Account** in the RuneLite sidebar, click **Add Jagex Account**, and complete sign-in in the window that opens. Select your character in the sidebar, then click **Play Now**. [RuneLite developer sign-in guide](https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts)

## 3D death replays

The **3D Kill Cam** section belongs to Hardcore Death Cannon. **Automatic death replay sharing** is off by default. The consent dialog explains which data the relay receives. When enabled, the client uploads one compact 14-second replay to the HCW VPS after the game confirms the loss of Hardcore status. It covers seven seconds before and seven seconds after the death. Connected viewers receive it automatically, subject to their own replay filters.

Right-click a matching death line and select **Play Kill Cam** to replay a clip that your client has already received. The original left-click memorial and **Lookup** are also available. Replays are kept in memory for up to one hour. Disabling sharing or closing the client clears the 3D replays. The client also cleans up expired files from older automatic saves. The VPS retains its transient delivery queue for up to 30 seconds.

`./gradlew build regression` builds the single-plugin JAR in `build/libs` and runs the checks. The current VPS endpoint is in protected preview mode. A private development session can use the relay credential passed through `HCW_REPLAY_PREVIEW_TOKEN`. The credential is supplied at runtime.


## Broadcast coverage

The plugin reacts to broadcasts that Jagex sends to your client. It compares the level printed in the announcement, so an abbreviated value such as `1.2k` is treated as 1200. For qualifying broadcasts it asynchronously looks up the player's highest reported skill on the Hardcore Worlds Hiscores. Ties go to the skill with more XP. If the lookup is unavailable or too slow for the popup, the total-level row still appears.

The memorial uses Old School bitmap fonts and preserves the proportions of the original sprites at any popup scale. When a player's model is loaded in your scene, it shows a flat-shaded portrait based on the model's shape and colors. The plugin keeps up to 500 recent Hardcore Worlds sightings across world hops and RuneLite sessions. It saves new or updated sightings locally about every 30 seconds and on a normal exit. If a player dies elsewhere, the popup shows the local date, world, and last-seen location beside their cached portrait. It looks up nearby named areas from local OSRS world map data and shows **Unknown location** when a name cannot be resolved. The cache lives in `.runelite/plugin-data/hardcore-death-cannon/sightings.dat.gz`.

## Death lookups and clan backup

Right-click a visible memorial popup or a received death line in chat and select **Lookup**. With RuneLite's **HiScore** plugin enabled, this opens its standard Hiscore panel in a **Death Hiscores** sidebar tab and selects the Hardcore Worlds endpoint. The tab uses cache gravestone sprite 8920. Chat lookups remain available for the latest 100 received death texts, including deaths below your popup threshold. Left-click replays still obey your threshold and clan-only setting.

Your own clan's system death messages act as a backup. The plugin waits **2.5 seconds** before using one. If the main broadcast arrives first or during that wait, only the main broadcast triggers a memorial. A main broadcast arriving after the fallback is suppressed too. Duplicate protection lasts ten minutes per account, is bounded in memory, and resets on logout/world hop. Normal player-written clan chat and guest clan messages do not trigger the backup. Both routes obey the total-level threshold and clan-only setting. This covers missing broadcast messages, not graphics or audio failures after a message was received.

### Local tests

While logged in, use these commands on any world. These tests bypass the threshold/clan-only filter, use your character, stay local to your client, and use a separate duplicate cache so they cannot suppress real deaths. Wait for one test to finish before starting another.

- `::deathcannon clan`: clan message only; one memorial after 2.5 seconds.
- `::deathcannon both`: clan first, main after one second; one memorial from the main route.
- `::deathcannon main-first`: main first, then clan; one immediate memorial.
- `::deathcannon late-main`: clan fallback at 2.5 seconds, main after four seconds; still one memorial.

Each writes a test death line to your local chat. Right-click that line or the popup and choose **Lookup** to test Hiscores. Your own account must exist on Hardcore Worlds Hiscores to return stats. The original `::deathcannon` preview still works. Default sounds, popup scale (71%), and threshold (250) are unchanged.

The standalone `DeathBroadcastRegression` test checks screenshot parsing, timing, both arrival orders, repeated messages, independent victims, reset behavior, and clan system-versus-player chat filtering. Run `gradle regression` with JDK 11+ and Gradle.
