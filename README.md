<div align="center">
  <p>
    <img src="assets/edgeswipe-plus-logo.svg" alt="EdgeSwipe + Logo" width="120" height="120" />
  </p>
  <h1>EdgeSwipe +</h1>
  <p><strong>Clean-Room Root + LibXposed Edge Gesture Engine for Android 14–17, ColorOS Foldables &amp; Fluid Cloud</strong></p>
  <p>
    <strong>English</strong> | <a href="README.zh-CN.md">简体中文</a>
  </p>
  <p>
    <a href="app/build.gradle.kts"><img src="https://img.shields.io/badge/version-1.0--ant-d91e2a.svg" alt="Version 1.0-ant" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="MIT License" /></a>
    <a href="gradle/libs.versions.toml"><img src="https://img.shields.io/badge/Kotlin-2.2.10-7F52FF.svg" alt="Kotlin 2.2.10" /></a>
    <a href="app/src/main/resources/META-INF/xposed/module.prop"><img src="https://img.shields.io/badge/Android-API%2034%2B%20%7C%20Root%20%7C%20LibXposed%20102%20%2F%2082-3ddc84.svg" alt="Android API 34+ | Root | LibXposed 102 / 82" /></a>
  </p>
</div>

---

## Overview

**EdgeSwipe +** (`me.edfork.ohoplus`, current release **`1.0 Ant` / `1.0-ant`**, `versionCode = 100`) is a clean-room Android edge gesture engine built for **Root + LSPosed / Vector (`LibXposed API 102` and Legacy `API 82`)** targeting **Android 14–17 (`minSdk = 34`, `compileSdk = 37`, `targetSdk = 37`)**. It delivers ultra-low-latency SystemUI edge handles, 56 gesture actions, foldable `COVER` / `MAIN` dual-screen geometry profiles, native ColorOS side-back coexistence without AOSP's `200dp` exclusion cap, and ColorOS Fluid Cloud live capsules for custom Shell presets.

