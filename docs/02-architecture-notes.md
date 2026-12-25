# 架构说明 —— 键盘窗口 edge-to-edge

本文说明 DeepKey 键盘窗口 edge-to-edge 特性的结构、各部分这样切分的原因，以及后续改动必须保持的不变量。行为层面的契约见 [`01-interaction-contract.md`](01-interaction-contract.md)。

## 1. 背景与目标

此前 IME 窗口止于系统导航栏上方，系统栏条带由系统自行绘制遮罩，无法使用键盘背景色，键盘底部会出现一条明显的接缝。

目标：

- 键盘**背景**延伸到系统导航栏 / 手势区域下方，画布铺满整个窗口。
- 按键几何、点击区域与输入手感保持不变。
- 手势导航（其底部留白本身已包含底部指示条区域）不能重复计算系统 inset。
- 三键导航保留导航栏上方的紧凑净间距，并向下追加纯背景条带。
- 全页（表情 / 剪贴板）、T9 键盘包与悬浮浮层遵循同一几何。
- 浅色 / 深色键盘主题下，系统导航栏图标（以及 Android 15+ 的系统自绘手势条）都保持可读。

## 2. 模块与类型职责

| 模块 | 类型 / 入口 | 职责 |
|---|---|---|
| `app` | `DeepKeyService.configureWindow()`、`applyEdgeToEdgeBottom()`、`applyNavigationBarIconContrast()` | 仅负责平台窗口策略：关闭 decor fits（或旧版布局位）、透明导航栏、关闭对比度遮罩、按键盘主题设置图标外观、`requestApplyInsets()`；不做任何布局计算。 |
| `keyboard-host` | `KeyboardView` | 从 `WindowInsets` 读取底部 inset（`bottomSystemBarInsetPx`），`rootWindowInsets` 不可用时退回 store 中的值；响应变化（`requestLayout` / `invalidate` / `onMetricsUpdated`），并在 `onMeasure` 中同步最新 inset。 |
| `keyboard-host` | `KeyboardGeometryStore` | 可变几何状态：保存 `navigationBarBottomInsetPx`；`updateNavigationBarBottomInset()`（记录 + 重新计算）、`syncNavigationBarBottomInset()`（仅记录，供 measure 路径使用）、`matchesCachedEnvironment()` 缓存校验。 |
| `keyboard-host` | `KeyboardEnvironment` | 所有几何共用的不可变快照：显示 / 窗口信息、`isButtonNavigation`、`navigationBarBottomInsetPx`、设置；样式不得直接读 `DisplayMetrics` 或 insets。 |
| `keyboard-host` | `AdaptivePolicy` | 所有消费方共用的纯决策函数：`navigationBarExtensionPx()` 与 `resolvedBottomAreaHeightPx()`。 |
| `keyboard-host` | `PortraitStyle`、`LandscapeStyle` | 应用策略函数与（横屏）50% 高度预算，返回含 `bottomExtensionPx` 的 `VerticalMetrics`。 |
| `keyboard-host` | `KeyboardMetrics`、`FullPageMetrics` | 常规按键与全页的最终度量；两者都暴露 `bottomExtensionPx` 并计入 `totalHeightPx`。 |
| `packs/zh-t9` | `T9Metrics`、`T9OverlayRenderer` | T9 键盘包采用同一策略；浮层窗口止于延伸条带上方。 |
| `keyboard-host` | `KeyboardTheme` | 图标对比度步骤所使用的明暗外观来源。 |

依赖方向保持不变：`app → keyboard-host → core-contract`，`packs/* → {core-contract, engine, keyboard-host}`；键盘包不依赖 `app`。

## 3. 数据流

1. `DeepKeyService.onStartInputView`（以及窗口创建 / 配置变化）调用 `configureWindow()`：`applyEdgeToEdgeBottom()` → `applyNavigationBarIconContrast()` → `requestApplyInsets()`。
2. 系统下发 `WindowInsets` → `KeyboardView.onApplyWindowInsets()` → `bottomSystemBarInsetPx()` → `applyBottomSystemBarInset()`。
3. `applyBottomSystemBarInset()` → `KeyboardGeometryStore.updateNavigationBarBottomInset()`；发生变化时调用 `applyEnvironment()`（用新的 `navigationBarBottomInsetPx` 重建 `KeyboardEnvironment`），视图随即 `requestLayout()`、`invalidate()`、`onMetricsUpdated`。
4. `KeyboardView.onMeasure()` 依次执行 `currentBottomSystemBarInsetPx()` → `syncNavigationBarBottomInset()`（仅记录）→ `matchesCachedEnvironment()` → 缓存过期时 `applyEnvironment()`。
5. `PortraitStyle` / `LandscapeStyle`（以及 `T9Metrics`）从环境计算 `resolvedBottomAreaHeightPx` 与 `navigationBarExtensionPx`；`KeyboardMetrics` / `FullPageMetrics` / `T9Metrics` 暴露 `bottomExtensionPx` 并计入总高。

## 4. 关键设计决策

### 4.1 纯背景条带，而非缩放按键

`bottomExtensionPx` 只加到 `totalHeightPx` 与底部空白上；按键、候选栏、控制栏保持原有像素几何，因此条带不会改变按键高度、点击区域或输入手感。IME 窗口在该区域绘制自己的背景，系统栏图标叠在上面。

`VerticalMetrics.bottomExtensionPx` 故意**不**计入 `VerticalMetrics.totalHeightPx`（单方向样式的产出）；由 `KeyboardMetrics` 生成最终窗口高度时再加上。`FullPageMetrics` 与 `T9Metrics` 则直接把条带计入各自的 `totalHeightPx`。

