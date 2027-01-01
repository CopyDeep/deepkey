package com.copydeep.deepkey.ime.chinese

import androidx.annotation.VisibleForTesting
import com.copydeep.deepkey.core.model.ChineseEngine
import com.copydeep.deepkey.core.model.ComposingSegment
import com.copydeep.deepkey.core.model.ComposingUndoEntry
import com.copydeep.deepkey.core.model.PinyinTapHint
import com.copydeep.deepkey.core.text.GraphemeText

/**
 * Pure-Kotlin composing buffer for 26-key full-pinyin Chinese input supporting:
 * - Mixed confirmed Hanzi + unresolved pinyin segments inside one composing span
 *   (e.g. `你hao`, `wo你hao`).
 * - Caret positioning clamped to `0..totalLength` with grapheme-safe stepping.
 * - Atomic spacebar trackpad gestures (start-to-release counts as a single move,
 *   preserving selection-undo memory when net displacement is zero).
 * - Cursor-delimited prefix query mode (`[0, localCaret)`) after cursor moves
 *   inside a pinyin segment, automatically switching back to full-segment query
 *   on any insert/delete or when the caret sits at segment boundaries.
 * - LIFO selection-undo stack restoring immediately-preceding partial candidate
 *   selections back to their original pinyin and [PinyinTapHint]s on Delete,
 *   automatically cleared on any net cursor move or new text edit.
 */
internal class QwertyComposingBuffer {

    sealed class Segment {
        abstract val length: Int

        class Committed(val text: StringBuilder) : Segment() {
            override val length: Int get() = text.length
        }

        class Pinyin(
            val text: StringBuilder,
            val tapHints: ArrayList<PinyinTapHint>,
        ) : Segment() {
            override val length: Int get() = text.length
        }
    }

    data class ActiveQuery(
        val segmentIndex: Int,
        val segmentStartOffset: Int,
        val query: String,
        val tapHints: List<PinyinTapHint>,
        val isPrefixSlice: Boolean,
    )

    sealed interface BackspaceOutcome {
        data object NotComposing : BackspaceOutcome
        data object BlockedAtStart : BackspaceOutcome
        data object Cleared : BackspaceOutcome
        data class AutoCommitted(val text: String) : BackspaceOutcome
        data class UndidSelection(val query: String) : BackspaceOutcome
        data class DeletedChar(val query: String) : BackspaceOutcome
    }

    sealed interface SelectionOutcome {
        data class Finished(val committedText: String) : SelectionOutcome
        data class Remaining(
            val remainingQuery: String,
            val remainingInSameSegment: Boolean,
        ) : SelectionOutcome
    }

    sealed interface TrackpadFinishOutcome {
        data object NoNetMove : TrackpadFinishOutcome
        data class Moved(val queryChanged: Boolean) : TrackpadFinishOutcome
    }

    private data class UndoEntry(
        val committedText: String,
        val originalPinyin: String,
        val originalHints: List<PinyinTapHint>,
        val startOffset: Int,
    )

    private val segments = ArrayList<Segment>()
    private val undoStack = ArrayList<UndoEntry>()
    private var preferredPinyinOffset: Int = -1
    private var trackpadAnchorCaret: Int = -1
    private var trackpadAnchorQuery: String? = null

    var caretIndex: Int = 0
        private set

    var prefixQueryMode: Boolean = false
        private set

    val isEmpty: Boolean
        get() = segments.isEmpty()

    val hasPinyin: Boolean
        get() = segments.any { it is Segment.Pinyin }

    @VisibleForTesting
    val hasUndoHistory: Boolean
        get() = undoStack.isNotEmpty()

    val totalLength: Int
        get() {
            var sum = 0
            for (i in segments.indices) sum += segments[i].length
            return sum
        }

    fun displayText(): String {
        if (segments.isEmpty()) return ""
        val sb = StringBuilder(totalLength)
        for (i in segments.indices) {
            when (val seg = segments[i]) {
                is Segment.Committed -> sb.append(seg.text)
                is Segment.Pinyin -> sb.append(seg.text)
            }
        }
        return sb.toString()
    }

