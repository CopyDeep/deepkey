#!/usr/bin/env python3
"""Build the compact conversational English prediction assets shipped with the IME.

Blends three GPL-3.0-compatible open sources:
1. Tatoeba English sentences (CC BY 2.0 FR) — conversational unigrams & bigrams
2. AOSP LatinIME en_US wordlist (Apache-2.0) — mobile vocabulary, canonical case,
   contractions, and offensive-word filtering
3. Google Books Ngram 2010-2019 (CC BY 3.0) — low-weight general long-tail fallback

Run from the repository root:

    python tools/prediction/build_english_data.py --cache-dir .research/en-corpus

The generated TSV files are committed so the Android build never needs network
access. Re-run this script to refresh them.
"""

from __future__ import annotations

import argparse
import bz2
import csv
import gzip
import math
import re
import time
import urllib.request
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT_DIR = ROOT / "app" / "src" / "main" / "assets" / "prediction"
LICENSES_DIR = ROOT / "app" / "src" / "main" / "assets" / "licenses"

TATOEBA_URL = "https://downloads.tatoeba.org/exports/per_language/eng/eng_sentences.tsv.bz2"
AOSP_URL = (
    "https://raw.githubusercontent.com/LineageOS/"
    "android_packages_inputmethods_LatinIME/lineage-22.1/"
    "dictionaries/en_US_wordlist.combined.gz"
)
GBOOKS_WORDS_URL = (
    "https://raw.githubusercontent.com/orgtre/google-books-ngram-frequency/"
    "master/ngrams/1grams_english.csv"
)
GBOOKS_BIGRAMS_URL = (
    "https://raw.githubusercontent.com/orgtre/google-books-ngram-frequency/"
    "master/ngrams/2grams_english.csv"
)

MAX_WORDS = 32_000
MAX_BIGRAMS = 40_000
MAX_BIGRAMS_PER_WORD = 8
MIN_TATOEBA_BIGRAM_COUNT = 5
MIN_TATOEBA_NEW_WORD_COUNT = 15
SCORE_SCALE = 100_000_000.0

WORD_RE = re.compile(r"^[a-z](?:[a-z']{0,22}[a-z])?$")
TOKEN_RE = re.compile(r"[A-Za-z]+(?:['’][A-Za-z]+)*")

# Genuine 's contractions (possessives like father's/world's are excluded).
S_CONTRACTIONS = frozenset({
    "it's", "that's", "what's", "there's", "here's", "who's", "where's",
    "when's", "how's", "why's", "he's", "she's", "let's", "everyone's",
    "someone's", "nobody's", "nothing's", "everything's", "something's",
})

# Canonical display forms preserved regardless of corpus casing.
CANONICAL_DISPLAY: dict[str, str] = {
    "i": "I",
    "i'm": "I'm",
    "i'll": "I'll",
    "i've": "I've",
    "i'd": "I'd",
    "ok": "OK",
    "tv": "TV",
    "id": "ID",
    "ai": "AI",
    "wifi": "WiFi",
    "usa": "USA",
    "uk": "UK",
    "usb": "USB",
    "pdf": "PDF",
    "url": "URL",
    "ceo": "CEO",
    "diy": "DIY",
    "faq": "FAQ",
    "fyi": "FYI",
    "btw": "BTW",
    "dm": "DM",
    "asap": "ASAP",
    "gps": "GPS",
    "ios": "iOS",
    "iphone": "iPhone",
    "ipad": "iPad",
    "macos": "macOS",
    "android": "Android",
    "google": "Google",
    "github": "GitHub",
}

# Everyday capitalized nouns (weekdays, months, major languages/holidays) that
# should preserve canonical casing while staying eligible for bigram continuations.
BIGRAM_ALLOWED_PROPER = frozenset({
    "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
    "january", "february", "march", "april", "may", "june",
    "july", "august", "september", "october", "november", "december",
    "english", "chinese", "spanish", "french", "german", "japanese", "korean",
    "american", "british", "christmas", "easter", "thanksgiving", "halloween",
})

# Non-proper words that may appear capitalized in quotes/titles or carry canonical casing.
NON_PROPER_ALLOW = frozenset(CANONICAL_DISPLAY.keys()) | frozenset({
    "hey", "hi", "hello", "yeah", "yep", "nope", "okay", "lol", "omg", "haha",
    "bro", "thx", "thanks", "please", "sorry", "bye", "awesome", "cool",
    "gonna", "wanna", "gotta", "kinda", "app", "emoji", "selfie", "podcast",
    "screenshot", "playlist",
})

