<div align="center">

<img src="docs/assets/app_icon.png" width="128" height="128" alt="AWP Logo" />

# AWP

**Android Wallpaperengine Project** — 비공식 온디바이스 `.mpkg` 변환 도구 (단독 실행 Android 앱)

[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin 2.0.21](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202024.10.01-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![On-Device Engine](https://img.shields.io/badge/Engine-100%25%20On--Device-102452)](#아키텍처)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

</div>

> [!IMPORTANT]
> **비공식 프로젝트 및 정품 이용 안내 (Non-Affiliation Notice)**
> AWP는 Valve Corporation, Steam, Wallpaper Engine, Kristjan Skutta와 **어떠한 제휴·후원·승인 관계도 없는 비공식 개인/연구 프로젝트**입니다.
> 본 도구는 사용자가 **합법적으로 구매·소유한 콘텐츠(예: Steam AppID `431960`)**를 개인 기기 환경에서 변환하기 위한 목적으로만 설계되었으며, 어떠한 DRM 우회나 저작권 자료 재배포 기능도 제공하지 않습니다.

> [!CAUTION]
> **이용 전 반드시 확인하세요 — [`DISCLAIMER.md`](DISCLAIMER.md) · [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)**
> - 비공식 Steam 클라이언트 라이브러리(`JavaSteam`, **LGPL-2.1**) 사용에 따른 플랫폼 약관 해석 및 계정 제한 위험은 **전적으로 사용자 본인**에게 있습니다.
> - 변환된 `.mpkg` 파일은 **개인적·비상업적 용도**로만 사용해야 하며, 원작자의 허락 없이 재배포할 수 없습니다.
> - 본 저장소에는 어떠한 창작마당 리소스, `.pkg`, `.mpkg`, APK 바이너리, 계정 토큰도 포함되어 있지 않습니다.

---

## 주요 기능

| 영역 | 기능 |
| :--- | :--- |
| **100% 온디바이스 변환** | 외부 서버, PC, Termux 없이 **APK 단독**으로 분석 → 텍스처 변환 → 셰이더 패치 → `.mpkg` 패키징 수행 |
| **Video & Scene 지원** | Video 배경화면을 스트리밍 **`PKGM0014`** `.mpkg`로 패키징, Scene 배경화면(패킹된 `.pkg` 및 언패킹된 `scene.json`)을 **`PKGM0019`** `.mpkg`로 변환 |
| **순수 Kotlin 텍스처 엔진** | `BC1`(DXT1), `BC2`(DXT3), `BC3`(DXT5), **`BC7` (modes 0–7)**, `RGB888`, `RGB565`, FreeImage 내장 이미지 디코딩 및 **`ETC2_RGBA8`** / `RGBA8888` 모바일 출력 |
| **메모리 안전 스트리밍** | 대용량 항목(32 KB 이상) 디스크 스테이징 + `writePkgStreaming` + 빌리니어 리사이즈 + `largeHeap` 적용으로 100 MB+ 패키지 안정 처리 |
| **창작마당 탐색 & 필터** | 다중 등급 선택(전체/보호자 동반/성인), 유형(Scene/Video), 태그, AI 생성물, 해상도 필터, 반응형 그리드 열 수 조절, 검색 로딩 인디케이터 |
| **편의 기능 & 안전장치** | Steam Guard 모바일 앱 승인 로그인 및 세션 유지, HTTPS 전용 CDN 다운로드, 다운로드 **즉시 취소**, 중복 변환 경고, 미지원 항목 **로컬 DB 자동 기록**, `<workshopId>.mpkg` 파일명 통일 |
| **법적 투명성 UI** | 설정 화면 내 비공식·정품 소유·개인 용도·오픈소스 라이선스(LGPL-2.1 포함) 고지 카드 제공 |

---

## 아키텍처

```mermaid
flowchart LR
    A["Workshop 탐색<br/>(WorkshopBrowser)"] --> B["HTTPS 다운로드<br/>(SteamBridge / Zstd)"]
    C["로컬 폴더 / SAF"] --> D["호환성 분석기<br/>(CompatibilityAnalyzer)"]
    B --> D
    D -->|VIDEO| E["Video 패키저<br/>(PKGM0014)"]
    D -->|SCENE_SIMPLE / COMPLEX| F["Scene 리패커<br/>(SceneRepacker)"]
    D -->|UNSUPPORTED| G["사유 안내 + 로컬 블랙리스트"]
    F --> H["TexConverter<br/>(BC1/2/3/7 → ETC2/RGBA)"]
    F --> I["ShaderPatcher<br/>(GLSL ES 3.0)"]
    H --> J["스트리밍 PKG 작성<br/>(PKGM0019)"]
    I --> J
    E --> K["출력: &lt;id&gt;.mpkg"]
    J --> K
```

자세한 내부 구조와 청크/컨테이너 사양은 [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)를 참고하세요.

---

## 지원 포맷 매트릭스

| 항목 | 입력 | 처리 방식 | 출력 |
| :--- | :--- | :--- | :--- |
| **배경 유형** | `Video` | 스트리밍 무손실 컨테이너 패키징 | `PKGM0014` (`.mpkg`) |
| **배경 유형** | `Scene` (`scene.pkg`, `gifscene.pkg`, 언패킹 `scene.json`) | 호환성 분석 + 리패킹 | `PKGM0019` (`.mpkg`) |
| **배경 유형** | `Web`, `Application`, raymarch/compute/tessellation | 자동 감지 및 차단 | 미지원 안내 + 로컬 DB 기록 |
| **텍스처** | `RGBA8888 (0)`, `RGB888 (1)`, `RGB565 (2)` | 직접 디코딩 및 리사이즈 | `ETC2_RGBA8` 또는 `RGBA8888` |
| **텍스처** | `BC1 (7)`, `BC2 (6)`, `BC3 (4)`, `BC7 (12)` | 순수 Kotlin 디코딩 | `ETC2_RGBA8` 또는 `RGBA8888` |
| **텍스처** | `FreeImage` 내장 이미지 (`freeimageFormat >= 0`) | `AndroidImageCodec` 디코딩 | `ETC2_RGBA8` 또는 `RGBA8888` |
| **텍스처** | `RG88 (8)`, `R8 (9)` 마스크, `ETC2 (5)` | 원본 포맷 유지 (필요 시 멀티 밉맵 리사이즈) | 원본 포맷 유지 |
| **압축** | `.tex` `LZ4` 밉맵 / Steam `VSZa` `Zstd` 청크 | `lz4-java` / `zstd-jni` 온디바이스 해제 | 모바일 호환 포맷 |

---

## 프로젝트 구조

```text
AWP/
├── app/
│   ├── build.gradle.kts              # 의존성 및 빌드 설정 (v0.2.11, minSdk 26 / targetSdk 35)
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/awp/mobile/
│       │   │   ├── core/             # CompatibilityAnalyzer, PkgFormat, SceneRepacker,
│       │   │   │                     # TexConverter, DxtDecoder, Bc7Decoder, Etc2Encoder, ShaderPatcher
│       │   │   ├── data/             # AndroidImageCodec, AppSettings, BlacklistDb
│       │   │   ├── steam/            # SteamBridge.java, SteamManager, SteamModels,
│       │   │   │                     # SteamSessionStore, WorkshopBrowser
│       │   │   └── ui/               # MainActivity, DiscoverScreen, SteamLoginDialog
│       │   └── res/                  # 적응형/레거시 런처 아이콘, 테마, FileProvider 경로
│       └── test/
│           └── java/com/awp/mobile/  # 합성 데이터 기반 단위 테스트 (ConversionPipelineTest, Stage2SteamLogicTest)
├── docs/
│   ├── ARCHITECTURE.md               # 상세 아키텍처 문서
│   └── assets/app_icon.png           # 앱 아이콘 (512×512)
├── gradle/wrapper/                   # Gradle Wrapper 8.8
├── gradlew / gradlew.bat
├── LICENSES/
│   └── LGPL-2.1.txt                  # GNU LGPL v2.1 전문 (APK 내 자동 포함)
├── LICENSE                           # MIT 라이선스
├── DISCLAIMER.md                     # 한/영 법적 고지 및 면책 조항
└── THIRD_PARTY_NOTICES.md            # 오픈소스 고지 및 LGPL-2.1 재링크 안내
```

---

## 다운로드 (GitHub Releases)

사전 빌드된 APK는 **[GitHub Releases](https://github.com/Sble0915/AWP/releases)** 페이지에서 내려받을 수 있습니다. 모든 릴리스에는 **LGPL-2.1 (`JavaSteam 1.6.0`)** 준수를 위해 다음 파일이 함께 첨부됩니다.
- `AWP-v<version>.apk` *(Release 서명, APK 내부 `assets/licenses/` 및 앱 설정 화면에 `LGPL-2.1.txt` · `THIRD_PARTY_NOTICES.md` 내장)*
- `JavaSteam-1.6.0-source.tar.gz` *(미수정 업스트림 소스 아카이브)*
- `LGPL-2.1.txt` · `THIRD_PARTY_NOTICES.md` · `DISCLAIMER.md` · `SHA256SUMS.txt`
- 해당 릴리스 태그의 전체 AWP 소스 코드 아카이브 (GitHub 자동 제공)

---

## 빌드 및 테스트 방법

### 요구 사항
- **JDK 17**
- **Android SDK** (`compileSdk 35`, `ANDROID_HOME` 환경 변수 설정)
- 별도 Gradle 설치 불필요 (포함된 Gradle Wrapper `8.8` 사용)

### 명령어

```bash
# 단위 테스트 실행 + 디버그 APK 빌드
./gradlew testDebugUnitTest assembleDebug

# 빌드 산출물 위치
# app/build/outputs/apk/debug/app-debug.apk
```

> **참고 (Release 서명):** 본 저장소에는 서명용 `.jks`/`.keystore` 파일이 포함되어 있지 않습니다. 정식 배포 빌드가 필요한 경우 개인 키스토어를 직접 생성하여 로컬에서만 관리하세요.

---

## 사용 방법

1. **로컬 변환:** 보유 중인 워크샵 폴더를 SAF로 선택해 호환성을 분석하고 `.mpkg`로 변환합니다.
2. **탐색 탭:** 창작마당 목록을 필터링/검색하여 미리보기를 확인합니다.
3. **다운로드 및 변환:** 정품 소유 계정으로 로그인한 뒤 원하는 항목을 선택하면 진행 상태 시트에서 실시간 변환 및 취소를 수행할 수 있습니다.
4. **적용:** 생성된 `<workshopId>.mpkg`를 `호환 배경화면 앱으로 열기 (.mpkg)` 버튼으로 바로 전달합니다.
5. **설정:** 최대 텍스처 해상도, 코덱(`ETC2` / `RGBA`), 그리드 열 수, 법적 고지 및 라이선스 정보를 확인합니다.

---

## 오픈소스 라이선스 요약

- **AWP 원본 소스 코드:** [MIT License](LICENSE) (`Copyright (c) 2026 Sble0915`)
- **서드파티 주요 의존성:**
  - `in.dragonbra:javasteam:1.6.0` — **LGPL-2.1** (미수정 원본 의존성, 재링크 방법은 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) 참조)
  - Jetpack Compose, AndroidX, Coroutines, Coil, `lz4-java` — **Apache-2.0**
  - `protobuf-java` — **BSD-3-Clause** / `zstd-jni` — **BSD-2-Clause** *(libzstd: BSD-3-Clause)*
  - `bcprov-jdk18on` — **Bouncy Castle License**

---

## English Summary

**AWP (Android Wallpaperengine Project)** is an **unofficial**, standalone on-device Android utility that converts legitimately owned wallpaper assets into mobile-compatible `.mpkg` packages (`PKGM0014` for video, `PKGM0019` for scene) with **zero external server requirements**. It includes pure-Kotlin texture decoders (`BC1`/`BC2`/`BC3`/`BC7`), an `ETC2_RGBA8` encoder, GLSL ES 3.0 shader patching, streaming disk-backed PKG writing, and local Workshop browsing powered by `JavaSteam` (`LGPL-2.1`).

> **Disclaimer:** AWP is not affiliated with, endorsed by, or connected to Valve Corporation, Steam, Wallpaper Engine, or Kristjan Skutta. No copyrighted Workshop assets, binaries, or credentials are stored in this repository. Use strictly with legitimately owned content for personal, non-commercial purposes at your own risk. See [`DISCLAIMER.md`](DISCLAIMER.md) and [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) for full details.
