# Updating the Plugin Hub entry

Commit the updated plugin source to Bitter-Coast/hardcore-death-cannon, then copy that source commit's full 40-character SHA.

In your plugin-hub fork, create an update branch from the current upstream master and edit only plugins/hardcore-death-cannon:

    repository=https://github.com/Bitter-Coast/hardcore-death-cannon.git
    commit=YOUR_NEW_SOURCE_COMMIT_SHA

Open a pull request to runelite/plugin-hub master. If updating an existing open PR, commit the marker change to that PR's head branch.

## Suggested update description

Adds a local top-ten banner, on-demand OSRS Wiki images for locally matched NPC names, locally rebuilt player models, a Clue Scroll background by default and an optional iron frame, a separate last-seen footer and a softer memorial cue. Removes external Hiscores lookups.

## Validation

Run `gradle --offline regression` and `gradle regression --args=wiki` and inspect the generated sheets and WAV. In RuneLite, compare the rebuild, noob and top previews, compact mode, dragging, replay and the four clan scenarios in the README. Verify live message formats, NPC matching and a real main/clan pair on a Hardcore World before submission.
