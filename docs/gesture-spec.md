# Clean-Room 手势引擎与行为规范（`core/` 规格说明）

> 本文档为 clean-room 工程设计规范，定义手势触发区几何、6 方向状态机、视觉动画及场景规则的精确数学模型与默认参数，供 `core/`（JVM 单元测试）与 `engine/`（SystemUI 运行时）直接实现。不包含任何第三方源码、布局或资源。

---

## 1. 手柄布局与折叠屏多配置模型

### 1.1 手柄槽位定义

支持左右两侧各最多 **3 个**独立手柄，共 **6 个**槽位（索引 `0..5`）：

| 索引 | 侧别 | 组别 | 默认开关 |
|---|---|---|---|
| `0` | 左侧（`LEFT`） | 主手柄（组 1） | 开 |
| `1` | 右侧（`RIGHT`） | 主手柄（组 1） | 开 |
| `2` | 左侧（`LEFT`） | 副手柄（组 2） | 关（按需添加） |
| `3` | 右侧（`RIGHT`） | 副手柄（组 2） | 关（按需添加） |
| `4` | 左侧（`LEFT`） | 副手柄（组 3） | 关（按需添加） |
| `5` | 右侧（`RIGHT`） | 副手柄（组 3） | 关（按需添加） |

每个手柄独立配置：
- `enabled: Boolean`
- 竖屏几何：`sizePercent (0..100)`、`positionPercent (0..100)`
- 横屏几何：`landSizePercent (0..100)`、`landPositionPercent (0..100)`
- 外观：`colorArgb: Int`（含 Alpha 透明度）
- 短滑 3 方向动作：`shortHorizontal`、`shortDiagUp`、`shortDiagDown`
- 长滑开关与 3 方向动作：`longSwipeEnabled: Boolean`、`longHorizontal`、`longDiagUp`、`longDiagDown`

### 1.2 折叠屏双 Profile 与独立配置

为适配 Find N6 等折叠设备，配置按显示形态拆分为两个独立几何 Profile：
- `DisplayProfile.COVER`：外屏（如 `1140×2616`）
- `DisplayProfile.MAIN`：内屏展开态（如 `2248×2480`）

每个 Profile 独立保存：
- 左右手柄宽度灵敏度（竖屏与横屏各自保存）；
- 6 个手柄各自的开关、位置、大小；
- 可选全局开关 `syncActionsAcrossProfiles`：开启时外屏与内屏共享手势绑定动作，关闭时可分别为外屏和内屏绑定不同动作。

### 1.3 触摸宽度（灵敏度）计算

- **基础尺寸**：基准触摸宽度 `BASE_WIDTH = 12dp`；可见指示条宽度 `VISIBLE_BAR_WIDTH = 4.5dp`。
- **灵敏度滑块 `S ∈ [0, 100]`** 默认值：
  - 主屏竖屏：左 `40`，右 `40`
  - 外屏竖屏：左 `50`，右 `50`
  - 横屏：左 `50`，右 `50`
- **动态保底规则**：
  - 当输入法（IME）弹出或处于锁屏状态时：有效 `S_eff = max(S, 40)`；
  - 当检测到全屏防误触死区应用时：有效 `S_eff = max(S, 50)`；
  - 其余情况：`S_eff = S`。
- **宽度像素公式**：
  ```text
  widthPx = BASE_WIDTH_PX + (3 * BASE_WIDTH_PX * S_eff) / 100
  // 即 S_eff=0 时为 12dp，S_eff=100 时为 48dp
  if (profile == COVER) {
      widthPx = (widthPx * 1.5f).toInt()
  }
  widthPx = max(widthPx, scaledTouchSlop)
  ```

### 1.4 手柄高度与纵向位置计算

设当前屏幕高度为 `screenH`，顶部安全/状态栏避让为 `topInset`，底部导航/避让边距为 `bottomMargin`：
- `sizePct ∈ [0, 100]`：手柄长度百分比；
- `posPct ∈ [0, 100]`：纵向位置百分比（数值越大越靠上，仅在 `posPct=0` 时贴近底部边距）。

```text
minH = screenH / 10
maxAvailableH = screenH - topInset - bottomMargin
rawH = minH + ((screenH - topInset + bottomMargin - minH) * sizePct) / 100
heightPx = min(rawH, maxAvailableH)

movableRange = max(0, screenH - heightPx - bottomMargin - topInset)
topY = topInset + ((100 - posPct) / 100f * movableRange).toInt()
```

### 1.5 键盘弹出避让（适配键盘上移）

当开启 `adjustForKeyboard` 且输入法可见（`imeHeight > 0`），且当前设备处于外屏或非折叠屏竖屏时：
1. 计算避让上限：`limitBottom = if (imeHeight > screenH / 2 || imeHeight == 0) (screenH * 3 / 5 - bottomMargin) else (screenH - imeHeight)`；
2. 若 `topY + heightPx > limitBottom`：
   - 优先整体上移：`topY = limitBottom - heightPx`；
   - 若上移后 `topY < 0`：置 `topY = 0`，并将 `heightPx = limitBottom`。
