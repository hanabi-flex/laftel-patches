# 패치 설정 화면 + 런타임 번들 토글 (3.124.0)

- 날짜: 2026-12-15
- 대상: 라프텔 3.124.0 (4194491)
- 관련 패치: `Patch settings`(`misc/settings/`), `Hide Loop`(`layout/loop/`), 내부 `runtimeBundlePatch`(`shared/misc/bundle/`)

## 1. 목표

- 라프텔 설정 화면에 "패치 설정" 항목을 넣고, 패치 정보와 기능 스위치가 있는 화면을 엽니다.
- Hide Loop을 APK를 다시 패치하지 않고 켜고 끌 수 있게 합니다.
- 화면을 나갈 때 변경 사항이 있으면 재시작 여부를 묻습니다.

## 2. 설정 화면 진입점 (Hermes 정적 편집)

설정 화면은 전부 JS입니다. MY 탭 톱니바퀴가 `navigate("SettingScreen")`을 부릅니다 (bundle.hasm 1765264).
목록은 `NCFunction<SettingMenu>`이 만듭니다 (함수 #26140, abs 0x791491, 761 B, hasm 1275242). 각 줄은 `MenuItem {text, onPress}`이고, 숨은 개발자 메뉴는 없습니다.

"오픈소스 라이센스" 줄을 "패치 설정"으로 바꿉니다. 세 곳을 같은 길이로 고치며, 각 패턴은 번들에서 정확히 1회만 나옵니다.

| 위치 | 원본 | 변경 |
|---|---|---|
| SettingMenu @42..@88 (abs 0x7914bb, 47 B) | `useClearCache()`(결과 미사용) + `useCallback(() => navigate("WebSoftwareLicense"))` | `require(454).default` → `Linking.openURL.bind(Linking, "NOTICE")`를 r18에 넣음. 남는 바이트는 죽은 r9에 `Mov`/`LoadConstUndefined` |
| 문자열 테이블 s24285 항목 (abs 0xd0784) | 길이 9 | 길이 5 |
| s24285 저장소 (abs 0x33f9a2, UTF-16) | "오픈소스 라이센스" | "패치 설정" + 원래 꼬리. 마지막 "스"는 s24286 "스켈레톤 출처 배지"와 공유하므로 유지 |

근거와 설계 메모:

- **모듈 454 = RN `Linking`:**
  - 함수 461(hasm 343114)이 `exports.default = new Linking()`이고, `__d(..., 454, ...)`로 등록됩니다 (raw hasm 286976).
  - react-native 인덱스(모듈 8)의 `get Linking`이 dep[64] = 454를 씁니다.
  - Linking은 모듈 455/456 = `TurboModuleRegistry.get("IntentAndroid")`를 씁니다.
- **인자 개수:** `Linking.openURL(url)`은 `_validateURL` 뒤에 `NativeIntentAndroid.openURL(url)`을 인자 1개로 부릅니다 (hasm 728140-728154). 그래서 Pressable 이벤트 인자는 버려지고 TurboModule 인자 개수 검사도 통과합니다.
  - `nativeModuleProxy`로 접근하는 방식은 bridgeless에서 TurboModule이 없어 렌더마다 throw하므로 기각했습니다.
- **"NOTICE" 마커:** 기존 문자열 "NOTICE"(s31338)를 씁니다. 번들의 다른 사용처는 `.type` 비교뿐이라 URL로 쓰이지 않습니다.
- **캐시 슬롯:** SettingMenu의 read cache는 15칸입니다. 슬롯 1("useClearCache")과 슬롯 2("useCallback")는 이 창 안에서만 쓰여서 "openURL"과 "bind"에 재사용했습니다. 슬롯 14는 원래 "default"입니다.
- **훅 순서:** `useClearCache`/`useCallback`이 매 렌더마다 똑같이 빠지므로 일관적입니다. `useClearCache`에 렌더 부작용이 없다는 점은 추정입니다 (미검증).
- **알려진 부작용:** WebSoftwareLicense 화면 헤더도 같은 리터럴(s24285)을 써서 "패치 설정"으로 보입니다. 하지만 이 화면으로 가는 유일한 경로(클로저 #38559)가 이제 참조되지 않습니다. 딥링크 경로는 확인하지 않았습니다 (미검증).
- **사본 검증:** hermesc `-dump-bytecode`로 다시 덤프했고, 원본과 비교하면 SettingMenu 창과 s24285 줄만 다릅니다. hermes.py 검사(길이, footer 등)를 모두 통과했습니다.

## 3. 네이티브 훅

- **`IntentModule.openURL(String, Promise)` index 0** (`Lcom/facebook/react/modules/intent/IntentModule;`, jadx IntentModule.java:214):
  - `PatchSettings.isEntryUrl(url)`이 참이면 Activity를 구해 `PatchSettings.open(Activity)`를 부르고, `promise.resolve(Boolean.TRUE)` 뒤 `return-void`합니다.
  - Activity는 `BaseJavaModule.getReactApplicationContext()` → `ReactContext.getCurrentActivity()`로 얻습니다.
  - 이 훅은 네이티브 모듈 스레드에서 실행되므로 UI 작업은 메인 스레드로 넘깁니다.
- **`ExpoReactHostFactory$ExpoReactHostDelegate.getJsBundleLoader()` index 0:**
  - `RuntimeBundle.getPatchedBundlePath()`가 경로를 돌려주면 `JSBundleLoader.createFileLoader(path, "assets://index.android.bundle", true)`를 반환합니다 (정적 메서드가 dex에 있음을 확인했습니다).
  - source URL을 `assets://`로 두어야 JS의 번들 이미지 해석이 원래대로 됩니다. 인자 1개짜리 `createFileLoader`는 source URL이 파일 경로가 되어 이미지가 깨집니다.

## 4. 런타임 번들 (Hide Loop 토글)

- APK의 `assets/index.android.bundle`에는 Hide Loop 편집을 넣지 않습니다. 설정 줄 편집만 정적으로 들어갑니다.
- 패치 시점(`registerRuntimeBundleEdits`):
  - Hide Loop 패턴 3개의 오프셋을 찾습니다. 각 패턴이 1회만 나오는지, 다른 편집과 겹치지 않는지 확인합니다.
  - 결과를 `RuntimeBundle.getSpec()` stub에 `returnEarly`로 굽습니다. 형식은 `group|offset|원본hex|교체hex`, 한 줄에 하나입니다.
  - smali 리터럴이므로 줄바꿈은 `\n` 이스케이프로 씁니다.
- 앱 시작 시(`RuntimeBundle.prepare`):
  - SharedPreferences `laftel_patches`의 `toggle.hide_loop`(기본 ON)가 켜져 있으면 패치된 사본을 만듭니다. 위치는 `noBackupFilesDir/laftel-patches/bundle-<key>.hbc`입니다.
  - 사본을 만들 때:
    - 원본 바이트를 확인한 뒤 씁니다.
    - SHA-1 footer를 다시 계산합니다.
    - 임시 파일에 쓰고 fsync한 다음 rename합니다. mmap 중일 수 있는 파일은 다시 쓰지 않습니다.
  - 캐시 키는 spec, 켜진 그룹, asset footer와 길이, versionCode, lastUpdateTime의 SHA-1입니다. 캐시 사본이 있어도 교체 바이트를 매번 다시 확인합니다.
  - 오류가 나거나 토글이 모두 꺼져 있으면 null을 반환해 내장 번들로 실행하고, 남은 사본(약 13 MB)을 지웁니다.
  - 크래시 가드:
    - 패치된 사본으로 시작할 때마다 카운터를 1 올리고, 첫 Activity resume 뒤 3초가 지나면 0으로 되돌립니다.
    - 연속 3회 그 지점에 닿지 못하면 다음 시작 한 번만 내장 번들로 실행하고 카운터를 0으로 되돌립니다. 그다음 시작에서 다시 시도합니다.
    - 첫 구현은 가드가 영구히 걸렸습니다(10초 안에 앱을 세 번 닫기만 해도 해당). patch-reviewer가 지적해 고쳤습니다.
- CodePush 고정(`codePushPinPatch`)은 그대로 유지합니다. OTA 번들이 들어오면 오프셋이 무효가 되기 때문입니다.
- 에뮬레이터 측정: 첫 시작에 `Built patched bundle ... in 136 ms`, 이후 시작에는 캐시를 씁니다.

## 5. 화면 (확장, 네이티브 Dialog)

- MainActivity 위에 전체 화면 `android.app.Dialog`를 띄웁니다. 매니페스트는 바꾸지 않습니다.
- edge-to-edge이며, 시스템 바 inset은 패딩으로 처리합니다.
- 테마:
  - 앱의 테마 선택은 MMKV("COLOR_SCHEME")에 있어서 읽지 않습니다.
  - 대신 현재 상태 바 아이콘 스타일로 라이트/다크를 판단합니다. 판단할 수 없으면 시스템 uiMode를 씁니다.
- 폰트는 `res/font/pretendard_{regular,bold}`를 `getIdentifier`로 찾습니다 (API 26+).
- 나가기 동작:
  - 이번 방문의 시작 값과 현재 값이 다르면 "앱을 다시 시작할까요?"를 띄웁니다.
  - "지금 재시작"은 CodePush `restartApp`과 같은 방식입니다: launch intent + NEW_TASK|CLEAR_TASK|CLEAR_TOP, `finishAffinity`, `exit(0)`.
- 오픈소스 라이선스 링크(`POLICY_SOFTEWARE_LICENSE_LINK`, s5867)는 화면의 "정보" 섹션으로 옮겼습니다.

## 6. 버전 변경 시 다시 도출할 것

- SettingMenu 창 바이트, 모듈 id 454, 문자열 id(s24285, s31338, "openURL" 29640, "bind" 72, "default" 100), 캐시 슬롯
- Hide Loop 패턴 3개 (`hide-loop.md`)

## 7. 기기 검증 (2026-12-15, Codex CLI gpt-6.1-terra로 수행)

- **환경:** AVD sdk_gphone64_x86_64, Android 16 / API 36. 로그인된 상태에서 테스트했습니다. 에뮬레이터용 사본(extractNativeLibs=true, 임시 키 서명)을 `adb install -r`로 설치해 데이터를 유지했습니다.
- **1차 (리뷰 수정 전 빌드): PASS 11 / NOT TESTED 1**
  - 설정의 "패치 설정" 줄과 화면 내용(버전, 적용된 패치 2개, 안내)이 정상입니다.
  - 뒤로 가기: 시스템 뒤로와 헤더 화살표 모두 동작합니다.
  - 팝업: 변경하지 않았거나 토글을 원래대로 되돌린 경우에는 뜨지 않습니다. 변경했으면 "앱을 다시 시작할까요?"가 뜹니다.
  - "나중에": 같은 pid가 유지되고 루프는 계속 숨겨져 있습니다. 다시 열면 보라색 안내가 보입니다.
  - OFF로 콜드 스타트하면 루프 탭이 보이고 `No runtime bundle edits enabled` 로그가 남습니다.
  - "지금 재시작"하면 새 pid로 뜨고 `Using cached patched bundle`, `Loading patched bundle with [hide_loop]` 로그가 남으며 루프 탭이 없습니다.
  - 다크 테마가 정상이며, 원래 테마 설정으로 되돌렸습니다.
  - 회귀: 문제 해결, 버전 정보, 홈 스크롤이 정상입니다. FATAL, VerifyError, ReactNativeJS 오류는 0건입니다.
- **2차 (리뷰 수정 후 빌드): PASS 5 / NOT TESTED 1**
  - 정상 시작 4회 모두 패치 번들로 시작했고, 가드에 걸리지 않았습니다.
  - 1초 만에 종료하기를 3회 반복하자 다음 시작 한 번만 원본 번들로 떴습니다(루프 탭 보임, 화면에 재시도 안내 표시). 그다음 시작에서 다시 패치 번들로 떴습니다.
  - 토글을 바꿨다가 되돌리고 나가면 팝업이 뜨지 않습니다. 헤더 뒤로 가기도 정상입니다.
- **라이선스 링크:**
  - Chrome이 열리고 `ActivityTaskManager START dat=https://policy.laftel.net/...`가 남았습니다. 시스템이 경로를 줄여 기록하므로 전체 URL은 로그로 확인할 수 없습니다.
  - 대신 패치된 APK의 확장 dex(classes5.dex)에 `https://policy.laftel.net/software-license/` 문자열이 있음을 확인했습니다.
- **미검증:**
  - 실제 기기(arm64)에서는 테스트하지 않았습니다.
  - 진행 중인 다운로드가 있을 때 재시작하는 경우를 테스트하지 않았습니다.
  - WebSoftwareLicense 화면으로 가는 딥링크 경로를 확인하지 않았습니다.
