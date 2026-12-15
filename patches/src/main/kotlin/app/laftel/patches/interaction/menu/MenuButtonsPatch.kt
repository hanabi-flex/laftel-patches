package app.laftel.patches.interaction.menu

import app.laftel.patches.misc.settings.patchSettingsPatch
import app.laftel.patches.misc.settings.registerAppliedPatch
import app.laftel.patches.shared.Constants.COMPATIBILITY_LAFTEL
import app.laftel.patches.shared.misc.player.playerOverlayPatch
import app.morphe.patcher.patch.patch

/** Must match MenuButtons.PATCH_NAME in the extension, which shows the buttons only when applied. */
private const val PATCH_NAME = "Quality and speed buttons"

@Suppress("unused")
val qualityAndSpeedButtonsPatch = patch(
    name = PATCH_NAME,
    description = "Adds quality and playback speed buttons at the bottom right of the full screen player. " +
        "They show the current values and open the app's own quality or speed menu; " +
        "a long press on the speed button returns to normal speed. The quality button is hidden for downloaded episodes, whose quality is fixed. " +
        "They can be turned off in Patch settings. " +
        "Also disables CodePush over-the-air updates so the patch settings row stays in use.",
    // Off by default: draws over the app's own player controls and taps its menu for you.
    default = false,
) {
    compatibleWith(COMPATIBILITY_LAFTEL)
    dependsOn(playerOverlayPatch, patchSettingsPatch)

    execute {
        registerAppliedPatch(PATCH_NAME)
    }
}
