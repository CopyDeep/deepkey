package com.copydeep.deepkey.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DebouncedSaveControllerTest {

    @Test
    fun failedSavePreservesDirtyFlagForSubsequentRetry() {
        val lock = Any()
        var allowSave = false
        var attempts = 0
        var state = "v1"
        val written = mutableListOf<String>()
        val controller = DebouncedSaveController(
            lock = lock,
            delaySeconds = 60L,
            snapshotLocked = {
                assertTrue("snapshot must run under lock", Thread.holdsLock(lock))
                state
            },
            writeSnapshot = { snapshot ->
                assertFalse("disk write must run outside lock", Thread.holdsLock(lock))
                attempts++
                if (allowSave) {
                    written += snapshot
                    true
                } else {
                    false
                }
            },
            initiallyHydrated = true,
        )

        val clearPrepared = synchronized(lock) {
            controller.markDirtyLocked()
            state = "cleared"
            controller.prepareClearLocked()
        }
        assertFalse(controller.commitPrepared(clearPrepared))
        assertEquals(1, attempts)

        allowSave = true
        val closePrepared = synchronized(lock) {
            controller.prepareCloseLocked()
        }
        assertNotNull(closePrepared)
        assertTrue(controller.commitPrepared(closePrepared))
        assertEquals(2, attempts)
        assertEquals(listOf("cleared"), written)
        assertTrue(controller.isClosed)
    }

    @Test
    fun closeBeforeHydrationRetainsDirtyWhenHydrationFlushFails() {
        val lock = Any()
        var attempts = 0
        val controller = DebouncedSaveController(
            lock = lock,
            delaySeconds = 60L,
            snapshotLocked = { "snap" },
            writeSnapshot = {
                assertFalse(Thread.holdsLock(lock))
                attempts++
                attempts >= 2
            },
            initiallyHydrated = false,
        )

        val closePrepared = synchronized(lock) {
            controller.markDirtyLocked()
            controller.prepareCloseLocked()
        }
        assertEquals(null, closePrepared)
        assertEquals(0, attempts)

        // First flush on hydration fails; a subsequent clear retry succeeds.
        val hydrationPrepared = synchronized(lock) { controller.markHydratedLocked() }
        assertNotNull(hydrationPrepared)
        assertFalse(controller.commitPrepared(hydrationPrepared))
        assertEquals(1, attempts)

        val retryPrepared = synchronized(lock) { controller.prepareClearLocked() }
        assertTrue(controller.commitPrepared(retryPrepared))
        assertEquals(2, attempts)
    }

    @Test
    fun staleGenerationSnapshotIsSkippedAfterNewerWriteSucceeds() {
        val lock = Any()
        var state = "stale"
        val written = mutableListOf<String>()
        val controller = DebouncedSaveController(
            lock = lock,
            delaySeconds = 60L,
            snapshotLocked = { state },
            writeSnapshot = { snapshot ->
                written += snapshot
                true
            },
            initiallyHydrated = true,
        )

        val older = synchronized(lock) {
            controller.markDirtyLocked()
            controller.prepareClearLocked()
        }
        val newer = synchronized(lock) {
            state = "fresh"
            controller.prepareClearLocked()
        }

        assertTrue(controller.commitPrepared(newer))
        assertTrue(controller.commitPrepared(older))
        assertEquals(listOf("fresh"), written)
    }

    @Test
    fun staleGenerationSnapshotIsSkippedEvenWhenNewerClearWriteFails() {
        val lock = Any()
        var state = "non-empty-history"
        var failNext = true
        val written = mutableListOf<String>()
        val controller = DebouncedSaveController(
            lock = lock,
            delaySeconds = 60L,
            snapshotLocked = { state },
            writeSnapshot = { snapshot ->
                if (failNext) {
                    failNext = false
                    false
                } else {
                    written += snapshot
                    true
                }
            },
            initiallyHydrated = true,
        )

        val older = synchronized(lock) {
            controller.markDirtyLocked()
            controller.prepareClearLocked()
        }
        val newerClear = synchronized(lock) {
            state = "cleared"
            controller.prepareClearLocked()
        }

        // Newer clear runs first and fails; older snapshot must NOT resurrect old history.
        assertFalse(controller.commitPrepared(newerClear))
        assertTrue(controller.commitPrepared(older))
        assertTrue("stale snapshot must not write back old history", written.isEmpty())

        // Subsequent retry of cleared state succeeds.
        val retry = synchronized(lock) { controller.prepareCloseLocked() }
        assertNotNull(retry)
        assertTrue(controller.commitPrepared(retry))
        assertEquals(listOf("cleared"), written)
    }
}
