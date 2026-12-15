package app.laftel.patches.interaction.speed

import app.laftel.patches.misc.settings.patchSettingsPatch
import app.laftel.patches.misc.settings.registerAppliedPatch
import app.laftel.patches.shared.Constants.COMPATIBILITY_LAFTEL
import app.laftel.patches.shared.misc.bundle.registerRuntimeBundleEdits
import app.laftel.patches.shared.misc.bundle.runtimeBundlePatch
import app.laftel.patches.shared.misc.extension.sharedExtensionPatch
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/laftel/extension/player/SpeedBoost;"

/**
 * Hold-to-speed-up gesture of the episode player (`useSpeedBoostGesture`, module `useVideoGestures`):
 * `Gesture.LongPress().minDuration(<env 4>)`, and on start `setRate({rate: <env 5>})` while the
 * episode allows speed control and the video is playing. The module factory stores the constants:
 * `LoadConstInt r0, 500; StoreNPToEnvironment r3, 4, r0; LoadConstUInt8 r0, 2;
 * StoreNPToEnvironment r3, 5, r0`. The extension (SpeedBoost) rewrites the int32 duration
 * (offset 2) or the uint8 rate (offset 12).
 *
 * [label]: storage of the "2배" indicator string (UTF-16, code units at offset 2..5), with the
 * preceding code unit of the previous string for uniqueness. The Loop (shorts) indicator shows
 * the same string; its own boost (SHORTS_BOOST_SPEED) is not changed.
 *
 * Re-derive for every release. Evidence: docs/analysis/findings/2026-12-15-playback-speed.md.
 */
private class BoostData(val window: String, val label: String)

private val BOOST_DATA: Map<String, BoostData> = mapOf(
    "3.124.0" to BoostData(
        // Module factory hasm 579784, abs 0x5254fc.
        window = "8C 00 F4 01 00 00 39 03 04 00 8B 00 02 39 03 05 00",
        // String s22931 "2배" at abs 0x32288e.
        label = "2E 00 32 00 30 BC 32 00 84 BD",
    ),
)

/** Patch settings key and runtime bundle group (SpeedBoost.GROUP in the extension). */
private const val SPEED_BOOST_SETTING = "speed_boost"

@Suppress("unused")
val longPressSpeedPatch = patch(
    name = "Long press speed",
    description = "Lets you change the speed of the video player's press-and-hold speed-up, " +
        "or turn it off, in Patch settings. Episodes that do not allow speed control are not affected. " +
        "Also disables CodePush over-the-air updates so the edited bundle stays in use.",
    // Off by default: app-wide side effect (no OTA updates).
    default = false,
) {
    compatibleWith(COMPATIBILITY_LAFTEL)
    dependsOn(sharedExtensionPatch, runtimeBundlePatch, patchSettingsPatch)

    execute {
        val version = packageMetadata.versionName
        val data = BOOST_DATA[version]
            ?: throw PatchException("No Long press speed bundle data for version $version")

        // Replacements here are the app's own bytes; the extension writes the saved value at start-up.
        registerRuntimeBundleEdits(SPEED_BOOST_SETTING, setOf(data.window to data.window), "window:2,12")
        registerRuntimeBundleEdits(SPEED_BOOST_SETTING, setOf(data.label to data.label), "label:2")

        // A fractional boost reaches the player as a sentinel rate; map it back before it is applied.
        PlaybackConfigGetPlaybackRateFingerprint.let {
            val returnIndex = it.instructionMatches.last().index
            val register = it.method.getInstruction<OneRegisterInstruction>(returnIndex).registerA
            it.method.addInstructions(
                returnIndex,
                """
                    invoke-static/range { v$register .. v${register + 1} }, $EXTENSION_CLASS->remapRate(D)D
                    move-result-wide v$register
                """,
            )
        }

        registerAppliedPatch("Long press speed")
    }
}