    /**
     * Returns an immutable segment snapshot whenever the buffer contains at
     * least one confirmed [Segment.Committed] segment, or `emptyList()` for
     * pure-pinyin composing (zero allocation on the common typing path).
     */
    fun snapshotSegments(): List<ComposingSegment> {
        var hasCommitted = false
        for (i in segments.indices) {
            if (segments[i] is Segment.Committed) {
                hasCommitted = true
                break
            }
        }
        if (!hasCommitted) return emptyList()
        val result = ArrayList<ComposingSegment>(segments.size)
        for (i in segments.indices) {
            when (val seg = segments[i]) {
                is Segment.Committed -> result.add(ComposingSegment(seg.text.toString(), committed = true))
                is Segment.Pinyin -> result.add(
                    ComposingSegment(
                        text = seg.text.toString(),
                        committed = false,
                        tapHints = snapshotTapHints(seg.tapHints),
                    ),
                )
            }
        }
        return result
    }

    /**
     * Returns an immutable snapshot of the LIFO partial-selection undo stack,
     * or `emptyList()` when no undo memory is active (zero allocation on normal
     * typing).
     */
    fun snapshotUndoStack(): List<ComposingUndoEntry> {
        if (undoStack.isEmpty()) return emptyList()
        val result = ArrayList<ComposingUndoEntry>(undoStack.size)
        for (i in undoStack.indices) {
            val entry = undoStack[i]
            result.add(
                ComposingUndoEntry(
                    committedText = entry.committedText,
                    originalPinyin = entry.originalPinyin,
                    originalHints = snapshotTapHints(entry.originalHints),
                    startOffset = entry.startOffset,
                ),
            )
        }
        return result
    }

    private fun snapshotTapHints(hints: List<PinyinTapHint>): List<PinyinTapHint> {
        var hasMetadata = false
        for (i in hints.indices) {
            val h = hints[i]
            if (h.secondaryChar != null || h.edgeBias > 0f) {
                hasMetadata = true
                break
            }
        }
        return if (hasMetadata) ArrayList(hints) else emptyList()
    }

    fun totalPinyinLength(): Int {
        var sum = 0
        for (i in segments.indices) {
            val seg = segments[i]
            if (seg is Segment.Pinyin) sum += seg.length
        }
        return sum
    }

    /**
     * Resolves the currently active pinyin segment and query slice (`[0, localCaret)`
     * when [prefixQueryMode] is active and the caret sits strictly inside that
     * pinyin segment, otherwise the entire active pinyin segment).
     */
    fun activeQuerySlice(): ActiveQuery? {
        if (segments.isEmpty()) return null
        val targetIdx = resolveActivePinyinSegmentIndex()
        if (targetIdx < 0) return null
        val segStart = segmentStartOffset(targetIdx)
        val seg = segments[targetIdx] as Segment.Pinyin
        val segEnd = segStart + seg.length
        val usePrefix = prefixQueryMode && caretIndex > segStart && caretIndex < segEnd
        return if (usePrefix) {
            val prefixLen = caretIndex - segStart
            ActiveQuery(
                segmentIndex = targetIdx,
                segmentStartOffset = segStart,
                query = seg.text.substring(0, prefixLen),
                tapHints = ArrayList(seg.tapHints.subList(0, prefixLen)),
                isPrefixSlice = true,
            )
        } else {
            ActiveQuery(
                segmentIndex = targetIdx,
                segmentStartOffset = segStart,
                query = seg.text.toString(),
                tapHints = ArrayList(seg.tapHints),
                isPrefixSlice = false,
            )
        }
    }

