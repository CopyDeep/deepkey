# DeepKey

<p align="center">
  <a href="docs/branding/cover-16x9.png"><img src="docs/branding/cover-16x9.png" alt="DeepKey — Minimalist Offline Native IME for Android" width="100%"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-v1.2.1-007AFF" alt="v1.2.1">
  <img src="https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white" alt="Android 9+">
  <img src="https://img.shields.io/badge/license-GPL--3.0-blue" alt="GPL-3.0">
  <img src="https://img.shields.io/badge/offline-100%25-success" alt="100% Offline">
</p>

<p align="center">
  <a href="README.md">简体中文</a> · <b>English</b>
</p>

A minimalist, 100% offline native Android Input Method Editor (IME) with a classic iOS 18 flat keyboard style. Built with pure Kotlin and Android Views on a single custom `Canvas` — no Jetpack Compose, no internet permission.

| Item | Details |
|---|---|
| **Version** | `v1.2.1` |
| **Package** | `com.copydeep.deepkey` |
| **Android Support** | Android 9+ (`minSdk 28` / `targetSdk 36`) |
| **ABI** | `arm64-v8a` (slab phones only) |
| **License** | [GNU GPL v3.0](LICENSE) |

## Highlights

- **100% offline privacy**: no `INTERNET` permission, no cloud backup or device transfer, all learning and clipboard data stay on-device.
- **English QuickType**: QWERTY / numbers / symbols, conversational 32k unigram + 40k bigram + local learning, raw-token cell, apostrophe-free contraction suggestions (`dont → don't`, `im → I'm`), smart capitalization, field eligibility, smooth candidate crossfade.
- **Chinese full pinyin (QWERTY)**: direct `librime 1.18.0` JNI with precompiled `rime-ice`; bidirectional `zh/z`, `ch/c`, `sh/s` fuzzy pinyin (exact-match priority), scrolling candidate strip, expandable 6/10-column grid, prefix commits, offline next-word prediction, and a symbols-page kaomoji strip.
- **Chinese 9-Key (T9)**: shares the `rime-ice` dictionary via precompiled `t9.prism.bin` with fuzzy pinyin and mixed flick-letter/digit input; constant-height portrait layout (persistent pinyin bar + candidate strip + 4-row grid / 5-row expanded panel) and landscape split-pane layout (scrollable candidate grid + vertical pinyin column beside the 9-key pad); cascading pinyin syllable locking, 4-way flick bubbles, 400ms cross / inverted-T long-press popups, `,。?!` / `.,:` punctuation tap cycling, numeric More page, and automatic English fallback in text password fields.
- **Keyboard options & gestures**: English QWERTY stays enabled while Simplified Chinese offers mutually exclusive QWERTY or 9-Key (or off); spacebar trackpad across QWERTY and T9, Shift tap/double-tap/chord/slide, temporary page slides and 2-finger chords (`123` / `#+=` / `#@¥` / `ABC` / `拼音`), accelerating grapheme-safe Backspace, and unified boundary-based drag-away cancel across accent bars, globe menu, and T9 cross popups.
- **Full-page emoji & clipboard**: Unicode 17.0 emoji filtered by system glyph support, 9-category icon bar with 40-item history; Favorites/Recent clipboard cards (up to 6 each, 65,536 chars per clip) with full-text reader and inline delete confirmation.
- **Orientation continuity**: active plane/T9 page (including More and symbols), cascading T9 pinyin locks, emoji category/position, clipboard tab, Shift/Caps, and kaomoji strip survive rotation.

## Previews

| Dark · English (Long-Press Accents) | Light · Simplified Chinese |
|---|---|
| <img src="docs/screenshots/keyboard-dark.png" alt="Dark English Keyboard" width="420"> | <img src="docs/screenshots/keyboard-light.png" alt="Light Chinese Keyboard" width="420"> |

60-second promo video: [deepkey-promo-1080p60.mp4](docs/media/deepkey-promo-1080p60.mp4) (1080p60, playable directly on GitHub)

## Installation & Setup

1. Download the latest APK from [Releases](https://github.com/CopyDeep/deepkey/releases).
2. Open **DeepKey**, tap **Enable Keyboard** in Android Settings, and select DeepKey in the input method picker.
3. Optional `adb` install (`--no-streaming` is required on some OEM ROMs such as ColorOS):
   ```bash
   adb install --no-streaming -r deepkey-v1.2.1-arm64-v8a-release.apk
   adb shell ime enable com.copydeep.deepkey/.ime.DeepKeyService
   adb shell ime set com.copydeep.deepkey/.ime.DeepKeyService
   ```

## Building from Source

- JDK 25 (Java 17 bytecode target), Android SDK (`compileSdk 37`, `build-tools 36.0.0`).
- Prebuilt `libdeepkey_rime.so` and `rime-ice-prebuilt.zip` are included; standard builds need no NDK/CMake.

```bash
./gradlew :app:testDebugUnitTest --console=plain
./gradlew :app:assembleDebug --console=plain
tools/build-apk.sh           # debug APK in dist/
tools/build-apk.sh release   # signed release APK + signature verification
```

With an unlocked arm64 Android device connected, run instrumentation tests (device must stay in foreground):

```bash
./gradlew :app:connectedDebugAndroidTest --console=plain
```

Release signing: copy [keystore.properties.example](keystore.properties.example) to `keystore.properties` and fill it in, or provide `DEEPKEY_STORE_FILE`, `DEEPKEY_STORE_PASSWORD`, `DEEPKEY_KEY_ALIAS`, and `DEEPKEY_KEY_PASSWORD`.

Optional rebuilds:
- Native librime: `tools/rime/build-android.sh`
- Prebuilt rime-ice: `tools/rime/prebuild-rime-ice.py` + `RimeDeployBuildTest.kt`
- Data/icons: `tools/{emoji,kaomoji,prediction,icon}/` scripts.

## License & Disclaimer

- Source code is licensed under the **GNU General Public License v3.0**; see [LICENSE](LICENSE).
- Full third-party attributions are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), bundled under `app/src/main/assets/licenses/`, and viewable offline in **About → Open Source Licenses**.
- **Disclaimer**: DeepKey is an independent open-source project and is not affiliated with, authorized, or endorsed by Apple Inc. No proprietary Apple fonts, sounds, images, or code are bundled; all fonts, emoji glyphs, and key sounds are provided by the host Android system.
