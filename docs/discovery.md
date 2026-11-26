# P0 勘察报告：OHO+ Rebuild（Root + LSPosed，ColorOS 17 / Android 14–17）

> 本文档为 clean-room 工程勘察记录，基于本地真机只读勘察结果及系统框架/模块管理器只读反编译分析整理，未对目标设备进行任何写入修改。

---

## 1. 目标设备与本地工具链勘察

### 1.1 目标设备（只读实测）

| 项目 | 实测值 | 架构影响 |
|---|---|---|
| 机型 / 代号 | `PLP110`（OPPO Find N6，`OP61A9L1`） | 折叠屏双屏配置与状态切换适配 |
| 系统版本 | `PLP110_17.0.0.109(CN01)`，Android 17（SDK `37`），ColorOS `V17.0.0` | 主目标 `compileSdk=37`、`targetSdk=37`，向下兼容 `minSdk=34` |
| 安全补丁 / SELinux | `2026-09-01` / `Enforcing` | 隐藏 API 与系统操作优先在 SystemUI 或 `uid=0` `RootService` 内完成 |
| 系统语言 | `zh-Hant-TW` | 设置 App 需支持简/繁体中文与英文 |
| Root 方案 | KernelSU Next `v3.4.2`（`com.rifsxd.ksunext`），`/system/bin/su` 存在 | 使用 `libsu` `RootService`（`uid=0`）承接 shell 与系统增强操作 |
| Xposed 框架 | Vector Manager `2.2`（`org.matrix.vector.manager`） | 支持现代 `libxposed` API 102 与旧版 Xposed API 82 |
| 折叠屏硬件与显示 | 外屏 `displayId=0`（`CLOSED`）：`1140×2616`，`520dpi`，最高 `120Hz`<br>内屏 `displayId=2`（展开态）：`2248×2480`，`520dpi`，最高 `120Hz`<br>传感器与服务：`android.hardware.sensor.hinge_angle`、`DeviceStateManager` | 外屏与内屏使用独立手柄几何配置（可选同步动作），折叠/旋转切换时实时重排窗口 |
| 导航与手势设置 | `navigation_mode=2`（全面屏手势）<br>存在 `sidebar_scene_region`、`navigation_bar_gesture_disabled_by_policy=2` | 需精确处理手柄触发区与 ColorOS 原生侧滑返回手势的冲突 |
| 系统桌面 / SystemUI | `com.android.launcher`（`17.3.12`） / `com.android.systemui`（`17.99.02`） | 手势引擎寄生于 `com.android.systemui` 进程 |
| 系统录屏 | `com.oplus.screenrecorder`（`17.5.4`） | 可直接通过系统组件启动录屏 |

### 1.2 本地构建环境与项目标识

- **本机工具链**：JDK `17.0.21.1`、Android SDK `platforms/android-37.0`、`build-tools/36.0.0`、`ndk/27.2.12479018`，本机 Gradle 缓存含 `9.2.1` 与 `9.6.0`。
- **项目标识**：
  - 包名：`me.edfork.ohoplus`
  - 应用名：`OHO+ Rebuild`
  - SDK 范围：`minSdk = 34`（Android 14），`compileSdk = 37`（Android 17），`targetSdk = 37`

---

## 2. ColorOS 17 侧滑返回机制与窗口层级结论

### 2.1 作用域结论

**结论：不需要勾选 `system_server` 作用域，仅需勾选 `com.android.systemui` 作用域即可。**

这样既能获得完整的系统级窗口与输入控制权限，又能将异常影响严格限制在 SystemUI 进程内，避免造成整机软重启。

### 2.2 实测证据（来自 `dumpsys input`、`dumpsys window` 与 `SystemUI.apk` 反编译）

1. **输入监听通道**：
   - `com.android.systemui.navigationbar.gestural.DisplayBackGestureHandlerImpl`（`uid=10171`）在每个显示屏上创建 `InputMonitorCompat("edge-swipe", displayId)`，对应输入通道为 `[Gesture Monitor] edge-swipe`（`NOT_FOCUSABLE | TRUSTED_OVERLAY | SPY`）。