    fun insert(letter: Char, tapHint: PinyinTapHint? = null): Boolean {
        finalizeDanglingTrackpadBeforeEdit()
        val lower = letter.lowercaseChar()
        if (lower !in 'a'..'z' || totalPinyinLength() >= ChineseEngine.MAX_BUFFER) return false
        undoStack.clear()
        prefixQueryMode = false
        val hint = tapHint?.takeIf { it.primaryChar == lower } ?: PinyinTapHint(lower)

        if (segments.isEmpty()) {
            val sb = StringBuilder(8).append(lower)
            val hints = ArrayList<PinyinTapHint>(8).apply { add(hint) }
            segments.add(Segment.Pinyin(sb, hints))
            caretIndex = 1
            preferredPinyinOffset = 0
            return true
        }

        // Locate where caretIndex falls across segments.
        var offset = 0
        var inserted = false
        for (i in segments.indices) {
            val seg = segments[i]
            val segEnd = offset + seg.length
            if (caretIndex in offset..segEnd) {
                if (seg is Segment.Pinyin) {
                    val local = caretIndex - offset
                    seg.text.insert(local, lower)
                    seg.tapHints.add(local, hint)
                    caretIndex++
                    preferredPinyinOffset = offset
                    inserted = true
                    break
                } else {
                    // Caret is on or inside a Committed segment.
                    val local = caretIndex - offset
                    if (local == seg.length && i + 1 < segments.size && segments[i + 1] is Segment.Pinyin) {
                        val next = segments[i + 1] as Segment.Pinyin
                        next.text.insert(0, lower)
                        next.tapHints.add(0, hint)
                        caretIndex++
                        preferredPinyinOffset = segEnd
                        inserted = true
                        break
                    }
                    val newPinyin = Segment.Pinyin(
                        StringBuilder(8).append(lower),
                        ArrayList<PinyinTapHint>(8).apply { add(hint) },
                    )
                    when {
                        local == 0 -> {
                            segments.add(i, newPinyin)
                            preferredPinyinOffset = offset
                        }
                        local == seg.length -> {
                            segments.add(i + 1, newPinyin)
                            preferredPinyinOffset = segEnd
                        }
                        else -> {
                            val committed = seg as Segment.Committed
                            val leftText = committed.text.substring(0, local)
                            val rightText = committed.text.substring(local)
                            committed.text.setLength(0)
                            committed.text.append(leftText)
                            segments.add(i + 1, newPinyin)
                            segments.add(i + 2, Segment.Committed(StringBuilder(rightText)))
                            preferredPinyinOffset = offset + local
                        }
                    }
                    caretIndex++
                    inserted = true
                    break
                }
            }
            offset = segEnd
        }

        if (!inserted) {
            // Defensive append at end if caret somehow exceeded bounds.
            val last = segments.lastOrNull()
            if (last is Segment.Pinyin) {
                preferredPinyinOffset = totalLength - last.length
                last.text.append(lower)
                last.tapHints.add(hint)
            } else {
                preferredPinyinOffset = totalLength
                segments.add(
                    Segment.Pinyin(
                        StringBuilder(8).append(lower),
                        ArrayList<PinyinTapHint>(8).apply { add(hint) },
                    ),
                )
            }
            caretIndex = totalLength
        }

        normalize()
        return true
    }

    fun backspace(): BackspaceOutcome {
        finalizeDanglingTrackpadBeforeEdit()
        if (segments.isEmpty()) return BackspaceOutcome.NotComposing

        // Priority 1: undo most recent partial candidate selection when memory is still active.
        if (undoStack.isNotEmpty()) {
            val entry = undoStack.removeAt(undoStack.lastIndex)
            if (restoreUndoEntry(entry)) {
                normalize()
                caretIndex = totalLength
                prefixQueryMode = false
                preferredPinyinOffset = entry.startOffset
                val query = activeQuerySlice()?.query.orEmpty()
                return BackspaceOutcome.UndidSelection(query)
            }
        }

        // Priority 2: caret at start boundary of composing span — clamp without touching editor.
        if (caretIndex <= 0) {
            return BackspaceOutcome.BlockedAtStart
        }

        // Priority 3: real character / grapheme deletion before caretIndex.
        prefixQueryMode = false
        var offset = 0
        for (i in segments.indices) {
            val seg = segments[i]
            val segEnd = offset + seg.length
            if (caretIndex > offset && caretIndex <= segEnd) {
                val localCaret = caretIndex - offset
                when (seg) {
                    is Segment.Pinyin -> {
                        seg.text.deleteCharAt(localCaret - 1)
                        seg.tapHints.removeAt(localCaret - 1)
                        caretIndex--
                        preferredPinyinOffset = offset
                    }
                    is Segment.Committed -> {
                        val clusterLen = GraphemeText.lastClusterLength(seg.text.substring(0, localCaret))
                            .coerceAtLeast(1)
                            .coerceAtMost(localCaret)
                        seg.text.delete(localCaret - clusterLen, localCaret)
                        caretIndex -= clusterLen
                        preferredPinyinOffset = -1
                    }
                }
                break
            }
            offset = segEnd
        }

        normalize()
        caretIndex = caretIndex.coerceIn(0, totalLength)
        if (segments.isEmpty()) {
            clear()
            return BackspaceOutcome.Cleared
        }
        if (!hasPinyin) {
            val text = displayText()
            clear()
            return BackspaceOutcome.AutoCommitted(text)
        }
        refreshPreferredOffsetAfterLocalDelete()
        val query = activeQuerySlice()?.query.orEmpty()
        return BackspaceOutcome.DeletedChar(query)
    }

