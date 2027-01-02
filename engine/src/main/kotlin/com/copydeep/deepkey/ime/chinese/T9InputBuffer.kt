package com.copydeep.deepkey.ime.chinese

import com.copydeep.deepkey.core.model.ChineseEngine
import com.copydeep.deepkey.core.text.GraphemeText

/** Outcome of a caret-aware T9 Delete request. */
enum class T9DeleteOutcome {
    NOT_COMPOSING,
    BLOCKED_AT_START,
    CHANGED,
}

/**
 * Stateful buffer for Chinese 9-key (T9) composing input.
 *
 * Mirrors iOS 18 Chinese T9 pinyin-bar semantics:
 * - **Tapping an option in the pinyin bar** ([selectPinyin]) commits that
 *   syllable lock onto a cascading prefix stack and immediately advances the
 *   pinyin bar to the remaining unlocked suffix (e.g. on `64426`, tapping `mi`
 *   updates the pinyin bar to `426`'s options: `gan, gao, han, hao, ga, ha, ...`).
 * - **Tapping「选拼音」** ([cyclePinyin]) cycles a highlighted selection within
 *   the current pinyin bar (`0 -> 1 -> ... -> last -> 0`) without wrapping back
 *   to unlocked.
 * - **Pressing Delete** ([deleteAtCaret]) unwinds the most recent pinyin lock
 *   step first at the tail (clearing an active「选拼音」cycle or popping the
 *   last tapped lock made at the current raw length) before deleting raw input
 *   tokens; inside the span it deletes the raw token before the caret, clamps
 *   at the start boundary, and lets the caller re-query the whole string.
 * - **Caret-aware editing** converts display-text offsets (Rime comment pinyin
 *   such as `"ni hao"` or raw fallback `"64426"`) to raw token boundaries via
 *   a lightweight display map, supports inserting at the caret, and resets the
 *   caret to the end after candidate selection.
 * - **Prefix candidate selection** ([consumeRimePrefix]) maps librime's UTF-8
 *   byte offset cleanly back across locked syllables and synthetic `'`
 *   delimiters to the remaining raw tokens.
 */
class T9InputBuffer {

    private data class LockedStep(
        val pinyin: String,
        val rawStart: Int,
        val rawEnd: Int,
        val rawLengthAtLock: Int,
    )

    private data class DisplayAtom(
        val rawStart: Int,
        val rawEnd: Int,
    )

    private var raw = ""
    private val committedLocks = ArrayList<LockedStep>()
    private var cycledLock: LockedStep? = null

    private var cachedPinyinOptions: List<String>? = null
    private var cachedSelectedPinyinIndex: Int = UNSET_INDEX
    private var cachedRimeInput: String? = null
    private var cachedLockedPinyinSpecValid: Boolean = false
    private var cachedLockedPinyinSpec: String? = null

    private var displayText: String = ""
    private var displayAtoms: List<DisplayAtom> = emptyList()
    private var displayRawSnapshot: String = ""
    private var caretDisplayOffset: Int = 0
    private var caretRawBoundary: Int = 0

    private fun invalidateCache() {
        cachedPinyinOptions = null
        cachedSelectedPinyinIndex = UNSET_INDEX
        cachedRimeInput = null
        cachedLockedPinyinSpecValid = false
        cachedLockedPinyinSpec = null
    }

    /** Current display-text caret offset (`0..displayText.length`). */
    val caretIndex: Int
        get() = caretDisplayOffset

    /** Raw-token boundary corresponding to the current display caret. */
    val rawCaretBoundary: Int
        get() = caretRawBoundary.coerceIn(0, raw.length)

    /** True when the caret sits at the tail of the current raw input. */
    fun isCaretAtTail(): Boolean = caretRawBoundary >= raw.length

    /** Raw input tokens (`2`–`9`, `a`–`z`, `'`), independent of any pinyin locks. */
    val rawInput: String
        get() = raw

    /** All locked syllables in order (committed taps + active「选拼音」selection). */
    val lockedSyllables: List<String>
        get() = buildList(committedLocks.size + 1) {
            for (step in committedLocks) add(step.pinyin)
            cycledLock?.let { add(it.pinyin) }
        }

    /** First locked syllable (convenience view), or null when unlocked. */
    val lockedFirstSyllable: String?
        get() = committedLocks.firstOrNull()?.pinyin ?: cycledLock?.pinyin

    /**
     * Encoded locked syllables (`"mi"`, `"mi'gao"`, or `"~mi"` / `"mi'~gao"`
     * when the trailing lock is an active「选拼音」cycled highlight) for
     * lossless rotation and cold-start restore.
     */
    val lockedPinyinSpec: String?
        get() {
            if (cachedLockedPinyinSpecValid) return cachedLockedPinyinSpec
            val computed = if (committedLocks.isEmpty() && cycledLock == null) {
                null
            } else {
                buildString {
                    for (step in committedLocks) {
                        if (isNotEmpty()) append('\'')
                        append(step.pinyin)
                    }
                    cycledLock?.let { active ->
                        if (isNotEmpty()) append('\'')
                        append('~')
                        append(active.pinyin)
                    }
                }
            }
            cachedLockedPinyinSpec = computed
            cachedLockedPinyinSpecValid = true
            return computed
        }

