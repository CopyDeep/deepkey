package com.copydeep.deepkey.ime.prediction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlideDecoderTest {

    private class FakeLexicon(private val entries: List<WordEntry>) : Lexicon {
        override fun completions(prefix: String, limit: Int): List<WordEntry> = emptyList()
        override fun nextWords(word: String, limit: Int): List<WordEntry> = emptyList()
        override fun forEachWord(block: (WordEntry) -> Unit) {
            entries.forEach(block)
        }
    }

    private val lexicon = FakeLexicon(
        listOf(
            WordEntry("cat", 5000),
            WordEntry("car", 4000),
            WordEntry("cut", 3000),
            WordEntry("cart", 1200),
            WordEntry("cats", 2000),
            WordEntry("coat", 800),
            WordEntry("hello", 9000),
            WordEntry("help", 5000),
            WordEntry("hell", 1000),
            WordEntry("yellow", 1500),
            WordEntry("world", 8000),
            WordEntry("word", 6000),
        ),
    )

    private fun centers(): FloatArray {
        val out = FloatArray(52) { -1f }
        val rows = listOf(
            Triple("qwertyuiop", 0f, 0.18f),
            Triple("asdfghjkl", 0.5f, 0.34f),
            Triple("zxcvbnm", 1.5f, 0.50f),
        )
        for ((letters, offset, y) in rows) {
            letters.forEachIndexed { col, ch ->
                val index = (ch - 'a') * 2
                out[index] = (offset + col + 0.5f) * 0.1f
                out[index + 1] = y
            }
        }
        return out
    }

    private fun traceFor(word: String, jitter: Float = 0f): GlideTrace {
        val centers = centers()
        val points = ArrayList<Float>()
        var previousX = 0f
        var previousY = 0f
        for ((letterIndex, ch) in word.withIndex()) {
            val index = (ch - 'a') * 2
            val x = centers[index] + if (letterIndex % 2 == 0) jitter else -jitter
            val y = centers[index + 1]
            if (letterIndex > 0) {
                val steps = 8
                for (step in 1..steps) {
                    val fraction = step / steps.toFloat()
                    points.add(previousX + (x - previousX) * fraction)
                    points.add(previousY + (y - previousY) * fraction)
                }
            } else {
                points.add(x)
                points.add(y)
            }
            previousX = x
            previousY = y
        }
        return GlideTrace(points.toFloatArray(), centers)
    }

    @Test
    fun decodesStraightLineGlides() {
        val decoder = GlideDecoder(lexicon)
        assertEquals("cat", decoder.decode(traceFor("cat")).first().word)
        assertEquals("hello", decoder.decode(traceFor("hello")).first().word)
        assertEquals("world", decoder.decode(traceFor("world")).first().word)
    }

    @Test
    fun prefersLikelyWordsWhenTracesAreSimilar() {
        val decoder = GlideDecoder(lexicon)
        val results = decoder.decode(traceFor("cat"), limit = 3)
        assertTrue(results.isNotEmpty())
        assertEquals("cat", results.first().word)
        assertTrue(results.size <= 3)
        assertEquals(results.size, results.map { it.word }.toSet().size)
        assertTrue(results.all { it.score.isFinite() })
        assertTrue(results.zipWithNext().all { (a, b) -> a.score <= b.score })
    }

    @Test
    fun toleratesJitteredPaths() {
        val decoder = GlideDecoder(lexicon)
        val results = decoder.decode(traceFor("world", jitter = 0.01f))
        assertEquals("world", results.first().word)
        assertTrue(results.first().score <= GlideDecoder.MAX_ACCEPTABLE_SCORE)
    }

    @Test
    fun endpointMismatchProducesNoCandidates() {
        val decoder = GlideDecoder(lexicon)
        val centers = centers()
        // A horizontal line across empty space, far from any letter center.
        val trace = GlideTrace(floatArrayOf(0.9f, 0.9f, 0.95f, 0.9f, 0.99f, 0.9f), centers)
        assertTrue(decoder.decode(trace).isEmpty())
    }

    @Test
    fun tooShortTraceIsRejected() {
        val decoder = GlideDecoder(lexicon)
        val centers = centers()
        val trace = GlideTrace(floatArrayOf(0.1f, 0.1f, 0.1001f, 0.1001f), centers)
        assertTrue(decoder.decode(trace).isEmpty())
    }
}
