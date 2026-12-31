# AWP Architecture

This document describes the internal architecture of **AWP** (`com.awp.mobile`), a standalone on-device Android converter and Steam Workshop utility requiring no external server, PC helper, or Termux runtime.

---

## 1. High-Level Pipeline

```mermaid
flowchart LR
    A["Steam Workshop Browse<br/>(WorkshopBrowser.kt)"] --> B["Authenticated Download<br/>(SteamBridge.java + SteamManager.kt)"]
    C["Local Folder / SAF<br/>(DocumentFile)"] --> D["Compatibility Analyzer<br/>(CompatibilityAnalyzer.kt)"]
    B --> D
    D -->|VIDEO| E["Video Packager<br/>(PKGM0014 Streaming)"]
    D -->|SCENE_SIMPLE / SCENE_COMPLEX| F["Scene Repacker<br/>(SceneRepacker.kt)"]
    D -->|UNSUPPORTED| G["Reason Report +<br/>Local Blacklist DB"]
    F --> H["TexConverter<br/>(BC1/2/3/7 → ETC2/RGBA)"]
    F --> I["ShaderPatcher<br/>(GLSL ES 3.0)"]
    H --> J["Streaming PKG Writer<br/>(PKGM0019)"]
    I --> J
    E --> K["Output: &lt;id&gt;.mpkg"]
    J --> K
```

---

## 2. Package Layout

| Package | File | Responsibility |
| :--- | :--- | :--- |
| `core` | `CompatibilityAnalyzer.kt` | Inspects `project.json`, `.pkg` headers, shaders, textures, and audio; assigns one of 4 compatibility routes. |
| `core` | `PkgFormat.kt` | Parses `PKGV*` archives and writes `PKGM*` archives using streaming disk-backed I/O (`writePkgStreaming`) to prevent OOM on large wallpapers. |
| `core` | `SceneRepacker.kt` | Orchestrates video packaging (`PKGM0014`) and scene repacking (`PKGM0019`) with disk staging for entries ≥ 32 KB. |
| `core` | `TexConverter.kt` | Parses `TEXV0005` / `TEXI0001` / `TEXB0004` + sprite tables (`TEXS0001..0003`), decompresses LZ4 mipmaps, handles resizing, and encodes mobile output. |
| `core` | `DxtDecoder.kt` | Pure-Kotlin decoders for `BC1` (DXT1), `BC2` (DXT3), and `BC3` (DXT5). |
| `core` | `Bc7Decoder.kt` | Pure-Kotlin decoder for `BC7` (modes `0..7`) with Khronos partition and anchor lookup tables. |
| `core` | `Etc2Encoder.kt` | Pure-Kotlin `ETC2_RGBA8` encoder for mobile GPU compatibility. |
| `core` | `ShaderPatcher.kt` | Normalizes desktop GLSL constructs for GLSL ES 3.0 / mobile renderers. |
| `data` | `AndroidImageCodec.kt` | Android `Bitmap` decoder/encoder with `copyPixelsToBuffer` and pure-Kotlin bilinear resize fallback for memory safety. |
| `data` | `AppSettings.kt` | Persistent user settings (`maxTextureSize`, `texCodec`, grid column count, filter states). |
| `data` | `BlacklistDb.kt` | Local SQLite/internal record of previously analyzed incompatible Workshop items (zero external sync). |
| `steam` | `SteamBridge.java` | Pure Java wrapper around `in.dragonbra:javasteam:1.6.0` handling CM login, Steam Guard, HTTPS-only CDN selection, and `VSZa` Zstd chunk decryption. |
| `steam` | `SteamManager.kt` | Coroutine facade managing lifecycle, session restoration, download cancellation, and progress callbacks. |
| `steam` | `SteamSessionStore.kt` | Persists session refresh tokens locally in app-private storage. |
| `steam` | `WorkshopBrowser.kt` | Queries Workshop browse/search pages (SSR JSON `publishedfileid` extraction, `browsesort=textsearch`, `days=-1`), ratings, tags, and resolution filters. |
| `steam` | `SteamModels.kt` | Immutable models for Workshop items, filters, ratings, and download states. |
| `ui` | `MainActivity.kt` | Navigation shell, local conversion UI, SAF export/open intent, and Settings + Legal Notice screen. |
| `ui` | `DiscoverScreen.kt` | Responsive grid browser, multi-select content ratings, type/tag/AI/resolution filters, loading overlays, duplicate warning modal, and cancellable progress sheet. |
| `ui` | `SteamLoginDialog.kt` | Steam Guard mobile app approval / credential authentication dialog with background-resume handling. |

---

## 3. Compatibility Routing (`CompatibilityAnalyzer`)

