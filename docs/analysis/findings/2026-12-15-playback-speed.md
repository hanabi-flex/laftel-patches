# 재생 속도 목록과 길게 눌러 배속 (3.124.0)

- 날짜: 2026-12-15
- 대상: 라프텔 3.124.0 (4194491)
- 관련 패치: `Playback speeds`, `Long press speed` (`interaction/speed/`)
- 가능성 검토: [2026-12-15-player-controls-feasibility.md](2026-12-15-player-controls-feasibility.md) 항목 3, 4, 5

## 1. 범위 (AGENTS.md §8.1)

- 재생 속도 변경과 길게 눌러 배속은 에피소드 정책의 권한 플래그로 막혀 있습니다. 권한이 없으면 JS가 1배속을 보내고 업셀 모달을 띄웁니다.
- 이 패치는 **그 검사를 건드리지 않습니다.**
  - 바꾸는 것은 앱이 보여 주는 목록의 값, 길게 누를 때 앱이 직접 요청하는 배속 값, 길게 누르는 시간뿐입니다.
  - 네이티브 훅(`remapRate`)은 JS가 보낸 센티널 값 200만 바꿉니다. JS는 권한이 있을 때만 센티널을 보냅니다. 권한이 없으면 `useAppliedPlaybackRate`가 1을 보냅니다.
- 게이트 위치는 이 문서에 적지 않습니다.

## 2. 재생 속도 목록 (`Playback speeds`)

### 2.1 위치

- `useVideoPlayerDrawerProps` 모듈 팩토리(bundle.hasm 577983): `NewArrayWithBuffer r1, 7, 7, 10441`. 결과는 `StoreToEnvironment r2, 4, r1`로 저장됩니다.
- 명령어 창: abs `0x523575`, `37 02 03 01 06 01 07 00 07 00 C9 28 37 02 04 01`. 번들에서 1회만 나옵니다.
  - 형식은 `NewArrayWithBuffer dst:u8, preallocSize:u16, numLiterals:u16, bufferIndex:u16`입니다(opcode 0x06).
  - 창 안 6~7번째 바이트가 크기, 8~9번째 바이트가 개수입니다.
- 리터럴 버퍼: abs `0x3476ad`, 52 B, `[0.5, 0.75, 1, 1.25, 1.5, 1.75, 2]`. 1회만 나옵니다.
  - 태그 형식: 상위 니블이 타입(3 = double 8 B, 7 = int32 4 B), 하위 니블이 개수(1~15)입니다.
- 목록에서 고른 값은 `setRate({rate, profileId})`를 거쳐 `rateAtom`과 `CompatStorage "profile_player_settings"`에 저장됩니다. JS에는 상한이 없습니다.
- 네이티브 `LaftelPlayerView.setPlaybackConfig`가 0.25~4.0으로 자릅니다(jadx `LaftelPlayerView.java:1586-1589`). 그래서 3배속도 그대로 적용됩니다.

### 2.2 리터럴 공유 (중요)

Hermes는 리터럴 버퍼의 바이트를 중복 제거해서 서로 겹쳐 씁니다. 가능성 검토 때의 분석 에이전트는 "겹치는 참조 없음"이라고 했지만 틀렸습니다.

| 버퍼 | 범위 | 겹치는 부분 |
|---|---|---|
| `NewArrayWithBuffer r6, 4, 4, 10428` (hasm 286991) | 10428..10444, `[5, 176, 450, 50]` | 마지막 int 50(`32 00 00 00`)이 속도 목록의 첫 4바이트(태그 0x32 + 0.5의 하위 3바이트)와 같습니다 |
| `NewObjectWithBuffer r6, 4766, 10488` (hasm 1131486) | 값 10488.., `[2, S22832, S38339]` | 첫 값 int 2(`71 02 00 00 00`)가 속도 목록의 마지막 5바이트입니다 |

- 확인 방법: 10380~10499 사이를 가리키는 `NewArrayWithBuffer`/`NewObjectWithBuffer` 피연산자를 모두 찾고, 각각을 디코드해 끝 오프셋을 구했습니다.
- 10445~10487은 속도 목록만 씁니다.
- 그래서 편집할 때 다음을 지킵니다.
  - 앞 4바이트(head)와 뒤 5바이트(tail)는 바꾸지 않습니다.
  - 첫 구간은 "double 2개"(태그 0x32)로 고정합니다. 0.25 단위 값은 double의 하위 바이트가 모두 0이라 head가 그대로 맞습니다.
  - 나머지는 둘 중 하나로 씁니다.
    - head와 tail 사이(43 B)에서 끝냅니다. 남는 바이트는 0으로 채웁니다.
    - 목록이 2배속으로 끝나면 tail의 int 2를 마지막 원소로 씁니다. 이때 앞부분은 정확히 tail 직전에서 끝나야 하므로, 정수를 double로 바꾸거나 구간을 쪼개 길이를 맞춥니다(완전 탐색).