    val isEmpty: Boolean
        get() = raw.isEmpty()

    /**
     * Valid pinyin options for the current active segment:
     * - While unlocked tokens remain after [committedLocks], lists options for
     *   the leading segment of that remaining suffix.
     * - Once all tokens are covered by [committedLocks], keeps showing the last
     *   locked segment's options so the active lock stays visible and switchable.
     */
    val pinyinOptions: List<String>
        get() {
            cachedPinyinOptions?.let { return it }
            val computed = if (raw.isEmpty()) {
                emptyList()
            } else {
                val start = unlockedRawStart()
                if (start < raw.length) {
                    T9SyllableTable.firstSyllableOptions(raw.substring(start))
                } else {
                    val last = committedLocks.lastOrNull()
                    if (last == null) emptyList() else T9SyllableTable.firstSyllableOptions(raw.substring(last.rawStart))
                }
            }
            cachedPinyinOptions = computed
            return computed
        }

    /**
     * Index of the highlighted option in [pinyinOptions], or `-1` when none is
     * highlighted (freshly unlocked suffix or immediately after advancing to the
     * next syllable).
     */
    val selectedPinyinIndex: Int
        get() {
            if (cachedSelectedPinyinIndex != UNSET_INDEX) return cachedSelectedPinyinIndex
            val computed = if (raw.isEmpty()) {
                -1
            } else {
                val options = pinyinOptions
                if (options.isEmpty()) {
                    -1
                } else {
                    val start = unlockedRawStart()
                    if (start < raw.length) {
                        cycledLock?.let { options.indexOf(it.pinyin) } ?: -1
                    } else {
                        val last = committedLocks.lastOrNull()
                        if (last == null) -1 else options.indexOf(last.pinyin)
                    }
                }
            }
            cachedSelectedPinyinIndex = computed
            return computed
        }

    /**
     * Exact ASCII query string sent to librime's `t9` schema. Inserts synthetic
     * `'` delimiters between locked syllables and before any trailing unlocked
     * tokens whenever no explicit `'` is already present.
     */
    val rimeInput: String
        get() {
            cachedRimeInput?.let { return it }
            val locks = allLockSteps()
            val computed = if (locks.isEmpty()) {
                raw
            } else {
                buildString(raw.length + locks.size) {
                    var pos = 0
                    for (step in locks) {
                        if (isNotEmpty() && last() != '\'') append('\'')
                        append(step.pinyin)
                        pos = step.rawEnd
                    }
                    if (pos < raw.length) {
                        val rest = raw.substring(pos)
                        if (isNotEmpty() && !rest.startsWith('\'') && last() != '\'') {
                            append('\'')
                        }
                        append(rest)
                    }
                }
            }
            cachedRimeInput = computed
            return computed
        }

    /** True when [rimeInput] contains at least one synthetic `'` delimiter. */
    val hasSyntheticDelimiter: Boolean
        get() {
            val locks = allLockSteps()
            if (locks.isEmpty()) return false
            return rimeInput.count { it == '\'' } > raw.count { it == '\'' }
        }

    /**
     * Inserts one T9 input character (`2`–`9`, `a`–`z`, or `'`).
     * At the caret tail this preserves the classic append semantics (promoting
     * any active「选拼音」selection into [committedLocks]); in the middle of the
     * span it inserts at the caret's raw boundary and invalidates locks that
     * the edit intersects.
     */
    fun append(ch: Char): Boolean {
        val normalized = ch.lowercaseChar()
        if (!T9SyllableTable.isT9InputChar(normalized)) return false
        if (raw.length >= ChineseEngine.MAX_BUFFER) return false
        val insertPos = caretRawBoundary.coerceIn(0, raw.length)
        if (insertPos < raw.length) {
            if (normalized == '\'') {
                if (insertPos <= 0) return false
                if (raw[insertPos - 1] == '\'' || raw[insertPos] == '\'') return false
            }
            return insertAtRawPosition(normalized, insertPos)
        }
        if (normalized == '\'' && (raw.isEmpty() || raw.endsWith('\''))) return false
        cycledLock?.let { active ->
            committedLocks.add(active)
            cycledLock = null
        }
        raw += normalized
        invalidateCache()
        caretRawBoundary = raw.length
        return true
    }

