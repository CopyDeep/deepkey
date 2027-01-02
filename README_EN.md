# DeepKey

<p align="center">
  <a href="docs/branding/cover-16x9.png"><img src="docs/branding/cover-16x9.png" alt="DeepKey — Minimalist Offline Native IME for Android" width="100%"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-v1.5.2-007AFF" alt="v1.5.2">
  <img src="https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white" alt="Android 9+">
  <img src="https://img.shields.io/badge/license-GPL--3.0-blue" alt="GPL-3.0">
  <img src="https://img.shields.io/badge/offline-100%25-success" alt="100% Offline">
</p>

<p align="center">
  <a href="README.md">简体中文</a> · <b>English</b>
</p>

A minimalist, 100% offline native Android Input Method Editor (IME) modeled on the classic **iOS 18 flat** style. Built with pure Kotlin and Android Views on a single custom `Canvas` — no Jetpack Compose, no internet permission, designed for standard slab phones.

| Item | Details |
|---|---|
| **Version** | `v1.5.2` |
| **Package** | `com.copydeep.deepkey` |
| **Android Support** | Android 9+ (`minSdk 28` / `targetSdk 36`) |
| **ABI** | `arm64-v8a` (64-bit slab phones) |
| **License** | [GNU GPL v3.0](LICENSE) |

---

## Previews

| Dark · English (Long-Press Accents) | Light · Simplified Chinese |
|---|---|
| <img src="docs/screenshots/keyboard-dark.png" alt="Dark English Keyboard" width="420"> | <img src="docs/screenshots/keyboard-light.png" alt="Light Chinese Keyboard" width="420"> |

60-second promo video: [deepkey-promo-1080p60.mp4](docs/media/deepkey-promo-1080p60.mp4) (1080p60, playable directly on GitHub)

---

## Highlights

### 100% Offline Privacy
- **Zero network access**: no `INTERNET` permission; all input engines, local learning, and clipboard history run and stay entirely on-device.
- **No cloud backup or transfer**: cloud backup and device-transfer extraction are disabled; password and incognito fields automatically opt out of learning and sensitive clipboard capture.
- **Transparent local data**: inspect and clear English/Chinese dictionaries, emoji, kaomoji, and clipboard data individually or all at once in **Local Data**.

### Bilingual English & Chinese Input
- **English QWERTY**: letters / numbers / symbols planes with offline QuickType predictions (strictly static on empty fields, after spaces, and in email/URL fields so personal history never surfaces or learns unprompted), active-typing local word learning, raw-token cell, apostrophe-free contraction suggestions (`dont → don't`, `im → I'm`), fallback 1-edit spelling suggestions, and smart auto-capitalization (never auto-rewrites unchosen words).
- **Chinese Full Pinyin (QWERTY)**: powered by `librime 1.19.0` and precompiled `rime-ice` (ready out of the box with no on-device compile); supports in-composing cursor editing and partial-selection undo, bidirectional `zh/z`, `ch/c`, `sh/s` and `en/eng`, `in/ing` fuzzy pinyin, touch-aware 26-key pinyin correction (adjacent-key and double-tap typos), mixed English input (all toggleable independently in Preferences), expandable candidate grid, prefix commits, and strictly static offline next-word prediction.
- **Chinese 9-Key (T9)**: independently toggleable alongside Chinese QWERTY in **Keyboards** (English stays enabled; enable 0–2 Chinese layouts); supports portrait and split-pane landscape layouts, cascading pinyin locking and syllable cycling, 4-way flicks and cross long-press popups, punctuation tap cycling, and a numeric More page; also supports in-composing cursor positioning via tap or Spacebar trackpad, caret-aware delete/insert with whole-string requery (syllable-aligned across abbreviations and fuzzy pinyin; start-boundary guard; candidate selection, pinyin-bar locking, and syllable cycling reset the caret to the remaining pinyin end).
- **Field-aware adaptation**: adapts keyboard layout, capitalization, predictions, and Return actions cleanly across password, email, URL, numeric/phone, multiline, and terminal fields.