    /**
     * Replaces `[0, consumed)` of the active pinyin segment with [candidateText].
     * When all pinyin segments have been resolved, clears the buffer and returns
     * [SelectionOutcome.Finished] with the full display string. Otherwise keeps
     * the confirmed text inside the composing span, places the caret at the end,
     * pushes an undo entry, and returns [SelectionOutcome.Remaining].
     */
    fun applyCandidateSelection(
        candidateText: String,
        consumedRawLength: Int,
    ): SelectionOutcome? {
        finalizeDanglingTrackpadBeforeEdit()
        val slice = activeQuerySlice() ?: return null
        val seg = segments.getOrNull(slice.segmentIndex) as? Segment.Pinyin ?: return null
        val segStart = slice.segmentStartOffset
        val consumed = if (consumedRawLength <= 0) {
            slice.query.length
        } else {
            consumedRawLength.coerceAtMost(slice.query.length)
        }.coerceAtMost(seg.length)
        if (consumed <= 0) return null

        val consumedPinyin = seg.text.substring(0, consumed)
        val consumedHints = ArrayList<PinyinTapHint>(seg.tapHints.subList(0, consumed))
        val remainingInSameSegment = consumed < seg.length

        if (remainingInSameSegment) {
            seg.text.delete(0, consumed)
            seg.tapHints.subList(0, consumed).clear()
            segments.add(slice.segmentIndex, Segment.Committed(StringBuilder(candidateText)))
        } else {
            segments[slice.segmentIndex] = Segment.Committed(StringBuilder(candidateText))
        }

        normalize()
        prefixQueryMode = false

        if (!hasPinyin) {
            val committed = displayText()
            clear()
            return SelectionOutcome.Finished(committed)
        }

        undoStack.add(
            UndoEntry(
                committedText = candidateText,
                originalPinyin = consumedPinyin,
                originalHints = consumedHints,
                startOffset = segStart,
            ),
        )
        caretIndex = totalLength
        preferredPinyinOffset = if (remainingInSameSegment) {
            segStart + candidateText.length
        } else {
            -1
        }
        val remainingQuery = activeQuerySlice()?.query.orEmpty()
        return SelectionOutcome.Remaining(
            remainingQuery = remainingQuery,
            remainingInSameSegment = remainingInSameSegment,
        )
    }

    /**
     * Steps [caretIndex] by one grapheme cluster inside `0..totalLength` during
     * a spacebar trackpad gesture. Captures the starting anchor on the first step
     * without clearing [undoStack] or changing [prefixQueryMode] until
     * [finishTrackpadMove].
     */
    fun moveCaretTrackpad(direction: Int): Int? {
        if (segments.isEmpty() || direction == 0) return null
        val len = totalLength
        if (direction < 0 && caretIndex <= 0) return null
        if (direction > 0 && caretIndex >= len) return null
        val text = displayText()
        val step = if (direction < 0) {
            GraphemeText.lastClusterLength(text.substring(0, caretIndex))
        } else {
            GraphemeText.firstClusterLength(text.substring(caretIndex))
        }.coerceAtLeast(1)
        val next = (caretIndex + if (direction < 0) -step else step).coerceIn(0, len)
        if (next == caretIndex) return null
        if (trackpadAnchorCaret < 0) {
            trackpadAnchorCaret = caretIndex
            trackpadAnchorQuery = activeQuerySlice()?.query
        }
        caretIndex = next
        return caretIndex
    }

