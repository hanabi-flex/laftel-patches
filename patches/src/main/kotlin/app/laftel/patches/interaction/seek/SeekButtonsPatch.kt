package app.laftel.patches.interaction.seek

import app.laftel.patches.misc.settings.patchSettingsPatch
import app.laftel.patches.misc.settings.registerAppliedPatch
import app.laftel.patches.shared.Constants.COMPATIBILITY_LAFTEL
import app.laftel.patches.shared.misc.player.playerOverlayPatch
import app.morphe.patcher.patch.patch

/** Must match SeekButtons.PATCH_NAME in the extension, which shows the buttons only when applied. */
private const val PATCH_NAME = "Seek buttons"

@Suppress("unused")
val seekButtonsPatch = patch(
    name = PATCH_NAME,
    description = "Adds buttons that move the video 1 second or 1 frame back and forward " +
        "at the bottom left of the full screen player and below the episode list of the portrait player. " +
        "Each can be turned off in Patch settings. " +
        "Also disables CodePush over-the-air updates so the patch settings row stays in use.",
    // Off by default: draws over the app's own player controls, and no OTA updates.
    default = false,
) {
    compatibleWith(COMPATIBILITY_LAFTEL)
    dependsOn(playerOverlayPatch, patchSettingsPatch)

    execute {
        registerAppliedPatch(PATCH_NAME)
    }
}
