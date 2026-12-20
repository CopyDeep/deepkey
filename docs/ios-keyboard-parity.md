# DeepKey 1.4.x：iOS 原生键盘对标说明

本文记录 1.4.0 的设计依据：iPhone 原生键盘实际怎么工作、DeepKey 原有实现覆盖了什么、
这一版补了什么、以及哪些部分因 Android/离线约束保持明确不同。

## 1. 设计依据（Apple 官方资料）

- **iPhone 使用说明：用屏幕键盘输入**（iOS 26）
  <https://support.apple.com/en-lamr/guide/iphone/iph3c50f96e/26/ios/26>
  - 点按或 **QuickPath** 滑行输入；滑行时显示备选词而不是下一词预测；滑行输入后点按删除键会删掉**整个单词**。
  - 拼写错误自动纠正并**临时加下划线**；点按带下划线的词可以选回原来的拼写。
  - **连按两下空格**输入句号加空格。
  - 长按字母/数字/符号呼出重音与变体。
  - 长按空格把键盘变成触控板；按住键盘第二根手指可扩展选择。
  - 中文/日文/阿拉伯语键盘：候选词在键盘上方，右箭头展开完整列表，左滑查看更多候选。
  - **单手键盘**：长按地球/表情键，选择左/右布局；点按空出的左侧或右侧边缘重新居中。
  - 三指左滑撤销、右滑重做（系统级 Undo/Redo）。
  - 设置 → 通用 → 键盘 中开关预测文本、自动纠正等输入辅助功能。
- **使用预测文本**（iOS 26）
  <https://support.apple.com/en-lamr/guide/iphone/iphd4ea90231/26/ios/26>
  - 键盘上方给出接下来可能输入的词、表情和信息（地点、电话号码等）。
  - **行内预测**：正在输入的词/短语以灰色文本补全；按空格接受，继续输入即拒绝；接受后可从建议栏选回原词。
- **Apple HIG：Virtual keyboards**
  <https://developer.apple.com/design/human-interface-guidelines/virtual-keyboards>
  - 键盘类型要与输入内容匹配（默认、数字、电话、URL、邮箱等），并用 Return 键标签说明动作。
  - 使用标准键盘音效；自定义键盘要提供清晰的键盘切换入口，不要重复系统已提供的功能。
- **Apple 支持：Text Replacement**
  - 设置 → 通用 → 键盘 → 文本替换；输入短语与快捷词，之后输入快捷词并按空格或标点即可展开。
- 第三方对 iOS 26 键盘外观的整理（Liquid Glass 键盘底板、圆角键帽、键帽与背景半透明材质）：
  <https://github.com/metasequoiaime/msime/blob/b594beb7ef7cb93c44cb810ded4fec2619b98c1a/.agents/notes/implemented/feature/2026-10-09-ios-native-keyboard-skin.md>

## 2. 基础版本已覆盖（v1.3.2）

| iOS 行为 | DeepKey 基础实现 |
|---|---|
| 英文 QuickType 三格候选、原文加引号 | `EnglishPredictor` + QuickType Strip |
| 下一词预测、本地学习 | `en_bigrams.tsv` + `UserHistory` |
| 全键盘/九宫格中文、候选展开、模糊音、拼音纠错 | librime + rime-ice + T9 控制器 |
| 长按重音、大小写、数字/符号页、Return 动作适配 | `AccentRows`、`ReturnKey`、`EditorFieldProfile` |
| 空格触控板移动光标 | `SpaceTrackpadController` |
| 长按连删、表情/颜文字/剪贴板整页 | 既有控制器 |
| 自动大写、禁止未经选择的自动改写 | `AutoCaps`，1.3.x 明确不做自动替换 |

## 3. 1.4.0 新增的 iOS 输入辅助

