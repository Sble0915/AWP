# Third-Party Notices & Open Source Licenses

This document lists the open-source libraries used by **AWP** and their respective licenses as declared in [`app/build.gradle.kts`](app/build.gradle.kts).

---

## Dependency License Table

| Library / Artifact | Version | License | Role |
| :--- | :--- | :--- | :--- |
| `androidx.compose:compose-bom` (UI, Graphics, Material3, Icons) | `2024.10.01` | Apache-2.0 | Declarative Android UI toolkit |
| `androidx.core:core-ktx` | `1.15.0` | Apache-2.0 | Android Kotlin extensions |
| `androidx.activity:activity-compose` | `1.9.3` | Apache-2.0 | Activity & Compose integration |
| `androidx.lifecycle:lifecycle-runtime-ktx` | `2.8.7` | Apache-2.0 | Lifecycle-aware coroutines |
| `androidx.documentfile:documentfile` | `1.0.1` | Apache-2.0 | Storage Access Framework (SAF) helper |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | `1.9.0` | Apache-2.0 | Asynchronous concurrency |
| `org.jetbrains.kotlinx:kotlinx-coroutines-jdk8` | `1.9.0` | Apache-2.0 | Coroutine JDK8 bridges |
| `org.lz4:lz4-java` | `1.8.0` | Apache-2.0 | LZ4 block decompression/compression for `.tex` mipmaps |
| **`in.dragonbra:javasteam`** | **`1.6.0`** | **LGPL-2.1** | Steam CM / Content / Workshop client protocol |
| `com.google.protobuf:protobuf-java` | `4.29.2` | BSD-3-Clause | Protocol Buffers serialization |
| `org.bouncycastle:bcprov-jdk18on` | `1.80` | Bouncy Castle License (MIT-style) | Cryptographic primitives |
| `com.github.luben:zstd-jni` | `1.5.6-8` | BSD-2-Clause *(native libzstd: BSD-3-Clause)* | Zstandard (`VSZa`) chunk decompression |
| `io.coil-kt:coil-compose` | `2.7.0` | Apache-2.0 | Async thumbnail loading |
| `io.coil-kt:coil-gif` | `2.7.0` | Apache-2.0 | Animated GIF preview decoding |
| `com.squareup.okhttp3:okhttp` *(transitive via JavaSteam / Coil)* | transitive | Apache-2.0 | HTTPS networking & cancellable downloads |
| `junit:junit` *(testImplementation)* | `4.13.2` | EPL-1.0 | Unit testing framework |
| `org.json:json` *(testImplementation)* | `20240303` | JSON License | JVM unit test JSON parser |

*(Standard Android/Kotlin Gradle Plugins, `kotlin-stdlib`, and transitive Jetpack dependencies are licensed primarily under Apache-2.0 or BSD-style licenses by their respective authors.)*

---

## LGPL-2.1 Notice & Relinking Instructions (`in.dragonbra:javasteam`)

AWP depends on **[`in.dragonbra:javasteam`](https://github.com/Longi94/JavaSteam) `1.6.0`**, which is licensed under the **GNU Lesser General Public License v2.1 (LGPL-2.1)**.

- **Unmodified Library:** AWP uses `in.dragonbra:javasteam:1.6.0` from Maven Central without modifying the JavaSteam source code.
- **Verbatim License Copy:** A verbatim copy of GNU LGPL v2.1 is included in this repository at [`LICENSES/LGPL-2.1.txt`](LICENSES/LGPL-2.1.txt) and automatically embedded inside every built APK at `assets/licenses/LGPL-2.1.txt` (viewable in-app under **설정 → 앱 정보 및 법적 고지 → LGPL-2.1 전문**).
- **Corresponding Upstream Source:** The source code for JavaSteam `1.6.0` is available at <https://github.com/Longi94/JavaSteam/releases/tag/1.6.0> and is also attached to each GitHub Release as `JavaSteam-1.6.0-source.tar.gz`.
- **How to Modify and Relink (Build from Source):**
  Because AWP is distributed as source code under the MIT License, anyone may replace or modify the JavaSteam dependency and rebuild the APK:
  1. Edit the dependency coordinate in `app/build.gradle.kts`:
     ```kotlin
     implementation("in.dragonbra:javasteam:1.6.0")
     ```
     (or substitute a locally built JAR inside `app/libs/` using `implementation(files("libs/javasteam-custom.jar"))`).
  2. Rebuild the application using the included Gradle Wrapper:
     ```bash
     ./gradlew assembleDebug
     ```
- **Binary (APK) Distribution Compliance:**
  Each GitHub Release attaches the following alongside the compiled `.apk` and the release tag's full AWP source archive:
  - `LGPL-2.1.txt` (verbatim GNU LGPL v2.1 license text)
  - `THIRD_PARTY_NOTICES.md` (this notice and relinking instructions)
  - `DISCLAIMER.md` (non-affiliation and legal disclaimer)
  - `JavaSteam-1.6.0-source.tar.gz` (corresponding unmodified upstream source for `in.dragonbra:javasteam:1.6.0`)
  - `SHA256SUMS.txt` (integrity checksums for all attached files)
  - AWP does not prohibit reverse engineering insofar as it is necessary to debug modifications to the LGPL-licensed library.

---

## License Text References

- **Apache License 2.0:** <https://www.apache.org/licenses/LICENSE-2.0>
- **GNU LGPL v2.1 (Local Verbatim Copy):** [`LICENSES/LGPL-2.1.txt`](LICENSES/LGPL-2.1.txt) / <https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html>
- **BSD 2-Clause / 3-Clause:** <https://opensource.org/license/bsd-2-clause> / <https://opensource.org/license/bsd-3-clause>
- **Bouncy Castle License:** <https://www.bouncycastle.org/licence.html>
- **Eclipse Public License 1.0:** <https://www.eclipse.org/legal/epl-v10.html>
- **JSON License:** <https://www.json.org/license.html>

## Packaging Note

In `app/build.gradle.kts`, duplicate `META-INF/LICENSE*`, `META-INF/NOTICE*`, and `/META-INF/{AL2.0,LGPL2.1}` files are excluded solely to prevent Android APK merge conflicts between multiple JVM dependencies. To ensure every compiled APK carries verbatim license texts, the `copyLegalNoticesToAssets` Gradle task automatically embeds `LICENSE`, `LICENSES/LGPL-2.1.txt`, `THIRD_PARTY_NOTICES.md`, and `DISCLAIMER.md` into `assets/licenses/` inside the APK.
