package app.laftel.patches.layout.loop

import app.laftel.patches.misc.settings.patchSettingsPatch
import app.laftel.patches.misc.settings.registerAppliedPatch
import app.laftel.patches.shared.Constants.COMPATIBILITY_LAFTEL
import app.laftel.patches.shared.misc.bundle.registerRuntimeBundleEdits
import app.laftel.patches.shared.misc.bundle.runtimeBundlePatch
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch

/**
 * versionName -> (pattern hex -> same-length replacement hex) for assets/index.android.bundle.
 *
 * Loop (루프, internally "shorts") is gated in JS by `useShortsAccess().isAllowed`, the app's own
 * age gate (profiles under 15 never see Loop). Forcing it to false removes every Loop surface the
 * app already knows how to hide: bottom tab button (BottomTabBar filters route "ShortsStack"),
 * home collection, search collection, the "루프" row in MY > 나의 보관함, the Loop tab on the
 * title page, and MyShortsScreen. `isDenied` keeps its real value, so the age-gate modal never shows.
 *
 * The two deep links that open Loop screens are removed from the linking config, so shared
 * `.../shorts/...` and `.../inventory/shorts` links no longer open them. The navigator route stays
 * registered, so in-app navigation to it cannot crash.
 *
 * Not touched: 신작톡 moment clips (separate /api/moments/ API, the shared LaftelClip player and
 * the clip-playback module do not read `isAllowed`).
 *
 * Re-derive for every release (docs/react-native-hermes.md section 5.5); 3.123.0 has a different shape.
 * Evidence: docs/analysis/findings/2026-12-15-hide-loop.md.
 */
private val HIDE_LOOP_PATTERNS: Map<String, Set<Pair<String, String>>> = mapOf(
    "3.124.0" to setOf(
        // Function<useShortsAccess> @0x73d0dc: StrictEq r0, r5, r4 -> LoadConstFalse r0 x2 (isAllowed = false).
        "02 03 D1 14 00 00 FB BC 01 00 52 03 05 00 17 00 05 04 52 03 00 01" to
            "02 03 D1 14 00 00 FB BC 01 00 52 03 05 00 96 00 96 00 52 03 00 01",
        // deepLinkConfig @0x4d819d: DefineOwnByVal r9, r12, r14, 1 -> Mov r9, r9; Jmp +2
        // (drops StackScreen.Shorts: "shorts/:shortsId?").
        "52 10 12 02 5C 0F 10 11 01 52 0C 0F 01 5C 09 0C 0E 01 52 07 09 00" to
            "52 10 12 02 5C 0F 10 11 01 52 0C 0F 01 10 09 09 AE 02 52 07 09 00",
        // deepLinkConfig @0x4d7d66: DefineOwnByVal r6, r7, r8, 1 -> Mov r6, r6; Jmp +2
        // (drops Screen.MyShorts: "inventory/shorts").
        "02 07 79 05 00 00 1B 87 02 00 5C 06 07 08 01" to
            "02 07 79 05 00 00 1B 87 02 00 10 06 06 AE 02",
    ),
)

/** Patch settings key of the switch (PatchSettings.Toggle "hide_loop" in the extension). */
private const val HIDE_LOOP_SETTING = "hide_loop"

@Suppress("unused")
val hideLoopPatch = patch(
    name = "Hide Loop",
    description = "Removes the Loop (short clips) tab, home and search collections, " +
        "the Loop row in My library and Loop deep links. Can be turned off in Patch settings. " +
        "Also disables CodePush over-the-air updates so the edited bundle stays in use.",
    // Off by default: app-wide side effect (no OTA updates).
    default = false,
) {
    compatibleWith(COMPATIBILITY_LAFTEL)
    dependsOn(runtimeBundlePatch, patchSettingsPatch)

    execute {
        val version = packageMetadata.versionName
        val patterns = HIDE_LOOP_PATTERNS[version]
            ?: throw PatchException("No Hide Loop bundle patterns for version $version")
        // Applied by the app at start-up while the switch is on; the embedded bundle stays as is.
        registerRuntimeBundleEdits(HIDE_LOOP_SETTING, patterns)
        registerAppliedPatch("Hide Loop")
    }
}
