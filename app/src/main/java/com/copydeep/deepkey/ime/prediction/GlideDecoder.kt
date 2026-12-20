package com.copydeep.deepkey.ime.prediction

import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Gesture trace captured by the keyboard for Slide to Type.
 *
 * [points] is a flat `x0, y0, x1, y1, ...` array in view coordinates normalized
 * by the view width, so every distance is expressed in keyboard-width units.
 * [letterCenters] is a 52-float array holding the normalized center of each
 * `a`–`z` key (index `(letter - 'a') * 2` / `+1`), or `-1f` when a letter is
 * absent from the current layout.
 */
class GlideTrace(
    val points: FloatArray,
    val letterCenters: FloatArray,
)

data class GlideResult(
    val display: String,
    val word: String,
    /** Lower is better: mean DTW distance minus a small word-frequency prior. */
    val score: Float,
)

/**
 * Offline Slide to Type (QuickPath-style) decoder.
 *
 * The trace is resampled to a fixed number of points along its arc length and
 * aligned to each candidate word's key centers with dynamic time warping. This
 * tolerates fingers that pass over intermediate keys and handles words with
 * repeated letters. Candidates are pruned by word length and by proximity of
 * the first and last letters to the trace endpoints before DTW runs.
 */
class GlideDecoder(
    private val lexicon: Lexicon,
    private val sampleCount: Int = DEFAULT_SAMPLE_COUNT,
) {

    fun decode(trace: GlideTrace, limit: Int = 3): List<GlideResult> {
        if (limit <= 0) return emptyList()
        val points = resample(trace.points, sampleCount) ?: return emptyList()
        val firstLetters = lettersNear(trace.letterCenters, points[0], points[1], ENDPOINT_RADIUS)
        val lastLetters = lettersNear(
            trace.letterCenters,
            points[points.size - 2],
            points[points.size - 1],
            ENDPOINT_RADIUS,
        )
        if (firstLetters.isEmpty() || lastLetters.isEmpty()) return emptyList()
        val firstSet = firstLetters.toHashSet()
        val lastSet = lastLetters.toHashSet()

        val best = ArrayList<GlideResult>(limit + 1)
        lexicon.forEachWord { entry ->
            val word = entry.word
            if (word.length !in MIN_WORD_LENGTH..MAX_WORD_LENGTH) return@forEachWord
            if (word[0] !in firstSet || word[word.length - 1] !in lastSet) return@forEachWord
            var lettersValid = true
            for (ch in word) {
                if (ch !in 'a'..'z') {
                    lettersValid = false
                    break
                }
            }
            if (!lettersValid) return@forEachWord

            val distance = dtwDistance(points, word, trace.letterCenters)
            if (!distance.isFinite()) return@forEachWord
            val score = distance - FREQUENCY_WEIGHT * ln(1.0 + entry.count).toFloat()
            insertTop(best, GlideResult(entry.display, word, score), limit)
        }
        return best
    }

    /** Inserts [candidate] into the ascending top-[limit] list, skipping duplicate words. */
    private fun insertTop(list: MutableList<GlideResult>, candidate: GlideResult, limit: Int) {
        for (existing in list) {
            if (existing.word == candidate.word) {
                if (candidate.score >= existing.score) return
                list.remove(existing)
                break
            }
        }
        var index = list.size
        while (index > 0 && list[index - 1].score > candidate.score) index--
        list.add(index, candidate)
        if (list.size > limit) list.removeAt(list.size - 1)
    }

    private fun dtwDistance(
        points: FloatArray,
        word: String,
        centers: FloatArray,
    ): Float {
        val n = points.size / 2
        val letters = word.length
        var previous = FloatArray(n)
        var current = FloatArray(n)

        var firstDistance = letterDistance(points, 0, word[0], centers)
        if (!firstDistance.isFinite()) return Float.POSITIVE_INFINITY
        previous[0] = firstDistance
        for (i in 1 until n) {
            val d = letterDistance(points, i, word[0], centers)
            if (!d.isFinite()) return Float.POSITIVE_INFINITY
            previous[i] = d + previous[i - 1]
        }
        for (letterIndex in 1 until letters) {
            val letter = word[letterIndex]
            var d = letterDistance(points, 0, letter, centers)
            if (!d.isFinite()) return Float.POSITIVE_INFINITY
            current[0] = d + previous[0]
            for (i in 1 until n) {
                d = letterDistance(points, i, letter, centers)
                if (!d.isFinite()) return Float.POSITIVE_INFINITY
                current[i] = d + min(previous[i], min(current[i - 1], previous[i - 1]))
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[n - 1] / (n + letters).toFloat()
    }

    private fun letterDistance(points: FloatArray, pointIndex: Int, letter: Char, centers: FloatArray): Float {
        val centerIndex = (letter - 'a') * 2
        if (centerIndex < 0 || centerIndex + 1 >= centers.size) return Float.POSITIVE_INFINITY
        val cx = centers[centerIndex]
        val cy = centers[centerIndex + 1]
        if (cx < 0f || cy < 0f) return Float.POSITIVE_INFINITY
        val dx = points[pointIndex * 2] - cx
        val dy = points[pointIndex * 2 + 1] - cy
        return sqrt(dx * dx + dy * dy)
    }

    private fun lettersNear(centers: FloatArray, x: Float, y: Float, radius: Float): CharArray {
        val found = ArrayList<Char>(4)
        val limit = min(26, centers.size / 2)
        for (i in 0 until limit) {
            val cx = centers[i * 2]
            val cy = centers[i * 2 + 1]
            if (cx < 0f || cy < 0f) continue
            val dx = x - cx
            val dy = y - cy
            if (dx * dx + dy * dy <= radius * radius) found.add(('a' + i))
        }
        return found.toCharArray()
    }

    /** Resamples a flat point list to [count] evenly spaced points by arc length. */
    private fun resample(raw: FloatArray, count: Int): FloatArray? {
        val rawCount = raw.size / 2
        if (rawCount < 2 || count < 2) return null
        val cumulative = FloatArray(rawCount)
        for (i in 1 until rawCount) {
            val dx = raw[i * 2] - raw[(i - 1) * 2]
            val dy = raw[i * 2 + 1] - raw[(i - 1) * 2 + 1]
            cumulative[i] = cumulative[i - 1] + sqrt(dx * dx + dy * dy)
        }
        val total = cumulative[rawCount - 1]
        if (total <= MIN_TRACE_LENGTH) return null
        val out = FloatArray(count * 2)
        out[0] = raw[0]
        out[1] = raw[1]
        var segment = 1
        for (i in 1 until count - 1) {
            val target = total * i / (count - 1).toFloat()
            while (segment < rawCount - 1 && cumulative[segment] < target) segment++
            val previous = segment - 1
            val span = cumulative[segment] - cumulative[previous]
            val fraction = if (span <= 0f) 0f else ((target - cumulative[previous]) / span).coerceIn(0f, 1f)
            out[i * 2] = raw[previous * 2] + (raw[segment * 2] - raw[previous * 2]) * fraction
            out[i * 2 + 1] = raw[previous * 2 + 1] + (raw[segment * 2 + 1] - raw[previous * 2 + 1]) * fraction
        }
        out[(count - 1) * 2] = raw[(rawCount - 1) * 2]
        out[(count - 1) * 2 + 1] = raw[(rawCount - 1) * 2 + 1]
        return out
    }

    companion object {
        /** Trace length below this (in keyboard widths) is treated as a tap or a short slide. */
        const val MIN_TRACE_LENGTH = 0.09f
        /** A decoded word is accepted only at or below this score. */
        const val MAX_ACCEPTABLE_SCORE = 0.95f
        private const val DEFAULT_SAMPLE_COUNT = 32
        private const val MIN_WORD_LENGTH = 2
        private const val MAX_WORD_LENGTH = 16
        private const val ENDPOINT_RADIUS = 0.065f
        private const val FREQUENCY_WEIGHT = 0.02f
    }
}
