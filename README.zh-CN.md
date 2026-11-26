<div align="center">
  <p>
    <img src="assets/edgeswipe-plus-logo.svg" alt="EdgeSwipe + Logo" width="120" height="120" />
  </p>
  <h1>EdgeSwipe +</h1>
  <p><strong>面向 Android 14–17、ColorOS 折叠屏与流体云的清洁实现 Root + LibXposed 单手边缘手势引擎</strong></p>
  <p>
    <a href="README.md">English</a> | <strong>简体中文</strong>
  </p>
  <p>
    <a href="app/build.gradle.kts"><img src="https://img.shields.io/badge/version-1.0--ant-d91e2a.svg" alt="Version 1.0-ant" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="MIT License" /></a>
    <a href="gradle/libs.versions.toml"><img src="https://img.shields.io/badge/Kotlin-2.2.10-7F52FF.svg" alt="Kotlin 2.2.10" /></a>
    <a href="app/src/main/resources/META-INF/xposed/module.prop"><img src="https://img.shields.io/badge/Android-API%2034%2B%20%7C%20Root%20%7C%20LibXposed%20102%20%2F%2082-3ddc84.svg" alt="Android API 34+ | Root | LibXposed 102 / 82" /></a>
  </p>
</div>

---

## 简介

**EdgeSwipe +**（包名：`me.edfork.ohoplus`，当前版本：**`1.0 Ant` / `1.0-ant`**，`versionCode = 100`）是一款面向 **Root + LSPosed / Vector（支持现代 `LibXposed API 102` 与传统 `API 82`）** 的清洁实现（Clean-Room）Android 边缘手势引擎，兼容 **Android 14–17（`minSdk = 34`、`compileSdk = 37`、`targetSdk = 37`）**。引擎寄生于 `SystemUI` 进程，提供低延迟边缘手柄、56 项手势动作、折叠屏外屏 / 内屏双几何配置、原生 ColorOS 侧滑返回无感共存（突破 AOSP `200dp` 手势排除区限制），以及面向自定义 Shell 指令的 ColorOS 流体云实时胶囊提示。

