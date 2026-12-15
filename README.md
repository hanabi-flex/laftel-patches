# Laftel Patches

라프텔(Laftel, `laftel.net.laftel`) Android 앱용 패치 모음입니다. [Morphe](https://github.com/MorpheApp)와 호환됩니다.

- 패치 대상 버전: **3.124.0**
- 기반 템플릿: [MorpheApp/morphe-patches-template](https://github.com/MorpheApp/morphe-patches-template)
- 범위: UX, 개인정보·텔레메트리, 안정성 개선. DRM이나 유료 이용권 우회는 다루지 않습니다.

## 🩹 Patches list

<!-- PATCHES_START -->

<!-- Do not modify this section by hand. The patch list is generated when release.yml creates a new release.
     The dev notes below are removed by the first release. -->

아직 릴리스된 패치가 없습니다. 첫 릴리스가 만들어지면 이 영역은 `release.yml`이 자동으로 채웁니다.

### 개발 시작

1. 환경을 점검하고 도구를 받습니다: `pwsh scripts/setup-tools.ps1` (설명: [docs/workflow.md](docs/workflow.md))
2. 분석 작업공간을 만듭니다: `pwsh scripts/prepare-apk.ps1 -Version 3.124.0`
3. 패치를 작성합니다. 규칙은 [AGENTS.md](AGENTS.md)를 따릅니다.
4. 빌드·패치·설치: `pwsh scripts/build.ps1` → `pwsh scripts/patch.ps1 -Validate` → `pwsh scripts/install.ps1`

GitHub 저장소를 만들 때는 아래 순서를 따릅니다.
- `patches/build.gradle.kts`의 `about { source, author }`를 채웁니다.
- `.github/ISSUE_TEMPLATE/*`의 링크를 고칩니다.
- `dev` 브랜치에서 작업합니다. 릴리스·서명·이슈 triage 설정은 [docs/reference/template-README.md](docs/reference/template-README.md)를 참고하세요.

<!-- PATCHES_END -->

## 🛠️ 로컬 빌드

- `.\gradlew.bat buildAndroid` (또는 `pwsh scripts/build.ps1`)
- 결과물: `patches\build\libs\patches-<version>.mpp`
- 적용: [Morphe Desktop](https://github.com/MorpheApp/morphe-desktop)에서 다른 패치 번들처럼 쓰거나 `pwsh scripts/patch.ps1`을 씁니다.

## 📜 License

GNU General Public License v3.0 ([LICENSE](LICENSE), [NOTICE](NOTICE)).
