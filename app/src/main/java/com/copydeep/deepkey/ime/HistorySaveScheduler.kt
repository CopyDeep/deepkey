package com.copydeep.deepkey.ime

import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Shared single-thread daemon scheduler for debounced local history writes
 * (English prediction history, emoji frequency, clipboard history).
 *
 * Replaces three separate per-store thread pools and uses immediate task
 * cancellation on close so [DeepKeyService.onDestroy] never stalls waiting
 * for debounce timers.
 */
internal object HistorySaveScheduler {

    private val executor = ScheduledThreadPoolExecutor(1) { runnable ->
        Thread(runnable, "history-writer").apply { isDaemon = true }
    }.apply {
        removeOnCancelPolicy = true
        setKeepAliveTime(30L, TimeUnit.SECONDS)
        allowCoreThreadTimeOut(true)
    }

    fun schedule(delaySeconds: Long, task: Runnable): ScheduledFuture<*>? = try {
        executor.schedule(task, delaySeconds, TimeUnit.SECONDS)
    } catch (_: RejectedExecutionException) {
        null
    }

    fun execute(task: Runnable) {
        try {
            executor.execute(task)
        } catch (_: RejectedExecutionException) {
            // Process is shutting down; ignore best-effort background work.
        }
    }
}

/**
 * Shared debounced-save state machine for local history stores
 * ([FrequencyHistoryStore], [ClipboardHistoryStore], [FileUserHistory]).
 *
 * All `*Locked` methods must be called while holding [lock]; the scheduled
 * flush callback acquires [lock] before invoking [saveLocked].
 */
internal class DebouncedSaveController(
    private val lock: Any,
    private val delaySeconds: Long,
    private val saveLocked: () -> Boolean,
    initiallyHydrated: Boolean = true,
) {
    private var pendingSave: ScheduledFuture<*>? = null
    private var dirty = false

    var isHydrated: Boolean = initiallyHydrated
        private set

    var isClosed: Boolean = false
        private set

    fun markDirtyLocked() {
        dirty = true
        if (!isHydrated || pendingSave != null || isClosed) return
        pendingSave = HistorySaveScheduler.schedule(delaySeconds) {
            flushIfDirty()
        }
    }

    /**
     * Marks async hydration complete. If mutations arrived before hydration
     * finished, flushes immediately when already closed (on the loader thread)
     * or schedules the normal debounced write while open.
     */
    fun markHydratedLocked() {
        if (isHydrated) return
        isHydrated = true
        if (!dirty) return
        if (isClosed) {
            dirty = false
            saveLocked()
        } else if (pendingSave == null) {
            pendingSave = HistorySaveScheduler.schedule(delaySeconds) {
                flushIfDirty()
            }
        }
    }

    fun clearAndSaveLocked(): Boolean {
        isHydrated = true
        cancelPendingLocked()
        dirty = false
        return saveLocked()
    }

    fun closeLocked() {
        if (isClosed) return
        isClosed = true
        cancelPendingLocked()
        if (dirty && isHydrated) {
            dirty = false
            saveLocked()
        }
    }

    private fun cancelPendingLocked() {
        pendingSave?.cancel(false)
        pendingSave = null
    }

    private fun flushIfDirty() {
        synchronized(lock) {
            pendingSave = null
            if (!dirty || !isHydrated) return
            dirty = false
            saveLocked()
        }
    }
}
