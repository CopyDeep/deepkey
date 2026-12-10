package com.copydeep.deepkey.ime.prediction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
}