    /**
     * Finalizes a spacebar trackpad gesture as a single logical cursor move.
     * When [verifiedCaret] is provided (from a post-drag host read-back),
     * reconciles [caretIndex] before computing net displacement so a rejected
     * or clamped `setSelection` never leaves the buffer desynchronized.
     * If the caret returned to its starting anchor (or never moved), preserves
     * undo memory and query mode losslessly.
     */
    fun finishTrackpadMove(verifiedCaret: Int? = null): TrackpadFinishOutcome {
        if (verifiedCaret != null && segments.isNotEmpty()) {
            caretIndex = verifiedCaret.coerceIn(0, totalLength)
        }
        val anchor = trackpadAnchorCaret
        val anchorQuery = trackpadAnchorQuery
        trackpadAnchorCaret = -1
        trackpadAnchorQuery = null
        if (anchor < 0 || anchor == caretIndex) {
            return TrackpadFinishOutcome.NoNetMove
        }
        undoStack.clear()
        updateModeForCurrentCaret()
        val nextQuery = activeQuerySlice()?.query
        return TrackpadFinishOutcome.Moved(queryChanged = nextQuery != anchorQuery)
    }

    /**
     * Synchronizes [caretIndex] after a direct user tap inside the composing span.
     * Returns `true` if the caret changed (clearing undo memory and updating
     * [prefixQueryMode]).
     */
    fun syncCaretFromEditor(newCaret: Int): Boolean {
        if (segments.isEmpty()) return false
        val clamped = newCaret.coerceIn(0, totalLength)
        trackpadAnchorCaret = -1
        trackpadAnchorQuery = null
        if (clamped == caretIndex) return false
        caretIndex = clamped
        undoStack.clear()
        updateModeForCurrentCaret()
        return true
    }

    /** Clears [prefixQueryMode] before a full-buffer commit (e.g. punctuation). */
    fun exitPrefixQueryModeForFullCommit(): Boolean {
        finalizeDanglingTrackpadBeforeEdit()
        if (!prefixQueryMode) return false
        prefixQueryMode = false
        return true
    }

    /**
     * Rebuilds the buffer from explicit [savedSegments] captured before
     * rotation/recreation, preserving exact casing and boundaries of confirmed
     * segments (such as mixed English `iPhone` or custom phrases) alongside
     * unresolved pinyin segments.
     */
    fun restoreSegments(
        savedSegments: List<ComposingSegment>,
        caret: Int = Int.MAX_VALUE,
        savedUndoStack: List<ComposingUndoEntry> = emptyList(),
    ): Boolean {
        clear()
        if (savedSegments.isEmpty()) return false
        var pinyinCount = 0
        for (i in savedSegments.indices) {
            val seg = savedSegments[i]
            if (seg.text.isEmpty()) continue
            if (seg.committed) {
                segments.add(Segment.Committed(StringBuilder(seg.text)))
            } else {
                val sb = StringBuilder(seg.text.length)
                val hints = ArrayList<PinyinTapHint>(seg.text.length)
                val savedHints = seg.tapHints
                for (j in seg.text.indices) {
                    val lower = seg.text[j].lowercaseChar()
                    if (lower in 'a'..'z' && pinyinCount < ChineseEngine.MAX_BUFFER) {
                        sb.append(lower)
                        val savedHint = savedHints.getOrNull(j)?.takeIf { it.primaryChar == lower }
                        hints.add(savedHint ?: PinyinTapHint(lower))
                        pinyinCount++
                    }
                }
                if (sb.isNotEmpty()) {
                    segments.add(Segment.Pinyin(sb, hints))
                }
            }
        }
        normalize()
        if (!hasPinyin) {
            clear()
            return false
        }
        caretIndex = caret.coerceIn(0, totalLength)
        updateModeForCurrentCaret()
        restoreUndoEntries(savedUndoStack)
        return true
    }

