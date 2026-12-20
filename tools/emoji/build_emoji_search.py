#!/usr/bin/env python3
"""Build emoji_search.tsv with English, Chinese and pinyin search keys.

Inputs are CLDR emoji annotations (English + Simplified Chinese, base and
derived) plus the Unicode emoji-test names. The existing search asset is merged
so no previously shipped keyword is lost. Usage:
    python tools/emoji/build_emoji_search.py \
      --cldr-annotations-en cldr_annotations_en.json \
      --cldr-annotations-zh cldr_annotations_zh.json \
      --cldr-derived-en cldr_derived_en.json \
      --cldr-derived-zh cldr_derived_zh.json \
      --unicode-source emoji-test-17.txt
"""
from __future__ import annotations

import argparse
import json
import pathlib
import re
import unicodedata

from pypinyin import lazy_pinyin

ROOT = pathlib.Path(__file__).resolve().parents[2]
ASSET = ROOT / "app" / "src" / "main" / "assets" / "emoji" / "emoji.tsv"
SEARCH_ASSET = ROOT / "app" / "src" / "main" / "assets" / "emoji" / "emoji_search.tsv"
DEFAULT_OUTPUT = SEARCH_ASSET


def normalize_glyph(glyph: str) -> str:
    return glyph.replace("\ufe0f", "")


def load_annotations(path: str | None, key: str) -> dict[str, list[str]]:
    if not path:
        return {}
    data = json.loads(pathlib.Path(path).read_text(encoding="utf-8"))
    table = data.get(key, {}).get("annotations", {})
    result: dict[str, list[str]] = {}
    for glyph, values in table.items():
        phrases = []
        for field in ("default", "tts"):
            value = values.get(field, [])
            if isinstance(value, str):
                phrases.append(value)
            elif isinstance(value, list):
                phrases.extend(v for v in value if isinstance(v, str))
        result[normalize_glyph(glyph)] = phrases
    return result


def load_unicode_names(path: str | None) -> dict[str, str]:
    if not path:
        return {}
    names: dict[str, str] = {}
    for line in pathlib.Path(path).read_text(encoding="utf-8").splitlines():
        if "; fully-qualified" not in line or "#" not in line:
            continue
        codepoints = "".join(chr(int(token, 16)) for token in line.split(";", 1)[0].split())
        comment = line.split("#", 1)[1].strip()
        name = re.sub(r"\s+E\d+\.\d+.*$", "", comment).strip()
        if name:
            names[normalize_glyph(codepoints)] = name
    return names


def compact(value: str) -> str:
    return "".join(ch.lower() for ch in value if ch.isalnum())


def add_basic_phrase(keys: set[str], phrase: str, chinese: bool) -> None:
    c = compact(phrase)
    if not c:
        return
    keys.add(c)
    if chinese:
        syllables = [re.sub(r"[^a-z]", "", s) for s in lazy_pinyin(phrase)]
        syllables = [s for s in syllables if s]
        if syllables:
            keys.add("".join(syllables))
            keys.update(syllables)
            keys.add("".join(s[0] for s in syllables))
    else:
        for token in re.findall(r"[a-z0-9]+", phrase.lower()):
            if len(token) > 1:
                keys.add(token)


def add_phrase(keys: set[str], phrase: str, chinese: bool) -> None:
    add_basic_phrase(keys, phrase, chinese)
    if chinese:
        # CLDR derived names look like "旗: 美国"; expose both the whole phrase
        # and each meaningful component so "美国" or "meiguo" finds 🇺🇸.
        for part in re.split(r"[：:，,、/|（）()\-]+", phrase):
            part = part.strip()
            if part and part != phrase:
                add_basic_phrase(keys, part, chinese)
        if "旗" in phrase and ":" in phrase:
            country = phrase.split(":", 1)[1].strip()
            if country and not country.endswith("旗"):
                add_basic_phrase(keys, country + "国旗", True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cldr-annotations-en")
    parser.add_argument("--cldr-annotations-zh")
    parser.add_argument("--cldr-derived-en")
    parser.add_argument("--cldr-derived-zh")
    parser.add_argument("--unicode-source")
    parser.add_argument("--output", default=str(DEFAULT_OUTPUT))
    args = parser.parse_args()

    annotations_en = load_annotations(args.cldr_annotations_en, "annotations")
    annotations_zh = load_annotations(args.cldr_annotations_zh, "annotations")
    derived_en = load_annotations(args.cldr_derived_en, "annotationsDerived")
    derived_zh = load_annotations(args.cldr_derived_zh, "annotationsDerived")
    unicode_names = load_unicode_names(args.unicode_source)

    # Preserve every existing key from the shipped index.
    existing: dict[str, list[str]] = {}
    if SEARCH_ASSET.exists():
        for line in SEARCH_ASSET.read_text(encoding="utf-8").splitlines():
            if not line or line.startswith("#") or "\t" not in line:
                continue
            glyph, values = line.split("\t", 1)
            existing[normalize_glyph(glyph)] = values.split()

    rows = []
    for line in ASSET.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#") or "\t" not in line:
            continue
        glyph = line.split("\t", 1)[1]
        key = normalize_glyph(glyph)
        keys = set(existing.get(key, []))
        for table in (annotations_en, derived_en):
            for phrase in table.get(key, []):
                add_phrase(keys, phrase, chinese=False)
        for table in (annotations_zh, derived_zh):
            for phrase in table.get(key, []):
                add_phrase(keys, phrase, chinese=True)
        fallback = unicode_names.get(key)
        if fallback:
            add_phrase(keys, fallback, chinese=False)
        if not keys:
            keys.add(normalize_glyph(glyph))
        rows.append((glyph, sorted(keys)))

    output = pathlib.Path(args.output)
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("w", encoding="utf-8", newline="\n") as handle:
        handle.write("# emoji<TAB>space-separated search keys (English + Chinese + pinyin)\n")
        for glyph, keys in rows:
            handle.write(glyph + "\t" + " ".join(keys) + "\n")
    print(f"wrote {len(rows)} entries, {sum(len(k) for _, k in rows)} keys to {output}")


if __name__ == "__main__":
    main()