> [!CAUTION]
> **High-Privilege System Modifications (SystemUI Hook & Root)**: **EdgeSwipe +** injects runtime Xposed hooks directly into **`com.android.systemui`**, attaches **`TYPE_NAVIGATION_BAR_PANEL (2024)` + `PRIVATE_FLAG_TRUSTED_OVERLAY`** edge windows paired with **`SPY InputMonitor`**, suppresses native edge-back events inside active handle bounds, and optionally executes **`UID 0` (`root`)** custom Shell presets inside an isolated `:shell` service via `libsu`. Incompatible firmware builds, unverified ROM updates, or OS OTAs may cause SystemUI crashes or bootloops. Read **[Tested Scope & Compatibility](#tested-scope--compatibility)** and **[Risk Warning & Disclaimer](#risk-warning--disclaimer)** carefully before enabling the module.

## Key Features

- **Precision 6-Handle Edge Gesture Engine**
  - **6 Independent Slots**: Up to 3 handles on each edge (primary + 2 extra slots on both left and right), each with per-slot switches, portrait & landscape width/height/vertical position sliders, ARGB colors, and a **Completely Hide Handles** mode (hidden both at idle and during triggers).
  - **2-Mode State Machine (`:core`)**: Supports 6 directions (**Short** Horizontal / Diagonal Up / Diagonal Down + **Hover** Horizontal / Diagonal Up / Diagonal Down) with configurable hover hold duration, trigger distances, visual angle sector dividers, scroll-cancel zones, pull-back cancellation, and keyboard avoidance.
  - **Scene Auto-Hide**: Automatically suppresses handles per rule on the lock screen, home screen launcher, expanded quick settings/notification shade, landscape orientation, cover screen, or custom per-app exception lists via `ITaskStackListener`.
- **56 Built-In Actions & Interactive Overlays**
  - **System, Media & Windowing**: Navigation keys (`Back`, `Home`, `Recents`, `Switch Previous App`), volume/brightness panels, media transport controls, notifications/quick settings, task switcher, and ROM-adapted **Split Screen**, **Popup View**, **Minimize Popup**, and **Launch App in Popup**.
  - **Pure-`View` SystemUI Overlays**: Virtual Touchpad, Keyboard Shortcuts bar, Quick Tools panel, Quick Launcher, Floating Navigation Buttons, Screen Magnifier, Screen Timeout Panel, and **Widget Popup** (`WidgetPopupActivity` via `AppWidgetHost`).
  - **Region Capture & Custom Shell Presets**: Rectangular / Oval screenshot capture, Pin-to-Screen floating snippets, **GIF Recorder** powered by a pure-Kotlin `AnimatedGifEncoder` (`GIF89a`), plus **Custom Normal & Root (`uid=0`) Shell** presets.
- **Foldable Dual-Profile & ColorOS Deep Integration**
  - **Independent or Unified Profiles**: Separate `COVER` and `MAIN` handle layouts and actions, plus a 1-tap **Unify Cover & Main Screen** switch and live `WindowMetrics.density` adaptation across fold transitions.
  - **Zero-Interference Side-Back Coexistence**: Companion hooks on ColorOS `SideGestureDetector` / `OplusSideGesturePreProcess` (plus AOSP `EdgeBackGestureHandler` fallback) exempt active handles cleanly without AOSP's `200dp` system-gesture exclusion cap, while keeping native edge back working outside configured handles.
  - **ColorOS Multi-Window & Recorder Adaptation**: Native reflection bridges for `OplusSplitScreenManager`, `OplusZoomWindowManager`, `FlexibleWindowManager`, and ColorOS Screen Recorder, with clean fallback paths on AOSP ROMs.
- **ColorOS Fluid Cloud Live Capsules for Custom Shell**
  - **Real-Time Execution Capsules**: ColorOS-only `FluidCloudProvider` renders a continuous **running capsule** until the command completes, followed by a **3-second auto-dismiss completion / error capsule** (`PROGRESS` → `DONE` / `ERROR`).
  - **Dynamic Templates & Clipboard Presets**: Supports `{name}`, `{stdout}`, `{stderr}`, `{output}`, `{error}`, `{exitCode}`, and `{durationMs}` template variables with built-in 1-tap clipboard push/pull presets for rooted cross-device workflows.
- **Adaptive OneUI 8 Settings UI & Modular Isolation**
  - **Foldable Two-Pane Settings**: Built on `oneui-design` + SESL (`SlidingPaneLayout` two-pane layout on unfolded screens, pinned sticky headers, smooth pane transitions, live Root & SystemUI engine status badges, Quick Settings Tile, and SAF JSON backup/restore).
  - **Strict Dependency Isolation**: `:engine` uses zero AppCompat / Material / SESL libraries—only pure Android `View`s inside `com.android.systemui`—preventing classloader conflicts inside SystemUI.

## System Architecture

```mermaid
flowchart LR
  subgraph AppProc["me.edfork.ohoplus (Settings & Providers)"]
    UI["MainActivity + WidgetPopupActivity<br/>(OneUI 8 / SESL Two-Pane UI)"]
    CFG["ConfigProvider<br/>(JSON Schema + Status IPC)"]
    FC["FluidCloudProvider &amp; Controller<br/>(ColorOS Live Updates)"]
    UI --> CFG
    UI --> FC
  end

  subgraph ShellProc["me.edfork.ohoplus:shell (Isolated Service)"]
    EXEC["ShellExecService (AIDL)<br/>(libsu Root uid=0 / Standard sh)"]
  end

  subgraph SysUI["com.android.systemui (Runtime Xposed Host)"]
    ENTRY["ModernXposedEntry (API 102)<br/>LegacyXposedEntry (API 82)"]
    BOOT["SystemUiBootstrap<br/>(3-Crash Circuit Breaker)"]
    CTRL["OhoEngineController<br/>(SPY InputMonitor + :core Recognizer<br/>+ G2 Indicator + Overlays)"]
    HOOK["SideBackSuppressor &amp; WmShellBridge<br/>(ColorOS / AOSP ROM Adapter)"]
    ENTRY --> BOOT --> CTRL
    CTRL --> HOOK
  end

  CTRL <-- "Binder ContentProvider<br/>(UID Allowlisted)" --> CFG
  CTRL -- "AIDL Command IPC<br/>(UID Allowlisted)" --> EXEC
  CTRL -- "ColorOS Fluid Cloud<br/>Phase Updates" --> FC
```

## Security & Isolation Model

- **Minimal Xposed Scope**: Requires **only** [`com.android.systemui`](app/src/main/resources/META-INF/xposed/scope.list)—never `system_server` (`android`)—limiting any fault boundary to SystemUI.
- **3-Crash Circuit Breaker**: `SystemUiBootstrap` guards every lifecycle and hook phase; 3 consecutive uncaught exceptions in a single SystemUI session automatically trip `isCircuitBroken` and halt the engine to prevent continuous SystemUI crash loops.
- **UID-Allowlisted Cross-Process IPC**: `ConfigProvider`, `FluidCloudProvider`, and `ShellExecService` (`me.edfork.ohoplus:shell`) enforce Binder caller UID / package checks allowing only `com.android.systemui`, `SYSTEM_UID`, `root` (where applicable), and `me.edfork.ohoplus`. Shell execution enforces a bounded `500 ms`–`60,000 ms` timeout.
- **Zero Stub Leakage & Zero Network Permission**: [`:hidden-api`](hidden-api/) and `libxposed:api` are strictly `compileOnly` and stripped from the R8-minified release DEX; the manifest declares **no** `INTERNET` permission and zero analytics or cloud endpoints.

## Repository Structure

```text
.
├── assets/                     # Vector logo used in repository documentation
├── docs/                       # Architecture discovery notes & clean-room gesture specification
├── gradle/
│   ├── libs.versions.toml      # Central dependency & SDK/AGP/Kotlin version catalog
│   └── wrapper/                # Gradle 9.2.1 wrapper
├── core/                       # Pure Kotlin gesture recognizer, hit-tester, geometry, config JSON, GIF89a encoder & unit tests
├── rom/                        # ROM detector (ColorOS / AOSP), side-back spec, multi-window & recorder adapters
├── hidden-api/                 # compileOnly Android / ColorOS / Legacy Xposed signatures (0 stubs shipped in DEX)
├── engine/                     # Dual-entry Xposed engine, SPY InputMonitor, G2 fluid indicator, overlays & region capture
├── app/                        # OneUI 8 Companion app, ConfigProvider, FluidCloudProvider, ShellExecService & R8 rules
├── build.gradle.kts            # Root Gradle plugin management
├── settings.gradle.kts         # Module graph & GitHub Packages resolution (tribalfs/oneui-design)
├── local.properties.example    # Template for Android SDK path & GitHub Packages read token
├── LICENSE                     # MIT License
└── THIRD_PARTY_NOTICES.md      # Full dependency & trademark attributions
```

## Tested Scope & Compatibility

This project is actively developed and verified primarily on the configuration below. Behavior on untested ROMs, Android versions, or Root/Xposed stacks should be treated as experimental.

### Verified Test Matrix

| Layer | Verified Hardware / Software | Declared / Supported Target | Untested / Out of Scope |
| :--- | :--- | :--- | :--- |
| **Device & ROM** | **OPPO Find N6** (`PLP110`, foldable cover + inner screen), **ColorOS 17 / Android 17** (`SDK 37`) | Android 14–17 (`minSdk = 34`, `compileSdk = 37`, `targetSdk = 37`), ColorOS 14–17 & AOSP | One UI, HyperOS/MIUI, OriginOS, custom GSI/OEM-modified gesture stacks without AOSP fallback testing |
| **Xposed Framework** | **Vector Manager `2.2`** (`LibXposed API 102`) | `LibXposed API 101–102` (Vector / modern LSPosed) & Legacy Xposed `API 82` dual entry | Legacy managers lacking `API 82` or `API 101+` support |
| **Root Manager** | **KernelSU Next `v3.4.2`** | Standard `su` binary compatible with `libsu` (`6.0.0`) for `:shell` `uid=0` presets | Magisk / APatch behavior with custom SELinux shell rules is unverified on hardware |
| **ColorOS Exclusives** | **ColorOS 17 Fluid Cloud** (`FluidCloudProvider`) & ColorOS Split/Zoom/Mini-Zoom/Pocket Studio | ColorOS devices with Promoted Live Update notifications (`POST_PROMOTED_NOTIFICATIONS`) | Non-ColorOS ROMs fall back to AOSP split/freeform and skip Fluid Cloud capsules |

### System Hook & OTA Fragility Notice

- **ColorOS Internal Targets**: Edge-back suppression and multi-window automation rely on ColorOS system classes (`SideGestureDetector`, `OplusSideGesturePreProcess`, `OplusSplitScreenManager`, `OplusZoomWindowManager`, `FlexibleWindowManager`). Future ColorOS OTAs or `SystemUI` updates may rename signatures or alter flags until updated.
- **Process Boundary**: Because hooks run inside `com.android.systemui`, major Android upgrades can destabilize overlay windows or touch interception.

### Emergency Recovery (Bootloop & Crash Mitigation)

Before taking any system OTA or updating `com.android.systemui`, **disable EdgeSwipe + inside Vector / LSPosed Manager first**.

1. **Built-In Automatic Circuit Breaker**: Three consecutive unhandled exceptions inside a single SystemUI launch automatically disable the hook engine (`circuit_broken = true`) without disabling your ROM.
2. **KernelSU Safe Mode**: Reboot and repeatedly press **Volume Down** during startup to enter KernelSU Safe Mode, then disable the module in your Xposed manager.
3. **ADB / Recovery Uninstall**:
   ```bash
   # Remove the app (if SystemUI keeps crashing on boot with ADB root/recovery access)
   adb uninstall me.edfork.ohoplus
   # Or restart SystemUI after disabling scope in Xposed Manager
   adb shell su -c "pkill -f com.android.systemui"
   ```

## Building & Installing from Source

### Prerequisites

- **JDK 17–25** (configured via `JAVA_HOME`; bytecode targets Java 17)
- **Android SDK** with **Android 17 (`compileSdk = 37`)** platform and recent Build-Tools
- **GitHub Account + Personal Access Token (`read:packages`)**: Required by [`settings.gradle.kts`](settings.gradle.kts) to download `tribalfs/oneui-design`, `sesl-androidx`, and `sesl-material-components-android` from GitHub Packages (`https://maven.pkg.github.com/tribalfs/*`).

### 1. Configure Local Credentials

Copy [`local.properties.example`](local.properties.example) to `local.properties` (gitignored) and fill in your SDK path and GitHub credentials, or export `GPR_USER` and `GPR_KEY` in your shell:

```bash
cp local.properties.example local.properties
# Edit local.properties with sdk.dir, gpr.user, and a read:packages PAT for gpr.key
# Or export via environment variables:
export GPR_USER="your-github-username"
export GPR_KEY="your-github-read-packages-pat"
```

### 2. Run Unit Tests & Build APK

```bash
# Run pure-Kotlin JVM tests (:core — 26 tests covering recognizer, hit-tester, geometry, config, GIF & Fluid formatter)
./gradlew :core:test

# Build R8-minified Release APK (output: app/build/outputs/apk/release/app-release.apk)
./gradlew :app:assembleRelease
```

> **Signing Note**: For local developer convenience, `release` in [`app/build.gradle.kts`](app/build.gradle.kts) currently points `signingConfig` to the local `debug` keystore so debug and release builds upgrade seamlessly in-place. Before publishing signed public releases, configure your own private release keystore in an untracked `keystore.properties` file.

### 3. Install & Activate on Device

1. **Install the APK**:
   ```bash
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```
2. **Grant Root (Optional — Needed for Root Shell Presets & Quick UI Diagnostics)**: Approve `EdgeSwipe +` (`me.edfork.ohoplus`) in **KernelSU / Magisk / APatch**.
3. **Enable Xposed Scope**: Open **Vector Manager / LSPosed** → enable **EdgeSwipe +** → ensure **only `com.android.systemui`** is checked in scope.
4. **Restart SystemUI or Reboot**: Restart `com.android.systemui` (or reboot once) so the SystemUI hook initializes; the app header pill will show **`Running`** (and **`Root ✓`** if granted).
5. **ColorOS Fluid Cloud (Optional)**: On ColorOS devices, open **EdgeSwipe + → Custom Shell Presets** to grant Notification / Promoted Fluid Cloud permission and customize running (`PROGRESS`) and 3-second completion (`DONE` / `ERROR`) templates.

For technical specifications, see [`docs/gesture-spec.md`](docs/gesture-spec.md) and [`docs/discovery.md`](docs/discovery.md).

## Risk Warning & Disclaimer

> [!WARNING]
> **Read Carefully Before Use**: Unlocking bootloaders, granting Root access, running custom `UID 0` shell commands, and hooking `com.android.systemui` carry significant technical, security, and warranty risks. By compiling, installing, or using this software, you acknowledge and accept all terms below.

1. **Bootloader Unlock, Warranty & Integrity**
   - Unlocking a bootloader and running Root / Xposed frameworks will typically void device warranty, downgrade Widevine DRM (`L1 → L3`), break Play Integrity / Strong Integrity checks, and interfere with banking, digital wallet, NFC transit, or enterprise MDM apps.
2. **SystemUI Hooking & Stability**
   - Injecting `TYPE_NAVIGATION_BAR_PANEL` overlays and `SPY InputMonitor` receivers into `com.android.systemui` can cause SystemUI freezes, missed touch events, visual artifacts, or bootloops across unsupported firmware builds or OS updates.
3. **Root (`UID 0`) Shell Execution & Privacy**
   - Custom Shell presets execute arbitrary scripts with either standard app shell or full **`root` (`UID 0`)** privileges inside `me.edfork.ohoplus:shell`. Misconfigured commands can damage system partitions or user data, and clipboard/Fluid Cloud templates may briefly expose command output on the lock screen or status pill if enabled.
4. **Third-Party Detection**
   - Active Xposed modules inside SystemUI and persistent `su` integrations may be flagged by anti-cheat software, games, financial apps, or corporate compliance checks, resulting in warnings, feature blocks, or account bans. You assume sole responsibility for such risks.
5. **Lawful Personal Use & "AS IS" Warranty**
   - Intended strictly for lawful personal customization and interoperability research on devices you own or are explicitly authorized to modify.
   - **THIS SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED.** IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES ARISING FROM USE OR MISUSE OF THIS SOFTWARE.

## License & Compliance

- All modules in this repository (`:core`, `:rom`, `:hidden-api`, `:engine`, `:app`) are licensed under the **[MIT License](LICENSE)**.
- Open-source library versions, licenses, external host runtime credits (`LSPosed / Vector`, `KernelSU`), and trademark notices are documented in **[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)**.