### 2.3 넣을 수 있는 개수

| 목록 | 결과 |
|---|---|
| 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2 (원래) | 원본 바이트와 똑같이 인코딩됩니다 |
| 0.5, 1, 1.5, 2, 2.5, 3 | 들어갑니다 |
| 0.75, 1, 1.25, 1.5, 2, 3 | 들어갑니다 |
| 0.5, 0.75, 1, 1.25, 1.5, 2, 3 | 들어가지 않습니다 |
| 0.25 ~ 2 (8개) | 들어가지 않습니다 |

- 최대 **7개**입니다(가장 빠른 값이 2배속일 때). 3배속을 넣으면 보통 **6개**입니다.
- 1배속은 항상 넣습니다. 앱 기본값이 `atom(1)`이기 때문입니다.
- 위 결과는 `PlaybackSpeeds.encode`를 JVM에서 직접 돌려 확인했습니다.

## 3. 길게 눌러 배속 (`Long press speed`)

- `useSpeedBoostGesture`(hasm 1340232): `Gesture.LongPress().enabled(!locked).minDuration(<env 4>)`
  - 시작 조건 `canBoost`는 권한과 재생 중 여부입니다.
  - 시작하면 `setRate({rate: <env 5>})`, 끝나면 원래 값으로 되돌립니다.
- 상수 창: abs `0x5254fc`, `8C 00 F4 01 00 00 39 03 04 00 8B 00 02 39 03 05 00`. 1회만 나옵니다.
  - `LoadConstInt r0, 500`: int32가 창 오프셋 2에 있습니다.
  - `LoadConstUInt8 r0, 2`: u8이 창 오프셋 12에 있습니다.
- 설정별 동작:
  - **끄기**: 시간을 86,400,000 ms(하루)로 바꿉니다. 손을 떼면 LongPress가 실패로 끝나서 다른 제스처를 막지 않습니다.
  - **정수 배속**(1, 2, 3): u8 값을 그대로 씁니다.
  - **소수 배속**: `LoadConstDouble`은 10 B라 같은 길이로 넣을 수 없습니다. 그래서 센티널 200을 쓰고, `PlaybackConfig.getPlaybackRate()`의 반환값을 `SpeedBoost.remapRate`가 실제 배속으로 바꿉니다.
    - `getPlaybackRate`를 부르는 곳은 `setPlaybackConfig` 하나뿐입니다 (dexsearch callers).
    - 같은 본문의 `component3()`는 이름으로 구별합니다.
- **표시 문구 "2배"**(s22931, UTF-16 storage abs `0x32288e`, 다른 문자열과 저장소를 공유하지 않음):
  - 2배속이 아닌 값이면 "배속"으로 바꿉니다.
  - 루프(숏츠) 인디케이터도 같은 문자열을 씁니다. 숏츠 배속(`SHORTS_BOOST_SPEED = 2`)은 그대로이므로, 숫자를 넣으면 루프에서 틀린 값이 보입니다. 그래서 두 플레이어 모두에 맞는 일반 문구를 씁니다(Codex 리뷰 지적 반영).
- **저장된 센티널:** 길게 누르는 동안 앱의 `setRate`가 값을 프로필 설정에 저장합니다. 소수 배속을 쓰는 중에 앱이 강제 종료되면 다음 실행 때 센티널 200이 저장돼 있을 수 있습니다.
  - `remapRate`는 이 프로세스에서 실제 배속 뒤에 바로 이어서 온 센티널만 부스트로 바꿉니다. 시작 직후 첫 값이 센티널이면 저장된 잔여값으로 보고 1배속으로 재생합니다 (로그 `Ignoring a saved long press speed, playing at 1x`).
  - 원래 쓰던 배속은 앱이 이미 덮어써서 되살릴 수 없습니다. 목록에서 배속을 고르면 정상으로 돌아옵니다.
  - 강제 종료 재현은 하지 않았습니다 (미검증).
- **끄기의 한계:** 인식기 자체는 남고 활성화만 하루 뒤로 밀립니다. 정적으로는 탭·핀치와 동시 인식 구성이라 막히지 않습니다. 기기 확인이 필요합니다 (미검증).

## 4. 설정 화면

