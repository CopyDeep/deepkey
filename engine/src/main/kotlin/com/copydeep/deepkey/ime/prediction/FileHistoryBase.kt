package com.copydeep.deepkey.ime.prediction

import com.copydeep.deepkey.ime.DebouncedSaveController
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor

/**
 * Inserts [candidate] into a bounded descending list of at most [limit] items
 * using [isBetter] (`true` when the first argument ranks strictly ahead of the
 * second), avoiding full-collection sorts on small candidate windows.
 */
internal inline fun <T> MutableList<T>.insertTopK(
    limit: Int,
    candidate: T,
    crossinline isBetter: (T, T) -> Boolean,
) {
    if (limit <= 0) return
    if (size == limit && !isBetter(candidate, this[limit - 1])) return
    var pos = size
    while (pos > 0 && isBetter(candidate, this[pos - 1])) {
        pos--
    }
    if (size < limit) {
        add(pos, candidate)
    } else {
        removeAt(limit - 1)
        add(pos, candidate)
    }
}

/**
 * Shared debounced-persistence and async-hydration coordinator for on-device
 * TSV prediction history stores ([FileUserHistory] and [FileChineseUserHistory]).
 */
internal class FileHistoryPersistence<Loaded, Snapshot>(
    private val lock: Any,
    private val file: File,
    delaySeconds: Long,
    initiallyHydrated: Boolean,
    private val clearInMemoryLocked: () -> Unit,
    private val pruneLocked: () -> Unit,
    private val readLoadedFromDisk: () -> Loaded?,
    private val mergeLoadedLocked: (Loaded) -> Unit,
    snapshotLocked: () -> Snapshot,
    writeSnapshot: (Snapshot) -> Boolean,
) {
    private var clearedBeforeHydrate: Boolean = false

    private val saveController = DebouncedSaveController(
        lock = lock,
        delaySeconds = delaySeconds,
        snapshotLocked = snapshotLocked,
        writeSnapshot = writeSnapshot,
        initiallyHydrated = initiallyHydrated,
    )

    val isClosed: Boolean get() = saveController.isClosed

    fun markDirtyLocked() {
        saveController.markDirtyLocked()
    }

    fun clearAndConfirm(): Boolean {
        val prepared = synchronized(lock) {
            clearInMemoryLocked()
            clearedBeforeHydrate = true
            saveController.prepareClearLocked()
        }
        return saveController.commitPrepared(prepared)
    }

    fun close(async: Boolean = false) {
        val prepared = synchronized(lock) { saveController.prepareCloseLocked() }
        saveController.flushPrepared(prepared, async = async)
    }

    fun readSync() {
        if (!file.isFile) return
        val loaded = try {
            readLoadedFromDisk()
        } catch (_: IOException) {
            synchronized(lock) { clearInMemoryLocked() }
            return
        }
        if (loaded != null) {
            synchronized(lock) {
                mergeLoadedLocked(loaded)
                pruneLocked()
            }
        }
    }

    fun hydrateAsync(executor: Executor, onLoaded: () -> Unit) {
        executor.execute {
            val loaded = if (file.isFile) {
                try {
                    readLoadedFromDisk()
                } catch (_: IOException) {
                    null
                }
            } else {
                null
            }
            val prepared = synchronized(lock) {
                if (!clearedBeforeHydrate && loaded != null) {
                    mergeLoadedLocked(loaded)
                    pruneLocked()
                }
                saveController.markHydratedLocked()
            }
            saveController.commitPrepared(prepared)
            onLoaded()
        }
    }
}