### 4.2 手势吸收、三键追加

- 手势导航的底部留白（竖屏 80 pt）按 iOS 含底部指示条整段底区测量；在其上再叠加系统 inset 会出现双倍高度的底部空白带（Android 15 / 16 手势导航实测约 +154 px）。因此 `resolvedBottomAreaHeightPx = max(bottomArea, insetPx)`、`navigationBarExtensionPx = 0`。
- 三键导航的紧凑底部留白（竖屏 12 pt / 横屏 14 pt）是导航栏**上方**的净间距，因此导航栏本身以条带形式追加。

两项决策集中在 `AdaptivePolicy`，避免 `PortraitStyle`、`LandscapeStyle`、`T9Metrics` 与 `FullPageMetrics` 各行其是。

### 4.3 缓存失效与 measure 路径同步

IME 窗口隐藏期间，用户可能切换系统导航模式或旋转屏幕。因此 `KeyboardGeometryStore.matchesCachedEnvironment()` 校验：

- `KeyboardEnvironment.isButtonNavigation(view.context)` 与缓存环境一致；
- `KeyboardView.currentBottomSystemBarInsetPx()` 与已存 inset 一致。

`syncNavigationBarBottomInset()` 与 `updateNavigationBarBottomInset()` 分开，是为了让 measure 流程先记录最新的 inset 而不立即重算，随后由常规的 `matchesCachedEnvironment()` / `applyEnvironment()` 路径在同一轮测量中生效，避免 `onMeasure` 引发多余的重算循环。

### 4.4 显式 `onMetricsUpdated`

inset 变化可能只让按键缩放而窗口总高不变，`onSizeChanged` 不会触发。因此 `applyBottomSystemBarInset()` 直接调用 `onMetricsUpdated`；顶部悬浮粘贴胶囊等浮层通过该回调与键盘度量保持同步。

### 4.5 横屏 50% 预算顺序

`AdaptivePolicy.MAX_LANDSCAPE_KEYBOARD_HEIGHT_RATIO` 约束的是**整个窗口**：

- 三键：先从预算中扣除条带，再计算压缩系数，避免条带被压缩两次，同时键盘主体仍能放进半屏。
- 手势：不超过 14 pt 底部留白的 inset 不改变常规 49.69% 基线；只有超出留白的部分才消耗预算。

同一 `heightCapFactor` 同时作用于按键与字体，以保持比例。

### 4.6 Android 15+ `captionBar` 去重

Android 15+ 上系统可能让 IME 自绘导航栏并通过 `captionBar()` 下发该条带，而 `navigationBars()` 仍给出（可能过期的）值。`bottomSystemBarInsetPx()` 在 API 35+ 取 `max(navigationBars, captionBar)`，保证条带只计一次。

### 4.7 T9 浮层止于条带上方

`T9Metrics` 单独暴露 `bottomExtensionPx`（旧实现直接用整个 `totalHeightPx` 把浮层窗口一起下推）。`T9OverlayRenderer` 以 `totalHeightPx - bottomExtensionPx` 作为下边界：纯背景条带不承载弹窗或浮层。

### 4.8 图标对比度与旧版标志位

`applyNavigationBarIconContrast()` 在 API 30+ 设置 `APPEARANCE_LIGHT_NAVIGATION_BARS`，在 API < 30 切换 `SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR`。`applyEdgeToEdgeBottom()` 对 `systemUiVisibility` 采用位操作，并在对比度步骤写入前先清掉浅色位；旧版分支绝不能整体用 `=` 赋值（否则会抹掉浅色导航栏位）。

## 5. 不变量

- 任何样式或键盘包都不得直接叠加系统 inset —— 必须走 `AdaptivePolicy`。
- 不得同时把 inset 加进底部留白与 `bottomExtensionPx`。
- 手势导航下 `bottomExtensionPx` 必须为 `0`。
- 最终度量（`KeyboardMetrics`、`FullPageMetrics`、`T9Metrics`）的 `totalHeightPx` 包含 `bottomExtensionPx`；按键几何不包含。
- `matchesCachedEnvironment()` 必须持续校验导航模式与最新底部 inset。
- `onStartInputView` / `onConfigurationChanged` 必须重新应用窗口配置并请求新 inset。
- API < 30：用位操作保留无关的 `systemUiVisibility` 位。

## 6. 测试与维护

| 测试 | 关注点 |
|---|---|
| `AdaptivePolicyBottomInsetTest` | 纯策略表（两种导航模式）。 |
| `KeyboardMetricsTest` | 竖屏条带延伸、手势吸收、横屏预算、负 inset 钳制。 |
| `FullPageMetricsTest` | 全页高度 / 底部空白增长且位置不变。 |
| `KeyboardEnvironmentTest` | 环境默认值与 inset 清洗。 |
| `T9MetricsTest` | T9 一致性（竖屏 / 横屏、三键 / 手势）。 |

修改窗口配置、inset 传递链路或任何样式时，请同时更新 `01-interaction-contract.md`。自建纵向度量的新键盘包必须通过 `AdaptivePolicy` 的两个函数消费 `KeyboardEnvironment.navigationBarBottomInsetPx`，并按 `T9Metrics` 的方式暴露 `bottomExtensionPx`。

## 7. 不在范围内

- 改变底部留白设置对用户的语义（策略函数只追加系统兜底）。
- 允许弹窗、浮层或 T9 overlay 绘制进纯背景条带。
- 重做预测性返回处理（独立议题）。