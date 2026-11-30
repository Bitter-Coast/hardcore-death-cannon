# Updating the Plugin Hub entry

Commit the updated plugin source to Bitter-Coast/hardcore-death-cannon, then copy that source commit's full 40-character SHA.

In your plugin-hub fork, create an update branch from the current upstream master and edit only plugins/hardcore-death-cannon:

    repository=https://github.com/Bitter-Coast/hardcore-death-cannon.git
    commit=YOUR_NEW_SOURCE_COMMIT_SHA

Open a pull request to runelite/plugin-hub master. If updating an existing open PR, commit the marker change to that PR's head branch.

## Suggested update description

Adds right-click death lookups using RuneLite's Hiscore panel on the Hardcore Worlds endpoint. Adds a delayed fallback for own-clan system death messages when the main broadcast is absent, with duplicate suppression in both arrival orders. Includes local commands to test clan-only delivery, main priority, and late-main suppression. Keeps default sounds, 71% scale, and the 250 total-level threshold.

## Validation

Run gradle regression, then gradle run. Enable HiScore and Hardcore Death Cannon. Run the four documented test commands, check each produces exactly one memorial, and right-click the test chat line and popup to open Death Hiscores. Verify a live main/clan pair on a Hardcore World before submitting. Automated checks do not establish live game delivery.

[Plugin Hub submission guide](https://github.com/runelite/plugin-hub#submitting-a-plugin)
