# librime bridge attribution

The files in this directory are adapted from the `native/librime-jni`
directory of [wasi-master/wmkeyboard](https://github.com/wasi-master/wmkeyboard)
(MIT License, Copyright (c) 2026 Wasi Master). The JNI entry points and
library name were renamed for this project; the deployment and session logic
follows the upstream bridge.

The build produces `libdeepkey_rime.so` from these upstream
components, all unmodified:

| Component | Version | License |
|---|---|---|
| librime | 1.18.0 (1c0a468e7fff2b2763400abe1e892ed66d08b00e) | BSD-3-Clause |
| LevelDB | librime submodule | BSD-3-Clause |
| marisa-trie | librime submodule | BSD-2-Clause |
| OpenCC | librime submodule | Apache-2.0 |
| yaml-cpp | librime submodule | MIT |
| Boost | 1.92.0 headers only | BSL-1.0 |

The upstream bridge deliberately omits logging (spdlog), snappy and every librime plugin,
including Lua. rime-ice schemas that reference Lua components will skip those
components; the built-in pinyin engine still runs.
