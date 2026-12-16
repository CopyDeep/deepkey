package com.copydeep.deepkey.ime

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Shared physical QWERTY adjacent-key geometry (within 1.45 key pitches,
 * same-row and adjacent-row) used by both Chinese 26-key fallback pinyin
 * correction and English QuickType 1-edit spelling suggestions.
 */
internal object QwertyNeighbors {

    private const val ALPHABET_SIZE = 26
    private const val MAX_NEIGHBOR_DIST = 1.45f

    data class Neighbor(
        val ch: Char,
        val sameRow: Boolean,
        val dist: Float,
    )

    private val table: Array<List<Neighbor>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val rows = arrayOf(
            "qwertyuiop" to 0.0f,
            "asdfghjkl" to 0.5f,
            "zxcvbnm" to 1.5f,
        )
        val rowOf = IntArray(ALPHABET_SIZE)
        val colOf = FloatArray(ALPHABET_SIZE)
        for ((rowIdx, spec) in rows.withIndex()) {
            val (letters, offset) = spec
            for (i in letters.indices) {
                val idx = letters[i] - 'a'
                rowOf[idx] = rowIdx
                colOf[idx] = offset + i.toFloat()
            }
        }
        Array(ALPHABET_SIZE) { i ->
            val list = ArrayList<Neighbor>(6)
            for (j in 0 until ALPHABET_SIZE) {
                if (i == j) continue
                val dRow = abs(rowOf[i] - rowOf[j])
                if (dRow > 1) continue
                val dist = hypot((colOf[i] - colOf[j]).toDouble(), dRow.toDouble()).toFloat()
                if (dist <= MAX_NEIGHBOR_DIST) {
                    list.add(Neighbor(('a'.code + j).toChar(), sameRow = dRow == 0, dist = dist))
                }
            }
            list.sortBy { it.dist }
            list
        }
    }

    /** Per-letter 26-bit adjacency bitmask for O(1) neighbor checks. */
    private val masks: IntArray by lazy(LazyThreadSafetyMode.PUBLICATION) {
        IntArray(ALPHABET_SIZE) { i ->
            var mask = 0
            for (neighbor in table[i]) {
                mask = mask or (1 shl (neighbor.ch - 'a'))
            }
            mask
        }
    }

    /** Returns physical QWERTY neighbors of lowercase ASCII [letter] sorted by distance. */
    fun of(letter: Char): List<Neighbor> {
        val idx = letter - 'a'
        return if (idx in 0 until ALPHABET_SIZE) table[idx] else emptyList()
    }

    /** True when lowercase ASCII [a] and [b] are physical QWERTY neighbors. */
    fun areNeighbors(a: Char, b: Char): Boolean {
        val ia = a - 'a'
        val ib = b - 'a'
        if (ia !in 0 until ALPHABET_SIZE || ib !in 0 until ALPHABET_SIZE) return false
        return (masks[ia] and (1 shl ib)) != 0
    }
}
