package app.laftel.patches.interaction.moment

import app.laftel.patches.misc.settings.patchSettingsPatch
import app.laftel.patches.misc.settings.registerAppliedPatch
import app.laftel.patches.shared.Constants.COMPATIBILITY_LAFTEL
import app.laftel.patches.shared.misc.moment.momentEditorHookPatch
import app.morphe.patcher.patch.patch

/** Must match MomentTrim.PATCH_NAME in the extension, which shows the buttons only when applied. */
private const val PATCH_NAME = "Moment trim buttons"

/**
 * The moment editor keeps its start and end only in JS (Reanimated shared values), so the
 * buttons drag the app's own trim handles with synthetic touches and check the result in the
 * editor's duration chip. The extension watches windows in which a clip view was created.
 * Evidence: docs/analysis/findings/2026-12-16-moment-trim-and-portrait-seek.md.
 */
@Suppress("unused")
val momentTrimButtonsPatch = patch(
    name = PATCH_NAME,
    description = "모먼트 만들기 화면에 구간의 시작과 끝을 1초씩 옮기는 버튼과, " +
        "손잡이를 드래그하는 동안 타임라인 가장자리 자동 스크롤을 멈추는 스위치를 추가합니다. " +
        "실험적 기능입니다. 라프텔의 손잡이를 대신 끌어 주는 방식이라 가끔 빗나갈 수 있습니다. " +
        "패치 설정 항목이 덮어쓰이지 않도록 라프텔 앱 내부 업데이트(CodePush)를 끕니다. Play 스토어 업데이트와는 관계없습니다.",
    // Off by default: experimental, works by injecting touches.
    default = false,
) {
    compatibleWith(COMPATIBILITY_LAFTEL)
    dependsOn(momentEditorHookPatch, patchSettingsPatch)

    execute {
        registerAppliedPatch(PATCH_NAME)
    }
}