TATOEBA_LICENSE_TEXT = """Tatoeba English Sentence Corpus
================================

Source: Tatoeba Project (https://tatoeba.org/)
Export: https://downloads.tatoeba.org/exports/per_language/eng/eng_sentences.tsv.bz2

Licensed under the Creative Commons Attribution 2.0 France License (CC BY 2.0 FR):
https://creativecommons.org/licenses/by/2.0/fr/

Attribution: Tatoeba contributors (https://tatoeba.org/).

DeepKey derives filtered, aggregated word and bigram frequency statistics from
this corpus for offline English QuickType prediction. No original sentences are
redistributed in the application.
"""

GBOOKS_LICENSE_TEXT = """English word and bigram frequency data (Google Books Ngram)
===========================================================

Source: Google Books Ngram Viewer, English corpus, books published 2010-2019.
Prepared by: https://github.com/orgtre/google-books-ngram-frequency
Raw data:    https://storage.googleapis.com/books/ngrams/books/datasetsv3.html

The source data and the prepared frequency lists are licensed under the
Creative Commons Attribution 3.0 Unported License (CC BY 3.0):
https://creativecommons.org/licenses/by/3.0/

Attribution: Google Books Ngram Viewer and the
orgtre/google-books-ngram-frequency repository.

DeepKey uses filtered frequency statistics from this dataset as a long-tail
fallback blended into app/src/main/assets/prediction/en_words.tsv and
en_bigrams.tsv for offline English prediction.
"""


def is_valid_word(word: str) -> bool:
    if not WORD_RE.match(word) or "''" in word:
        return False
    if "'" not in word:
        return True
    if word.count("'") > 1:
        return False
    if word.endswith(("n't", "'m", "'re", "'ve", "'ll", "'d")):
        return True
    return word in S_CONTRACTIONS


def fetch_to_path(url: str, dest: Path) -> Path:
    if dest.is_file() and dest.stat().st_size > 0:
        print(f"using cached {dest}")
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    last_error: Exception | None = None
    for attempt in range(3):
        print(f"fetching {url} (attempt {attempt + 1})")
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "DeepKey-DataBuilder/1.0"})
            with urllib.request.urlopen(req, timeout=120) as response, dest.open("wb") as out:
                while chunk := response.read(262_144):
                    out.write(chunk)
            return dest
        except Exception as error:  # noqa: BLE001
            last_error = error
            dest.unlink(missing_ok=True)
            time.sleep(2)
    raise SystemExit(f"could not download {url}: {last_error}")


def resolve_input(explicit: str | None, url: str, cache_dir: Path, filename: str) -> Path:
    if explicit:
        path = Path(explicit)
        if not path.is_file():
            raise SystemExit(f"input file not found: {path}")
        print(f"reading local {path}")
        return path
    return fetch_to_path(url, cache_dir / filename)


def load_aosp(path: Path) -> tuple[dict[str, tuple[str, int]], set[str], set[str]]:
    """Returns (clean_words: lower -> (display, freq), offensive_set, proper_set)."""
    clean: dict[str, tuple[str, int]] = {}
    has_lowercase: set[str] = set()
    offensive: set[str] = set()
    with gzip.open(path, "rt", encoding="utf-8") as handle:
        handle.readline()  # header
        for raw in handle:
            line = raw.strip()
            if not line or line.startswith(("shortcut=", "bigram=")):
                continue
            parts: dict[str, str] = {}
            for kv in line.split(","):
                if "=" in kv:
                    k, v = kv.split("=", 1)
                    parts[k] = v
            word = parts.get("word")
            f_raw = parts.get("f", "")
            if not word or f_raw == "whitelist":
                continue
            low = word.lower()
            if parts.get("possibly_offensive") == "true":
                offensive.add(low)
                continue
            # `not_a_word=true` marks non-canonical entries (e.g. lowercase "i")
            # and must not block the canonical word ("I") itself.
            if parts.get("not_a_word") == "true":
                continue
            if not is_valid_word(low):
                continue
            try:
                freq = int(f_raw)
            except ValueError:
                continue
            if freq <= 0:
                continue
            if word == low:
                has_lowercase.add(low)
            existing = clean.get(low)
            if existing is None or freq > existing[1]:
                clean[low] = (word, freq)

    # Remove any word flagged as offensive under another casing.
    for bad in offensive:
        clean.pop(bad, None)

    proper = {
        low for low, (disp, _) in clean.items()
        if low not in has_lowercase
        and low not in NON_PROPER_ALLOW
        and any(ch.isupper() for ch in disp)
    }
    print(f"AOSP: {len(clean)} clean words, {len(offensive)} blocked, {len(proper)} proper nouns")
    return clean, offensive, proper