### Gestures & Built-in Tools
- **Spacebar trackpad**: long-press Space on both QWERTY and T9 to glide the cursor smoothly by grapheme cluster without losing editor focus at text boundaries; in Chinese QWERTY composing, glides strictly within the pinyin underline with prefix candidate lookup; in Chinese T9 composing, moves the in-string caret while keeping whole-string candidates.
- **Full gesture suite**: tap Globe to cycle enabled keyboards in fixed order (with a brief spacebar keyboard-name hint and smooth T9 merged-spacebar reveal on letter pages) or long-press for Clipboard / Emoji / Hide; Shift tap/Caps/chord/slide, temporary page slides and 2-finger chords, accelerating grapheme-safe Backspace, seamless rotation state continuity, and edge-to-edge background extension behind the system navigation bar (auto-syncing light/dark system bar icons).
- **Emoji, Kaomoji & Local Clipboard**: full-page Unicode 17.0 emoji picker (filtered by system glyph support) and kaomoji strip; two-tab Favorites / Recent clipboard with full-text reader, inline delete confirmation, and a floating quick-paste capsule above the keyboard (automatically hidden in password fields).
- **Text Replacement**: manage offline custom phrases in **Preferences → Text Replacement** (2–32 ASCII-letter shortcuts, single-line 1:1 mapping, instant sync, preserved across Local Data resets) across English, Chinese QWERTY, and Chinese 9-Key keyboards.
- **Dedicated Settings**: independent EN/ZH app UI language, built-in keyboard manager, sound/haptic/quick-paste/fuzzy-pinyin/pinyin-correction/mixed-English toggles, custom phrase editor, live portrait key-height, portrait/landscape bottom-spacing, and font-size sliders, and offline open-source licenses.

---

## Installation & Setup

1. Download the latest APK (`deepkey-v1.5.2-arm64-v8a-release.apk`) from [Releases](https://github.com/CopyDeep/deepkey/releases).
2. Open **DeepKey**, tap **Enable Keyboard** in Android Settings, and select DeepKey in the input method picker.
3. Optional `adb` install (`--no-streaming` is required on some OEM ROMs such as ColorOS):
   ```bash
   adb install --no-streaming -r deepkey-v1.5.2-arm64-v8a-release.apk
   adb shell ime enable com.copydeep.deepkey/.ime.DeepKeyService
   adb shell ime set com.copydeep.deepkey/.ime.DeepKeyService
   ```

---

## Building from Source

### Requirements
- JDK 25 (Java 17 bytecode target), Android SDK (`compileSdk 37`, `build-tools 36.0.0`).
- Prebuilt `libdeepkey_rime.so` and `rime-ice-prebuilt.zip` are included; standard builds need no NDK/CMake.

### Build & Test
```bash
# Run all JVM unit tests across all 7 modules
./gradlew :core-contract:test testDebugUnitTest --console=plain

# Build arm64-v8a debug APK (or use python tools/build_apk.py to output into dist/)
./gradlew :app:assembleDebug --console=plain
python tools/build_apk.py
```

With an unlocked `arm64-v8a` device connected (kept in the foreground), run instrumentation tests:
```bash
./gradlew :app:connectedDebugAndroidTest --console=plain
```

Optional: run cross-process real-device IME protocol regression via [KeySlate](https://github.com/CopyDeep/keyslate) (Protocol v1.0; requires KeySlate installed on the device, DeepKey active with English + Chinese Full Pinyin + Chinese 9-Key (T9) enabled, and default 100% portrait key height — gesture and 3-button navigation heights are calibrated automatically):
```bash
python tools/keyslate_regression.py --keyslate-dir ../keyslate
```

### Custom Keyboard Packs
DeepKey uses a 7-module microkernel + pluggable pack architecture (`:core-contract`, `:engine`, `:keyboard-host`, `:packs:{en-qwerty,zh-qwerty,zh-t9}`, `:app`). To build and register a new language or layout pack, see the [Custom Keyboard Pack Developer Guide](docs/CUSTOM_KEYBOARD_PACK.md).

### Signed Release APK
Copy [keystore.properties.example](keystore.properties.example) to `keystore.properties` and fill it in (or set `DEEPKEY_STORE_FILE`, `DEEPKEY_STORE_PASSWORD`, `DEEPKEY_KEY_ALIAS`, and `DEEPKEY_KEY_PASSWORD`), then run:
```bash
python tools/build_apk.py release
```

> Optional rebuilds: only needed when upgrading `librime` or regenerating offline dictionaries/icons; see scripts under `tools/rime/`, `tools/prediction/`, `tools/emoji/`, `tools/kaomoji/`, and `tools/icon/`.

---

## License & Disclaimer

- Source code is licensed under the **GNU General Public License v3.0**; see [LICENSE](LICENSE).
- Full third-party attributions are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and viewable offline in **About → Open Source Licenses**.
- **Disclaimer**: DeepKey is an independent open-source project and is not affiliated with, authorized, or endorsed by Apple Inc. No proprietary Apple fonts, sounds, images, or code are bundled; all fonts, emoji glyphs, and key sounds are provided by the host Android system.
