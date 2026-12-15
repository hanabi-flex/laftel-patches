package app.laftel.patches.layout.librarytab

import app.laftel.patches.layout.loop.hideLoopPatch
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
 * 3.124.0 merged the separate 보관함 (library) bottom tab of 3.123.0 into MY. The old library
 * screens were deleted from the bundle, so the tab cannot come back as it was. Instead the Loop
 * tab slot (route "ShortsStack", hidden by Hide Loop) becomes a 보관함 tab that shows
 * MyHistoryScreen (시청 기록), the screen closest to the old tab's first page (최근 본).
 *
 * The route keeps its name "ShortsStack", so every place that compares the route name to it
 * is changed to compare with a string that is never a route name ("inbox", s18704).
 *
 * Re-derive for every release: module ids, string ids and literal buffer offsets are
 * build-specific. Evidence: docs/analysis/findings/2026-12-15-inventory-tab.md.
 */
private val LIBRARY_TAB_PATTERNS: Map<String, Set<Pair<String, String>>> = mapOf(
    "3.124.0" to setOf(
        // HackedBottomTabNavigator module factory @153..@167 (abs 0x532f18): env7 =
        // interop(require(deps[4])) (the Loop stack) -> LoadConstInt r6, 4364; Call2 r6, r5(require),
        // r0, r6; Mov r6, r6. Module 4364 is MyHistoryScreen (an ES module, default export = the
        // screen), so the navigator's `env7.default` is MyHistoryScreen without the interop call.
        "37 01 06 06 5E 06 04 04 6E 06 05 00 06 6E 06 07 00 06 37 01 07 06" to
            "37 01 06 06 8C 06 0C 11 00 00 6E 06 05 00 06 10 06 06 37 01 07 06",
        // BottomTabBar label/icon map, literal buffer (2305, 192787) @0x373ef7:
        // {name: "루프" s23960, icon: "shorts" i26812} -> {name: "보관함" s23303, icon: "inbox" s18704}.
        "52 76 5D 6B 6E 52 98 5D BC 68 52 9C 58 83 02" to
            "52 76 5D 6B 6E 52 07 5B 10 49 52 9C 58 83 02",
        // BottomTabBar route filter `route.name !== "ShortsStack" || isAllowed` @0xa1e885:
        // LoadConstString r0, "ShortsStack" -> "inbox", so the tab is always shown.
        "90 00 1B 72 19 00 01 00 B0 0A 00" to
            "90 00 10 49 19 00 01 00 B0 0A 00",
        // ShortsThemedTabBar @0x7ed30f: dark tab bar while the focused tab is "ShortsStack" with no
        // nested routes (always true for a plain screen) -> compare with "inbox": never dark.
        "90 0B 1B 72 17 09 0C 0B B2" to
            "90 0B 10 49 17 09 0C 0B B2",
        // Tab item @0x948dec: Loop badge when route.name === "ShortsStack" -> compare with "inbox".
        "90 06 1B 72 94 05 D6 40 01 00 00 07 06" to
            "90 06 10 49 94 05 D6 40 01 00 00 07 06",
    ),
)

/** Patch settings key of the switch (PatchSettings.Toggle "library_tab" in the extension). */
private const val LIBRARY_TAB_SETTING = "library_tab"

@Suppress("unused")
val libraryTabPatch = patch(
    name = "Library tab",
    description = "Turns the Loop tab into a separate library (보관함) tab that opens the watch history. " +
        "Works together with Hide Loop. Can be turned off in Patch settings. " +
        "Also disables CodePush over-the-air updates so the edited bundle stays in use.",
    // Off by default: changes the bottom tabs and needs Hide Loop.
    default = false,
) {
    compatibleWith(COMPATIBILITY_LAFTEL)
    // The library tab takes the Loop tab slot, so Loop must be hidden everywhere else.
    dependsOn(runtimeBundlePatch, patchSettingsPatch, hideLoopPatch)

    execute {
        val version = packageMetadata.versionName
        val patterns = LIBRARY_TAB_PATTERNS[version]
            ?: throw PatchException("No Library tab bundle patterns for version $version")
        // Applied by the app at start-up while the switch (and Hide Loop's switch) is on.
        registerRuntimeBundleEdits(LIBRARY_TAB_SETTING, patterns)
        registerAppliedPatch("Library tab")
    }
}