def load_gbooks_words(path: Path, blocked: set[str]) -> dict[str, int]:
    counts: dict[str, int] = {}
    with path.open("r", encoding="utf-8", newline="") as handle:
        for row in csv.DictReader(handle):
            word = (row.get("ngram") or "").strip().lower()
            if word in blocked or not is_valid_word(word):
                continue
            try:
                count = int(row["freq"])
            except (KeyError, TypeError, ValueError):
                continue
            if count > counts.get(word, 0):
                counts[word] = count
    print(f"Google Books words: {len(counts)}")
    return counts


def load_gbooks_bigrams(path: Path, blocked: set[str]) -> dict[tuple[str, str], int]:
    counts: dict[tuple[str, str], int] = {}
    with path.open("r", encoding="utf-8", newline="") as handle:
        for row in csv.DictReader(handle):
            parts = (row.get("ngram") or "").split()
            if len(parts) != 2:
                continue
            prev = parts[0].strip().lower()
            nxt = parts[1].strip().lower()
            if prev in blocked or nxt in blocked or not is_valid_word(prev) or not is_valid_word(nxt):
                continue
            try:
                count = int(row["freq"])
            except (KeyError, TypeError, ValueError):
                continue
            pair = (prev, nxt)
            if count > counts.get(pair, 0):
                counts[pair] = count
    print(f"Google Books bigrams: {len(counts)}")
    return counts


def load_tatoeba(
    path: Path,
    blocked: set[str],
    aosp_proper: set[str],
    aosp_lowercase: set[str],
) -> tuple[Counter[str], dict[str, Counter[str]], set[str]]:
    """Scans Tatoeba English sentences, detecting extra proper nouns (e.g. Rima, Layla)."""
    uni: Counter[str] = Counter()
    bi: dict[str, Counter[str]] = defaultdict(Counter)
    non_init_cap: Counter[str] = Counter()
    non_init_low: Counter[str] = Counter()
    sent_count = 0

    with bz2.open(path, "rt", encoding="utf-8") as handle:
        for line in handle:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 3:
                continue
            sent = parts[2]
            sent_count += 1
            spans = [
                (m.start(), m.end(), m.group(0).replace("’", "'"))
                for m in TOKEN_RE.finditer(sent)
            ]
            for idx, (s, e, tok) in enumerate(spans):
                low = tok.lower()
                if low in blocked or not is_valid_word(low):
                    continue
                uni[low] += 1
                if idx > 0:
                    if tok[0].isupper():
                        non_init_cap[low] += 1
                    else:
                        non_init_low[low] += 1
                    ps, pe, ptok = spans[idx - 1]
                    if sent[pe:s].strip() == "":
                        plow = ptok.lower()
                        if plow not in blocked and is_valid_word(plow):
                            bi[plow][low] += 1

    extra_proper = {
        w for w, cap_c in non_init_cap.items()
        if w not in aosp_lowercase
        and w not in NON_PROPER_ALLOW
        and cap_c >= 5
        and cap_c > non_init_low[w] * 3
    }
    all_proper = (aosp_proper | extra_proper) - BIGRAM_ALLOWED_PROPER

    # Remove proper-noun entries from Tatoeba unigrams and bigrams so corpus-specific
    # character names (Tom, Mary, Rima, Boston, ...) never skew general predictions.
    for p in all_proper:
        uni.pop(p, None)
        bi.pop(p, None)
    for nxt_counts in bi.values():
        for p in list(nxt_counts.keys()):
            if p in all_proper:
                del nxt_counts[p]

    print(
        f"Tatoeba: {sent_count} sentences, {len(uni)} clean words, "
        f"{len(extra_proper)} extra proper nouns filtered",
    )
    return uni, bi, all_proper


