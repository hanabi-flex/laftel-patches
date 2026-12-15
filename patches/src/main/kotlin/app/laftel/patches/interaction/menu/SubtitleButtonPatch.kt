package app.laftel.patches.interaction.menu

import app.laftel.patches.misc.settings.patchSettingsPatch
import app.laftel.patches.misc.settings.registerAppliedPatch
import app.laftel.patches.shared.Constants.COMPATIBILITY_LAFTEL
import app.laftel.patches.shared.misc.player.playerOverlayPatch
import app.morphe.patcher.patch.patch

/** Must match SubtitleButton.PATCH_NAME in the extension, which shows the button only when applied. */
private const val SUBTITLE_PATCH_NAME = "Subtitle button"

@Suppress("unused")
val subtitleButtonPatch = patch(
    name = SUBTITLE_PATCH_NAME,
    description = "Adds a subtitle on/off button at the top right of the full screen player, left of the top bar icons (lock, or cast when shown), for episodes with subtitles. " +
        "It picks \"off\" or the previous subtitle in the app's own subtitle menu. It can be turned off in Patch settings. " +
        "Also disables CodePush over-the-air updates so the patch settings row stays in use.",
    // Off by default: draws over the app's own player controls and taps its menu for you.
    default = false,
) {
    compatibleWith(COMPATIBILITY_LAFTEL)
    dependsOn(playerOverlayPatch, patchSettingsPatch)

    execute {
        registerAppliedPatch(SUBTITLE_PATCH_NAME)
    }
}