| 功能 | iOS 对照 | 实现位置 | 默认 |
|---|---|---|---|
| Auto-Correction 自动纠错 | 空格/标点后纠正，候选栏保留原词供撤销 | `EnglishPredictor.autocorrect` + `DeepKeyService.applyAutoCorrection` | 开 |
| 撤销自动纠错 | 点按原拼写恢复 | `InputSession.correctionUndo`，第一格显示 `“原词”` | — |
| Smart Punctuation 智能标点 | 弯引号、`--`→`—`、`...`→`…` | `SmartPunctuation` | 开 |
| Period Shortcut 句号快捷键 | 连按两下空格 → `. ` | `DeepKeyService.applyDoubleSpacePeriod` | 开 |
| Text Replacement 文本替换 | 输入快捷词后按空格/标点/Return 展开；独立管理页 | `TextReplacement`、`TextReplacementEngine`、`TextReplacementActivity` | 开 |
| Slide to Type 滑行输入 | 在字母间滑动输入英文词；抬指后给出备选词；退格删整词 | `GlideDecoder`、`KeyGestureCoordinator`、`KeyboardView.buildGlideTrace` | 开 |
| 滑行候选替换 | 滑行后候选栏显示备选词而不是下一词 | `InputSession.alternativeSuggestions`，按 `replacePrefix` 整词替换 | — |
| One-Handed Keyboard 单手键盘 | 左/右移动键盘，点空边重新居中 | `ImeContainerLayout` + 设置选择器 | 关 |
| 输入辅助独立开关 | 设置 → 通用 → 键盘 | 键盘设置 → 输入辅助 | — |

安全边界沿用基础版本：`TYPE_TEXT_FLAG_NO_SUGGESTIONS`、密码、邮箱、URL、音标输入框一律不启用
自动改写（`EditorFieldProfile.allowsTypingAids`），且文字替换数据只写入应用私有 SharedPreferences。

## 4. 仍未与 iOS 完全一致的部分（有意保留差异）

| iOS 能力 | 现状 | 原因 |
|---|---|---|
| 行内灰色预测（Inline Predictions） | 未实现 | Android IME 要显示编辑器内灰色补全必须写入 composing span，会改变应用看到的文本、与中文组字/选区冲突；基础版本只在上方候选栏提供补全 |
| 听写（Dictation） | 未实现 | 系统语音识别依赖 Google 服务与麦克风/网络；项目约定零联网权限、完全离线 |
| 中文手写、笔画输入 | 未实现 | 需要离线手写识别模型与训练数据，体积和构建链超出本版范围 |
| 三指撤销/重做 | 未实现 | Android `InputConnection` 没有标准撤销接口，需自行维护编辑历史，行为因应用而异 |
| 触控板第二指选区 | 未实现 | 基础版本触控板只移动光标；扩展选区需额外维护 selection anchor 与方向键语义 |
| 预测表情/地点/电话等系统数据 | 未实现 | 涉及通讯录/定位等系统数据源，与零权限离线定位冲突；保留纯文本预测 |
| Memoji/贴纸、Liquid Glass 材质 | 不使用 | Apple 专有资源；本版继续 iOS 18 扁平自绘风格，后续可在 Canvas 层增加半透明材质主题 |
| 自动纠错下划线样式 | 用候选栏 `“原词”` 撤销 | Android IME 无法稳定给已上屏文本加临时下划线而不过度依赖 composing span；改为 iOS「原词候选」语义的等价实现 |
| 单手键盘入口 | 设置 → 键盘设置 → 单手键盘；点空边回中 | iOS 长按地球/表情键呼出布局菜单；Android IME 没有系统级键盘菜单，入口放在设置页，回中手势与 iOS 一致 |
| 表情肤色 / 表情搜索 | 未实现 | 离线表情资产不含肤色变体（0 条含 `🏻`）；表情搜索需额外的中文标签数据与检索 UI |
| iPad 浮动/分离键盘 | 未实现 | 项目仅面向直板手机 |

## 5. 1.4.2 视觉与上划字符