def build_fused_words(
    tato_uni: Counter[str],
    aosp_clean: dict[str, tuple[str, int]],
    aosp_proper: set[str],
    gb_words: dict[str, int],
) -> tuple[list[tuple[str, int, str]], dict[str, str]]:
    total_tato = float(sum(tato_uni.values())) or 1.0
    total_gb = float(sum(gb_words.values())) or 1.0

    # Convert AOSP's 0..255 log-compressed frequency into relative linear weights.
    aosp_linear: dict[str, float] = {}
    for w, (_, f) in aosp_clean.items():
        # Gently down-weight proper nouns so everyday words rank above names/places,
        # while keeping calendar/language/holiday words at normal weight.
        penalty = 0.25 if (w in aosp_proper and w not in BIGRAM_ALLOWED_PROPER) else 1.0
        aosp_linear[w] = math.exp((f - 222) / 14.0) * penalty
    total_aosp = sum(aosp_linear.values()) or 1.0

    # Eligible vocabulary: AOSP clean words, Google Books words, or well-attested
    # modern conversational words from Tatoeba (e.g. selfie, lol, bro).
    vocab: set[str] = set(aosp_clean.keys()) | set(gb_words.keys()) | {
        w for w, c in tato_uni.items() if c >= MIN_TATOEBA_NEW_WORD_COUNT
    }
    # Ensure canonical conversational entries are always present.
    vocab |= {w for w in CANONICAL_DISPLAY if is_valid_word(w)}

    scored: list[tuple[str, int, str]] = []
    display_map: dict[str, str] = {}
    for w in vocab:
        p_tato = tato_uni.get(w, 0) / total_tato
        p_aosp = aosp_linear.get(w, 0.0) / total_aosp
        p_gb = gb_words.get(w, 0) / total_gb

        # Blend: Tatoeba conversational backbone + AOSP mobile lexicon + Books fallback.
        fused = 0.55 * p_tato + 0.30 * p_aosp + 0.15 * p_gb
        score = int(round(fused * SCORE_SCALE))
        if score <= 0:
            score = 1

        if w in CANONICAL_DISPLAY:
            display = CANONICAL_DISPLAY[w]
        elif w in aosp_clean and w in aosp_proper:
            display = aosp_clean[w][0]
        else:
            display = w

        display_map[w] = display
        scored.append((w, score, display))

    scored.sort(key=lambda item: (-item[1], item[0]))
    selected = scored[:MAX_WORDS]
    selected_displays = {w: d for w, _, d in selected}
    print(f"Fused words: {len(selected)} (top={selected[:5]})")
    return selected, selected_displays


def build_fused_bigrams(
    tato_bi: dict[str, Counter[str]],
    gb_bi: dict[tuple[str, str], int],
    allowed_words: set[str],
    display_map: dict[str, str],
    all_proper: set[str],
) -> list[tuple[str, str, int]]:
    total_tato = float(
        sum(
            c
            for prev, nxt_map in tato_bi.items()
            if prev in allowed_words
            for nxt, c in nxt_map.items()
            if nxt in allowed_words and c >= MIN_TATOEBA_BIGRAM_COUNT
        )
    ) or 1.0
    total_gb = float(
        sum(
            c
            for (prev, nxt), c in gb_bi.items()
            if prev in allowed_words
            and nxt in allowed_words
            and prev not in all_proper
            and nxt not in all_proper
        )
    ) or 1.0

    # Collect candidate pairs from both sources.
    pair_scores: dict[str, dict[str, float]] = defaultdict(dict)
    for prev, nxt_map in tato_bi.items():
        if prev not in allowed_words:
            continue
        for nxt, c in nxt_map.items():
            if nxt not in allowed_words or c < MIN_TATOEBA_BIGRAM_COUNT:
                continue
            pair_scores[prev][nxt] = 0.80 * (c / total_tato)

    for (prev, nxt), c in gb_bi.items():
        if prev not in allowed_words or nxt not in allowed_words:
            continue
        if prev in all_proper or nxt in all_proper:
            continue
        pair_scores[prev][nxt] = pair_scores[prev].get(nxt, 0.0) + 0.20 * (c / total_gb)

    # Keep top MAX_BIGRAMS_PER_WORD per previous word, then cap globally at MAX_BIGRAMS.
    per_key_kept: list[tuple[str, str, int]] = []
    for prev, nxt_scores in pair_scores.items():
        top_nexts = sorted(nxt_scores.items(), key=lambda kv: (-kv[1], kv[0]))[:MAX_BIGRAMS_PER_WORD]
        for nxt, val in top_nexts:
            score = max(1, int(round(val * SCORE_SCALE)))
            display = display_map.get(nxt, nxt)
            per_key_kept.append((prev, display, score))

    per_key_kept.sort(key=lambda item: (-item[2], item[0], item[1]))
    selected = per_key_kept[:MAX_BIGRAMS]
    keys = {prev for prev, _, _ in selected}
    print(f"Fused bigrams: {len(selected)} pairs across {len(keys)} previous words")
    return selected


