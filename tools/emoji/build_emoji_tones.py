#!/usr/bin/env python3
"""Build emoji_tones.tsv from Unicode emoji-test.txt.

The picker grid contains every base emoji from emoji.tsv. This file adds the
Fitzpatrick skin-tone variants per base sequence, in Unicode order, for the
long-press tone picker. Usage:
    python tools/emoji/build_emoji_tones.py --source emoji-test.txt
"""
from __future__ import annotations

import argparse
import pathlib
import urllib.request

UNICODE_VERSION = "17.0"
SOURCE_URL = f"https://unicode.org/Public/{UNICODE_VERSION}.0/emoji/emoji-test.txt"
SKIN_TONE_START = 0x1F3FB
SKIN_TONE_END = 0x1F3FF
SKIPPED_GROUPS = {"Component"}

# Unicode 17 has mixed-tone composite sequences whose toneless form is not a
# standalone base emoji in emoji.tsv. Attach them to the equivalent visible
# base so every fully-qualified skin-tone sequence is reachable from the grid.
BASE_ALIASES = {
    "🫱\u200d🫲": "🤝",
    "👩\u200d🤝\u200d👩": "👭",
    "👩\u200d🤝\u200d👨": "👫",
    "👨\u200d🤝\u200d👨": "👬",
    "🧑\u200d🐰\u200d🧑": "👯",
    "👨\u200d🐰\u200d👨": "👯‍♂️",
    "👩\u200d🐰\u200d👩": "👯‍♀️",
    "🧑\u200d🫯\u200d🧑": "🤼",
    "👨\u200d🫯\u200d👨": "🤼‍♂️",
    "👩\u200d🫯\u200d👩": "🤼‍♀️",
    "🧑\u200d❤\u200d💋\u200d🧑": "💏",
    "🧑\u200d❤\u200d🧑": "💑",
}
ROOT = pathlib.Path(__file__).resolve().parents[2]
BASE_ASSET = ROOT / "app" / "src" / "main" / "assets" / "emoji" / "emoji.tsv"
DEFAULT_OUTPUT = ROOT / "app" / "src" / "main" / "assets" / "emoji" / "emoji_tones.tsv"


def read_source(path: str | None) -> str:
    if path:
        return pathlib.Path(path).read_text(encoding="utf-8")
    with urllib.request.urlopen(SOURCE_URL, timeout=60) as response:
        return response.read().decode("utf-8")


def base_emojis() -> list[str]:
    result = []
    for line in BASE_ASSET.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#") or "\t" not in line:
            continue
        result.append(line.split("\t", 1)[1])
    return result


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", help="local emoji-test.txt")
    parser.add_argument("--output", default=str(DEFAULT_OUTPUT))
    args = parser.parse_args()

    bases = base_emojis()
    # A base like "✌️" carries VS16 while its Fitzpatrick variant is "✌🏻".
    # Match groups after dropping VS16, but emit the original base glyph.
    base_by_key = {base.replace("\ufe0f", ""): base for base in bases}
    variants: dict[str, list[str]] = {}
    group = ""
    for line in read_source(args.source).splitlines():
        if line.startswith("# group: "):
            group = line.removeprefix("# group: ").strip()
            continue
        if not line or line.startswith("#") or "; fully-qualified" not in line:
            continue
        if group in SKIPPED_GROUPS:
            continue
        codepoints = [int(token, 16) for token in line.split(";", 1)[0].split()]
        if not any(SKIN_TONE_START <= cp <= SKIN_TONE_END for cp in codepoints):
            continue
        glyph = "".join(chr(cp) for cp in codepoints)
        toneless = "".join(ch for ch in glyph if not (SKIN_TONE_START <= ord(ch) <= SKIN_TONE_END))
        normalized_toneless = toneless.replace("\ufe0f", "")
        base = base_by_key.get(normalized_toneless)
        if base is None:
            alias = BASE_ALIASES.get(normalized_toneless)
            base = base_by_key.get(alias.replace("\ufe0f", "")) if alias else None
        if base is not None:
            variants.setdefault(base, [])
            if glyph not in variants[base]:
                variants[base].append(glyph)

    output = pathlib.Path(args.output)
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("w", encoding="utf-8", newline="\n") as handle:
        handle.write("# Unicode 17.0 skin-tone variants; base<TAB>variant variant ...\n")
        written = 0
        for base in bases:
            values = variants.get(base)
            if not values:
                continue
            handle.write(base + "\t" + " ".join(values) + "\n")
            written += 1
    print(f"wrote {written} tone bases / {sum(len(v) for v in variants.values())} variants to {output}")


if __name__ == "__main__":
    main()
