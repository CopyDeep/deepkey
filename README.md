# DeepKey

<p align="center">
  <a href="docs/branding/cover-16x9.png"><img src="docs/branding/cover-16x9.png" alt="DeepKey — Android 极简离线原生输入法" width="100%"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-v1.2.1-007AFF" alt="v1.2.1">
  <img src="https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white" alt="Android 9+">
  <img src="https://img.shields.io/badge/license-GPL--3.0-blue" alt="GPL-3.0">
  <img src="https://img.shields.io/badge/offline-100%25-success" alt="100% Offline">
</p>

<p align="center">
  <b>简体中文</b> · <a href="README_EN.md">English</a>
</p>

面向 Android 的极简、完全离线原生输入法（IME）。采用经典扁平键位与流畅手势逻辑，纯 Kotlin + Android Views 单 `Canvas` 自绘实现，无 Compose，无任何联网权限。视觉基线为 **iOS 18 经典扁平风格**，仅面向常规直板手机。

| 项目 | 说明 |
|---|---|
| **当前版本** | `v1.2.1` |
| **包名** | `com.copydeep.deepkey` |
| **系统支持** | Android 9+（`minSdk 28` / `targetSdk 36`） |
| **架构支持** | `arm64-v8a`（现代 64 位 Android 设备） |
| **开源协议** | [GNU GPL v3.0](LICENSE) |

---

## 核心特性

### 隐私与完全离线
- **零联网权限**：不申请 `INTERNET` 权限，全部输入引擎、词频学习与剪切板记录仅在本机运行与存储。
- **禁止云备份与迁移**：`android:allowBackup="false"` 并通过 `data_extraction_rules.xml` 全域排除云端备份与换机迁移。
- **本地数据透明可控**：「本地数据」页提供英文词库、中文词库（含 Rime 与联想记录）、表情、颜文字与剪切板的结构化卡片浏览，支持单项清除或一键重置。

### 中英文双语输入
- **英文全键盘**：QWERTY / 数字 / 符号三平面；自研离线 QuickType（口语融合 32k 词频 + 40k Bigram + 本机学习）、原文格、无撇号缩略词候选（如 `dont → don't`、`im → I'm`）、智能大小写、字段资格判定及候选词平滑淡变动画。
- **中文全键盘（全拼）**：直连 `librime 1.18.0` + 预编译 `rime-ice`（雾凇拼音），首次使用仅解压、免本机编译；支持拼音预编辑、平翘舌双向模糊音（`zh/z`、`ch/c`、`sh/s`，精确拼写优先）、横向滚动候选条、6/10 列可变宽展开网格、前缀上屏与符号页 `^_^`（78 条常用颜文字，支持频次学习）。
- **中文九宫格（T9）**：复用共享 `rime-ice` 词库与预编译 `t9.prism.bin`，保留平翘舌模糊音与首字母快划+数字混输；竖屏恒定高度（常驻拼音行 + 候选行 + 4 行九宫格 / 5 行展开网格），横屏采用左功能列 + 中左候选网格与竖向拼音列 + 中右九宫格 + 右功能列分栏布局；支持级联音节锁定与「选拼音」循环、常规键按下锁定、四向越边快划尖角气泡、400ms 十字/倒 T 长按弹出盘、`,。?!` / `.,:` 850ms 标点连击循环、数字「更多」页及文本密码框自动临时回落至英文全键盘。
- **中文离线上下文联想**：非输入态支持空框/句末起手词、逗号承接词与汉字后多字后缀联想（中文全键盘与九宫格共用），并具备本机起手词/词对分层学习（自动受密码/无痕框隐私门控）。
- **键盘选项**：英文全键盘默认启用；可在「设置 → 键盘选项」中为简体中文选择「中文全键盘」或「中文九宫格」（二选一互斥），或仅保留英文。

### 交互与高频手势
- **地球键与功能菜单**：双语启用时点按切换语言；长按呼出三行胶囊菜单（剪切板 / 表情 / 收起），支持右滑离轨取消。
- **空格长按轨迹板**：全键盘与九宫格各页空格均支持长按精细移动光标，内置横竖屏步距调优、边界防焦点逃逸（空框与首尾不失焦）、按字素簇跳过多码点 Emoji；激活瞬间同步渐隐候选栏/面板内容（保留结构分隔线）并冻结自动大写与候选重算，松手后按最终光标位置恢复计算。
- **完整修饰键与长按拓展**：支持 Shift 单击 / 双击大写锁定 / 双指和弦 / 斜滑、`123 / #+= / #@¥ / ABC / 拼音` 临时切页滑选与双指和弦、退格加速连发（整组删除复杂 Emoji），以及全键盘长按拓展行、T9 十字弹出盘与地球菜单统一的离界滑动取消模型。
- **状态保持**：同一输入框横竖屏旋转自动保留当前页面/平面（含九宫格数字「更多」与符号页）、九宫格级联拼音锁定、表情分类与位置、剪切板页签、Shift/Caps 与颜文字条。

