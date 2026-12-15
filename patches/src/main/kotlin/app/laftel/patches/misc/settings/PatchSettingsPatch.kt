package app.laftel.patches.misc.settings

import app.laftel.patches.misc.codepush.codePushPinPatch
import app.laftel.patches.shared.Constants.COMPATIBILITY_LAFTEL
import app.laftel.patches.shared.misc.bundle.SMALI_NEWLINE
import app.laftel.patches.shared.misc.bundle.readHermesBundle
import app.laftel.patches.shared.misc.bundle.requireUniquePatterns
import app.laftel.patches.shared.misc.extension.sharedExtensionPatch
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.all.misc.hermes.hermesPatch

private const val EXTENSION_CLASS = "Lapp/laftel/extension/settings/PatchSettings;"

/**
 * versionName -> same-length edits of assets/index.android.bundle that turn the
 * "오픈소스 라이센스" row of Laftel's settings screen (SettingMenu) into "패치 설정".
 *
 * The row's onPress becomes `Linking.openURL.bind(Linking, "NOTICE")`: RN's Linking (metro module
 * 454) calls the IntentAndroid TurboModule with exactly one argument, so the Pressable event is
 * dropped. IntentModule.openURL is hooked below to open the native patch settings screen for
 * "NOTICE". The license page moves into the patch settings screen.
 *
 * Re-derive for every release: module id, string ids and cache slots are build-specific.
 * Evidence: docs/analysis/findings/2026-12-15-patch-settings.md.
 */
private val SETTINGS_ROW_PATTERNS: Map<String, Set<Pair<String, String>>> = mapOf(
    "3.124.0" to setOf(
        // SettingMenu (function #26140) @42..@88, abs 0x7914bb: useClearCache() + useCallback(navigate
        // "WebSoftwareLicense") -> LoadConstInt r6,454; Call2 r6,r4(require),r1,r6; GetByIdShort r6,"default";
        // GetById r7,"openURL"; GetByIdShort r5,r7,"bind"; LoadConstString r8,"NOTICE";
        // Call3 r18,r5,r7,r6,r8; filler on dead r9.
        "5E 06 03 07 6E 06 04 01 06 45 06 06 01 87 B5 6C 06 06 01 3B 06 0A 02 44 07 06 02 F4 08 06 01 00 " +
            "5A 06 05 00 84 05 0F 9F 96 6F 12 07 01 05 06" to
            "8C 06 C6 01 00 00 6E 06 04 01 06 44 06 06 0E 64 45 07 06 01 C8 73 44 05 07 02 48 90 08 6A 7A " +
            "6F 12 05 07 06 08 10 09 09 10 09 09 93 09 93 09",
        // String table entries s24284..s24286 @0xd0780: length of s24285 9 -> 5.
        "71 D6 49 05 85 D6 49 09 A5 D6 49 0A" to
            "71 D6 49 05 85 D6 49 05 A5 D6 49 0A",
        // s24285 storage @0x33f9a2 (UTF-16LE): "오픈소스 라이센스" -> "패치 설정" + unused tail.
        // The last code unit is shared with s24286 and must stay.
        "24 C6 08 D5 8C C1 A4 C2 20 00 7C B7 74 C7 3C C1 A4 C2" to
            "28 D3 58 CE 20 00 24 C1 15 C8 7C B7 74 C7 3C C1 A4 C2",
    ),
)

private val settingsRowHermesPatch = hermesPatch {
    val version = packageMetadata.versionName
    val patterns = SETTINGS_ROW_PATTERNS[version]
        ?: throw PatchException("No settings row bundle patterns for version $version")
    requireUniquePatterns(readHermesBundle(), patterns, "Patch settings row")
    patterns
}

/** User-facing patch names, filled during execute and written into the extension in finalize. */
private val appliedPatchNames = linkedSetOf<String>()

/** Lists [name] on the patch settings screen. Call from the execute block of a user-facing patch. */
internal fun registerAppliedPatch(name: String) {
    appliedPatchNames.add(name)
}

/**
 * Internal patch: adds the "패치 설정" row to Laftel's settings and the native patch settings
 * screen it opens. Patches with runtime switches depend on this so the switches are reachable.
 */
internal val patchSettingsPatch = patch {
    dependsOn(sharedExtensionPatch, codePushPinPatch, settingsRowHermesPatch)

    execute {
        // Dependents register their names after this (dependencies execute first).
        appliedPatchNames.clear()

        // Instance method: p0 = IntentModule, p1 = url, p2 = promise.
        IntentModuleOpenUrlFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->isEntryUrl(Ljava/lang/String;)Z
                move-result t0
                if-eqz t0, :original
                invoke-virtual/range { p0 .. p0 }, Lcom/facebook/react/bridge/BaseJavaModule;->getReactApplicationContext()Lcom/facebook/react/bridge/ReactApplicationContext;
                move-result-object t0
                invoke-virtual { t0 }, Lcom/facebook/react/bridge/ReactContext;->getCurrentActivity()Landroid/app/Activity;
                move-result-object t0
                invoke-static { t0 }, $EXTENSION_CLASS->open(Landroid/app/Activity;)V
                sget-object t0, Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;
                invoke-interface { p2, t0 }, Lcom/facebook/react/bridge/Promise;->resolve(Ljava/lang/Object;)V
                return-void
                :original
                nop
            """,
        )
    }

    finalize {
        AppliedPatchesStubFingerprint.method.returnEarly(appliedPatchNames.joinToString(SMALI_NEWLINE))
    }
}

@Suppress("unused")
val patchSettingsScreenPatch = patch(
    name = "Patch settings",
    description = "Replaces the open source licenses row in Settings with a patch settings screen " +
        "that shows the applied patches and switches for patch features. " +
        "Also disables CodePush over-the-air updates so the patched settings row stays in use.",
    // Side effect: no CodePush OTA updates. Patches with switches add this screen themselves.
    default = false,
) {
    compatibleWith(COMPATIBILITY_LAFTEL)
    dependsOn(patchSettingsPatch)

    execute {
        registerAppliedPatch("Patch settings")
    }
}