2. **原生边缘窗口层级**：
   - `com.oplus.systemui.navigationbar.gesture.sidegesture.view.SideGestureViewManager` 创建 `ColorSideGestureLeft_displayId_<id>` 与 `ColorSideGestureRight_displayId_<id>`。
   - 窗口类型：`WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL`（`2024`），附加 `PRIVATE_FLAG_TRUSTED_OVERLAY` 以及 `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS | FLAG_SPLIT_TOUCH`。
3. **手势分发与排除区机制**：
   - `EdgeBackGestureHandler` 将边缘手势事件直接委托给 **`com.oplus.systemui.navigationbar.gesture.sidegesture.SideGestureDetector.onMotionEventImpl(MotionEvent, Map)`**。
   - `SideGestureDetector` 内部已维护多组排除区域，包括：`mExcludeRegion`（来自 `ISystemGestureExclusionListener`，AOSP 对普通应用有单侧 `200dp` 限制）、`mSideBarSceneRegion` / `mSmartBarRegion`（监听 `Settings.Secure.sidebar_scene_region`）、`mQuickNotesRegionF`、`mPipExcludedBounds`、`mNavBarOverlayExcludedBounds`。

### 2.3 手柄窗口与侧滑返回冲突解决方案

- **手柄窗口层级**：我们的引擎运行在 `com.android.systemui` 进程内，同样采用 `TYPE_NAVIGATION_BAR_PANEL (2024)` + `PRIVATE_FLAG_TRUSTED_OVERLAY`，为每个启用的手柄创建独立、按实际位置裁剪的精确小窗。
- **ColorOS 主路径**：Hook `com.oplus.systemui.navigationbar.gesture.sidegesture.SideGestureDetector.onMotionEventImpl(MotionEvent, Map)`。
  - 当 `ACTION_DOWN` 落在任一激活手柄的屏幕矩形内时，标记当前指针序列由 OHO+ 接管，并在本次手势生命周期（直至 `ACTION_UP` / `ACTION_CANCEL`）内阻止事件继续进入 `SideGestureDetector` 逻辑（使其绝不触发 `pilferPointers()`）。
  - 手柄区域之外的所有触摸事件 100% 放行，完整保留原生侧滑返回，且**不受 AOSP 200dp 排除区限制**。
- **AOSP 通用降级路径（Android 14–17 非 ColorOS ROM）**：Hook `com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler` 的触摸/排除区判定方法（如 `isWithinInsets` / `onMotionEvent` 或 `DisplayBackGestureHandlerImpl`），实现同等的手柄区精确豁免。

---

## 3. ColorOS 17 多窗口与系统录屏 API 勘察

实测来源：`oplus-framework.jar`、`SystemUI.apk`（`FullscreenTaskOperations`、`SplitToggleHelper`、`ZoomRootTaskController`、`ZoomRootTaskManager`、`ZoomStateManager`）、`SmartSideBar.apk`（`SplitScreenController`、`SuperLinkManager`、`EdgePanelUtils`）。

### 3.1 分屏视图（`run_split_view`）

- **状态检查**：
  - `OplusSplitScreenManager.getInstance().isInSplitScreenMode()`
  - `OplusSplitScreenManager.getInstance().getTopAppSplitScreenState() == 1001`（`STATE_SUPPORT`）
- **触发 / 退出分屏**：
  - 优先调用 `OplusSplitScreenManager.getInstance().splitScreenForTopApp(4 /* SPLIT_SCREEN_FROM_FLOAT_ASSISTANT */)` 或 `OplusStatusBarManager.toggleSplitScreen(4)`（与 `FullscreenTaskOperations.moveTaskToSplitScreen` 一致）。
  - 已在分屏态时调用 `OplusSplitScreenManager.getInstance().dismissSplitScreenMode(...)`。
