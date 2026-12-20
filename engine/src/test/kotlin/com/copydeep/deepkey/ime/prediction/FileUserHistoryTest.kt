package com.copydeep.deepkey.ime.prediction

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileUserHistoryTest {

    @Test
    fun countsSurviveAReload() {
        val file = File.createTempFile("prediction-history", ".tsv").apply { delete() }
        try {
            val history = FileUserHistory.load(file)
            history.record("I", "Have")
            history.record(null, "hello")
            history.close()

            assertTrue("history file was not written", file.isFile)

            val reloaded = FileUserHistory.load(file)
            assertEquals(1, reloaded.wordCount("have"))
            assertEquals(1, reloaded.wordCount("hello"))
            assertEquals(1, reloaded.bigramCount("i", "have"))
            reloaded.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun snapshotReadsSortedCountsAndClearDeletesDiskFile() {
        val file = File.createTempFile("prediction-history", ".tsv").apply { delete() }
        try {
            val history = FileUserHistory.load(file)
            history.record("good", "morning")
            history.record("good", "morning")
            history.record(null, "hello")
            history.close()

            val fromDisk = FileUserHistory.readSnapshot(file)
            assertEquals(listOf("morning" to 2, "hello" to 1), fromDisk.words)
            assertEquals(listOf(Triple("good", "morning", 2)), fromDisk.bigrams)

            val live = FileUserHistory.load(file)
            live.clear()
            assertTrue(live.snapshot().isEmpty)
            assertFalse("cleared history file should be removed", file.exists())
            live.close()
            assertFalse("closing cleared history must not recreate the file", file.exists())
        } finally {
            file.delete()
        }
    }

    @Test
    fun clearBeforeAsyncHydrateDiscardsDiskEntries() {
        val file = File.createTempFile("prediction-history-async", ".tsv").apply { delete() }
        try {
            val seed = FileUserHistory.load(file)
            seed.record("good", "morning")
            seed.close()
            assertTrue(file.isFile)

            var deferredLoad: Runnable? = null
            val live = FileUserHistory.loadAsync(
                file = file,
                executor = { runnable -> deferredLoad = runnable },
            )
            assertTrue(live.clearAndConfirm())
            deferredLoad?.run()

            assertTrue(live.snapshot().isEmpty)
            assertEquals(0, live.wordCount("morning"))
            assertEquals(0, live.bigramCount("good", "morning"))
            live.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun closeBeforeAsyncHydrationMergesDiskAndNewRecordWithoutWiping() {
        val file = File.createTempFile("user-history", ".tsv").apply { delete() }
        try {
            val seed = FileUserHistory.load(file)
            seed.record("good", "morning")
            seed.close()

            var deferredLoad: Runnable? = null
            val live = FileUserHistory.loadAsync(
                file = file,
                executor = { runnable -> deferredLoad = runnable },
            )
            live.record("see", "you")
            live.close()

            // Pre-hydration close must not overwrite existing disk history.
            val beforeHydrate = FileUserHistory.readSnapshot(file)
            assertTrue(beforeHydrate.words.any { it.first == "morning" })

            // Completing the async load merges disk + new records and persists both.
            deferredLoad?.run()
            val reloaded = FileUserHistory.load(file)
            assertEquals(1, reloaded.wordCount("morning"))
            assertEquals(1, reloaded.wordCount("you"))
            assertEquals(1, reloaded.bigramCount("good", "morning"))
            assertEquals(1, reloaded.bigramCount("see", "you"))
            reloaded.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun sanitizesKeysLowercasesOnReadAndSaturatesCountsAtIntMax() {
        val file = File.createTempFile("user-history", ".tsv").apply { delete() }
        try {
            file.writeText(
                buildString {
                    appendLine("v1")
                    appendLine("W\tHello\t${Int.MAX_VALUE}")
                    appendLine("W\thello\t5")
                    appendLine("W\t\t3")
                    appendLine("B\tGood\tMorning\t${Int.MAX_VALUE}")
                    appendLine("B\tgood\tmorning\t10")
                },
                Charsets.UTF_8,
            )

            val history = FileUserHistory.load(file)
            assertEquals(Int.MAX_VALUE, history.wordCount("hello"))
            assertEquals(Int.MAX_VALUE, history.bigramCount("good", "morning"))

            history.record("good", "morning")
            assertEquals(Int.MAX_VALUE, history.bigramCount("good", "morning"))

            // Control-character keys are rejected without corrupting TSV output.
            history.record("bad\tprev", "clean")
            history.record("ok", "bad\nword")
            assertEquals(1, history.wordCount("clean"))
            assertEquals(0, history.bigramCount("bad\tprev", "clean"))
            assertEquals(0, history.wordCount("bad\nword"))
            history.close()
        } finally {
            file.delete()
        }
    }
}
