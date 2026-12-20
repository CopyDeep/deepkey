package com.copydeep.deepkey.ime.prediction

import com.copydeep.deepkey.ime.QwertyNeighbors
import com.copydeep.deepkey.ime.chinese.PinyinTapHint

/**
 * Low-priority word-level pinyin correction.
 *
 * This layer is intentionally separate from Rime's normal syllable correction:
 * it looks for complete dictionary pinyin keys at a small weighted edit
 * distance, so valid-looking strings such as `woziang` can still offer `我想`
 * as a secondary candidate. Exact valid input is never rewritten.
 */
class WordPinyinCorrectionPlanner {

    data class Correction(
        val query: String,
        val word: String,
        val editCount: Int,
        val cost: Float,
        val frequency: Long,
    )

    fun correct(
        raw: String,
        lookup: (String) -> List<WordEntry>,
        tapHints: List<PinyinTapHint> = emptyList(),
        limit: Int = 2,
    ): List<Correction> {
        val source = raw.lowercase()
        if (limit <= 0 || source.length !in 4..24 || source.any { it !in 'a'..'z' }) return emptyList()
        if (source.none { it in "aeiouv" }) return emptyList()
        if (lookup(source).isNotEmpty()) return emptyList()

        val variants = LinkedHashMap<String, Pair<Int, Float>>()
        fun offer(candidate: String, edits: Int, cost: Float) {
            if (candidate == source || candidate.length < 2) return
            val previous = variants[candidate]
            if (previous == null || edits < previous.first ||
                (edits == previous.first && cost < previous.second)
            ) {
                variants[candidate] = edits to cost
            }
        }

        // 1-edit substitutions: physical neighbors are much more likely than
        // arbitrary letters, but arbitrary letters are retained at higher cost.
        for (i in source.indices) {
            val original = source[i]
            for (candidate in 'a'..'z') {
                if (candidate == original) continue
                val cost = if (QwertyNeighbors.areNeighbors(original, candidate)) 0.6f else 2.0f
                offer(source.substring(0, i) + candidate + source.substring(i + 1), 1, cost)
            }
        }

        // Adjacent transposition.
        for (i in 0 until source.length - 1) {
            if (source[i] == source[i + 1]) continue
            offer(
                source.substring(0, i) + source[i + 1] + source[i] + source.substring(i + 2),
                1,
                1.0f,
            )
        }

        // Extra character. Deleting the final character is only allowed when
        // it is a duplicate, so a legitimate in-progress syllable like
        // `woxiangq` is not turned into `woxiang`.
        for (i in source.indices) {
            if (i < source.length - 1 || (source.length >= 2 && source[source.length - 1] == source[source.length - 2])) {
                offer(source.removeRange(i, i + 1), 1, 1.2f)
            }
        }

        // Missing character.
        for (i in 0..source.length) {
            for (candidate in 'a'..'z') {
                offer(source.substring(0, i) + candidate + source.substring(i), 1, 1.4f)
            }
        }

        // Evaluate one-edit variants before building the much larger two-edit
        // set. Most common inputs have a strong one-edit match; short-circuiting
        // keeps normal typing off the expensive path.
        val oneEditStrong = variants.any { (query, meta) ->
            meta.first == 1 && lookup(query).any {
                it.count >= STRONG_ONE_EDIT_FREQUENCY && meta.second <= 1.2f
            }
        }
        if (oneEditStrong) {
            return evaluate(source, variants, lookup, tapHints, limit)
        }

        // Two adjacent-key substitutions, enough for double fingerslip cases
        // such as eoziang -> woxiang.
        if (source.length <= MAX_TWO_EDIT_LENGTH) {
            // Two adjacent-key substitutions.
            for (i in 0 until source.length - 1) {
                for (j in i + 1 until source.length) {
                    for (left in QwertyNeighbors.of(source[i])) {
                        for (right in QwertyNeighbors.of(source[j])) {
                            val chars = source.toCharArray()
                            chars[i] = left.ch
                            chars[j] = right.ch
                            offer(String(chars), 2, 1.8f)
                        }
                    }
                }
            }

            // A substitution combined with a transposition or an extra
            // character catches common long-sentence double errors while
            // staying bounded (no cartesian product of all edit types).
            for (i in source.indices) {
                for (neighbor in QwertyNeighbors.of(source[i])) {
                    val substituted = source.substring(0, i) +
                        neighbor.ch +
                        source.substring(i + 1)
                    for (j in 0 until substituted.length - 1) {
                        if (substituted[j] == substituted[j + 1]) continue
                        offer(
                            substituted.substring(0, j) +
                                substituted[j + 1] +
                                substituted[j] +
                                substituted.substring(j + 2),
                            2,
                            2.0f,
                        )
                    }
                    for (j in substituted.indices) {
                        if (j < substituted.length - 1 ||
                            (substituted.length >= 2 &&
                                substituted[substituted.length - 1] == substituted[substituted.length - 2])
                        ) {
                            offer(substituted.removeRange(j, j + 1), 2, 2.2f)
                        }
                    }
                    if (source.length <= 8) {
                        for (j in 0..substituted.length) {
                            for (inserted in 'a'..'z') {
                                offer(
                                    substituted.substring(0, j) + inserted + substituted.substring(j),
                                    2,
                                    2.5f,
                                )
                            }
                        }
                    }
                }
            }

            // Two insertions (missing letters), bounded to short input.
            if (source.length <= 6) {
                for (i in 0..source.length) {
                    for (first in 'a'..'z') {
                        val once = source.substring(0, i) + first + source.substring(i)
                        for (j in 0..once.length) {
                            for (second in 'a'..'z') {
                                offer(
                                    once.substring(0, j) + second + once.substring(j),
                                    2,
                                    2.4f,
                                )
                            }
                        }
                    }
                }
            }

            // Two adjacent transpositions.
            if (source.length <= 12) {
                for (i in 0 until source.length - 1) {
                    if (source[i] == source[i + 1]) continue
                    val once = source.substring(0, i) + source[i + 1] + source[i] + source.substring(i + 2)
                    for (j in 0 until once.length - 1) {
                        if (once[j] == once[j + 1]) continue
                        offer(
                            once.substring(0, j) + once[j + 1] + once[j] + once.substring(j + 2),
                            2,
                            2.0f,
                        )
                    }
                }
            }

            // Two deletions, including double extra characters.
            if (source.length <= 12) {
                for (i in source.indices) {
                    for (j in i + 1 until source.length) {
                        val allowFinal = j < source.length - 1 ||
                            (source.length >= 2 && source[source.length - 1] == source[source.length - 2])
                        if (!allowFinal) continue
                        val withoutFirst = source.removeRange(i, i + 1)
                        offer(withoutFirst.removeRange(j - 1, j), 2, 2.1f)
                    }
                }
            }
        }

        return evaluate(source, variants, lookup, tapHints, limit)
    }