    private fun insertAtRawPosition(ch: Char, pos: Int): Boolean {
        // Mid-span edits invalidate any transient「选拼音」highlight and every
        // committed lock that starts/extends across the insertion point.
        cycledLock = null
        var dropping = false
        val kept = ArrayList<LockedStep>(committedLocks.size)
        for (lock in committedLocks) {
            if (dropping || pos < lock.rawEnd) {
                dropping = true
                continue
            }
            // Suffix after this lock was edited, so tail Delete must delete
            // the edited suffix down to lock.rawEnd before unwinding this lock.
            kept.add(if (lock.rawLengthAtLock > lock.rawEnd) lock.copy(rawLengthAtLock = lock.rawEnd) else lock)
        }
        committedLocks.clear()
        committedLocks.addAll(kept)
        raw = raw.substring(0, pos) + ch + raw.substring(pos)
        invalidateCache()
        caretRawBoundary = pos + 1
        return true
    }

    /**
     * Unwinds one step at the tail (kept for compatibility with callers/tests):
     * 1. Clears an active「选拼音」selection (without deleting digits).
     * 2. Pops the latest pinyin-bar lock if no new tokens were typed after it.
     * 3. Otherwise deletes the last raw token and trims any lock that no longer fits.
     */
    fun backspace(): Boolean = when (deleteAtCaret()) {
        T9DeleteOutcome.CHANGED -> true
        T9DeleteOutcome.NOT_COMPOSING,
        T9DeleteOutcome.BLOCKED_AT_START,
        -> false
    }

    /**
     * Caret-aware Delete: at the start of the span it clamps without touching
     * the raw buffer; at the tail it preserves the classic lock-unwind / trim
     * behavior; in the middle it deletes the raw token before the caret and
     * drops any lock intersected by the deletion.
     */
    fun deleteAtCaret(): T9DeleteOutcome {
        if (raw.isEmpty()) return T9DeleteOutcome.NOT_COMPOSING
        if (isCaretAtTail()) {
            if (cycledLock != null) {
                cycledLock = null
                invalidateCache()
                caretRawBoundary = raw.length
                return T9DeleteOutcome.CHANGED
            }
            val lastCommitted = committedLocks.lastOrNull()
            if (lastCommitted != null && lastCommitted.rawLengthAtLock == raw.length) {
                committedLocks.removeAt(committedLocks.lastIndex)
                invalidateCache()
                caretRawBoundary = raw.length
                return T9DeleteOutcome.CHANGED
            }
            raw = raw.dropLast(1)
            while (committedLocks.isNotEmpty() && committedLocks.last().rawEnd > raw.length) {
                committedLocks.removeAt(committedLocks.lastIndex)
            }
            invalidateCache()
            caretRawBoundary = raw.length
            return T9DeleteOutcome.CHANGED
        }
        val boundary = caretRawBoundary.coerceIn(0, raw.length)
        if (boundary <= 0) return T9DeleteOutcome.BLOCKED_AT_START
        val deleteIndex = boundary - 1
        caretRawBoundary = deleteRawAt(deleteIndex)
        return T9DeleteOutcome.CHANGED
    }

    private fun deleteRawAt(index: Int): Int {
        cycledLock = null
        var dropping = false
        val kept = ArrayList<LockedStep>(committedLocks.size)
        for (lock in committedLocks) {
            if (dropping || index < lock.rawEnd) {
                dropping = true
                continue
            }
            // Suffix after this lock was edited, so tail Delete must delete
            // the remaining suffix down to lock.rawEnd before unwinding it.
            kept.add(if (lock.rawLengthAtLock > lock.rawEnd) lock.copy(rawLengthAtLock = lock.rawEnd) else lock)
        }
        var nextRaw = raw.removeRange(index, index + 1)
        var nextCaret = index
        // Deleting a token sitting between two explicit delimiters must not
        // leave consecutive `''` (breaks sanitizeT9Buffer / append invariants).
        if (nextCaret > 0 && nextCaret < nextRaw.length &&
            nextRaw[nextCaret - 1] == '\'' && nextRaw[nextCaret] == '\''
        ) {
            nextRaw = nextRaw.removeRange(nextCaret, nextCaret + 1)
        }
        // Deleting the leading token before an explicit delimiter must not
        // leave an orphaned leading `'` (which would trap caret=0 Delete).
        while (nextRaw.startsWith('\'')) {
            nextRaw = nextRaw.substring(1)
            nextCaret = (nextCaret - 1).coerceAtLeast(0)
        }
        raw = nextRaw
        committedLocks.clear()
        committedLocks.addAll(kept)
        invalidateCache()
        return nextCaret.coerceIn(0, raw.length)
    }

    private fun resetCaretToTail() {
        caretRawBoundary = raw.length
        caretDisplayOffset = displayText.length
    }

    /**
     * Locks the pinyin option at [index] in [pinyinOptions] and advances the
     * pinyin bar to the remaining unlocked suffix (if any).
     */
    fun selectPinyin(index: Int): Boolean {
        val options = pinyinOptions
        val target = options.getOrNull(index) ?: return false
        val start = unlockedRawStart()
        if (start < raw.length) {
            committedLocks.add(
                LockedStep(
                    pinyin = target,
                    rawStart = start,
                    rawEnd = start + target.length,
                    rawLengthAtLock = raw.length,
                ),
            )
            cycledLock = null
            invalidateCache()
            resetCaretToTail()
            return true
        }
        val last = committedLocks.lastOrNull() ?: return false
        committedLocks[committedLocks.lastIndex] = LockedStep(
            pinyin = target,
            rawStart = last.rawStart,
            rawEnd = last.rawStart + target.length,
            rawLengthAtLock = raw.length,
        )
        invalidateCache()
        resetCaretToTail()
        return true
    }

