# 交互契约 —— IME 窗口与系统栏

DeepKey 的输入法窗口**延伸至系统导航栏下方（edge-to-edge）**：键盘画布（背景，而非按键）铺满导航栏 / 手势区域，系统栏图标由系统绘制在键盘背景之上。

本文档约定 IME 窗口、底部系统栏 inset、键盘几何层、全页（表情 / 剪贴板）与 T9 键盘包之间的协作方式。文中给出代码位置；改动这些代码时请同步更新本文档。

## 1. 术语

| 术语 | 含义 |
|---|---|
| `insetPx` | 下发给 IME 窗口的底部系统栏 inset：三键 / 两键导航为导航栏高度，手势导航为手势条高度（Android 15+ 还包含 IME 的 `captionBar`）。始终钳制为 `>= 0`；`0` 表示窗口当前仍止于系统栏上方。 |
| `isButtonNavigation` | 传统三键 / 两键导航为 `true`。唯一来源：`KeyboardEnvironment.isButtonNavigation(context)`。 |
| `bottomArea` | 样式定义的按键区下方底部留白，用户可通过底部留白设置调整；默认几何：三键导航竖屏 12 pt / 横屏 14 pt，手势导航竖屏 80 pt / 横屏 14 pt。 |
| `bottomExtensionPx` | 追加在常规键盘下方、仅用于铺背景的条带（用于覆盖系统栏）。它只增加窗口高度和底部空白；不改变按键几何，也不属于 `bottomArea`。 |
| `totalHeightPx` | 整个 IME 窗口高度，包含 `bottomExtensionPx`（`KeyboardMetrics`、`FullPageMetrics`、`T9Metrics`）。 |

## 2. 窗口配置契约

`DeepKeyService.configureWindow()`（app 模块）负责平台窗口策略。它在输入视图创建、配置变化（旋转）以及**每次** `onStartInputView` 时执行，因此 IME 隐藏期间的导航模式或键盘主题变化也能被拾取。它必须：

1. 将窗口背景设为透明，并允许绘制到屏幕挖孔区域（API 30+ 使用 `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`，更低版本使用 `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`）。
2. 让 DecorView 不再为导航栏条带保留空间：
   - API 30+：`Window.setDecorFitsSystemWindows(false)`；
   - API < 30：把 `View.systemUiVisibility` 的布局位替换为 `SYSTEM_UI_FLAG_LAYOUT_STABLE | SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION`，**同时保留浅色导航栏位**（该位随后由图标对比度步骤写入；此处绝不能用 `=` 直接整体赋值 `systemUiVisibility`）。
3. 将系统导航栏设为透明（`setNavigationBarColor` / `setNavigationBarDividerColor`），并在 API 29+ 关闭系统对比度遮罩（`setNavigationBarContrastEnforced(false)`）。
4. 按键盘主题设置导航栏图标外观（`KeyboardTheme.from(context).isDark`）：浅色键盘 → `APPEARANCE_LIGHT_NAVIGATION_BARS`（深色图标）；深色键盘 → 清除该掩码（浅色图标）。API < 30 用位操作切换 `SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR`。Android 15+ 系统自绘的手势条（`∨`）遵循同一外观设置。
5. 最后调用 `decorView.requestApplyInsets()`，确保窗口重新配置后收到新的 inset。

> 系统不会为导航栏而缩放 IME 窗口；键盘视图自行把背景画到系统栏后面。**按键绝不能落到系统栏下方** —— 只有背景延伸。

## 3. inset 来源与传播

```
WindowInsets 送达 KeyboardView.onApplyWindowInsets
  → KeyboardView.bottomSystemBarInsetPx(insets)
        API < 30 : systemWindowInsetBottom
        API 30+  : navigationBars().bottom
        API 35+  : max(navigationBars().bottom, captionBar().bottom)
  → KeyboardGeometryStore.updateNavigationBarBottomInset() / syncNavigationBarBottomInset()
  → KeyboardEnvironment.navigationBarBottomInsetPx
  → AdaptivePolicy.navigationBarExtensionPx() / resolvedBottomAreaHeightPx()
  → VerticalMetrics / KeyboardMetrics / FullPageMetrics / T9Metrics
```

规则：

- `bottomSystemBarInsetPx()` 会把结果钳制为 `>= 0`。Android 15+ 上当系统允许 IME 自绘导航栏时，同一段系统栏可能通过 `captionBar()` 下发，因此用 `max` 去重（仅在 API 35+，即 `VANILLA_ICE_CREAM`，才读取 `captionBar`）。
- `KeyboardGeometryStore.matchesCachedEnvironment()` 必须同时校验 `KeyboardEnvironment.isButtonNavigation(context)` 与 `KeyboardView.currentBottomSystemBarInsetPx() == navigationBarBottomInsetPx`；即使密度 / 窗口尺寸都没变，导航模式切换或 inset 过期也必须让缓存失效。
- `KeyboardView.onMeasure()` 先读取最新的 `currentBottomSystemBarInsetPx()` 并同步进 store，再检查缓存。
- `KeyboardView.onApplyWindowInsets()` → `applyBottomSystemBarInset()`；inset 变化时调用 `requestLayout()`、`invalidate()` 与 `onMetricsUpdated`。必须显式回调 metrics，是因为 inset 变化可能只触发按键缩放而窗口总高不变，此时 `onSizeChanged` 不会触发；悬浮胶囊等浮层依赖该回调同步。
- `onStartInputView` 会重新执行 `configureWindow()` + `requestApplyInsets()`，所以 IME 隐藏期间在系统设置里切换手势 ↔ 三键导航也不会留下旧 inset。