Every wallpaper directory is classified into one of four `Route` values:

1. **`VIDEO`**: Contains a supported video asset specified by `project.json`. Packaged directly into a streaming `PKGM0014` `.mpkg` container without re-encoding video frames.
2. **`SCENE_SIMPLE`**: Scene package containing compatible shaders/textures with minimal complexity.
3. **`SCENE_COMPLEX`**: Scene package with larger shader counts (up to `MAX_SHADER_COUNT = 64`) or complex assets that still pass static compatibility checks.
4. **`UNSUPPORTED`**:
   - Non-supported types (`web`, `application`).
   - Shaders matching desktop-only patterns (`raymarch`, `compute`, `tessellation`).
   - Missing required manifest/assets or unsupported texture formats.
   - Automatically recorded in the local `BlacklistDb` so users can visually skip known incompatible items.

---

## 4. Container & Texture Pipeline

### PKG Archive (`PkgFormat.kt`)
- **Input:** Packed `PKGV*` (`scene.pkg`, `gifscene.pkg`, or any `.pkg`) **and** unpacked scene directories containing `scene.json`.
- **Output:**
  - Video wallpapers → `PKGM0014` `.mpkg`
  - Scene wallpapers → `PKGM0019` `.mpkg`
- **Memory Management:** Large payloads (≥ 32 KB) are staged to temporary files on disk and streamed via `writePkgStreaming` (`FileSource` / `BytesSource`), combined with `android:largeHeap="true"` to handle >100 MB packages reliably on mobile devices.
- **Output Naming:** Unified `<workshopId>.mpkg` naming when a Workshop ID hint is available.

### Texture Conversion (`TexConverter.kt`)
Supported container headers: `TEXV0005`, `TEXI0001`, `TEXB0004`, and sprite animation tables `TEXS0001`–`TEXS0003`.

| Source `texFormat` / Encoding | Decoding Path | Output Strategy |
| :--- | :--- | :--- |
| FreeImage-embedded (`freeimageFormat >= 0`) | `AndroidImageCodec.decode()` (PNG/JPEG/etc.) | Re-encode to `ETC2` or `RGBA8888` |
| `0` (`RGBA8888`) | Direct buffer (LZ4 decompressed if flagged) | Preserve small (≤ 256×256) uncompressed effect textures; otherwise resize/encode |
| `1` (`RGB888`) | Pure-Kotlin expansion to RGBA8888 | Resize/encode to `ETC2` or `RGBA8888` |
| `2` (`RGB565`) | Pure-Kotlin expansion to RGBA8888 | Resize/encode to `ETC2` or `RGBA8888` |
| `4` (`BC3` / DXT5) | `DxtDecoder.decodeBc3()` | Resize/encode to `ETC2` or `RGBA8888` |
| `5` (`ETC2`) | Pass-through if single-mip and within `maxSize` | Preserved unchanged |
| `6` (`BC2` / DXT3) | `DxtDecoder.decodeBc2()` | Resize/encode to `ETC2` or `RGBA8888` |
| `7` (`BC1` / DXT1) | `DxtDecoder.decodeBc1()` | Resize/encode to `ETC2` or `RGBA8888` |
| `8` (`RG88` mask) / `9` (`R8` mask) | Preserved when within `maxSize`; multi-mip bilinear resize when oversized | Mask format preserved |
| `12` (`BC7`) | `Bc7Decoder.decodeBc7()` (modes `0..7`) | Resize/encode to `ETC2` or `RGBA8888` |

### Shader Patching (`ShaderPatcher.kt`)
Applies targeted GLSL transformations to improve compatibility with mobile GLSL ES 3.0 drivers while skipping non-code segments cleanly.

---

## 5. Standalone Steam Integration

- **`SteamBridge.java` is intentionally pure Java** to avoid Kotlin 2.x metadata incompatibilities with `in.dragonbra:javasteam:1.6.0`.
- **HTTPS-Only CDN Selection:** Filters and prioritizes HTTPS content servers (`selectEligibleHttpsServers`) to comply with Android's default cleartext network security policy, with `cellId=0` fallback and `activeServer`-first retries.
- **Chunk Decoding:** Handles both standard ZIP/LZMA depot chunks and Valve `VSZa` Zstandard-compressed chunks via `com.github.luben:zstd-jni:1.5.6-8`.
- **Directory Handling:** Explicitly checks `EDepotFileFlag.Directory` so empty or nested directory entries never collide with file creation.
- **Cancellation:** Download jobs cancel both the coroutine and underlying HTTP `Call` immediately when requested by the user.
- **No External Backend:** All credentials, refresh tokens, downloads, conversions, and blacklist records remain strictly on the user's Android device.