    /**
     * Cycles through [pinyinOptions] for the「选拼音」key:
     * `unlocked -> 0 -> 1 -> ... -> last -> 0` (never wraps back to unlocked;
     * use [backspace] to return to unlocked).
     */
    fun cyclePinyin(): Boolean {
        val options = pinyinOptions
        if (options.isEmpty()) return false
        val start = unlockedRawStart()
        if (start < raw.length) {
            val current = cycledLock?.let { options.indexOf(it.pinyin) } ?: -1
            val nextIndex = (current + 1) % options.size
            val nextPinyin = options[nextIndex]
            cycledLock = LockedStep(
                pinyin = nextPinyin,
                rawStart = start,
                rawEnd = start + nextPinyin.length,
                rawLengthAtLock = raw.length,
            )
            invalidateCache()
            resetCaretToTail()
            return true
        }
        val last = committedLocks.lastOrNull() ?: return false
        val current = options.indexOf(last.pinyin)
        val nextIndex = (current + 1) % options.size
        val nextPinyin = options[nextIndex]
        // Convert the trailing committed lock into a cycledLock so stepping to
        // a shorter syllable keeps cycling within the same segment's options
        // instead of jumping ahead to the uncovered suffix.
        committedLocks.removeAt(committedLocks.lastIndex)
        cycledLock = LockedStep(
            pinyin = nextPinyin,
            rawStart = last.rawStart,
            rawEnd = last.rawStart + nextPinyin.length,
            rawLengthAtLock = raw.length,
        )
        invalidateCache()
        resetCaretToTail()
        return true
    }

    /**
     * Installs the current display text (Rime comment pinyin, raw fallback, or
     * provisional echo) and rebuilds the lightweight display-offset ↔ raw-token
     * map. When the model changed, the caret is re-anchored to its logical raw
     * boundary; when text and raw are unchanged, the exact caret offset is kept.
     */
    fun installDisplayText(text: String) {
        val sameModel = text == displayText && raw == displayRawSnapshot
        if (sameModel) {
            caretDisplayOffset = caretDisplayOffset.coerceIn(0, text.length)
            caretRawBoundary = rawBoundaryForDisplayOffset(caretDisplayOffset)
            return
        }
        val targetRaw = caretRawBoundary.coerceIn(0, raw.length)
        displayText = text
        displayRawSnapshot = raw
        displayAtoms = buildDisplayAtoms(text, raw)
        if (text.isEmpty() || raw.isEmpty()) {
            caretDisplayOffset = 0
            caretRawBoundary = 0
        } else {
            val targetOffset = displayOffsetForRawBoundary(targetRaw)
            caretDisplayOffset = targetOffset
            caretRawBoundary = rawBoundaryForDisplayOffset(targetOffset)
        }
    }

    /** Synchronizes the caret after the user taps inside the composing span. */
    fun syncCaretFromEditor(newCaret: Int): Boolean {
        if (raw.isEmpty() || displayText.isEmpty()) return false
        val clamped = newCaret.coerceIn(0, displayText.length)
        if (clamped == caretDisplayOffset) return false
        caretDisplayOffset = clamped
        caretRawBoundary = rawBoundaryForDisplayOffset(clamped)
        return true
    }

    /**
     * Steps the display caret by one grapheme cluster during a spacebar
     * trackpad drag. T9 has no prefix query, so moving alone does not refresh
     * candidates; returns the new display offset or `null` at a boundary.
     */
    fun moveCaret(direction: Int): Int? {
        if (direction == 0 || raw.isEmpty() || displayText.isEmpty()) return null
        val len = displayText.length
        val current = caretDisplayOffset.coerceIn(0, len)
        if ((direction < 0 && current <= 0) || (direction > 0 && current >= len)) return null
        val step = if (direction < 0) {
            GraphemeText.lastClusterLength(displayText.substring(0, current))
        } else {
            GraphemeText.firstClusterLength(displayText.substring(current))
        }.coerceAtLeast(1)
        val next = (current + if (direction < 0) -step else step).coerceIn(0, len)
        if (next == current) return null
        caretDisplayOffset = next
        caretRawBoundary = rawBoundaryForDisplayOffset(next)
        return next
    }

    private data class DisplaySegment(
        val start: Int,
        val end: Int,
        val text: String,
    )

