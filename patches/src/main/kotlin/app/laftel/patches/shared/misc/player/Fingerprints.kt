package app.laftel.patches.shared.misc.player

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import com.android.tools.smali.dexlib2.Opcode

/** First-party Expo view of the episode player (not obfuscated). */
internal const val LAFTEL_PLAYER_VIEW = "Lnet/laftel/player/LaftelPlayerView;"

/** `LaftelPlayerView(Context, AppContext)`: the view's only constructor. */
internal object LaftelPlayerViewConstructorFingerprint : Fingerprint(
    definingClass = LAFTEL_PLAYER_VIEW,
    name = "<init>",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Lexpo/modules/kotlin/AppContext;"),
)

/**
 * `LaftelPlayerView.seekTo(positionMs: Double)`: the seek that JS `ref.seekTo(ms)` reaches.
 * Kotlin `internal`, hence the module suffix in the name.
 */
internal object LaftelPlayerViewSeekToFingerprint : Fingerprint(
    definingClass = LAFTEL_PLAYER_VIEW,
    name = "seekTo\$laftel_team_laftel_player_release",
    returnType = "V",
    parameters = listOf("D"),
)

/**
 * `LaftelPlayerView.emitProgress()`: sends `{position, duration, buffered}` to JS.
 *
 * ```
 * long duration = ((ExoPlayerImpl) player).getDuration();
 * ...
 * long position = Math.max(0, ((ExoPlayerImpl) player).<getCurrentPosition>());
 * ```
 * The Media3 player classes and most of their methods are obfuscated, so the patch copies the
 * player field read, the cast and the two calls from here instead of naming them.
 */
internal object LaftelPlayerViewEmitProgressFingerprint : Fingerprint(
    definingClass = LAFTEL_PLAYER_VIEW,
    name = "emitProgress",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // 0: duration (the name survives R8 in this build).
        methodCall(name = "getDuration", returnType = "J", parameters = listOf()),
        // 1..5: player field, cast, current position, Math.max(0, position).
        fieldAccess(
            definingClass = LAFTEL_PLAYER_VIEW,
            name = "player",
            type = "Landroidx/media3/exoplayer/ExoPlayer;",
            opcode = Opcode.IGET_OBJECT,
        ),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
        methodCall(returnType = "J", parameters = listOf(), location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
        methodCall(definingClass = "Ljava/lang/Math;", name = "max", location = MatchAfterImmediately()),
    ),
)
