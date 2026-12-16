package app.laftel.patches.shared.misc.moment

import app.morphe.patcher.Fingerprint

/** First-party Expo view of short clips (moment editor preview, feed, loop). Not obfuscated. */
internal const val LAFTEL_CLIP_VIEW = "Lnet/laftel/player/LaftelClipView;"

/** `LaftelClipView(Context, AppContext)`: the view's only constructor. */
internal object LaftelClipViewConstructorFingerprint : Fingerprint(
    definingClass = LAFTEL_CLIP_VIEW,
    name = "<init>",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Lexpo/modules/kotlin/AppContext;"),
)
