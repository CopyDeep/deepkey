# DeepKey

<p align="center">
  <a href="docs/branding/cover-16x9.png"><img src="docs/branding/cover-16x9.png" alt="DeepKey — Minimalist Offline Native IME for Android" width="100%"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-v1.1.2-007AFF" alt="v1.1.2">
  <img src="https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white" alt="Android 9+">
  <img src="https://img.shields.io/badge/license-GPL--3.0-blue" alt="GPL-3.0">
  <img src="https://img.shields.io/badge/offline-100%25-success" alt="100% Offline">
</p>

<p align="center">
  <a href="README.md">简体中文</a> · <b>English</b>
</p>

A minimalist, 100% offline native Android Input Method Editor (IME) featuring a classic flat key layout and responsive gesture mechanics. Built entirely with pure Kotlin and Android Views on a single custom `Canvas` — no Jetpack Compose, no internet permission.

| Item | Details |
|---|---|
| **Version** | `v1.1.2` |
| **Package** | `com.copydeep.deepkey` |
| **Android Support** | Android 9+ (`minSdk 28` / `targetSdk 36`) |
| **ABI** | `arm64-v8a` (64-bit Android devices) |
| **License** | [GNU GPL v3.0](LICENSE) |

---

## Core Features

### Privacy & 100% Offline
- **Zero Network Permissions**: No `INTERNET` permission. All input engines, personalized learning, and clipboard records stay strictly on-device.
- **No Cloud Backup or Transfer**: Sets `android:allowBackup="false"` and excludes all local data from cloud backup and device transfer via `data_extraction_rules.xml`.
- **Transparent Local Data Management**: The **Local Data** screen displays structured cards for English dictionary, Chinese dictionary (Rime userdb + learned associations), emoji history, kaomoji history, and clipboard clips, with per-category and one-tap full reset.

### Bilingual Input (English & Simplified Chinese Pinyin)
- **English**: QWERTY / Numbers / Symbols planes with a custom offline QuickType engine (unigram + bigram + local learning), literal raw-token cell, smart auto-capitalization, field eligibility checks, and smooth crossfade animations.
- **Chinese Full Pinyin**: Direct `librime 1.17.0` JNI integration with precompiled `rime-ice` dictionaries (extracted once on first use, zero on-device compilation); supports pinyin pre-editing, horizontally scrolling candidate strip, 6/10-column variable-width expandable candidate grid, prefix commits, and a symbols-page `^_^` kaomoji strip (78 curated entries with frequency learning).
- **Offline Chinese Next-Word Prediction**: Displays sentence starters (empty fields / after terminal punctuation), clause continuations (after commas/colons), and multi-character suffix predictions after Han text, paired with gentle tiered on-device learning (respecting incognito/password fields).
- **Per-Language Toggle**: Independently enable or disable English and Chinese layouts in **Settings → Keyboard Options** (keeping at least one active).

### Gestures & Ergonomics
- **Globe Key & Menu**: Tap to toggle between enabled languages; long-press to open the 3-row floating menu (Clipboard / Emoji / Hide) with off-axis drag-to-cancel.
- **Spacebar Trackpad**: Long-press Space to glide the cursor with portrait/landscape-tuned steps, boundary clamping (prevents Android focus escape in empty fields or at text edges), grapheme-cluster stepping across multi-codepoint emoji; fades the candidate strip on activation (keeping English dividers) while deferring AutoCaps and candidate recomputation until release.
- **Modifiers & Extended Characters**: Single-tap Shift, double-tap Caps Lock, Shift chord/slide, temporary `123 / #+= / ABC` slide & chord, accelerating Backspace repeat (deletes full emoji clusters), and unified long-press accent/symbol popups with downward drag-to-cancel.
- **Orientation Continuity**: Preserves active plane, emoji category/position, clipboard tab, Shift/Caps state, and kaomoji strip across screen rotations in the same field.