- **Find N6 折叠内屏关键坑点**：
  - `com.oplus.splitscreen.SplitToggleHelper.toggleSplitScreenMode(int)` 在 `FlexibleWindowManager.getInstance().isSupportPocketStudio(context)` 为 `true`（Find N6 内屏全景虚拟屏模式）时会**直接提前 `return`**，且传入 `type == 3` 会抛 `IllegalArgumentException`。
  - 因此不可盲目调用 `SplitToggleHelper.toggleSplitScreenMode`，应优先使用 `OplusSplitScreenManager.splitScreenForTopApp(4)` / `OplusStatusBarManager.toggleSplitScreen(4)`，并在内屏 Pocket Studio 场景兼容 `FlexibleWindowManager.startTaskToSplit` / `requestSplitWindowOperation`。
- **AOSP 降级**：WMShell `SplitScreenController` 或 `IActivityTaskManager` 分屏接口。

### 3.2 以弹窗启动应用（`launch_popup`）

- **ColorOS 实现**：
  - 调用 `OplusZoomWindowManager.getInstance().startZoomWindow(intent, bundle, userId, "com.android.systemui")`，其中 `bundle.putInt("extra_window_mode", 100)`（`OplusZoomWindowManager.WINDOWING_MODE_ZOOM = 100`）。
  - 可选前置检查 `isSupportZoomMode(pkg, userId, "com.android.systemui", null)`。
- **AOSP 降级**：`ActivityOptions.makeBasic()` 设置 `setLaunchWindowingMode(5 /* WINDOWING_MODE_FREEFORM */)` 与 `setLaunchBounds(rect)`。

### 3.3 快速弹出视图（`run_popup_view`，全屏 ↔ 浮窗切换）

- **状态查询**：通过 `OplusZoomWindowManager.getInstance().getCurrentZoomWindowState()` 获取 `OplusZoomWindowInfo`。
- **全屏 → 浮窗**：
  - 优先采用与 `FullscreenTaskOperations.moveTaskToFreeform(int taskId)` 一致的路径：`WindowContainerTransaction` + `bundle.putInt("android.activity.windowingMode", 100)`，或 `FlexibleWindowManager.getInstance().toggleFlexibleWindow(null, topTaskId, true, true)`。
  - 失败时降级调用 `OplusZoomWindowManager.getInstance().startZoomWindow(topTask.baseIntent, bundle(extra_window_mode=100), userId, pkg)`。
- **浮窗 → 全屏**：
  - 调用 SystemUI 内 `ZoomRootTaskController.requestChangeZoomState(taskId, 4 /* CHANG_ZOOM_TASK_TO_FULL */, true, false)` 或 `FlexibleWindowManager.getInstance().notifyTaskToFullScreen(taskId)`。

### 3.4 最小化弹出窗口（`min_popup_view`）

- 查询 `getCurrentZoomWindowState()`：
  1. 当前为正常浮窗（`windowType == 1`）：调用 `OplusZoomWindowManager.getInstance().startMiniZoomFromZoom(int)` 或 `ZoomRootTaskController.requestChangeZoomState(taskId, 1 /* CHANG_ZOOM_TASK_TO_MINI */, true, false)`，将其挂起为迷你小窗/贴边气泡。
  2. 当前已是迷你小窗（`windowType == 2`）：调用 `ZoomRootTaskController.requestChangeZoomState(taskId, 2 /* CHANG_ZOOM_TASK_TO_ZOOM */, true, false)` 恢复为标准浮窗。
  3. 当前无浮窗：自动降级为将当前前台全屏应用转为浮窗（与原版行为一致）。

### 3.5 系统录屏（`screen_recorder`）

- 从设备 `KEYLOG_OplusModifierShortcutManager` 实测确认：启动 `com.oplus.screenrecorder/.MainActivity` 并传入 `recorder_entrance = "SystemUIControl"`。
- 非 ColorOS 设备降级为标准系统录屏 Intent 或自研录屏入口。