### 表情、剪切板与设置中心
- **表情整页**：Unicode 17.0 基础 Emoji（按系统字体动态过滤）、九大分类图标底栏（支持点按与滑选速切）、连续横向惯性滚动与 40 项历史区（停留点选时不重排防误触）。
- **本地剪切板**：「收藏」与「最近」双页 2×3 超椭圆卡片（各最多 6 条，单条最高 65,536 字符并自动分片安全提交）、底部页签滑动速切、长按悬浮胶囊菜单、全文阅读页与底栏原地删除确认条。
- **设置中心**：支持应用界面中/英切换（独立于键盘语言）、按键声音与触感独立开关（调用系统三档按键音色，静音/震动自动静默）、横竖屏底部留白与按键/候选字号实时调节，以及完整离线开源协议阅读。

---

## 界面预览

| 深色 · English（长按重音） | 浅色 · 简体中文 |
|---|---|
| <img src="docs/screenshots/keyboard-dark.png" alt="深色英文键盘" width="420"> | <img src="docs/screenshots/keyboard-light.png" alt="浅色中文键盘" width="420"> |

60 秒宣传片：[deepkey-promo-1080p60.mp4](docs/media/deepkey-promo-1080p60.mp4)（1080p60，GitHub 内可直接播放）

---

## 安装与启用

1. 前往 [Releases](https://github.com/CopyDeep/deepkey/releases) 下载最新安装包（`deepkey-v1.2.1-arm64-v8a-release.apk`）。
2. 安装后打开 **DeepKey**，点击 **启用键盘** 在系统设置中勾选 DeepKey，并在输入法切换器中设为当前输入法。
3. 使用 `adb` 安装（部分 ROM 如 ColorOS 需关闭 streaming install）：
   ```bash
   adb install --no-streaming -r dist/deepkey-v1.2.1-arm64-v8a-release.apk
   adb shell ime enable com.copydeep.deepkey/.ime.DeepKeyService
   adb shell ime set com.copydeep.deepkey/.ime.DeepKeyService
   ```

---

## 从源码构建

### 环境要求
- JDK 25（字节码编译目标 Java 17）
- Android SDK（`compileSdk 37`，`build-tools 36.0.0`）
- 仓库已内置预编译的 `libdeepkey_rime.so` 与 `rime-ice-prebuilt.zip`，常规构建无需 NDK / CMake。

### 构建与测试
```bash
# 运行全部 JVM 单元测试
./gradlew :app:testDebugUnitTest --console=plain

# 构建 Debug APK（arm64-v8a）
./gradlew :app:assembleDebug --console=plain
# 或使用脚本输出至 dist/
tools/build-apk.sh
```

连接已解锁的 Android 真机后，可运行仪器测试：
```bash
./gradlew :app:connectedDebugAndroidTest --console=plain
```

### 构建签名 Release APK
1. 复制 [keystore.properties.example](keystore.properties.example) 为 `keystore.properties`（已加入 `.gitignore`）并填写签名信息，或配置环境变量 `DEEPKEY_STORE_FILE`、`DEEPKEY_STORE_PASSWORD`、`DEEPKEY_KEY_ALIAS`、`DEEPKEY_KEY_PASSWORD`。
2. 运行构建并自动验签：
   ```bash
   tools/build-apk.sh release
   ```
   产物输出至 `dist/deepkey-v<version>-arm64-v8a-release.apk`。

### 重建 Native 库与离线数据（可选）
仅在升级 `librime`、修改 `native/rime/` 或更新词库/图标数据时需要：
- **Native librime**（需 NDK + CMake + Ninja）：
  ```bash
  tools/rime/build-android.sh
  ```
- **预编译 rime-ice**：参考 `tools/rime/prebuild-rime-ice.py` 与 `RimeDeployBuildTest.kt`。
- **数据/图标脚本**：`tools/prediction/build_english_data.py`、`tools/prediction/build_chinese_data.py`、`tools/emoji/build_emoji_data.py`、`tools/kaomoji/build_kaomoji_data.py`、`tools/icon/build_icon_assets.py`（图标脚本需 Python `Pillow`）。

---

## 开源许可与免责声明

- 本项目源代码基于 **GNU General Public License v3.0** 开源，完整文本见 [LICENSE](LICENSE)。
- 全部第三方开源组件、词库与数据来源的完整署名与协议见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 及 APK 内 `app/src/main/assets/licenses/`，也可直接在应用内「关于 → 开源许可」离线阅读。
- **免责声明**：DeepKey 为独立的开源实现，与 Apple Inc. 无任何隶属、授权或背书关系。应用不包含任何 Apple 专有字体、音效、图片或代码资源；全部字体、Emoji 字形与按键音效均由设备系统提供。