3. 当存在多个激活手柄时，上移后若底层副手柄（组 2/3）顶部超出主手柄顶部，可按配置临时隐藏被挤压的手柄。

---

## 2. 6 方向手势识别状态机（纯 Kotlin 核心算法）

`core` 模块中的 `GestureRecognizer` 不依赖任何 `android.view.*` 视图框架，接收标准化点坐标与时间戳 `(x, y, timeMs, pointerId, isStylusOrLongKey)` 进行纯逻辑状态转移，可直接运行 JVM 单元测试。

### 2.1 坐标系与物理量定义

设按下点为 `(downX, downY)`，按下时间为 `downTimeMs`，当前点为 `(x, y)`，当前时间为 `timeMs`，屏幕短边为 $W_{\text{short}} = \min(\text{screenWidth}, \text{screenHeight})$：

- **向内水平位移**（以向屏幕中心滑动为正）：
  - 左侧手柄：$\Delta x_{\text{in}} = x - \text{downX}$
  - 右侧手柄：$\Delta x_{\text{in}} = \text{downX} - x$
- **向上纵向位移**（以向上滑动为正）：
  - $\Delta y = \text{downY} - y$
- **欧氏总位移与分量**：
  - $d = \sqrt{\Delta x_{\text{in}}^2 + \Delta y^2}$
  - $|\Delta x| = |\Delta x_{\text{in}}|$，$|\Delta y| = |\Delta y|$
  - 历史最大值：$d_{\max} = \max(d_{\max}, d)$，$x_{\max} = \max(x_{\max}, |\Delta x|)$
- **斜率比**：
  - $k = \frac{|\Delta y|}{\max(|\Delta x|, 10^{-4})}$

### 2.2 距离与停留时间阈值

| 参数 | 默认滑块值 | 计算公式 | 默认典型值 |
|---|---|---|---|
| 短滑触发距离 $D$ | `shortDist = 20`（`0..100`） | `unit = W_short / 10`<br>$D = \text{unit} + \lfloor (\text{shortDist} \times \text{unit}) / 30 \rfloor$ | 约 $16.7\% \cdot W_{\text{short}}$ |
| 长滑触发距离 $E$ | `longDist = 50`（`0..100`） | $E = \lfloor 0.25 \cdot W_{\text{short}} + 0.75 \cdot W_{\text{short}} \cdot (\text{longDist} / 100) \rfloor$ | 约 $62.5\% \cdot W_{\text{short}}$ |
| 长滑停留时间 $T_{\text{hold}}$ | `longHoldStep = 6`（单位 `50ms`） | $T_{\text{hold}} = \text{longHoldStep} \times 50\text{ ms}$ | `300 ms` |
| 单次手势超时 | 固定 | `3000 ms` | `3000 ms` |

### 2.3 方向角度分区（斜率比阈值）

角度分区以斜率比 $\tan\theta$ 表示，用户可在角度设置界面拖动调整（系统分别保存短滑与长滑两组边界）：

- **短滑默认边界**：
  - 上滚动取消线 $s_1 = 3.732$（约 $+75^\circ$）
  - 斜上 / 水平分界 $s_2 = 0.466$（约 $+25^\circ$）
  - 水平 / 斜下分界 $s_3 = -1.000$（约 $-45^\circ$）
  - 下滚动取消线 $s_4 = -3.732$（约 $-75^\circ$）
- **长滑默认边界**：
  - 上滚动取消线 $l_1 = 3.732$（约 $+75^\circ$）
  - 斜上 / 水平分界 $l_2 = 0.364$（约 $+20^\circ$）
  - 水平 / 斜下分界 $l_3 = -0.577$（约 $-30^\circ$）
  - 下滚动取消线 $l_4 = -3.732$（约 $-75^\circ$）

**方向判定规则**：
1. 设当前是否进入长滑候选态：`isLongCandidate = longSwipeEnabled && (d > E)`。
2. 若 $\Delta y > 0$（向上）：
   - 若 $k > (isLongCandidate ? l_1 : s_1)$ → `SCROLL_CANCEL_UP`（视为垂直滑动，取消手势）；
   - Else 若 $isLongCandidate$ 且 $k > l_2$ 且长滑斜上动作已绑定 → `LONG_DIAG_UP`；
   - Else 若 $k > \min(l_2, s_2)$（仅在非长滑候选或无长滑斜上时，按短滑边界 $s_2$）→ 若 `isLongCandidate && longDiagUpBound` 为 `LONG_DIAG_UP`，否则为 `SHORT_DIAG_UP`（若短滑斜上未绑定，回退到水平）；
   - Else → 水平方向。