- 键盘配色、无阴影圆角键帽与字母键上方小字符按参考截图调整；中文 QWERTY 固定大写键面。
- 字母键上划映射：Q–P → `1`–`0`，A–L → `~ ! @ # % “ ” * ?`，Z–M → `( ) - _ : ; /`；滑过阈值松手上屏。
- 映射与输入框提交逻辑见 `SecondaryKeyLabels`、`KeyGestureCoordinator`、`KeyPainter`。

## 6. 1.4.6 底部按钮与剪贴板

- 键盘底部留白区域左右下角新增两个 iOS 风格快捷按钮：左下角键盘收回、右下角剪贴板选择。
- 图标使用 Apple SF Symbols 原始 SVG（`keyboard`、`document.on.document`、`chevron.left`、`trash`、`star`、`star.fill`、`list.clipboard`、`arrow.up`）存于 `assets/sf_symbols/`，由 `SfSymbols` 解析路径绘制；不再手绘。
- 地球键长按菜单移除「剪切板」，仅保留「表情 / 收起」。
- 剪贴板页的返回、删除、收藏、收藏夹/最近记录标签、文本插入与空状态图标全部改用 SF Symbols。

## 7. 验证

### 1.5.0 P0 补齐

- Emoji 页顶部增加搜索框；点击后进入内嵌搜索模式，使用三行 QWERTY 字母键盘输入英文关键词或中文表情名的拼音，上方两行显示匹配结果。索引随包提供（`emoji/emoji_search.tsv`），放大镜使用 SF Symbols `magnifyingglass`。
- 地球键长按菜单增加「键盘设置」项。
- 文本替换页增加导入/导出，使用系统文件选择器读写 TSV 文件（文本替换数据格式），导入时合并并覆盖相同快捷词。

### 1.6.0 P1 补齐

- 英文行内预测：最佳词补全以灰色组合文本显示在输入框内，空格接受，其他输入前清除。
- 拼写检查：词库中不存在且没有前缀补全的英文词，在候选栏首格词下方显示红色下划线。
- 上下文 Emoji 推荐：按当前英文词或上一个词在本地 Emoji 索引中匹配，加入 1 个 Emoji 到 QuickType 候选。
- 系统听写：底部中央麦克风按钮（SF Symbols `microphone.fill`）接入 Android `SpeechRecognizer`；首次使用请求麦克风权限，识别完成后提交文本。

### 1.6.1 长按空格语音

空格按住 400ms 先进入光标轨迹板；继续保持不动 800ms（总计约 1.2s）后启动系统听写。
轨迹板出现后移动手指会取消语音计时并继续移动光标；听写启动后抬指不会提交空格。

### 1.6.2 松开空格结束听写

移除底部中央麦克风按钮，底部空白区恢复为左右两个按钮。长按空格触发听写后，
松开空格调用 `stopListening()` 结束收音，等待系统返回最终结果并提交文本。

### 1.7.0 iOS 18+ 式混合预测

英文全键盘新增 `键盘设置 → 混合预测`。英语始终作为基础语言，可再选择中文拼音、
西班牙语、法语，最多凑成三语。候选栏在英文补全旁加入各语言最高优先级补全：
中文按拼音词库显示汉字，西/法显示对应词形；点击替换当前词，中文不补空格，西/法补空格。
词库为 `assets/prediction/mixed_zh.tsv`、`mixed_es.tsv`、`mixed_fr.tsv`，全部离线加载。

### 1.8.0 输入框内下划线与点按恢复

- 英文拼写错误时，用 `setComposingRegion` 给当前词加组合下划线；候选栏继续显示红色错误提示。
- 自动纠正后用组合区域标记纠正后的词，并记住原拼写；点按该词时候选栏显示原拼写，选择即可恢复，不重复添加空格。
- 点按拼写错误词时显示纠正候选；选择后替换当前词。
- 任何新的输入、空格、删除、移动光标、切换页面都会清除标注；组合下划线颜色由宿主 App 决定。

### 1.4.7 比例校准依据

