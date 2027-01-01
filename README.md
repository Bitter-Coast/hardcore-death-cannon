# Hardcore Death Cannon

When RuneLite receives a Hardcore Worlds death broadcast above your total-level threshold, it plays the cannon blast and the original memorial cue. Players ranked 1-10 on the local list get a softer descending cue instead. A custom memorial sound ID overrides both built-in cues. The full memorial uses the Clue Scroll parchment from the game cache by default. Qualifying announcements play in order.

## Run locally

1. Open a terminal at the project root.
2. Run `gradle run` with a JDK and Gradle installed.
3. In the client, enable **Hardcore Death Cannon**. The default total level threshold is **250**, the volume is **45%**, and the popup stays up for **5 seconds** at **71%** scale. Choose a duration from **1 to 15 seconds** and a scale from **50% to 150%**. The popup shrinks to fit smaller game viewports. The default threshold triggers at total level 251 and above. Volume 0 leaves the animation on.
4. While logged in, enter `::deathcannon` in game chat to preview the effect with your own character model and highest skill on any world. Hold **Alt** and drag the visible popup to move it. RuneLite saves the position. Actual broadcasts trigger on Hardcore Worlds.

Choose **Memorial background** and run `::deathcannon` or `::deathcannon top` for a preview. The default is **01 Clue Scroll**. The ten scroll options use interface models loaded directly from the game cache. Iron frame remains available. The plugin fits them to the popup, adjusts contrast and reserves space for ornaments. The client can briefly show the iron frame or fallback parchment while a model loads. No exported background images are required.

| Setting | Interface | Model |
| --- | --- | --- |
| 01 Clue Scroll | 203, also Treasure Trails rewards 73 | 3395 |
| 02 Quest Complete | 153 | 3032 and rosette 3037 |
| 03 Shield of Arrav | 526 | 25720 |
| 04 Tai Bwo Wannai | 323 | 8949 |
| 05 Quest Journal | 119 | 49521 |
| 06 Treasure Map | 102 | 31920 |
| 07 XP Reward | 240 | 15271 |
| 08 Patchy | 946 | 26445 |
| 09 Lovakengj | 623 | 36237 |
| 10 Quetzal | 874 | 51193 |

Turn on **Compact gravestone** to show the player name, total level, and any clanmate label on the cache gravestone sprite. **Cannon sound** and **Memorial music** are separate switches. Choose the cues by entering OSRS cache sound effect IDs in **Cannon sound ID** and **Memorial sound ID**. Set either ID to `-1` to use the built-in cue. Custom cues use your in-game sound effects volume when it is audible and the plugin volume when that setting is muted. Set the plugin volume to 0 to mute both cues. Use the preview command to try your selections.

Memorials mark players on your own clan roster as **Clanmate**. Turn on **Clan only** to limit announcements and replays to clanmates. The same total-level threshold applies.

The full memorial shows the killer and final hit. If no killer is named, the caption uses the broadcast region when available. With no matching combat NPC, the left side can show a circular crop of the local world map centered on the region label. This is not the exact death tile or the location in the Seen footer. Unknown locations without a named killer use a gravestone.

A white skull represents a Wilderness death with no identified attacker. A red skull indicates an explicit player kill or a likely PK inferred from a player-shaped name in the Wilderness after the local combat NPC search finishes without a match. The broadcast does not always distinguish players from NPCs, so this inference can be wrong. A matching combat NPC takes priority. Click the original death broadcast in chat to replay the memorial using your current settings. Replay entries are kept for the latest 100 qualifying broadcast texts during the current plugin session.

For a Jagex Account, open **Jagex Account** in the RuneLite sidebar, click **Add Jagex Account**, and complete sign-in in the window that opens. Select your character in the sidebar, then click **Play Now**. [RuneLite developer sign-in guide](https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts)


## Broadcast coverage

The plugin reacts to broadcasts that Jagex sends to your client. It compares the level printed in the announcement, so an abbreviated value such as `1.2k` is treated as 1200. The only external lookup is the optional OSRS Wiki portrait and attack style lookup described below. Total level and final hit come from chat. Only your own character can show a highest skill, using local stats and XP as the tie-breaker. The old automatic Hiscores fetch and the right-click Lookup action are removed.

### Local top ten

Run `::deathcannon top` for a fictional #5 preview on any world. For real broadcasts, optionally create `.runelite/plugin-data/hardcore-death-cannon/top10.txt` with one player name per line in overall rank order. Line 1 means #1, line 10 means #10. Leave unknown positions blank. Duplicate names are ignored. Reload the plugin after editing. This is a manual snapshot that can go stale. Missing names never receive a rank. Ranks 1-10 appear on a separate gold ribbon above the full memorial. The compact gravestone omits the banner.

### Portraits

The full memorial plays a short reconstruction. On a cold lookup the queue can wait up to 1.2 seconds for a local NPC name match before starting the popup timer. It prefers a matching combat NPC in the scene, then a matching combat definition from the local cache. The broadcast supplies a killer name and damage, so the exact variant, attack style and timing can differ from the fight. The plugin looks up an attack using the NPC's idle sequence and animates a private model. A red hitsplat shows the broadcast damage as the player starts to fall. The last death pose stays on screen until the memorial closes.