### Emoji, Clipboard & Settings
- **Full-Page Emoji Picker**: Unicode 16.0 base emoji dynamically filtered by system glyph availability, 9-category icon bar (tap or slide-scrub), continuous horizontal fling scrolling, and a 40-item frequency history section (deferred reordering while viewing History to prevent mis-taps).
- **Local Clipboard**: Independent **Favorites** and **Recent** pages with 2×3 squircle cards (up to 6 each; up to 65,536 chars per clip with grapheme-safe chunked commits), swipeable bottom tabs, long-press floating capsule menu, full-text reader with send action, and inline bottom-bar delete confirmation.
- **Settings Center**: Independent in-app language switch (English / Simplified Chinese), separate key sound & haptic toggles (uses Android's 3-tier system keypress audio; auto-silences in mute/vibrate mode), real-time portrait/landscape bottom spacing and key/candidate font scaling, plus offline open-source license viewing.

---

## Previews

| Dark · English (Long-Press Accents) | Light · Simplified Chinese |
|---|---|
| <img src="docs/screenshots/keyboard-dark.png" alt="Dark English Keyboard" width="420"> | <img src="docs/screenshots/keyboard-light.png" alt="Light Chinese Keyboard" width="420"> |

60-second promo video: [deepkey-promo-1080p60.mp4](docs/media/deepkey-promo-1080p60.mp4) (1080p60, playable directly on GitHub)

---

## Installation & Setup

1. Download the latest APK from [Releases](https://github.com/CopyDeep/deepkey/releases) (`deepkey-v1.1.2-arm64-v8a-release.apk`).
2. Open **DeepKey**, tap **Enable Keyboard** in Android Settings, and select DeepKey in the input method picker.
3. Optional `adb` install (`--no-streaming` is required on some OEM ROMs such as ColorOS):
   ```bash
   adb install --no-streaming -r dist/deepkey-v1.1.2-arm64-v8a-release.apk
   adb shell ime enable com.copydeep.deepkey/.ime.DeepKeyService
   adb shell ime set com.copydeep.deepkey/.ime.DeepKeyService
   ```

---

## Building from Source

### Prerequisites
- JDK 25 (compiled to Java 17 bytecode)
- Android SDK (`compileSdk 37`, `build-tools 36.0.0`)
- Prebuilt `libdeepkey_rime.so` and `rime-ice-prebuilt.zip` are included in the repository; standard builds do not require NDK or CMake.

### Debug Build & Tests
```bash
# Run all JVM unit tests (297 tests)
./gradlew :app:testDebugUnitTest --console=plain

# Build Debug APK (arm64-v8a)
./gradlew :app:assembleDebug --console=plain
# Or use the helper script to copy outputs to dist/
tools/build-apk.sh
```

With an unlocked Android device connected, run instrumentation tests (130 regular tests + 1 on-demand prebuild test):
```bash
./gradlew :app:connectedDebugAndroidTest --console=plain
```

### Signed Release Build
1. Copy [keystore.properties.example](keystore.properties.example) to `keystore.properties` (git-ignored) and fill in your signing credentials, or provide `DEEPKEY_STORE_FILE`, `DEEPKEY_STORE_PASSWORD`, `DEEPKEY_KEY_ALIAS`, and `DEEPKEY_KEY_PASSWORD` via environment variables.
2. Build and verify signatures:
   ```bash
   tools/build-apk.sh release
   ```
   Output is written to `dist/deepkey-v<version>-arm64-v8a-release.apk`.

### Rebuilding Native Libraries & Offline Data (Optional)
Only needed when upgrading `librime`, editing `native/rime/`, or refreshing datasets/icons:
- **Native librime** (requires NDK + CMake + Ninja):
  ```bash
  tools/rime/build-android.sh
  ```
- **Prebuilt rime-ice**: see `tools/rime/prebuild-rime-ice.py` and `RimeDeployBuildTest.kt`.
- **Data / icon scripts**: `tools/prediction/build_english_data.py`, `tools/prediction/build_chinese_data.py`, `tools/emoji/build_emoji_data.py`, `tools/kaomoji/build_kaomoji_data.py`, `tools/icon/build_icon_assets.py` (requires Python `Pillow`).

---

## License & Disclaimer

- Source code is licensed under the **GNU General Public License v3.0**; see [LICENSE](LICENSE).
- Full third-party attributions and license texts are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), bundled under `app/src/main/assets/licenses/`, and viewable offline in **About → Open Source Licenses**.
- **Disclaimer**: DeepKey is an independent open-source project and is not affiliated with, authorized, or endorsed by Apple Inc. No proprietary Apple fonts, sounds, images, or code are bundled; all fonts, emoji glyphs, and key sounds are provided by the host Android system.