3. 若 $\Delta y < 0$（向下）：
   - 若 $k > |(isLongCandidate ? l_4 : s_4)|$ → `SCROLL_CANCEL_DOWN`（取消手势）；
   - Else 对称使用 $|l_3|$ / $|s_3|$ 判定 `LONG_DIAG_DOWN` / `SHORT_DIAG_DOWN`（未绑定则回退到水平）。
4. 水平方向判定：`isLongCandidate && longHorizontalBound` → `LONG_HORIZONTAL`，否则 `SHORT_HORIZONTAL`。

> 注：长滑触发前要求满足**长滑停留条件**——当处于长滑候选态时，连续采样帧间位移 $\Delta p < \text{touchSlop} / 3$ 持续达到 $T_{\text{hold}}$（扣除自 `ACTION_DOWN` 起已消耗时间，至少 `0ms`）才确认进入正式长滑触发状态。

### 2.4 取消、防误触与触发策略

1. **忽略与取消条件**：
   - 多指按下（`pointerId > 0`）直接忽略；
   - 向边缘外滑出：$\Delta x_{\text{in}} < -\text{touchSlop}$ 判定方向错误并取消；
   - 明显回拉取消：当 $d_{\max} > D$ 后，若 $d < d_{\max} / 2$ 或 $|\Delta x| < x_{\max} - 2 \cdot (W_{\text{short}} / 10)$，立即取消本次手势；
   - 垂直滑动取消：方向判定为 `SCROLL_CANCEL_UP` / `SCROLL_CANCEL_DOWN` 时取消并停止动画；
   - 超时取消：`3000ms` 内未完成手势自动复位。
2. **快捷操作（Quick Action）**：
   - `quickAction`（默认关）：开启时在 `ACTION_MOVE` 中一旦向内越过 $D$ 且处于有效短滑区（且非“长滑停留中”）即刻触发动作，无需等抬手；某些连续交互类动作（如快速启动器即时模式）也可强制启用即时触发。
   - `quickLongAction`（默认开）：长滑距离 + 停留时间达标后立即触发长滑动作；关闭时则需等到 `ACTION_UP` 才触发长滑。
3. **振动反馈策略**：
   - `quickVibration`（默认关）：开启后首次越过阈值 $D$（排除垂直取消区）即触发一次轻振动；关闭时仅在动作实际执行后触发振动。
   - 支持系统标准触觉反馈与自定义振动强度等级（`1..10`，默认 `5`）。

---

## 3. 四种视觉反馈动画规格

| 样式 ID | 名称 | 默认基准尺寸 | 核心表现 |
|---|---|---|---|
| `small_arrow` | 箭头 1 | `25dp` | 随滑动距离向内伸展的小型矢量箭头指示，达到触发阈值时箭头饱和高亮；进入长滑区时切换双箭头/强调态 |
| `big_arrow` | 箭头 2 | `45dp` | 放大版高亮箭头，适合大屏与高对比视觉反馈 |
| `oneui_style` | 箭头 3 | `48dp` | 带背景阴影的圆角药丸气泡包裹箭头，需向内位移 $\ge W_{\text{short}} / 10$ 后显形，达到长滑态时气泡扩张并高亮 |
| `curve_style` | 曲线 | `strokeWidth = 1dp` | 贴合屏幕边缘的贝塞尔流体突起曲线，顶部顶点跟随手指 Y 坐标平滑变形，内部嵌套箭头指示 |

颜色可自定义字段：
- `arrowFillColor` / `arrowIconColor` / `arrowIconScale (0..100, 默认 50)`
- `fluidFillColor` / `fluidStrokeColor` / `fluidArrowColor`

---

## 4. 场景自动隐藏与状态响应规则

引擎通过 SystemUI 进程内注册的系统监听实时计算当前手柄是否可见/可响应：

1. **应用例外名单（Exception Apps）**：通过 `ITaskStackListener` 监听前台任务包名与 `Activity`，命中用户配置名单或相机/生物识别等系统敏感页面时自动隐藏手柄、放行所有触摸。
2. **横屏隐藏**：关闭 `useLandscapeMode` 时，横屏旋转下自动隐藏。
3. **锁屏隐藏**：开启 `hideOnLockScreen` 时，由 `KeyguardStateController` / `KeyguardManager` 判定锁屏可见即隐藏。
4. **主屏幕隐藏**：开启 `hideOnHomeScreen` 时，动态解析 `CATEGORY_HOME` 默认桌面活动并实时比对前台组件，命中即隐藏。
5. **快捷面板 / 通知栏展开隐藏**：开启 `hideOnQuickPanel` 时，监听 SystemUI 面板展开状态，展开期间隐藏。
6. **折叠外屏隐藏**：开启 `hideOnCoverScreen` 且设备处于 `COVER`（`CLOSED`）状态时隐藏。
7. **临时隐藏触钮（`handle_hide` 动作）**：单次手势触发后暂时隐藏，或按配置时长/息屏后恢复。
