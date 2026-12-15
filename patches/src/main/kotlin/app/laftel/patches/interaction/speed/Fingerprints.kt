package app.laftel.patches.interaction.speed

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.opcode
import com.android.tools.smali.dexlib2.Opcode

/**
 * `PlaybackConfig.getPlaybackRate()`: first-party player record (JS prop `playbackConfig`).
 * Its only caller is `LaftelPlayerView.setPlaybackConfig`, which sets the player speed from it
 * (clamped to 0.25..4). Kotlin also generates `component3()` with the same body, hence the name.
 */
internal object PlaybackConfigGetPlaybackRateFingerprint : Fingerprint(
    definingClass = "Lnet/laftel/player/PlaybackConfig;",
    name = "getPlaybackRate",
    returnType = "D",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            definingClass = "Lnet/laftel/player/PlaybackConfig;",
            name = "playbackRate",
            type = "D",
            opcode = Opcode.IGET_WIDE,
        ),
        opcode(Opcode.RETURN_WIDE, location = MatchAfterImmediately()),
    ),
)