    private fun evaluate(
        source: String,
        variants: Map<String, Pair<Int, Float>>,
        lookup: (String) -> List<WordEntry>,
        tapHints: List<PinyinTapHint>,
        limit: Int,
    ): List<Correction> {
        val found = ArrayList<Correction>()
        for ((query, meta) in variants) {
            for (entry in lookup(query)) {
                found += Correction(
                    query = query,
                    word = entry.display,
                    editCount = meta.first,
                    cost = meta.second - hintBonus(source, query, tapHints),
                    frequency = entry.count,
                )
            }
        }
        return found
            .sortedWith(
                compareBy<Correction> { it.editCount }
                    .thenBy { it.cost }
                    .thenByDescending { it.frequency },
            )
            .distinctBy { it.word }
            .take(limit)
    }

    private fun hintBonus(
        source: String,
        query: String,
        hints: List<PinyinTapHint>,
    ): Float {
        if (hints.isEmpty() || query.length != source.length) return 0f
        var bonus = 0f
        for (i in source.indices) {
            val hint = hints.getOrNull(i)?.takeIf { it.primaryChar == source[i] } ?: continue
            if (hint.secondaryChar == query[i]) {
                bonus += 2f + 4f * hint.edgeBias
            }
        }
        return bonus
    }

    private companion object {
        const val MAX_TWO_EDIT_LENGTH = 10
        const val STRONG_ONE_EDIT_FREQUENCY = 10_000L
    }
}