参考 Hex 对 iOS 26/27 原生键盘的实测数据（iPhone 17 / 17 Pro，竖屏）：
候选栏 44pt，栏下间隙 8pt，四行键帽 42pt、行间距 11pt（键区 201pt），整键盘 253pt；
Pro Max 约为 272pt。据此将 DeepKey 竖屏参考调整为：
候选栏 44pt、栏下间隙 8pt、键高 42pt、行距 53pt、键区 201pt、底部紧凑栏 40pt，
并同步放大底部左右按钮、把空格键加宽到 136pt、换行键收窄到 85pt，使底行比例更均衡。

### 1.4.9 候选栏与底部等高

按实际观感要求，取消候选栏下方额外的 8pt 间隙，使候选栏可视区域为 44pt；
底部留白由 40pt 提高到 44pt，与候选栏等高；底栏两个 SF Symbol 按钮中心位于
距底栏顶部 22pt 处。

- JVM 单测：`SmartPunctuationTest`、`TextReplacementEngineTest`、`GlideDecoderTest`，以及既有 60 余个测试类。
- 构建：`ANDROID_HOME=/opt/android-sdk ./gradlew :app:testDebugUnitTest :app:assembleDebug --console=plain`
- 真机可手动验证：英文输入 `teh` + 空格 → `the `，第一格显示 `“teh”`；输入 `c`→`a`→`t` 滑行 → `cat `，退格整词删除；连按空格两次 → `. `；设置 → 键盘设置 → 文本替换添加 `omw → On my way!`，输入 `omw`+空格；单手键盘选择左侧，点右边缘回中。

### 1.9.0 长按菜单、辅助开关、Emoji 肤色与中文搜索

- 长按地球键菜单扩展到五项：表情、键盘设置、单手键盘、键盘、收起；单手和键盘项使用二级选择弹层。
- 键盘设置新增「英文输入辅助」：预测文本、行内预测、拼写检查、自动大写、字符预览、Caps Lock、滑行删除整词七个独立开关。
- Emoji 数据补齐 Unicode 17.0 的肤色/组合变体（`emoji_tones.tsv`），长按 Emoji 选择肤色；基础 1914 个 + 变体 2030 个。
- 搜索索引从 CLDR 英文/中文注释生成，包含中文关键词与拼音（如 `aixin`、`xiao`、`meiguo`），并覆盖全部基础 Emoji。

### 1.9.1 单手模式交互与布局

- 长按地球键与键盘设置页的「单手键盘」改为三态循环：关闭 → 左侧 → 右侧 → 关闭，不再显示二级选择菜单。
- 单手模式通过窄宽度重新测量 KeyboardView，而不是整体 scaleX 压扁；Keys、图标、字体、候选栏、capsule 均按新的原生宽度重排。
- 单手模式保留侧边空白区域作为同色背景，点击空白侧边恢复居中。

### 1.10.0 P1：听写、轨迹板、文本替换与 iOS 26 视觉

- 听写：支持本地语音指令解析（Emoji、标点、换行、停止、拼写）、自动标点、静音 30 秒停止、按当前键盘语言选择识别 Locale。
- 轨迹板：长按空格后第二根手指按住，第一根手指移动扩展选区；松开第二指结束选区。
- 文本替换：快捷词留空的条目作为个人词典词条进入 QuickType 候选；支持任意输入码字符串，TSV 导入导出兼容；中文拼音输入码在空格时优先展开。
- 视觉：功能键与字母键同色、6pt 键帽圆角、键盘顶部 10pt 圆角背景、无键帽阴影。

### 1.11.0 拼音界面英文次要候选

- 在中文 QWERTY 拼音 composing 状态下查询英文词库；完全匹配优先，非完整词仅对 3 字母以上前缀返回最多 2 个高频补全。
- 英文候选追加在中文候选末尾，用分隔线和次要文字颜色区分；点击后替换拼音 composition 为英文词并补空格。
- 新增独立设置开关，T9 九宫格不启用。

