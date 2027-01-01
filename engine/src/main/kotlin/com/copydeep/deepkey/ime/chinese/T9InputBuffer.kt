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
            kept.add(lock)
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
        deleteRawAt(deleteIndex)
        caretRawBoundary = deleteIndex
        return T9DeleteOutcome.CHANGED
    }

    private fun deleteRawAt(index: Int) {
        cycledLock = null
        var dropping = false
        val kept = ArrayList<LockedStep>(committedLocks.size)
        for (lock in committedLocks) {
            if (dropping || index < lock.rawEnd) {
                dropping = true
                continue
            }
            kept.add(lock)
        }
        raw = raw.removeRange(index, index + 1)
        committedLocks.clear()
        committedLocks.addAll(kept)
        for (i in committedLocks.indices) {
            val lock = committedLocks[i]
            if (lock.rawLengthAtLock > raw.length) {
                committedLocks[i] = lock.copy(rawLengthAtLock = raw.length)
            }
        }
        invalidateCache()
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

    private fun buildDisplayAtoms(text: String, raw: String): List<DisplayAtom> {
        if (text.isEmpty()) return emptyList()
        val tokens = ArrayList<Int>(raw.length)
        for (i in raw.indices) {
            if (raw[i] != '\'') tokens.add(i)
        }
        val assigned = arrayOfNulls<DisplayAtom>(text.length)
        var tokenCursor = 0
        for (i in text.indices) {
            val ch = text[i]
            if (ch == ' ' || ch == '\'') continue
            if (tokenCursor < tokens.size) {
                val rawIndex = tokens[tokenCursor++]
                assigned[i] = DisplayAtom(rawIndex, rawIndex + 1)
            } else {
                assigned[i] = DisplayAtom(raw.length, raw.length)
            }
        }
        val result = ArrayList<DisplayAtom>(text.length)
        var previousEnd = 0
        for (i in text.indices) {
            val atom = assigned[i]
            if (atom != null) {
                result.add(atom)
                previousEnd = atom.rawEnd
            } else {
                var nextStart = raw.length
                for (j in i + 1 until text.length) {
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
        if (len == 0) return 0
        var bestOffset = 0
        var bestDistance = Int.MAX_VALUE
        for (offset in 0..len) {
            val boundary = rawBoundaryForDisplayOffset(offset)
            val distance = kotlin.math.abs(boundary - target)
            if (distance < bestDistance || (distance == bestDistance && offset > bestOffset)) {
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
