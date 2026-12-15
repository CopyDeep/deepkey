package com.copydeep.deepkey.ime.chinese

/**
 * Insertion point helpers for editing an unfinished pinyin buffer.
 *
 * Rime only accepts a whole spelling through `set_input`, and the editor owns a
 * single marked-text span, so the keyboard keeps its own insertion point inside
 * the pinyin and rebuilds the buffer after every edit. These helpers are pure so
 * the editing rules can be unit tested without a connection or an engine.
 */
object ComposingCaret {
    /** Moves [caret] by [direction] within `0..length`. */
    fun move(caret: Int, length: Int, direction: Int): Int {
        if (length <= 0) return 0
        return (caret + direction).coerceIn(0, length)
    }

    /** Inserts [letter] before the [index]-th letter; past the end appends. */
    fun insert(buffer: String, index: Int, letter: Char): String {
        val at = index.coerceIn(0, buffer.length)
        return buildString(buffer.length + 1) {
            append(buffer, 0, at)
            append(letter)
            append(buffer, at, buffer.length)
        }
    }

    /** Removes the letter before the [index]-th letter; null at the start. */
    fun deleteBefore(buffer: String, index: Int): String? {
        val at = index.coerceIn(0, buffer.length)
        if (at <= 0) return null
        return buffer.removeRange(at - 1, at)
    }

    /**
     * True when [selection] sits strictly between the marked-text bounds.
     *
     * `setComposingText` always leaves the editor caret at the span's end, so
     * that position says nothing about the editor's abilities. Only a caret
     * strictly inside proves the editor can host one inside its composition,
     * and only then may the pinyin insertion point be derived from it.
     */
    fun isInsideComposing(selection: Int, start: Int, end: Int): Boolean =
        start >= 0 && selection > start && selection < end
}