- "재생 속도" 섹션을 추가했습니다.
  - 목록 바꾸기 스위치(기본 켬)
  - 목록 편집: 0.25~3배속, 0.25 단위 체크 목록. 들어가지 않는 조합은 체크를 되돌리고 토스트를 띄웁니다
  - 기본 목록으로 되돌리기
  - 길게 눌러 빨리 재생: 끄기, 0.25~3배
- 모두 런타임 번들 편집이므로 재시작해야 적용됩니다. 기존처럼 나갈 때 재시작 여부를 묻습니다.
- 플레이어 안의 즉시 토글(가능성 검토 항목 5의 첫 번째 안)은 오버레이 작업 때 다룹니다.

## 5. 검증

- 빌드: `build.ps1` 성공. `patch.ps1 -Include "Playback speeds","Long press speed","Patch settings" -Exclusive -Validate` 성공, `check_apk` 0 FAIL / 0 WARN.
- 인코더: `PlaybackSpeeds.encode`를 JVM에서 실행해 §2.3 결과를 확인했습니다.
- 코드 리뷰: Codex CLI `gpt-6.2-sol`(reasoning high, read-only). 지적 7건:
  - 반영 6건: 센티널 잔여값, 공유 표시 문구, `commit()` 결과 무시와 대화상자 닫힘, 미룬 재시작 재안내, 저장값 범위 검사, 주소 표기(`0x523575`)
  - 기기 확인으로 남긴 1건: 끄기 상태의 제스처 상호작용
  - 리뷰어가 독립 계산으로 대조한 것: 리터럴 참조 범위(10445~10487을 읽는 다른 리터럴 없음), 인코딩 가능한 목록 2,047개
- 기기 테스트 (Codex CLI `gpt-6.1-terra`, `work/test/speed-1/`, 로컬 전용):
  - 환경: 에뮬레이터, 테스트 전용 프로필, '야생의 라스트 보스가 나타났다! 2기' 13화 재생. 같이 넣은 패치: Hide Loop, Library tab, Tab order.
  - 배속은 `dumpsys media_session`의 `PlaybackState speed=`로 쟀습니다.

| 단계 | 결과 | 근거 |
|---|---|---|
| 기본 목록 | PASS | 플레이어 목록 `x 0.5 … x 2.0` 7개. 1.5 선택 → speed=1.5, 1 → 1.0 |
| 기본 길게 누르기 | PASS | 누르는 동안 speed=2.0, "2배" 표시. 놓으면 1.0 |
| 목록 편집 | PASS | 0.5·1·1.5·2·2.5·3 저장. 0.25 추가 거부, 1배속 해제 거부(체크 상태로 확인, 토스트 문구는 캡처 못 함) |
| 새 목록 | PASS | 재시작 로그 `playback_speeds=0.5,1,1.5,2,2.5,3, speed_boost=10`. 플레이어 목록 `x 0.5, x 1.0, x 1.5, x 2.0, x 2.5, x 3.0`, 3 선택 → speed=3.0 |
| 소수 길게 누르기 (2.5) | PASS | 누르는 동안 speed=2.5, 표시 "배속 ▶▶". 놓으면 1.0. "Ignoring a saved…" 로그 없음 |
| 길게 누르기 끄기 | PASS | `speed_boost=0`. 누르는 동안 speed=1.0, 표시 없음. 한 번 탭(컨트롤)과 오른쪽 두 번 탭(재생 위치 94 → 99초)은 정상. 건너뛰기 리플은 캡처 못 함 |
| 기본값 복원 | PASS | 재시작 로그에서 두 그룹이 빠짐. 원래 7개 목록 |
| 회귀·로그 | PASS | 탭 이동 정상. FATAL·VerifyError·ReactNativeJS E·LaftelPatches E 0건 |

  - 화면은 직접 확인했습니다: `08-custom-list.png`, `09-boost.png`, `05-edited.png`.
  - 관찰: ExpoModulesCore 경고 `Introspectable data is missing for class net.laftel.player.PlaybackConfig`가 프로세스마다 1번 나옵니다.
    - 원본 모듈 정의(jadx `Uh/C0597s.java:89`)가 `Qe.p.a(PlaybackConfig.class, false, null)`로 introspection 없이 타입을 만듭니다.
    - 이 패치는 getter 본문만 바꾸므로 원본에도 있는 경고로 판단합니다. 원본 앱과 나란히 돌려 비교하지는 않았습니다.
  - 길게 누르는 도중 강제 종료하는 경우(§3의 센티널 잔여값)는 테스트하지 않았습니다.