---

## 4. Vector Manager 2.2 与 Xposed API 兼容性结论

经反编译 `vector_manager.apk`（`pr1.java`、`IManagerService.java`）并核对 Vector v2.2 特性：

- **现代接口（Android 17 / Vector 2.2）**：Vector 2.2 完整支持 **`io.github.libxposed:api:102.0.0`**（Maven Central，Apache-2.0），通过 `META-INF/xposed/java_init.list`、`META-INF/xposed/module.prop`（`minApiVersion`、`targetApiVersion`、`staticScope`）、`META-INF/xposed/scope.list` 加载模块，并支持热重载。
- **传统接口（Android 14–16 / 经典 LSPosed）**：Vector 同样保留对 Legacy Xposed API 82（`assets/xposed_init` + Manifest `xposedmodule` / `xposedminversion` / `xposedscope`）的兼容；且同时打包两套入口时，Vector 会优先识别 `META-INF/xposed/java_init.list`，而经典 LSPosed 1.9/1.10 会读取 `assets/xposed_init`。
- **工程决策**：构建**双入口 `HookBridge` 抽象层**：
  - `ModernXposedEntry`（基于 `libxposed:api:102.0.0`，`minApiVersion=101`、`targetApiVersion=102`）；
  - `LegacyXposedEntry`（基于 `de.robv.android.xposed:api:82`）；
  - 二者统一转交内部 `EngineBootstrap`，确保逻辑零重复。

---

## 5. UI 库（SESL / OneUI Design）可行性与依赖结论

- **依赖可用性**：`tribalfs/oneui-design`（如 `io.github.tribalfs:oneui-design:0.9.20+oneui8`，MIT）及配套 `sesl-androidx` / `sesl-material-components-android`（Apache-2.0）已升级支持 Gradle 8.14+/9.x、AGP 8.13+/9.x、Kotlin 2.2+ 与 `compileSdk 37`。
- **认证要求**：仓库托管于 GitHub Packages（`https://maven.pkg.github.com/tribalfs/*`），需提供 GitHub 用户名与只读 `read:packages` Personal Access Token（PAT）。凭据仅保存在本地未追踪的 `local.properties` 或 `~/.gradle/gradle.properties`，严禁提交至版本库。
- **Material 3 备选门槛**：若在 P1 实际拉取/编译时出现与 `compileSdk 37` 或 AGP 9 的阻塞性冲突且无法在 1 天内解决，立即切换为 Material 3 动态取色方案。
- **进程 UI 隔离**：`engine/`（运行于 SystemUI 进程）的所有悬浮窗（手柄、动画、快速工具、任务切换器、虚拟触控板等）一律使用**纯 Android `View` 自绘**，严禁引入 SESL / AppCompat / Material 依赖，彻底避免与 SystemUI 内置 AndroidX 发生类冲突。

---

## 6. 架构微调与关键风险更新

1. **最小作用域**：模块仅需勾选 `com.android.systemui`，移除对 `system_server` 作用域的依赖，显著降低系统级故障风险。
2. **崩溃熔断机制**：SystemUI 入口统一包裹异常捕获；同一 SystemUI 启动周期内若引擎连续发生 3 次未捕获异常，自动熔断停用引擎，防止 SystemUI 循环崩溃。
3. **跨版本封装**：所有 ColorOS 私有接口（`OplusZoomWindowManager`、`OplusSplitScreenManager`、`FlexibleWindowManager`、`ZoomRootTaskController`）与 Android 14–17 隐藏 API 统一经由反射/存根隔离层访问，按 `Build.VERSION.SDK_INT` 分支并提供 AOSP 降级路径。
4. **设备操作合规**：任何修改设备的 `adb` 命令（安装、写设置、`su`、重启 SystemUI 等）均须提前向用户报告命令全文、目的与风险，获批后方可执行。
