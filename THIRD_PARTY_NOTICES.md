# Third-Party Open-Source Notices

This file documents the third-party open-source dependencies and runtime ecosystem components used by **EdgeSwipe +** (`me.edfork.ohoplus`), along with their coordinates, declared versions, and licenses.

---

## 1. Repository License Boundaries

| Module | Path | License | Notes |
| :--- | :--- | :--- | :--- |
| Gesture Core | [`core/`](core/) | `MIT` | Pure Kotlin gesture state machine, hit-tester, geometry calculator, config model, GIF89a encoder & Fluid Cloud formatter (zero Android UI deps) |
| ROM Adapter | [`rom/`](rom/) | `MIT` | ColorOS / AOSP detection, multi-window & screen recorder bridges |
| Compile-Only Stubs | [`hidden-api/`](hidden-api/) | `MIT` | `compileOnly` Android / ColorOS / Legacy Xposed interface stubs; stripped from the final release APK DEX |
| SystemUI Gesture Engine | [`engine/`](engine/) | `MIT` | Dual-entry LibXposed / Legacy Xposed SystemUI engine, pure-`View` overlays, `SPY InputMonitor`, and AIDL clients |
| Companion Settings App | [`app/`](app/) | `MIT` | OneUI 8 Settings UI, `ConfigProvider`, `FluidCloudProvider`, `WidgetPopupActivity`, and `:shell` `libsu` Root executor |

All first-party modules listed above are governed by the root **[MIT License](LICENSE)**.

---

## 2. Direct Android, Kotlin & Xposed Dependencies

Versions below are declared in [`gradle/libs.versions.toml`](gradle/libs.versions.toml):

| Component | Coordinate / Path | Version | License | Attribution |
| :--- | :--- | :--- | :--- | :--- |
| **LibXposed API & Service** | `io.github.libxposed:api`, `io.github.libxposed:service` | `102.0.0` | `Apache-2.0` | LibXposed Contributors (<https://github.com/libxposed/api>) |
| **libsu (`core` & `service`)** | `com.github.topjohnwu.libsu:core`, `com.github.topjohnwu.libsu:service` | `6.0.0` | `Apache-2.0` | John Wu (`topjohnwu`) (<https://github.com/topjohnwu/libsu>) |
| **OneUI Design / SESL** | `io.github.tribalfs:oneui-design` (`sesl-androidx`, `sesl-material-components-android`) | `0.9.16+oneui8` | `MIT` / `Apache-2.0` | `tribalfs` & SESL contributors (<https://github.com/tribalfs/oneui-design>) |
| **AndroidX Window** | `androidx.window:window` | `1.5.0` | `Apache-2.0` | The Android Open Source Project |
| **Kotlin & Compiler Plugins** | `org.jetbrains.kotlin.*` | `2.2.10` | `Apache-2.0` | JetBrains s.r.o. and Kotlin contributors |
| **kotlinx.serialization** | `org.jetbrains.kotlinx:kotlinx-serialization-json` | `1.7.3` | `Apache-2.0` | JetBrains s.r.o. (<https://github.com/Kotlin/kotlinx.serialization>) |
| **kotlinx.coroutines** | `org.jetbrains.kotlinx:kotlinx-coroutines-core`, `kotlinx-coroutines-android` | `1.9.0` | `Apache-2.0` | JetBrains s.r.o. |
| **Gradle Wrapper** | [`gradle/wrapper/gradle-wrapper.jar`](gradle/wrapper/gradle-wrapper.jar) | `9.2.1` | `Apache-2.0` | Gradle Inc. |
| **JUnit 4** (`testImplementation` only) | `junit:junit` | `4.13.2` | `EPL-1.0` | JUnit Contributors (`:core:test` JVM tests only; not packaged in APK) |

> Standard AndroidX transitive components resolved alongside `oneui-design` and `androidx.window` are licensed under **Apache License 2.0**. Standard Stock `androidx.*` UI artifacts excluded in [`app/build.gradle.kts`](app/build.gradle.kts) are replaced cleanly by their SESL counterparts.

---

## 3. Runtime Ecosystem Credits (External Host Frameworks)

**EdgeSwipe +** runs atop the following user-installed Root and Xposed host frameworks. They are **not** bundled or statically linked inside the repository or release APK:

| Project | Role | Upstream License | Link |
| :--- | :--- | :--- | :--- |
| **LSPosed / Vector** | Modern `LibXposed API 102` and Legacy `API 82` SystemUI module loader | `GPL-3.0` | <https://github.com/LSPosed/LSPosed> |
| **KernelSU / KernelSU Next** | Kernel-based Root (`uid=0`) authorization for `:shell` root presets | `GPL-3.0` | <https://github.com/tiann/KernelSU> |

---

## 4. Trademarks & Clean-Room Interoperability Disclaimer

- **Android**, **Jetpack**, **ColorOS**, **OPPO**, **OnePlus**, **Samsung**, **One UI**, **KernelSU**, and **LSPosed** are trademarks or registered trademarks of their respective owners.
- **EdgeSwipe +** is an independent, clean-room open-source project and is not affiliated with, endorsed by, or sponsored by any device manufacturer or OS vendor.
- All ColorOS and Android framework interactions use runtime reflection in `com.android.systemui` paired with clean-room `compileOnly` signatures under [`hidden-api/`](hidden-api/) that are stripped from the final release DEX; no proprietary vendor binaries, assets, or SDKs are redistributed in this repository.
