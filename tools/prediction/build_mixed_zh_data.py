#!/usr/bin/env python3
"""Build the complete Chinese pinyin key -> Chinese word table for mixed prediction.

Derived from the rime-ice source dictionaries in tools/rime/source/rime-ice.zip:
  8105.dict.yaml, base.dict.yaml, tencent.dict.yaml, ext.dict.yaml.
All normalized pinyin keys are retained, choosing the highest-weight Chinese
word for each key. Output: `key<TAB>weight<TAB>word`, sorted by key for the
AssetLexicon binary-search lookup.

Usage:
    python tools/prediction/build_mixed_zh_data.py
"""
from __future__ import annotations

import pathlib
import re
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
SOURCE = ROOT / "tools" / "rime" / "source" / "rime-ice.zip"
OUTPUT = ROOT / "app" / "src" / "main" / "assets" / "prediction" / "mixed_zh.tsv"
SOURCES = (
    "cn_dicts/8105.dict.yaml",
    "cn_dicts/base.dict.yaml",
    "cn_dicts/tencent.dict.yaml",
    "cn_dicts/ext.dict.yaml",
)
CJK_RE = re.compile(r"[\u4e00-\u9fff]")


def main() -> None:
    best: dict[str, tuple[int, str]] = {}
    with zipfile.ZipFile(SOURCE) as archive:
        for name in SOURCES:
            in_body = False
            for raw in archive.open(name):
                line = raw.decode("utf-8", errors="ignore").strip()
                if not in_body:
                    if line == "...":
                        in_body = True
                    continue
                if not line or line.startswith("#"):
                    continue
                parts = line.split("\t")
                if len(parts) < 3:
                    continue
                word, pinyin, weight_text = parts[0], parts[1], parts[2]
                if not CJK_RE.search(word):
                    continue
                if not re.fullmatch(r"[A-Za-z' ]+", pinyin):
                    continue
                key = re.sub(r"[^a-z]", "", pinyin.lower())
                if not key:
                    continue
                try:
                    weight = int(weight_text)
                except ValueError:
                    continue
                previous = best.get(key)
                if previous is None or weight > previous[0]:
                    best[key] = (weight, word)

    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    with OUTPUT.open("w", encoding="utf-8", newline="\n") as out:
        out.write("# Complete rime-ice pinyin -> Chinese word table\n")
        for key in sorted(best):
            weight, word = best[key]
            out.write(f"{key}\t{weight}\t{word}\n")
    print(f"wrote {len(best)} pinyin keys ({OUTPUT.stat().st_size / 1024 / 1024:.1f} MB) to {OUTPUT}")


if __name__ == "__main__":
    main()