    private fun buildDisplayAtoms(text: String, raw: String): List<DisplayAtom> {
        if (text.isEmpty()) return emptyList()
        val rawIndices = collectNonDelimiterRawIndices(raw)
        val segments = splitDisplaySegments(text)
        val assigned = alignSegmentsToRaw(text.length, segments, raw, rawIndices)
            ?: assignSequentially(text, raw, rawIndices)
        return fillSeparatorAtoms(text.length, assigned, raw.length)
    }

    private fun collectNonDelimiterRawIndices(raw: String): IntArray {
        var count = 0
        for (i in raw.indices) {
            if (raw[i] != '\'') count++
        }
        val indices = IntArray(count)
        var cursor = 0
        for (i in raw.indices) {
            if (raw[i] != '\'') indices[cursor++] = i
        }
        return indices
    }

    private fun splitDisplaySegments(text: String): List<DisplaySegment> {
        val segments = ArrayList<DisplaySegment>(8)
        var i = 0
        while (i < text.length) {
            while (i < text.length && (text[i] == ' ' || text[i] == '\'')) i++
            if (i >= text.length) break
            val start = i
            while (i < text.length && text[i] != ' ' && text[i] != '\'') i++
            segments.add(DisplaySegment(start, i, text.substring(start, i)))
        }
        return segments
    }

    /**
     * Aligns display syllables/tokens to contiguous non-delimiter runs in [raw]
     * using lightweight DP that understands exact spellings, T9 fuzzy rules
     * (`zh/ch/sh ↔ z/c/s`, `en/in ↔ eng/ing`), 1–2 char abbrevs, and raw-digit
     * fallback tails. Returns `null` if no T9-compatible alignment exists so
     * callers can fall back to simple sequential alignment.
     */
    private fun alignSegmentsToRaw(
        textLength: Int,
        segments: List<DisplaySegment>,
        raw: String,
        rawIndices: IntArray,
    ): Array<DisplayAtom?>? {
        val segCount = segments.size
        val rawCount = rawIndices.size
        if (segCount == 0 || rawCount == 0) return null

        val dp = Array(segCount + 1) { IntArray(rawCount + 1) { ALIGN_INF } }
        val prevRaw = Array(segCount + 1) { IntArray(rawCount + 1) { -1 } }
        dp[0][0] = 0

        for (s in 0 until segCount) {
            val seg = segments[s].text
            val hasDigit = seg.any { it in '2'..'9' }
            val variants = if (hasDigit) emptyList() else fuzzySyllableVariants(seg)
            val minLen = if (hasDigit) seg.length else 1
            val maxLen = if (hasDigit) seg.length else (seg.length + 2).coerceAtMost(rawCount)

            for (rStart in 0 until rawCount) {
                val baseCost = dp[s][rStart]
                if (baseCost >= ALIGN_INF) continue
                val maxEnd = (rStart + maxLen).coerceAtMost(rawCount)
                val minEnd = rStart + minLen
                for (rEnd in minEnd..maxEnd) {
                    // Explicit `'` inside raw marks a hard syllable boundary.
                    if (rawIndices[rEnd - 1] - rawIndices[rStart] != (rEnd - 1 - rStart)) break
                    val stepCost = if (hasDigit) {
                        digitSegmentMatchCost(seg, raw, rawIndices, rStart, rEnd)
                    } else {
                        letterSyllableMatchCost(seg, variants, raw, rawIndices, rStart, rEnd)
                    }
                    if (stepCost >= ALIGN_INF) continue
                    val candidate = baseCost + stepCost
                    if (candidate < dp[s + 1][rEnd]) {
                        dp[s + 1][rEnd] = candidate
                        prevRaw[s + 1][rEnd] = rStart
                    }
                }
            }
        }

        // Prefer full consumption of all raw tokens; allow an unconsumed raw
        // tail only when provisional display text is shorter (e.g. pendingEcho).
        var endRaw = if (dp[segCount][rawCount] < ALIGN_INF) {
            rawCount
        } else {
            var best = -1
            for (r in rawCount - 1 downTo 1) {
                if (dp[segCount][r] < ALIGN_INF) {
                    best = r
                    break
                }
            }
            best
        }
        if (endRaw < 0) return null

        val segStarts = IntArray(segCount)
        val segEnds = IntArray(segCount)
        var cursor = endRaw
        for (s in segCount - 1 downTo 0) {
            val start = prevRaw[s + 1][cursor]
            if (start < 0) return null
            segStarts[s] = start
            segEnds[s] = cursor
            cursor = start
        }

        val assigned = arrayOfNulls<DisplayAtom>(textLength)
        for (s in 0 until segCount) {
            val segment = segments[s]
            val segLen = segment.end - segment.start
            val rStart = segStarts[s]
            val rEnd = segEnds[s]
            val k = rEnd - rStart
            if (segLen == k) {
                for (c in 0 until segLen) {
                    val rawIdx = rawIndices[rStart + c]
                    assigned[segment.start + c] = DisplayAtom(rawIdx, rawIdx + 1)
                }
            } else if (segLen > k) {
                // Abbrev or longer fuzzy spelling: first k letters map 1:1 to
                // the k raw tokens, remaining expansion letters stay anchored
                // at the syllable's raw end so tapping anywhere inside the
                // expanded syllable edits that syllable rather than the tail.
                for (c in 0 until k) {
                    val rawIdx = rawIndices[rStart + c]
                    assigned[segment.start + c] = DisplayAtom(rawIdx, rawIdx + 1)
                }
                val tailEnd = rawIndices[rEnd - 1] + 1
                for (c in k until segLen) {
                    assigned[segment.start + c] = DisplayAtom(tailEnd, tailEnd)
                }
            } else {
                // Shorter fuzzy spelling (e.g. "zong" over 5 raw tokens "94664"):
                // distribute raw tokens monotonically across the syllable so
                // the end of the syllable aligns exactly with its raw end.
                for (c in 0 until segLen) {
                    val subStart = rStart + (c * k) / segLen
                    val subEnd = rStart + ((c + 1) * k) / segLen
                    assigned[segment.start + c] = DisplayAtom(
                        rawStart = rawIndices[subStart],
                        rawEnd = rawIndices[subEnd - 1] + 1,
                    )
                }
            }
        }
        return assigned
    }