def write_tsv(path: Path, lines: list[str]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = path.with_suffix(path.suffix + ".tmp")
    with tmp_path.open("w", encoding="utf-8", newline="\n") as handle:
        for line in lines:
            handle.write(line)
            handle.write("\n")
    tmp_path.replace(path)
    print(f"wrote {path.relative_to(ROOT)} ({path.stat().st_size} bytes)")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=ROOT / ".research" / "en-corpus",
        help="directory for caching downloaded source corpora",
    )
    parser.add_argument("--tatoeba-file", help="local eng_sentences.tsv.bz2")
    parser.add_argument("--aosp-file", help="local en_US_wordlist.combined.gz")
    parser.add_argument("--words-file", help="local 1grams_english.csv")
    parser.add_argument("--bigrams-file", help="local 2grams_english.csv")
    args = parser.parse_args()

    tatoeba_path = resolve_input(args.tatoeba_file, TATOEBA_URL, args.cache_dir, "tatoeba_eng.tsv.bz2")
    aosp_path = resolve_input(args.aosp_file, AOSP_URL, args.cache_dir, "aosp_en_us.combined.gz")
    gb_words_path = resolve_input(args.words_file, GBOOKS_WORDS_URL, args.cache_dir, "gbooks_1grams.csv")
    gb_bigrams_path = resolve_input(args.bigrams_file, GBOOKS_BIGRAMS_URL, args.cache_dir, "gbooks_2grams.csv")

    aosp_clean, blocked, aosp_proper = load_aosp(aosp_path)
    aosp_lowercase = {w for w in aosp_clean if w not in aosp_proper}
    gb_words = load_gbooks_words(gb_words_path, blocked)
    gb_bigrams = load_gbooks_bigrams(gb_bigrams_path, blocked)
    tato_uni, tato_bi, all_proper = load_tatoeba(tatoeba_path, blocked, aosp_proper, aosp_lowercase)

    words, display_map = build_fused_words(tato_uni, aosp_clean, aosp_proper, gb_words)
    allowed = set(display_map.keys())
    bigrams = build_fused_bigrams(tato_bi, gb_bigrams, allowed, display_map, all_proper)

    # Sort lexicographically by lowercase word so AssetLexicon.load() can populate
    # its binary-search array in a single linear pass without HashMap/TimSort.
    # Write optional 3rd column `display` only when it differs from lowercase key.
    words_lex = sorted(words, key=lambda item: item[0])
    word_lines = [
        f"{w}\t{score}\t{display}" if display != w else f"{w}\t{score}"
        for w, score, display in words_lex
    ]
    write_tsv(OUT_DIR / "en_words.tsv", word_lines)

    # Group bigrams by previous word (sorted ascending) with continuations
    # pre-ranked descending by score on one line (`prev\tdisp1\tscore1\t...`),
    # avoiding per-line split() and nested HashMap construction at cold start.
    grouped_bigrams: dict[str, list[tuple[str, int]]] = defaultdict(list)
    for prev, display, score in bigrams:
        grouped_bigrams[prev].append((display, score))
    bigram_lines: list[str] = []
    for prev in sorted(grouped_bigrams.keys()):
        entries = sorted(grouped_bigrams[prev], key=lambda item: (-item[1], item[0]))[:MAX_BIGRAMS_PER_WORD]
        fields = [prev]
        for display, score in entries:
            fields.append(display)
            fields.append(str(score))
        bigram_lines.append("\t".join(fields))
    write_tsv(OUT_DIR / "en_bigrams.tsv", bigram_lines)

    LICENSES_DIR.mkdir(parents=True, exist_ok=True)
    (LICENSES_DIR / "english-ngram-CC-BY-3.0.txt").write_text(GBOOKS_LICENSE_TEXT, encoding="utf-8", newline="\n")
    (LICENSES_DIR / "tatoeba-CC-BY-2.0.txt").write_text(TATOEBA_LICENSE_TEXT, encoding="utf-8", newline="\n")
    print("updated license files in app/src/main/assets/licenses/")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