    private fun restoreUndoEntries(savedUndoStack: List<ComposingUndoEntry>) {
        if (savedUndoStack.isEmpty()) return
        val total = totalLength
        for (i in savedUndoStack.indices) {
            val entry = savedUndoStack[i]
            if (entry.committedText.isEmpty() || entry.originalPinyin.isEmpty()) continue
            if (entry.startOffset < 0 || entry.startOffset + entry.committedText.length > total) continue
            if (!matchesCommittedSlice(entry.startOffset, entry.committedText)) continue
            val sanitizedPinyin = ChineseEngine.sanitizePinyinBuffer(entry.originalPinyin)
            if (sanitizedPinyin.length != entry.originalPinyin.length) continue
            val hints = ArrayList<PinyinTapHint>(sanitizedPinyin.length)
            for (j in sanitizedPinyin.indices) {
                val ch = sanitizedPinyin[j]
                val savedHint = entry.originalHints.getOrNull(j)?.takeIf { it.primaryChar == ch }
                hints.add(savedHint ?: PinyinTapHint(ch))
            }
            undoStack.add(
                UndoEntry(
                    committedText = entry.committedText,
                    originalPinyin = sanitizedPinyin,
                    originalHints = hints,
                    startOffset = entry.startOffset,
                ),
            )
        }
    }

    private fun matchesCommittedSlice(startOffset: Int, expected: String): Boolean {
        val endOffset = startOffset + expected.length
        var offset = 0
        for (i in segments.indices) {
            val seg = segments[i]
            val segEnd = offset + seg.length
            if (seg is Segment.Committed && startOffset >= offset && endOffset <= segEnd) {
                val localStart = startOffset - offset
                return seg.text.substring(localStart, localStart + expected.length) == expected
            }
            offset = segEnd
        }
        return false
    }

    /**
     * Rebuilds the buffer from [rawText] (e.g. rotation restore), parsing ASCII
     * lowercase runs as [Segment.Pinyin] and non-ASCII runs as [Segment.Committed].
     */
    fun restore(rawText: String, caret: Int = rawText.length): Boolean {
        clear()
        if (rawText.isEmpty()) return false
        var pinyinCount = 0
        var i = 0
        while (i < rawText.length) {
            val ch = rawText[i]
            val lower = ch.lowercaseChar()
            if (lower in 'a'..'z') {
                val sb = StringBuilder()
                val hints = ArrayList<PinyinTapHint>()
                while (i < rawText.length) {
                    val cur = rawText[i].lowercaseChar()
                    if (cur !in 'a'..'z') break
                    if (pinyinCount < ChineseEngine.MAX_BUFFER) {
                        sb.append(cur)
                        hints.add(PinyinTapHint(cur))
                        pinyinCount++
                    }
                    i++
                }
                if (sb.isNotEmpty()) {
                    segments.add(Segment.Pinyin(sb, hints))
                }
            } else {
                val sb = StringBuilder()
                while (i < rawText.length) {
                    val cur = rawText[i].lowercaseChar()
                    if (cur in 'a'..'z') break
                    sb.append(rawText[i])
                    i++
                }
                if (sb.isNotEmpty()) {
                    segments.add(Segment.Committed(sb))
                }
            }
        }
        normalize()
        if (!hasPinyin) {
            clear()
            return false
        }
        caretIndex = caret.coerceIn(0, totalLength)
        updateModeForCurrentCaret()
        return true
    }

    fun clear() {
        segments.clear()
        undoStack.clear()
        caretIndex = 0
        prefixQueryMode = false
        preferredPinyinOffset = -1
        trackpadAnchorCaret = -1
        trackpadAnchorQuery = null
    }

    private fun finalizeDanglingTrackpadBeforeEdit() {
        val anchor = trackpadAnchorCaret
        if (anchor >= 0) {
            trackpadAnchorCaret = -1
            trackpadAnchorQuery = null
            if (anchor != caretIndex) {
                undoStack.clear()
                updateModeForCurrentCaret()
            }
        }
    }