    private fun digitSegmentMatchCost(
        seg: String,
        raw: String,
        rawIndices: IntArray,
        rStart: Int,
        rEnd: Int,
    ): Int {
        if (rEnd - rStart != seg.length) return ALIGN_INF
        var cost = 0
        for (i in seg.indices) {
            val ch = seg[i].lowercaseChar()
            val rawCh = raw[rawIndices[rStart + i]]
            if (ch == rawCh) continue
            if (ch in 'a'..'z' && letterMatchesRawToken(ch, rawCh)) {
                cost += 1
                continue
            }
            return ALIGN_INF
        }
        return cost
    }

    private fun letterSyllableMatchCost(
        seg: String,
        fuzzyVariants: List<String>,
        raw: String,
        rawIndices: IntArray,
        rStart: Int,
        rEnd: Int,
    ): Int {
        val k = rEnd - rStart
        val lower = seg.lowercase()
        for (i in lower.indices) {
            val ch = lower[i]
            if (ch !in 'a'..'z' && ch != 'ü') return ALIGN_INF
        }
        // 1. Exact full-length spelling.
        if (k == lower.length && matchesAllLetters(lower, raw, rawIndices, rStart)) {
            return 0
        }
        // 2. Fuzzy spelling (zh/ch/sh ↔ z/c/s, en/in ↔ eng/ing).
        for (variant in fuzzyVariants) {
            if (variant.length == k && matchesAllLetters(variant, raw, rawIndices, rStart)) {
                return 2
            }
        }
        // 3. Two-char retroflex abbrev (zh/ch/sh).
        if (k == 2 && lower.length > 2 &&
            (lower.startsWith("zh") || lower.startsWith("ch") || lower.startsWith("sh")) &&
            letterMatchesRawToken(lower[0], raw[rawIndices[rStart]]) &&
            letterMatchesRawToken(lower[1], raw[rawIndices[rStart + 1]])
        ) {
            return 4
        }
        // 4. Single-char initial abbrev.
        if (k == 1 && lower.length > 1 &&
            letterMatchesRawToken(lower[0], raw[rawIndices[rStart]])
        ) {
            return 5
        }
        return ALIGN_INF
    }

    private fun matchesAllLetters(
        word: String,
        raw: String,
        rawIndices: IntArray,
        rStart: Int,
    ): Boolean {
        for (i in word.indices) {
            if (!letterMatchesRawToken(word[i], raw[rawIndices[rStart + i]])) return false
        }
        return true
    }

    private fun letterMatchesRawToken(letter: Char, rawToken: Char): Boolean {
        val normalized = if (letter == 'ü') 'v' else letter
        return when (rawToken) {
            in '2'..'9' -> T9SyllableTable.digitFor(normalized) == rawToken
            in 'a'..'z' -> normalized == rawToken ||
                (normalized == 'u' && rawToken == 'v') ||
                (normalized == 'v' && rawToken == 'u')
            else -> false
        }
    }

    private fun fuzzySyllableVariants(seg: String): List<String> {
        val lower = seg.lowercase()
        val bases = ArrayList<String>(2)
        bases.add(lower)
        if (lower.length >= 2 && (lower[0] == 'z' || lower[0] == 'c' || lower[0] == 's')) {
            if (lower[1] == 'h') {
                if (lower.length > 2) bases.add("${lower[0]}${lower.substring(2)}")
            } else {
                bases.add("${lower[0]}h${lower.substring(1)}")
            }
        }
        val variants = ArrayList<String>(4)
        for (base in bases) {
            if (base != lower) variants.add(base)
            if (base.endsWith("eng") || base.endsWith("ing")) {
                variants.add(base.dropLast(1))
            } else if (base.endsWith("en") || base.endsWith("in")) {
                variants.add("${base}g")
            }
        }
        return variants
    }