## 4. 导航模式语义（核心契约）

| 导航模式 | 底部留白（`bottomArea`） | 系统 inset 的消费方式 | 窗口高度 | `bottomExtensionPx` |
|---|---|---|---|---|
| 三键 / 两键 | 保持不变 —— 导航栏**上方**的紧凑净间距（默认竖屏 12 pt / 横屏 14 pt） | 在键盘下方追加为**纯背景条带** | 按键区 + 底部留白 + 条带 | `insetPx` |
| 手势 | 吸收 inset：`max(bottomArea, insetPx)` | **吸收**进既有底部留白，绝不叠加在留白之上 | 按键区 + 解析后的底部留白 | `0` |

`AdaptivePolicy` 中的两个纯函数是该语义表的唯一实现：

- `navigationBarExtensionPx(insetPx, isButtonNavigation)` → 三键导航返回 `insetPx`，手势导航返回 `0`。
- `resolvedBottomAreaHeightPx(bottomAreaHeightPx, insetPx, isButtonNavigation)` → 三键导航返回 `bottomAreaHeightPx`，手势导航返回 `max(bottomAreaHeightPx, insetPx)`。

所有样式与键盘包都必须走这两个函数，任何样式都不得自行叠加 inset。

说明：

- 手势导航较大的底部留白是按 iOS 含底部指示条的整段底区测量的，本身已覆盖手势条；再叠加系统 inset 会产生双倍高度的底部空白带。
- 手势的 `max(...)` 是兜底：用户把底部留白调得比系统 inset 还小时，仍由 inset 生效，按键保持不被系统栏遮挡。

## 5. 横屏 50% 高度预算

`AdaptivePolicy.MAX_LANDSCAPE_KEYBOARD_HEIGHT_RATIO`（0.5）约束的是**整个窗口（含条带）**：

- 三键导航：先从预算中扣除条带（`keyboardBudget = maxHeight - bottomExtensionPx`），再以 `keyboardBudget / rawBarOnHeightPx` 计算压缩系数。
- 手势导航：14 pt 底部留白能吸收不超过自身的 inset，此时常规 49.69% 横屏基线保持逐像素不变（不压缩）；inset 高于留白时，超出的部分消耗预算：`capFactor = (maxHeight - insetPx) / (rawBarOnHeightPx - rawBottomPx)`，并钳制到 `[0, 1]`。
- 得到的 `heightCapFactor` 同时作用于按键与字体，保持比例不变。

## 6. 全页（表情 / 剪贴板）

`FullPageMetrics` 与常规键盘的纵向度量对齐：

- `bottomAreaHeightPx += bottomExtensionPx`、`totalHeightPx += bottomExtensionPx`；
- `FullPageMetrics` 单独暴露 `bottomExtensionPx`，取值与常规键盘一致；
- 网格、分类栏与控制栏位置与常规键盘完全一致；新增区域只是空白背景，因此全页背景会铺满包括条带在内的整个窗口。

## 7. T9 键盘包

- `T9Metrics` 用同一套函数解析底部留白：`bottomAreaHeightPx = resolvedBottomAreaHeightPx(...)`、`bottomExtensionPx = navigationBarExtensionPx(...)`，`totalHeightPx` 包含延伸条带；横屏分支继承横屏 metrics 的 `bottomExtensionPx`。
- `T9OverlayRenderer` 的浮层窗口下边界取 `totalHeightPx - bottomExtensionPx`（且不小于 `bottomAreaTopPx + overhang`）：纯背景条带不承载任何弹窗或浮层。

## 8. 兼容性分支

| API | 行为 |
|---|---|
| 28–29 | 使用旧版 `systemUiVisibility` 布局位与 `systemWindowInsetBottom`；无 `decorFits` / `WindowInsetsController`。 |
| 30–32 | `setDecorFitsSystemWindows(false)`、`WindowInsets.Type.navigationBars()`、`WindowInsetsController.setSystemBarsAppearance`。 |
| 33–34 | 同 30–32。 |
| 35+ | 通过 `max` 同时考虑 `captionBar().bottom` 并与 `navigationBars().bottom` 去重。 |

## 9. 测试锚点

| 测试 | 覆盖的契约 |
|---|---|
| `AdaptivePolicyBottomInsetTest` | `navigationBarExtensionPx` / `resolvedBottomAreaHeightPx` 两种导航模式的语义。 |
| `KeyboardMetricsTest` | 竖屏条带延伸：总高增加而按键几何与底部留白不变；手势 `max` 吸收；负 inset 钳制。 |
| `FullPageMetricsTest` | 全页按同一条带增高，位置不变。 |
| `KeyboardEnvironmentTest` | inset 清洗（`>= 0`）与默认值。 |
| `T9MetricsTest` | T9 在两种导航模式、竖屏 / 横屏下的一致性。 |