> [!CAUTION]
> **高权限系统级修改警告（SystemUI Hook 与 Root 执行）**：**EdgeSwipe +** 会向 **`com.android.systemui`** 注入运行时 Xposed Hook，挂载 **`TYPE_NAVIGATION_BAR_PANEL (2024)` + `PRIVATE_FLAG_TRUSTED_OVERLAY`** 边缘窗口与 **`SPY InputMonitor`** 输入监听以抑制激活手柄区域内的系统侧滑返回，并可在独立进程 `:shell` 中通过 `libsu` 以 **`UID 0` (`root`)** 权限执行自定义 Shell 指令。不兼容的固件版本、未适配的 ROM 修改或系统 OTA 升级可能导致 SystemUI 崩溃或无法开机。请务必在启用前仔细阅读 **[测试范围与兼容性](#测试范围与兼容性)** 及 **[风险提示与免责声明](#风险提示与免责声明)**。

## 核心特性

- **高精度 6 槽位边缘手势引擎**
  - **6 个独立手柄槽位**：左右两侧各支持最多 3 个手柄（主控点 + 2 个扩展槽位），每个槽位均支持独立开关、竖屏 / 横屏尺寸与纵向位置滑块、ARGB 配色，以及**完全隐藏手柄**模式（待机与触发时均不显示边缘指示条）。
  - **两段式状态机（`:core`）**：支持 6 方向手势触发（**短滑** 水平 / 斜上 / 斜下 + **悬停** 水平 / 斜上 / 斜下），可自定义悬停判定时间、触发距离、角度分区线、垂直滑动防误触取消区、回拉取消以及输入法键盘避让。
  - **智能场景自动隐藏**：通过 `ITaskStackListener` 与系统状态监听，支持锁屏隐藏、桌面隐藏、控制中心 / 通知栏展开隐藏、横屏隐藏、折叠外屏隐藏及自定义应用例外名单。
- **56 项内置动作与纯 View 交互浮层**
  - **系统导航与窗口管理**：返回、主页、多任务、切换上一应用、音量 / 亮度与媒体控制、通知 / 快捷面板、任务切换器，以及适配 ColorOS / AOSP 的**分屏视图**、**快速弹出视图**、**最小化弹窗**、**以小窗启动应用**。
  - **纯原生 `View` 交互面板**：虚拟触控板、快捷键面板、快速工具栏、快速启动器、悬浮导航键、屏幕放大镜、亮屏时长面板，以及基于 `AppWidgetHost` 的**小组件弹窗**（`WidgetPopupActivity`）。
  - **区域截图与自定义 Shell**：矩形 / 椭圆区域截屏、截图钉选到屏幕、基于纯 Kotlin `AnimatedGifEncoder`（`GIF89a`）的**区域 GIF 录制**，以及普通 Shell / **`Root (uid=0)` Shell** 自定义指令预设。
- **折叠屏双形态与 ColorOS 深度适配**
  - **独立或统一内外屏配置**：外屏（`COVER`）与内屏（`MAIN`）分别保存手柄几何与绑定动作，支持一键开启**内外屏统一操作**，并在折叠 / 展开 / 旋转切换时按实时 `WindowMetrics.density` 自动重排。
  - **零冲突侧滑共存**：在 ColorOS 上伴生 Hook `SideGestureDetector` / `OplusSideGesturePreProcess`（非 ColorOS 设备自动降级至 AOSP `EdgeBackGestureHandler`），精准接管手柄区触摸而无需受限于 AOSP 单侧 `200dp` 排除区限制，手柄外区域 100% 保留系统原生侧滑返回。
  - **ColorOS 多窗与录屏适配**：反射适配 `OplusSplitScreenManager`、`OplusZoomWindowManager`、`FlexibleWindowManager`（支持折叠内屏全屏/分屏/浮窗/迷你小窗及系统录屏入口），非 ColorOS 自动切换标准 AOSP 接口。
- **ColorOS 流体云（Fluid Cloud）实时胶囊**
  - **Shell 指令全周期胶囊提示**：仅限 ColorOS 机型，通过 `FluidCloudProvider` 在命令触发时持续显示**执行中胶囊（`PROGRESS`）**，命令完成后切换为结果胶囊并在 **3 秒无操作后自动消失**（`DONE` / `ERROR`）。
  - **灵活模板与快捷剪贴板**：支持 `{name}`、`{stdout}`、`{stderr}`、`{output}`、`{error}`、`{exitCode}`、`{durationMs}` 变量模板，并内置跨设备剪贴板推送 / 拉取一键预设模板。
- **OneUI 8 自适应设置端与严格进程隔离**
  - **折叠双栏设置界面**：基于 `oneui-design` + SESL 构建（大屏自适应 `SlidingPaneLayout` 双栏布局），配备固定吸顶标题栏、丝滑过渡动画、实时 Root 与引擎运行状态胶囊、可视化角度/配色编辑器、快捷设置磁贴与 SAF JSON 备份还原。
  - **零依赖冲突隔离**：`:engine` 运行于 `com.android.systemui`，全程使用纯 Android `View` 自绘，严禁引入 AppCompat / Material / SESL 依赖，彻底规避与 SystemUI 内置 AndroidX 发生类冲突。

## 系统架构

```mermaid
flowchart LR
  subgraph AppProc["me.edfork.ohoplus（设置端与跨进程提供者）"]
    UI["MainActivity + WidgetPopupActivity<br/>（OneUI 8 / SESL 双栏设置界面）"]
    CFG["ConfigProvider<br/>（配置 JSON 与状态同步 IPC）"]
    FC["FluidCloudProvider &amp; Controller<br/>（ColorOS 流体云实时更新）"]
    UI --> CFG
    UI --> FC
  end

  subgraph ShellProc["me.edfork.ohoplus:shell（独立隔离进程）"]
    EXEC["ShellExecService（AIDL）<br/>（libsu Root uid=0 / 普通 sh 执行器）"]
  end

  subgraph SysUI["com.android.systemui（Xposed 运行时宿主）"]
    ENTRY["ModernXposedEntry（API 102）<br/>LegacyXposedEntry（API 82）"]
    BOOT["SystemUiBootstrap<br/>（连续 3 次崩溃自动熔断）"]
    CTRL["OhoEngineController<br/>（SPY InputMonitor + :core 识别器<br/>+ G2 曲线指示器 + 浮层体系）"]
    HOOK["SideBackSuppressor &amp; WmShellBridge<br/>（ColorOS / AOSP 系统桥接层）"]
    ENTRY --> BOOT --> CTRL
    CTRL --> HOOK
  end

  CTRL <-- "Binder ContentProvider<br/>（调用方 UID 白名单校验）" --> CFG
  CTRL -- "AIDL 指令执行 IPC<br/>（调用方 UID 白名单校验）" --> EXEC
  CTRL -- "ColorOS 流体云阶段通知" --> FC
```

## 安全与隔离模型

- **最小作用域原则**：模块作用域**仅需勾选 [`com.android.systemui`](app/src/main/resources/META-INF/xposed/scope.list)**，无需且不应勾选 `system_server`（系统框架），将任何潜在异常隔离在 SystemUI 单进程内。
- **3 次异常自动熔断**：`SystemUiBootstrap` 对每个生命周期与 Hook 阶段进行异常捕获；若单次 SystemUI 启动周期内连续出现 3 次未捕获异常，引擎将自动触发熔断停用（`isCircuitBroken = true`），防止 SystemUI 循环崩溃。
- **跨进程 UID 白名单校验**：`ConfigProvider`、`FluidCloudProvider` 与隔离服务 `ShellExecService`（运行于 `me.edfork.ohoplus:shell`）均通过 Binder 校验调用方 UID 与包名，仅放行 `com.android.systemui`、`SYSTEM_UID`、授权范围的 `root` 及自身进程；Shell 执行超时严格限制在 `500 ms` 至 `60,000 ms`。
- **零存根泄漏与零联网权限**：[`:hidden-api`](hidden-api/) 与 `libxposed:api` 仅作为 `compileOnly` 编译期存根存在，R8 Release 构建完成后不残留任何系统存根类；应用不声明 `INTERNET` 网络权限，无任何后台遥测或联网行为。

## 仓库目录结构

```text
.
├── assets/                     # 项目文档矢量 Logo
├── docs/                       # 系统勘察报告与清洁实现手势数学规范
├── gradle/
│   ├── libs.versions.toml      # 统一依赖库、AGP 与 Kotlin 版本目录
│   └── wrapper/                # Gradle 9.2.1 Wrapper
├── core/                       # 纯 Kotlin 手势识别状态机、碰撞检测、手柄几何、配置模型、GIF89a 编码与单元测试
├── rom/                        # ROM 识别（ColorOS / AOSP）、侧滑 Hook 规范、多窗口与录屏适配层
├── hidden-api/                 # compileOnly Android / ColorOS / Legacy Xposed 存根（不打包进 DEX）
├── engine/                     # 双入口 Xposed 引擎、SPY InputMonitor、G2 流体曲线指示器、交互浮层与区域截图
├── app/                        # OneUI 8 设置端、ConfigProvider、FluidCloudProvider、ShellExecService 与 R8 规则
├── build.gradle.kts            # 根 Gradle 插件配置
├── settings.gradle.kts         # 模块结构与 GitHub Packages（tribalfs/oneui-design）认证配置
├── local.properties.example    # Android SDK 路径与 GitHub Packages 只读 Token 配置模板
├── LICENSE                     # MIT 开源许可证
└── THIRD_PARTY_NOTICES.md      # 第三方开源组件、外部框架与商标声明
```

## 测试范围与兼容性

本项目主要在以下实机与框架组合下完成开发与完整验证。超出下表范围的设备、ROM 或框架组合均视为**实验性支持**，请谨慎使用。

### 已验证测试矩阵

| 层级 | 已验证实测环境 | 声明 / 兼容目标 | 未测试 / 不支持范围 |
| :--- | :--- | :--- | :--- |
| **机型与系统 ROM** | **OPPO Find N6**（`PLP110` 折叠外屏 + 内屏），**ColorOS 17 / Android 17**（`SDK 37`） | Android 14–17（`minSdk = 34`、`compileSdk = 37`、`targetSdk = 37`），ColorOS 14–17 与 AOSP | One UI、HyperOS/MIUI、OriginOS 或深度魔改且未经过实机回归的第三方 GSI |
| **Xposed 框架** | **Vector Manager `2.2`**（`LibXposed API 102`） | `LibXposed API 101–102`（Vector / 现代 LSPosed）及传统 Xposed `API 82` 双入口 | 低于 `API 82` 的旧版框架 |
| **Root 框架** | **KernelSU Next `v3.4.2`** | 标准 `su` + `libsu`（`6.0.0`），用于 `:shell` `uid=0` 指令执行与界面状态检测 | Magisk / APatch 在不同 SELinux 规则下的自定义 Root Shell 表现尚未真机验证 |
| **ColorOS 专属特性** | **ColorOS 17 流体云**（`FluidCloudProvider`）与 ColorOS 分屏 / 浮窗 / 迷你小窗 / 全景虚拟屏 | 支持 `POST_PROMOTED_NOTIFICATIONS` 实时活动的 ColorOS 设备 | 非 ColorOS ROM 将回退至 AOSP 分屏/自由窗口，不展示流体云胶囊 |

### 系统 Hook 与 OTA 脆弱性提示

- **ColorOS 私有类与接口**：侧滑抑制与多窗口切换反射调用 `SideGestureDetector`、`OplusSideGesturePreProcess`、`OplusSplitScreenManager`、`OplusZoomWindowManager`、`FlexibleWindowManager` 等系统接口，系统 OTA 或 `SystemUI` 更新可能更改方法签名导致部分功能失效。
- **SystemUI 宿主机制**：引擎直接运行在 `com.android.systemui` 进程内，跨大版本 Android 升级前务必验证模块兼容性。

### 紧急恢复指南（防变砖与崩溃回退）

在进行任何系统 OTA 升级或更新 `com.android.systemui` 前，请**先在 Vector / LSPosed 管理器中关闭 EdgeSwipe + 模块**。

1. **内置崩溃熔断保护**：同一 SystemUI 周期内连续发生 3 次未捕获异常时，模块会自动熔断停用引擎（`circuit_broken = true`），避免无限崩溃重启。
2. **KernelSU 安全模式**：重启设备并在开机阶段连续按**音量下键**触发 KernelSU Safe Mode，开机后在 Xposed 管理器中取消勾选本模块。
3. **ADB / Recovery 应急清理**：
   ```bash
   # 如 SystemUI 持续崩溃且已连接有 Root/Recovery 权限的 ADB，直接卸载模块应用
   adb uninstall me.edfork.ohoplus
   # 或在管理器停用作用域后重启 SystemUI
   adb shell su -c "pkill -f com.android.systemui"
   ```

## 从源码编译与安装

### 构建环境要求

- **JDK 17–25**（设置 `JAVA_HOME` 环境变量；字节码编译目标为 Java 17）
- **Android SDK**：需安装 **Android 17（`compileSdk = 37`）** 平台及对应 Build-Tools
- **GitHub 账号与只读访问令牌（PAT，`read:packages` 权限）**：[`settings.gradle.kts`](settings.gradle.kts) 需要凭据从 GitHub Packages（`https://maven.pkg.github.com/tribalfs/*`）拉取 `oneui-design`、`sesl-androidx` 与 `sesl-material-components-android` 依赖。

### 1. 配置本地构建凭据

将 [`local.properties.example`](local.properties.example) 复制为 `local.properties`（已被 `.gitignore` 忽略）并填写 Android SDK 路径与 GitHub Packages 凭据，或直接导出环境变量 `GPR_USER` 与 `GPR_KEY`：

```bash
cp local.properties.example local.properties
# 在 local.properties 中填写 sdk.dir、gpr.user 与包含 read:packages 权限的 gpr.key
# 或通过环境变量注入：
export GPR_USER="your-github-username"
export GPR_KEY="your-github-read-packages-pat"
```

### 2. 运行单元测试与编译 APK

```bash
# 运行 :core 纯 Kotlin 单元测试（共 26 项用例，覆盖手势识别、命中测试、几何布局、配置迁移、GIF 与流体云格式）
./gradlew :core:test

# 编译启用 R8 混淆与优化的 Release APK（输出路径：app/build/outputs/apk/release/app-release.apk）
./gradlew :app:assembleRelease
```

> **签名说明**：为方便本地开发迭代升级，[`app/build.gradle.kts`](app/build.gradle.kts) 中 `release` 构建类型默认复用本地 `debug` 签名配置。如需公开发布正式版安装包，请通过未纳入版本控制的本地 `keystore.properties` 配置独立发布签名证书。

### 3. 安装与激活步骤

1. **安装 APK**：
   ```bash
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```
2. **授予 Root 权限（可选，用于 Root Shell 预设与状态检测）**：在 **KernelSU / Magisk / APatch** 中授权 `EdgeSwipe +`（`me.edfork.ohoplus`）。
3. **配置 Xposed 作用域**：打开 **Vector Manager / LSPosed** → 启用 **EdgeSwipe +** → **仅勾选 `com.android.systemui`**。
4. **重启 SystemUI 或重启手机**：等待 SystemUI 重新加载后打开应用，顶部状态胶囊将显示**运行中**及 **Root ✓**（若已授权）。
5. **开启 ColorOS 流体云（可选，仅 ColorOS 机型）**：进入 **EdgeSwipe + → 自定义 Shell 指令**，授权通知 / 流体云实时活动权限，即可配置命令执行中与完成后 3 秒自动消失的胶囊样式。

关于手势数学模型与底层架构细节，可参阅 [`docs/gesture-spec.md`](docs/gesture-spec.md) 与 [`docs/discovery.md`](docs/discovery.md)。

## 风险提示与免责声明

> [!WARNING]
> **使用前请仔细阅读**：解锁 Bootloader、授予 Root（`UID 0`）权限、运行自定义 Shell 脚本以及 Hook `com.android.systemui` 涉及较高的系统、安全及保修风险。编译、安装或使用本软件即表示您已充分理解并自愿承担以下全部风险。

1. **Bootloader 解锁、保修与设备完整性**
   - 解锁 Bootloader 并安装 Root / Xposed 框架通常会导致厂商官方保修失效，引起 **Widevine DRM 降级（`L1 → L3`）**、**Google Play Integrity / Strong Integrity 校验失败**，并可能导致银行、移动支付、NFC 交通卡/门禁或企业 MDM 应用拒绝运行。
2. **SystemUI Hook 与系统稳定性风险**
   - 向 `com.android.systemui` 注入 `TYPE_NAVIGATION_BAR_PANEL` 悬浮窗与 `SPY InputMonitor` 事件拦截逻辑，在未适配的 ROM 或系统升级后可能引发界面卡死、触摸失效、显示异常或系统循环崩溃（Bootloop）。
3. **Root (`UID 0`) Shell 执行与隐私风险**
   - 自定义 Shell 预设可通过独立 `:shell` 服务以普通权限或完整 **`root`（`UID 0`）** 权限执行任意命令。不当指令可能损坏系统分区或导致数据丢失；开启剪贴板或流体云输出回显时，命令结果可能在锁屏或状态栏胶囊中短暂可见，请谨慎使用。
4. **第三方反作弊与风控检测**
   - 长期运行 Xposed 模块、Hook 系统界面及持有 `su` 授权可能被部分游戏反作弊系统、即时通讯工具、金融应用或安全风控系统识别，从而引发警告、功能限制或账号封禁，相关后果由使用者自行承担。
5. **合法合规使用与免责条款（“按现状”提供）**
   - 本软件仅用于个人交互体验定制与系统互操作性技术研究，请在**您本人拥有或已获明确授权的设备**上合法使用。
   - **本软件按“现状”（AS IS）提供，不附带任何明示或暗示的担保。** 在任何情况下，作者或版权持有人均不对因使用或无法使用本软件而导致的任何直接、间接、附带、特殊、惩罚性或后果性损害（包括但不限于设备变砖、数据丢失、保修失效、隐私泄露或账号封禁）承担任何责任。

## 许可证与合规声明

- 本仓库所有自研模块（`:core`、`:rom`、`:hidden-api`、`:engine`、`:app`）均采用 **[MIT 许可证](LICENSE)** 开源。
- 第三方依赖库版本与许可详情、外部宿主框架致谢（`LSPosed / Vector`、`KernelSU`）及商标声明，请参阅 **[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)**。