    private fun assignSequentially(
        text: String,
        raw: String,
        rawIndices: IntArray,
    ): Array<DisplayAtom?> {
        val assigned = arrayOfNulls<DisplayAtom>(text.length)
        var tokenCursor = 0
        for (i in text.indices) {
            val ch = text[i]
            if (ch == ' ' || ch == '\'') continue
            if (tokenCursor < rawIndices.size) {
                val rawIndex = rawIndices[tokenCursor++]
                assigned[i] = DisplayAtom(rawIndex, rawIndex + 1)
            } else {
                assigned[i] = DisplayAtom(raw.length, raw.length)
            }
        }
        return assigned
    }

    private fun fillSeparatorAtoms(
        textLength: Int,
        assigned: Array<DisplayAtom?>,
        rawLength: Int,
    ): List<DisplayAtom> {
        val result = ArrayList<DisplayAtom>(textLength)
        var previousEnd = 0
        for (i in 0 until textLength) {
            val atom = assigned[i]
            if (atom != null) {
                result.add(atom)
                previousEnd = atom.rawEnd
            } else {
                var nextStart = rawLength
                for (j in i + 1 until textLength) {
                    val next = assigned[j]
                    if (next != null) {
                        nextStart = next.rawStart
                        break
                    }
                }
                val gapStart = previousEnd.coerceAtMost(nextStart)
                val gapEnd = nextStart.coerceAtLeast(gapStart)
                result.add(DisplayAtom(gapStart, gapEnd))
                previousEnd = gapEnd
            }
        }
        return result
    }

    private fun rawBoundaryForDisplayOffset(offset: Int): Int {
        if (raw.isEmpty()) return 0
        val len = displayText.length
        if (offset <= 0) return 0
        if (offset >= len) return raw.length
        val limit = offset.coerceIn(0, displayAtoms.size)
        var boundary = 0
        for (i in 0 until limit) {
            val end = displayAtoms[i].rawEnd
            if (end > boundary) boundary = end
        }
        return boundary.coerceIn(0, raw.length)
    }

    private fun displayOffsetForRawBoundary(targetRaw: Int): Int {
        val target = targetRaw.coerceIn(0, raw.length)
        val len = displayText.length
        if (len == 0 || target <= 0) return 0
        if (target >= raw.length) return len
        var bestOffset = 0
        var bestDistance = Int.MAX_VALUE
        for (offset in 0..len) {
            val boundary = rawBoundaryForDisplayOffset(offset)
            val distance = kotlin.math.abs(boundary - target)
            if (distance < bestDistance) {
                bestDistance = distance
                bestOffset = offset
            }
        }
        return bestOffset
    }

    /**
     * Advances the buffer after librime consumed [consumedBytes] of [rimeInput].
     * Preserves any locked syllables that lie strictly inside the unconsumed tail.
     */
    fun consumeRimePrefix(consumedBytes: Int) {
        val query = rimeInput
        if (consumedBytes <= 0 || consumedBytes >= query.length) {
            clear()
            return
        }
        val locks = allLockSteps()
        val rawConsumed = rawOffsetForRimeBytes(locks, consumedBytes)
        val trimmedTail = raw.substring(rawConsumed.coerceAtMost(raw.length))
        val leadingDelims = trimmedTail.takeWhile { it == '\'' }.length
        val shift = (rawConsumed + leadingDelims).coerceAtMost(raw.length)
        val newRaw = raw.substring(shift)
        val surviving = ArrayList<LockedStep>()
        for (step in locks) {
            if (step.rawStart >= shift && step.rawEnd <= raw.length) {
                surviving.add(
                    LockedStep(
                        pinyin = step.pinyin,
                        rawStart = step.rawStart - shift,
                        rawEnd = step.rawEnd - shift,
                        rawLengthAtLock = newRaw.length,
                    ),
                )
            }
        }
        raw = newRaw
        committedLocks.clear()
        committedLocks.addAll(surviving)
        cycledLock = null
        invalidateCache()
        caretRawBoundary = raw.length
    }

    /**
     * Rebuilds buffer state from [rawBuffer] and an optional encoded [locked]
     * spec (`"mi"`, `"mi'gao"`, or trailing `"~mi"` for an active「选拼音」
     * cycled highlight).
     */
    fun restore(rawBuffer: String, locked: String? = null): Boolean {
        clear()
        val sanitized = sanitizeT9Buffer(rawBuffer)
        if (sanitized.isEmpty()) return false
        raw = sanitized
        caretRawBoundary = raw.length
        invalidateCache()
        if (!locked.isNullOrEmpty()) {
            val parts = locked.split('\'').filter { it.isNotEmpty() }
            for (part in parts) {
                val isCycled = part.startsWith('~')
                val target = if (isCycled) part.substring(1) else part
                val idx = pinyinOptions.indexOf(target)
                if (idx < 0) break
                if (isCycled) {
                    val start = unlockedRawStart()
                    if (start < raw.length) {
                        cycledLock = LockedStep(
                            pinyin = target,
                            rawStart = start,
                            rawEnd = start + target.length,
                            rawLengthAtLock = raw.length,
                        )
                        invalidateCache()
                    } else {
                        selectPinyin(idx)
                    }
                    break
                } else {
                    selectPinyin(idx)
                }
            }
        }
        return true
    }

