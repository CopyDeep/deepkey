#!/usr/bin/env python3
"""Build extra Top-N words for pinyin correction.

The complete mixed_zh.tsv keeps the single best word per pinyin key. This
small asset adds the next two highest-weight words per key, letting the word
correction layer choose between 我想 / 我向 / 我像 without duplicating the
entire 788k-key table.
"""
from __future__ import annotations

import collections
import pathlib
import re
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
RIME = ROOT / "tools" / "rime" / "source" / "rime-ice.zip"
MIXED = ROOT / "app" / "src" / "main" / "assets" / "prediction" / "mixed_zh.tsv"
OUT = ROOT / "app" / "src" / "main" / "assets" / "prediction" / "zh_pinyin_correction_extra.tsv"
SOURCES = (
    "cn_dicts/8105.dict.yaml",
    "cn_dicts/base.dict.yaml",
    "cn_dicts/tencent.dict.yaml",
    "cn_dicts/ext.dict.yaml",
)
CJK = re.compile(r"[\u4e00-\u9fff]")


def main() -> None:
    best: dict[str, str] = {}
    for line in MIXED.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#") or "\t" not in line:
            continue
        key, _, word = line.split("\t", 2)
        best[key] = word

    groups: dict[str, dict[str, int]] = collections.defaultdict(dict)
    with zipfile.ZipFile(RIME) as archive:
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
                if len(parts) < 3 or not CJK.search(parts[0]):
                    continue
                pinyin = parts[1]
                if not re.fullmatch(r"[A-Za-z' ]+", pinyin):
                    continue
                key = re.sub(r"[^a-z]", "", pinyin.lower())
                if not key:
                    continue
                try:
                    weight = int(parts[2])
                except ValueError:
                    continue
                if weight > groups[key].get(parts[0], 0):
                    groups[key][parts[0]] = weight

    rows: list[tuple[str, str, int]] = []
    for key, words in groups.items():
        ranked = sorted(words.items(), key=lambda item: (-item[1], item[0]))
        primary = best.get(key)
        extra = [(word, weight) for word, weight in ranked if word != primary][:2]
        for word, weight in extra:
            rows.append((key, word, weight))

    rows.sort(key=lambda row: row[0])
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with OUT.open("w", encoding="utf-8", newline="\n") as out:
        out.write("# Extra top-N words for word-level pinyin correction\n")
        for key, word, weight in rows:
            out.write(f"{key}\t{word}\t{weight}\n")
    print(f"wrote {len(rows)} extra words ({OUT.stat().st_size / 1024 / 1024:.2f} MB)")


if __name__ == "__main__":
    main()
