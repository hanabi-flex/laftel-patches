package app.laftel.patches.interaction.moment

import app.laftel.patches.misc.settings.patchSettingsPatch
import app.laftel.patches.misc.settings.registerAppliedPatch
import app.laftel.patches.shared.Constants.COMPATIBILITY_LAFTEL
import app.laftel.patches.shared.misc.extension.sharedExtensionPatch
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode

/** Must match MomentTrim.PATCH_NAME in the extension, which shows the buttons only when applied. */
private const val PATCH_NAME = "Moment trim buttons"

private const val EXTENSION_CLASS = "Lapp/laftel/extension/moment/MomentTrim;"

/**
 * The moment editor keeps its start and end only in JS (Reanimated shared values), so the
 * buttons drag the app's own trim handles with synthetic touches and check the result in the
 * editor's duration chip. The extension watches windows in which a clip view was created.
 * Evidence: docs/analysis/findings/2026-12-16-moment-trim-and-portrait-seek.md.
 */
@Suppress("unused")
val momentTrimButtonsPatch = patch(
    name = PATCH_NAME,
    description = "Adds buttons to the moment editor that move the start or end of the clip by 1 second, " +
        "and a switch that pauses the timeline's edge auto-scroll while dragging a handle. " +
        "Experimental: they drag the app's own handles, so they may miss now and then. " +
        "Also disables CodePush over-the-air updates so the patch settings row stays in use.",
    // Off by default: experimental, works by injecting touches.
    default = false,
) {
    compatibleWith(COMPATIBILITY_LAFTEL)
    dependsOn(sharedExtensionPatch, patchSettingsPatch)

    execute {
        registerAppliedPatch(PATCH_NAME)

        LaftelClipViewConstructorFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(opcode(Opcode.RETURN_VOID)).forEach { index ->
                addInstruction(
                    index,
                    "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onClipViewCreated(Ljava/lang/Object;)V",
                )
            }
        }
    }
}