    fun clear() {
        raw = ""
        committedLocks.clear()
        cycledLock = null
        invalidateCache()
        displayText = ""
        displayAtoms = emptyList()
        displayRawSnapshot = ""
        caretDisplayOffset = 0
        caretRawBoundary = 0
    }

    /**
     * Formats human-readable composing text for the editor from Rime's first
     * candidate [firstComment] (e.g. `"ni hao"`, `"mi gao"`) and its covered
     * byte span [firstEnd], falling back to [rimeInput] when no comment exists.
     */
    fun formatDisplayText(firstComment: String?, firstEnd: Int): String {
        val query = rimeInput
        if (query.isEmpty()) {
            installDisplayText("")
            return ""
        }
        val comment = firstComment?.trim().orEmpty()
        if (comment.isEmpty()) {
            installDisplayText(query)
            return query
        }

        val locks = lockedSyllables
        var formatted = if (locks.isNotEmpty()) {
            val tokens = comment.split(' ').filter { it.isNotEmpty() }
            val matched = locks.size <= tokens.size &&
                locks.indices.all { i -> tokens[i] == locks[i] }
            if (matched) {
                buildString {
                    for (i in tokens.indices) {
                        if (i > 0) append(' ')
                        append(tokens[i])
                        if (i < locks.size) append('\'')
                    }
                }
            } else {
                comment
            }
        } else {
            comment
        }

        if (firstEnd in 1 until query.length) {
            val tail = query.substring(firstEnd).trimStart('\'')
            if (tail.isNotEmpty()) {
                formatted = "$formatted $tail"
            } else if (query.endsWith('\'') && !formatted.endsWith('\'')) {
                formatted = "$formatted'"
            }
        } else if (query.endsWith('\'') && !formatted.endsWith('\'')) {
            formatted = "$formatted'"
        }
        installDisplayText(formatted)
        return formatted
    }

    private fun unlockedRawStart(): Int {
        var pos = committedLocks.lastOrNull()?.rawEnd ?: 0
        while (pos < raw.length && raw[pos] == '\'') pos++
        return pos
    }

    private fun allLockSteps(): List<LockedStep> {
        val active = cycledLock ?: return committedLocks
        return ArrayList<LockedStep>(committedLocks.size + 1).apply {
            addAll(committedLocks)
            add(active)
        }
    }

    /** Maps a byte offset inside [rimeInput] back to the corresponding index in [raw]. */
    private fun rawOffsetForRimeBytes(locks: List<LockedStep>, consumedBytes: Int): Int {
        if (locks.isEmpty()) return consumedBytes.coerceAtMost(raw.length)
        var rimePos = 0
        var rawPos = 0
        var hasEmitted = false
        var lastWasDelim = false

        for (step in locks) {
            // Skip any explicit delimiters in raw before this locked step.
            while (rawPos < step.rawStart && raw[rawPos] == '\'') {
                if (rimePos >= consumedBytes) return rawPos
                rimePos++
                rawPos++
                hasEmitted = true
                lastWasDelim = true
            }
            if (hasEmitted && !lastWasDelim) {
                // Synthetic delimiter between previous token and this lock.
                if (rimePos >= consumedBytes) return rawPos
                rimePos++
                lastWasDelim = true
            }
            val len = step.pinyin.length
            if (consumedBytes < rimePos + len) {
                return rawPos + (consumedBytes - rimePos)
            }
            rimePos += len
            rawPos = step.rawEnd
            hasEmitted = true
            lastWasDelim = false
        }

        if (rawPos < raw.length) {
            val restStartsDelim = raw[rawPos] == '\''
            if (hasEmitted && !restStartsDelim && !lastWasDelim) {
                if (rimePos >= consumedBytes) return rawPos
                rimePos++
            }
            return (rawPos + (consumedBytes - rimePos)).coerceAtMost(raw.length)
        }
        return raw.length
    }

    companion object {
        private const val UNSET_INDEX = Int.MIN_VALUE
        private const val ALIGN_INF = 1_000_000

        /** Keeps valid T9 chars (`2`–`9`, lowercase `a`–`z`, non-leading/non-duplicate `'`). */
        fun sanitizeT9Buffer(buffer: String): String =
            buildString(buffer.length.coerceAtMost(ChineseEngine.MAX_BUFFER)) {
                for (ch in buffer) {
                    if (length >= ChineseEngine.MAX_BUFFER) break
                    val lower = ch.lowercaseChar()
                    if (!T9SyllableTable.isT9InputChar(lower)) continue
                    if (lower == '\'' && (isEmpty() || last() == '\'')) continue
                    append(lower)
                }
            }
    }
}