The contact table keys each estimate by sequence ID and frame count. It combines hand-selected frames with estimates from model motion or sound cues. A missing entry or changed frame count falls back to the midpoint by duration. Some hazards and creatures use representative movement when no attack is known. A dormant Shadow can use its matching Shade combat form. Exact NPC and mesh matches can supply a representative model such as a flying macaw, splash or starter player. Some rigid props turn and tilt locally, with chests switching between open and closed scenery models at the strike. Unmatched portraits make a short lunge. A named killer with no portrait shows crossed swords until an image arrives. A saved still can stand in for a missing player model. Compact mode skips the combat scene.

Developers can regenerate the idle-to-attack table with `python tools/attack_pairs.py path/to/runelite-api.jar` using the API version in `build.gradle` and a JDK on PATH. The tool matches related sequence names and applies explicit exceptions. The table stores animation IDs, a small set of same-name combat form substitutions and exact model signatures for NPCs without an idle sequence. NPC definitions and meshes load on demand. A combat form must match the name and have a combat level and model. Shared skeletons may use representative attacks. A compatible animation does not identify the move that killed the player.

With **OSRS Wiki NPC images and styles** enabled (default), a full memorial can fetch the named killer's image and attack style directly from [OSRS Wiki](https://oldschool.runescape.wiki/). The plugin matches the killer against local NPC definitions before sending the canonical NPC name. Player equipment, victim names and chat messages stay on the client. The first monster image on the article provides a fallback when a local model is unavailable.

For supported rigs with more than one attack, the first recognised style in the monster infobox can select an alternative from the local sequence table. The Wiki does not identify the killing attack. The plugin never accepts a sequence ID from article text. It caches the style in a separate `.style` file next to the portrait. An older image without metadata can trigger one article lookup when a choice is needed. The opening pose allows up to 200 ms for the result. A late response applies to future plays only. Disabling Wiki lookups keeps local attack selection available.

A background worker checks memory and `npc-images/` under the plugin directory before fetching an article and its PNG. Repeated requests share the same download. A failed lookup is skipped for 15 minutes. The local model takes precedence even if the image arrives later. The image can appear after the sound starts. Turning off the option cancels queued and active Wiki requests. Local models remain available. Delete the image directory with the client closed to refresh cached artwork.

The right side uses the player model in the scene when available. On Hardcore Worlds, nearby visible players populate `equipment.gz` with up to 100,000 normalized names, timestamps, body types, 12 body kit or item slots, five design colours and optional colour/texture overrides. Names may change or be reused. With a saved appearance, the plugin assembles the worn meshes on the client thread, applies the saved colours to private copies and plays the death sequence once, holding the final pose until the popup closes. The last captured portrait remains available while the models load. Legacy item-only records use a standard body until the next sighting.

For an unseen player, one of four starter outfits uses the same model pipeline. The selected look stays fixed on replay and never creates a sighting. The portrait uses simplified lighting and shading. It does not reproduce an animation or pose at the time of death.

The memorial uses Old School bitmap fonts and preserves the proportions of the original sprites at any popup scale. When a player's model is loaded in your scene, it shows a flat-shaded portrait based on the model's shape and colors. The plugin keeps up to 500 recent Hardcore Worlds sightings across world hops and RuneLite sessions. It saves new or updated sightings locally about every 30 seconds and on a normal exit. If a player dies elsewhere, the popup shows the local date and last-seen location below their cached portrait. It looks up nearby named areas from local OSRS world map data and shows **Unknown location** when a name cannot be resolved. The cache lives in `.runelite/plugin-data/hardcore-death-cannon/sightings.dat.gz`.

## Clan backup

Your own clan's system death messages act as a backup. The plugin waits **2.5 seconds** before using one. If the main broadcast arrives first or during that wait, only the main broadcast triggers a memorial. A main broadcast arriving after the fallback is suppressed too. Duplicate protection lasts ten minutes per account, is bounded in memory, and resets on logout/world hop. Normal player-written clan chat and guest clan messages do not trigger the backup. Both routes obey the total-level threshold and clan-only setting. This covers missing broadcast messages, not graphics or audio failures after a message was received.

### Local tests

While logged in, use these commands on any world. These tests bypass the threshold/clan-only filter, use your character, may request the Goblin image if enabled, and use a separate duplicate cache so they cannot suppress real deaths. Wait for one test to finish before starting another.

- `::deathcannon npc General Graardor` previews a named NPC. Try Goblin, Skeleton, Zulrah or Vorkath. Only names matched to game definitions are eligible for Wiki requests.
- `::deathcannon rebuild` reconstructs your own appearance from a fresh composition snapshot. Compare against `::deathcannon` with the full memorial enabled.
- `::deathcannon noob` previews a random starter model with a bronze sword and wooden shield, shortbow, bronze axe or staff.

The following four commands test broadcast routing.

- `::deathcannon clan`: clan message only; one memorial after 2.5 seconds.
- `::deathcannon both`: clan first, main after one second; one memorial from the main route.
- `::deathcannon main-first`: main first, then clan; one immediate memorial.
- `::deathcannon late-main`: clan fallback at 2.5 seconds, main after four seconds; still one memorial.

Each routing command writes a local test line. Left-click it to replay a qualifying memorial. Run `gradle --offline regression` with cached dependencies to check parsing, routing, rank handling and audio. It also writes four preview sheets and a WAV to `build/preview`. Run `gradle regression --args=wiki` to exercise live requests for Goblin, Skeleton and Zulrah and re-read their files with network access blocked in the test client. The preview sheets use cached NPC images if present. Outside the game the frame and model previews require local test exports in `build/preview` and otherwise show the fallback layout. The storage test round-trips two synthetic sets of 100,000 outfits. No actual player history is used.