    private fun updateModeForCurrentCaret() {
        var offset = 0
        for (i in segments.indices) {
            val seg = segments[i]
            val segEnd = offset + seg.length
            if (seg is Segment.Pinyin && caretIndex > offset && caretIndex < segEnd) {
                prefixQueryMode = true
                preferredPinyinOffset = offset
                return
            }
            offset = segEnd
        }
        prefixQueryMode = false
        preferredPinyinOffset = findPinyinOffsetTouching(caretIndex)
    }

    private fun refreshPreferredOffsetAfterLocalDelete() {
        if (preferredPinyinOffset >= 0 && findPinyinIndexAt(preferredPinyinOffset) >= 0) {
            return
        }
        preferredPinyinOffset = findPinyinOffsetTouching(caretIndex)
    }

    private fun resolveActivePinyinSegmentIndex(): Int {
        var pinyinCount = 0
        var firstPinyinIdx = -1
        for (i in segments.indices) {
            if (segments[i] is Segment.Pinyin) {
                if (firstPinyinIdx < 0) firstPinyinIdx = i
                pinyinCount++
            }
        }
        if (pinyinCount <= 1) return firstPinyinIdx

        if (preferredPinyinOffset >= 0) {
            val preferred = findPinyinIndexAt(preferredPinyinOffset)
            if (preferred >= 0) return preferred
        }
        val touchingOffset = findPinyinOffsetTouching(caretIndex)
        if (touchingOffset >= 0) {
            val touching = findPinyinIndexAt(touchingOffset)
            if (touching >= 0) return touching
        }
        return firstPinyinIdx
    }

    private fun findPinyinIndexAt(targetOffset: Int): Int {
        var offset = 0
        for (i in segments.indices) {
            val seg = segments[i]
            val segEnd = offset + seg.length
            if (seg is Segment.Pinyin && targetOffset in offset..segEnd) {
                return i
            }
            offset = segEnd
        }
        return -1
    }

    private fun findPinyinOffsetTouching(caret: Int): Int {
        var offset = 0
        for (i in segments.indices) {
            val seg = segments[i]
            val segEnd = offset + seg.length
            if (seg is Segment.Pinyin && caret in offset..segEnd) {
                return offset
            }
            offset = segEnd
        }
        return -1
    }

    private fun segmentStartOffset(index: Int): Int {
        var offset = 0
        for (i in 0 until index) {
            offset += segments[i].length
        }
        return offset
    }

    private fun restoreUndoEntry(entry: UndoEntry): Boolean {
        var offset = 0
        for (i in segments.indices) {
            val seg = segments[i]
            val segEnd = offset + seg.length
            if (seg is Segment.Committed &&
                entry.startOffset >= offset &&
                entry.startOffset + entry.committedText.length <= segEnd
            ) {
                val localStart = entry.startOffset - offset
                val localEnd = localStart + entry.committedText.length
                if (seg.text.substring(localStart, localEnd) != entry.committedText) return false
                val left = seg.text.substring(0, localStart)
                val right = seg.text.substring(localEnd)
                val restoredPinyin = Segment.Pinyin(
                    StringBuilder(entry.originalPinyin),
                    ArrayList(entry.originalHints),
                )
                segments.removeAt(i)
                var insertPos = i
                if (left.isNotEmpty()) {
                    segments.add(insertPos++, Segment.Committed(StringBuilder(left)))
                }
                segments.add(insertPos++, restoredPinyin)
                if (right.isNotEmpty()) {
                    segments.add(insertPos, Segment.Committed(StringBuilder(right)))
                }
                return true
            }
            offset = segEnd
        }
        return false
    }

    private fun normalize() {
        var i = 0
        while (i < segments.size) {
            if (segments[i].length == 0) {
                segments.removeAt(i)
                continue
            }
            if (i > 0) {
                val prev = segments[i - 1]
                val cur = segments[i]
                if (prev is Segment.Pinyin && cur is Segment.Pinyin) {
                    prev.text.append(cur.text)
                    prev.tapHints.addAll(cur.tapHints)
                    segments.removeAt(i)
                    continue
                }
                if (prev is Segment.Committed && cur is Segment.Committed) {
                    prev.text.append(cur.text)
                    segments.removeAt(i)
                    continue
                }
            }
            i++
        }
    }
}