公开词库备选：`hermitdave/FrequencyWords` 的 `content/2018/en/en_50k.txt`（MIT 代码 / CC BY-SA 4.0 内容）；当前实现复用项目已有 `en_words.tsv`。

### 1.12.0 中文预测表与混合中文表完整化

- `zh_predict.tsv`：不截断 head 和续词，92,176 个 head（7.7 MB），包含清洗后的全部 rime-predict-zh 与 rime-ice 关联。
- `mixed_zh.tsv`：不截断拼音键，从 rime-ice 的 8105/base/tencent/ext 词典生成 788,020 个 pinyin key（22.7 MB），每个 key 保留最高权重中文词。
- 其他语言（西班牙语/法语）仍为 20,000 词裁剪表，后续再补全。

### 1.13.0 词级拼音纠错层

- 新增 `WordPinyinCorrectionPlanner`，支持 1-2 字符相邻键替换、字符颠倒、漏字、多字和精确词库校验。
- 使用完整 `mixed_zh.tsv` 作为 pinyin key 校验与最佳中文词来源；精确正确拼音和简拼不触发。
- 纠错结果作为中文候选栏的次要候选项，点击替换当前拼音 composition；不改变 Space 的默认候选。
- QWERTY 中文模式、受 `pinyinCorrectionEnabled` 开关控制；T9 不启用。

### 1.13.1 词级纠错组合场景

- 增加替换+颠倒、替换+多打字符两类 2-edit 组合。
- 增加相邻字符颠倒与漏字插入路径，例如 `woixang → woxiang`、`zongguo → zhongguo`。
- 保持低优先级次要候选和精确输入不触发策略。

### 1.14.0 词级纠错扩展

- Top-N 纠错补充词表（`zh_pinyin_correction_extra.tsv`）+ 完整 `mixed_zh.tsv`。
- 双插入、双删除、双颠倒、替换+插入等组合，以及 tap hint 键位加权。
- 仍保持低优先级次要候选策略。

### 1.14.1 设置界面与输入性能修复

- 英文输入辅助、单手键盘、混合预测行在保存后立即同步父页面摘要。
- 词级拼音纠错增加 90ms 防抖缓存，高置信 1-edit 命中时跳过 2-edit，限制高开销候选的输入长度。

### 1.15.0 按键整体放大

- 竖屏 QWERTY：字母键宽 41.2pt、加宽功能键与空格；纵向键高/行距按 1.10x 放大。
- 横屏 QWERTY：键宽 43pt、键高与行距按 1.10x 放大，并同步提高横屏键盘高度上限。
- T9 竖屏：键高与行距按 1.10x 放大。
- 更新几何测试基线、popup/emoji/剪贴板相关布局断言。

### 1.15.1 剪贴板底部功能行对齐

- 剪贴板页（及全屏工具页）底部返回/收藏/最近/清空行占用键盘底部附件区域，与按键页的键盘收起/剪贴板按钮同高、同中心线。
- 网格高度相应增大，底部留白减少；底部附件区不足 34pt 时保留旧布局。

### 1.16.0 剪贴板卡片信息增强

- 卡片两行预览，显示相对时间和字数。
- 最近卡片支持直接点星收藏；收藏卡片点星可取消收藏。
- 底部收藏/最近图标带标签与数量，继续与键盘底部功能区对齐。

### 1.17.0 剪贴板星标移除与底部图标放大

- 移除卡片星标和直接收藏点击，收藏通过长按卡片的滑动选择菜单完成。
- 底部返回/收藏/最近/清空图标放大到与键盘底部附件图标相当。

### 1.18.0 剪贴板左右按钮位置修正

- 全屏页左右返回/清空按钮的内缩改为 46pt，与键盘页“键盘收起/剪贴板”按钮对齐。
- 横屏全屏页同步使用相同内缩。

### 1.18.1 词级纠错候选置前

- 将词级拼音纠错候选放在中文候选栏首屏，避免被 Rime 候选列表挤到末页。
- 点击纠错候选时按修正后的索引提交，不改变原始 Rime 候选选择逻辑。
