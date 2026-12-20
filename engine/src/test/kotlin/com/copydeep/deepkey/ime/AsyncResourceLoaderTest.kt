package com.copydeep.deepkey.ime

import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AsyncResourceLoaderTest {

    private class ManualQueue : Executor {
        private val tasks = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            tasks.addLast(command)
        }

        fun drain() {
            while (tasks.isNotEmpty()) {
                tasks.removeFirst().run()
            }
        }
    }

    @Test
    fun singleFlightCachesReadyValueAndServesSubsequentCallsSynchronously() {
        val worker = ManualQueue()
        val main = ManualQueue()
        var loads = 0
        val delivered = mutableListOf<String>()
        val loader = AsyncResourceLoader(
            postMain = main::execute,
            executor = { worker },
            isActive = { true },
            logTag = "TestLoader",
            cacheResult = true,
            load = {
                loads++
                "data-$loads"
            },
        )

        // Second call while first load is in flight shares the single worker load
        // and delivers the loaded value to every concurrent waiter.
        loader.ensureLoaded { delivered += it }
        loader.ensureLoaded { delivered += it }
        worker.drain()
        main.drain()
        assertEquals(1, loads)
        assertEquals(listOf("data-1", "data-1"), delivered)

        // Cached hit returns immediately without scheduling worker work.
        loader.ensureLoaded { delivered += it }
        assertEquals(1, loads)
        assertEquals(listOf("data-1", "data-1", "data-1"), delivered)
    }

    @Test
    fun prewarmWithNoOpCallbackStillDeliversToLaterConcurrentWaiter() {
        val worker = ManualQueue()
        val main = ManualQueue()
        var loads = 0
        val uiOpenedWith = mutableListOf<String>()
        val loader = AsyncResourceLoader(
            postMain = main::execute,
            executor = { worker },
            isActive = { true },
            logTag = "TestLoader",
            cacheResult = true,
            load = {
                loads++
                "kaomoji-catalog"
            },
        )

        // Prewarm starts background load with an empty callback, then user taps ^_^.
        loader.ensureLoaded {}
        loader.ensureLoaded { uiOpenedWith += it }
        worker.drain()
        main.drain()

        assertEquals(1, loads)
        assertEquals(listOf("kaomoji-catalog"), uiOpenedWith)
    }

    @Test
    fun rejectedCachePredicateAndThrownErrorsRemainRetryable() {
        val worker = ManualQueue()
        val main = ManualQueue()
        var attempt = 0
        val errors = mutableListOf<Throwable>()
        val delivered = mutableListOf<String>()
        val loader = AsyncResourceLoader(
            postMain = main::execute,
            executor = { worker },
            isActive = { true },
            logTag = "TestLoader",
            cacheResult = true,
            shouldCache = { it != "empty" },
            onError = { _, error -> errors += error },
            load = {
                attempt++
                when (attempt) {
                    1 -> throw IllegalStateException("boom")
                    2 -> "empty"
                    else -> "ready"
                }
            },
        )

        // Attempt 1 throws -> not cached, retryable.
        loader.ensureLoaded { delivered += it }
        worker.drain()
        main.drain()
        assertEquals(1, errors.size)
        assertTrue(delivered.isEmpty())

        // Attempt 2 returns uncacheable sentinel -> delivered but not cached.
        loader.ensureLoaded { delivered += it }
        worker.drain()
        main.drain()
        assertEquals(listOf("empty"), delivered)

        // Attempt 3 succeeds and caches.
        loader.ensureLoaded { delivered += it }
        worker.drain()
        main.drain()
        loader.ensureLoaded { delivered += it }
        assertEquals(3, attempt)
        assertEquals(listOf("empty", "ready", "ready"), delivered)
    }

    @Test
    fun teardownDuringWorkerLoadDiscardsValueWithoutDelivering() {
        val worker = ManualQueue()
        val main = ManualQueue()
        var active = true
        val discarded = mutableListOf<String>()
        val delivered = mutableListOf<String>()
        val loader = AsyncResourceLoader(
            postMain = main::execute,
            executor = { worker },
            isActive = { active },
            logTag = "TestLoader",
            cacheResult = true,
            onDiscard = { discarded += it },
            load = {
                active = false
                "stale-resource"
            },
        )

        loader.ensureLoaded { delivered += it }
        worker.drain()
        main.drain()

        assertTrue(delivered.isEmpty())
        assertEquals(listOf("stale-resource"), discarded)
    }

    @Test
    fun rejectedExecutionResetsLoadingFlagSoLaterRetrySucceeds() {
        val main = ManualQueue()
        var reject = true
        val delivered = mutableListOf<String>()
        val loader = AsyncResourceLoader(
            postMain = main::execute,
            executor = {
                Executor { task ->
                    if (reject) throw RejectedExecutionException("shutting down")
                    task.run()
                }
            },
            isActive = { true },
            logTag = "TestLoader",
            load = { "ok" },
        )

        loader.ensureLoaded { delivered += it }
        assertTrue(delivered.isEmpty())

        reject = false
        loader.ensureLoaded { delivered += it }
        main.drain()
        assertEquals(listOf("ok"), delivered)
    }
}
