package com.copydeep.deepkey.ime.phrase

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.copydeep.deepkey.core.model.CustomPhrase
import com.copydeep.deepkey.ime.HistorySaveScheduler
import com.copydeep.deepkey.ime.StoragePaths
import java.io.File
import java.util.concurrent.Executor

/**
 * Local-only TSV store for user-defined custom phrases with async hydration,
 * atomic disk persistence, and live in-process change notifications shared
 * between the Settings UI and [com.copydeep.deepkey.ime.DeepKeyService].
 *
 * Never included in automatic learning/history resets so clearing learned
 * dictionaries or clipboard history never deletes user-curated phrases.
 */
class CustomPhraseStore internal constructor(
    private val file: File,
    private val ioExecute: (Runnable) -> Boolean = HistorySaveScheduler::execute,
    private val notifyExecutor: (Runnable) -> Unit = DefaultMainPoster,
) {
    sealed interface SaveResult {
        data class Saved(val entry: CustomPhrase, val index: CustomPhraseIndex) : SaveResult
        data class TriggerInvalid(val error: CustomPhrase.TriggerError) : SaveResult
        data class PhraseInvalid(val error: CustomPhrase.PhraseError) : SaveResult
        data object DuplicateTrigger : SaveResult
        data object LimitReached : SaveResult
    }

    fun interface Listener {
        fun onCustomPhrasesChanged(index: CustomPhraseIndex)
    }

    private val lock = Any()
    private val entriesByTrigger = HashMap<String, String>()
    private val listeners = LinkedHashSet<Listener>()
    private val pendingHydrationCallbacks = ArrayList<(CustomPhraseIndex) -> Unit>()
    private val ioLock = Any()

    private var hydrated = false
    private var hydrationStarted = false
    private var saveGeneration = 0L

    @Volatile
    private var cachedIndex: CustomPhraseIndex = CustomPhraseIndex.EMPTY

    val currentIndex: CustomPhraseIndex
        get() = cachedIndex

    val isHydrated: Boolean
        get() = synchronized(lock) { hydrated }

    fun addListener(listener: Listener) {
        synchronized(lock) {
            listeners += listener
        }
    }

    fun removeListener(listener: Listener) {
        synchronized(lock) {
            listeners -= listener
        }
    }

    /**
     * Ensures on-disk phrases are loaded off the calling thread and delivers
     * the hydrated [CustomPhraseIndex] on [notifyExecutor]. Safe to call
     * repeatedly from both the IME service and Settings activities.
     */
    fun ensureHydratedAsync(onReady: (CustomPhraseIndex) -> Unit = {}) {
        val immediate: CustomPhraseIndex?
        val shouldStart: Boolean
        synchronized(lock) {
            if (hydrated) {
                immediate = cachedIndex
                shouldStart = false
            } else {
                immediate = null
                pendingHydrationCallbacks += onReady
                shouldStart = !hydrationStarted
                if (shouldStart) hydrationStarted = true
            }
        }
        if (immediate != null) {
            notifyExecutor(Runnable { onReady(immediate) })
            return
        }
        if (!shouldStart) return

        val submitted = ioExecute(
            Runnable {
                val callbacks: List<(CustomPhraseIndex) -> Unit>
                val nextIndex: CustomPhraseIndex
                val changed: Boolean
                synchronized(ioLock) {
                    if (synchronized(lock) { hydrated }) return@Runnable
                    val diskEntries = readEntriesSafely(file)
                    synchronized(lock) {
                        if (hydrated) return@Runnable
                        val prev = cachedIndex
                        entriesByTrigger.clear()
                        for (entry in diskEntries) {
                            entriesByTrigger[entry.trigger] = entry.phrase
                        }
                        hydrated = true
                        nextIndex = rebuildIndexLocked()
                        changed = nextIndex != prev
                        callbacks = ArrayList(pendingHydrationCallbacks)
                        pendingHydrationCallbacks.clear()
                    }
                }
                if (changed) {
                    notifyListeners(nextIndex)
                }
                if (callbacks.isNotEmpty()) {
                    notifyExecutor(
                        Runnable {
                            val latest = cachedIndex
                            for (cb in callbacks) cb(latest)
                        },
                    )
                }
            },
        )
        if (!submitted) {
            val callbacks: List<(CustomPhraseIndex) -> Unit>
            val fallbackIndex: CustomPhraseIndex
            synchronized(lock) {
                hydrationStarted = false
                fallbackIndex = cachedIndex
                callbacks = ArrayList(pendingHydrationCallbacks)
                pendingHydrationCallbacks.clear()
            }
            if (callbacks.isNotEmpty()) {
                notifyExecutor(
                    Runnable {
                        for (cb in callbacks) cb(fallbackIndex)
                    },
                )
            }
        }
    }

    /** Synchronously hydrates from disk (intended for deterministic JVM unit tests). */
    internal fun loadSync(): CustomPhraseIndex {
        synchronized(ioLock) {
            val diskEntries = readEntriesSafely(file)
            return synchronized(lock) {
                entriesByTrigger.clear()
                for (entry in diskEntries) {
                    entriesByTrigger[entry.trigger] = entry.phrase
                }
                hydrated = true
                hydrationStarted = true
                pendingHydrationCallbacks.clear()
                rebuildIndexLocked()
            }
        }
    }

    /**
     * Completes hydration synchronously if a mutation arrives before async
     * hydration finishes, so duplicate-trigger and [CustomPhrase.MAX_ENTRIES]
     * checks always validate against on-disk entries. Strictly preserves lock
     * ordering (`ioLock` -> `lock`).
     */
    private fun ensureHydratedForMutation(): Boolean {
        if (synchronized(lock) { hydrated }) return false
        val callbacks: List<(CustomPhraseIndex) -> Unit>
        val changed: Boolean
        synchronized(ioLock) {
            if (synchronized(lock) { hydrated }) return false
            val diskEntries = readEntriesSafely(file)
            synchronized(lock) {
                if (hydrated) return false
                val prev = cachedIndex
                entriesByTrigger.clear()
                for (entry in diskEntries) {
                    entriesByTrigger[entry.trigger] = entry.phrase
                }
                hydrated = true
                hydrationStarted = true
                val built = rebuildIndexLocked()
                changed = built != prev
                callbacks = ArrayList(pendingHydrationCallbacks)
                pendingHydrationCallbacks.clear()
            }
        }
        if (callbacks.isNotEmpty()) {
            notifyExecutor(
                Runnable {
                    val latest = cachedIndex
                    for (cb in callbacks) cb(latest)
                },
            )
        }
        return changed
    }

    /**
     * Adds a new phrase (when [editingTrigger] is null) or updates an existing
     * phrase (when [editingTrigger] is non-null). Rejects duplicate triggers so
     * one trigger always maps to exactly one phrase.
     */
    fun save(
        rawTrigger: String,
        rawPhrase: String,
        editingTrigger: String? = null,
    ): SaveResult {
        val normalizedTrigger = when (val v = CustomPhrase.validateTrigger(rawTrigger)) {
            is CustomPhrase.TriggerValidation.Valid -> v.normalized
            is CustomPhrase.TriggerValidation.Invalid -> return SaveResult.TriggerInvalid(v.error)
        }
        val normalizedPhrase = when (val v = CustomPhrase.validatePhrase(rawPhrase)) {
            is CustomPhrase.PhraseValidation.Valid -> v.normalized
            is CustomPhrase.PhraseValidation.Invalid -> return SaveResult.PhraseInvalid(v.error)
        }
        val normalizedEditing = editingTrigger?.let(CustomPhrase::normalizeTrigger)
        val hydratedChanged = ensureHydratedForMutation()

        val nextIndex: CustomPhraseIndex
        val persistSnapshot: List<CustomPhrase>
        val persistGen: Long
        var rejection: SaveResult? = null
        synchronized(lock) {
            val exists = entriesByTrigger.containsKey(normalizedTrigger)
            val isSameEditedTrigger = normalizedEditing != null && normalizedEditing == normalizedTrigger
            if (exists && !isSameEditedTrigger) {
                rejection = SaveResult.DuplicateTrigger
                nextIndex = cachedIndex
                persistSnapshot = emptyList()
                persistGen = 0L
            } else {
                val replacingExisting = normalizedEditing != null && entriesByTrigger.containsKey(normalizedEditing)
                if (!replacingExisting && !exists && entriesByTrigger.size >= CustomPhrase.MAX_ENTRIES) {
                    rejection = SaveResult.LimitReached
                    nextIndex = cachedIndex
                    persistSnapshot = emptyList()
                    persistGen = 0L
                } else {
                    if (normalizedEditing != null && normalizedEditing != normalizedTrigger) {
                        entriesByTrigger.remove(normalizedEditing)
                    }
                    entriesByTrigger[normalizedTrigger] = normalizedPhrase
                    nextIndex = rebuildIndexLocked()
                    persistGen = ++saveGeneration
                    persistSnapshot = nextIndex.entries
                }
            }
        }
        rejection?.let {
            if (hydratedChanged) notifyListeners(nextIndex)
            return it
        }
        scheduleWrite(persistSnapshot, persistGen)
        notifyListeners(nextIndex)
        return SaveResult.Saved(CustomPhrase(normalizedTrigger, normalizedPhrase), nextIndex)
    }

    /** Deletes the phrase bound to [trigger], returning true if an entry existed. */
    fun delete(trigger: String): Boolean {
        val normalized = CustomPhrase.normalizeTrigger(trigger) ?: return false
        val hydratedChanged = ensureHydratedForMutation()

        val nextIndex: CustomPhraseIndex
        val persistSnapshot: List<CustomPhrase>
        val persistGen: Long
        var removed = false
        synchronized(lock) {
            removed = entriesByTrigger.remove(normalized) != null
            if (!removed) {
                nextIndex = cachedIndex
                persistSnapshot = emptyList()
                persistGen = 0L
            } else {
                nextIndex = rebuildIndexLocked()
                persistGen = ++saveGeneration
                persistSnapshot = nextIndex.entries
            }
        }
        if (!removed) {
            if (hydratedChanged) notifyListeners(nextIndex)
            return false
        }
        scheduleWrite(persistSnapshot, persistGen)
        notifyListeners(nextIndex)
        return true
    }

    private fun rebuildIndexLocked(): CustomPhraseIndex {
        val items = ArrayList<CustomPhrase>(entriesByTrigger.size)
        for ((trigger, phrase) in entriesByTrigger) {
            items.add(CustomPhrase(trigger, phrase))
        }
        val built = CustomPhraseIndex.from(items)
        cachedIndex = built
        return built
    }

    private fun scheduleWrite(entries: List<CustomPhrase>, generation: Long) {
        val submitted = ioExecute(
            Runnable {
                writeSnapshotOnIo(entries, generation)
            },
        )
        if (!submitted) {
            writeSnapshotOnIo(entries, generation)
        }
    }

    private fun writeSnapshotOnIo(entries: List<CustomPhrase>, generation: Long) {
        synchronized(ioLock) {
            val latest = synchronized(lock) { saveGeneration }
            if (generation != latest) return
            try {
                if (entries.isEmpty()) {
                    StoragePaths.deleteFileAndTemp(file)
                } else {
                    StoragePaths.writeAtomically(file) { writer ->
                        for (entry in entries) {
                            writer.write(entry.trigger)
                            writer.write('\t'.code)
                            writer.write(entry.phrase)
                            writer.newLine()
                        }
                    }
                }
            } catch (error: Throwable) {
                runCatching { android.util.Log.w(TAG, "failed saving custom phrases", error) }
            }
        }
    }

    private fun notifyListeners(index: CustomPhraseIndex) {
        val snapshot = synchronized(lock) {
            if (listeners.isEmpty()) return
            listeners.toList()
        }
        notifyExecutor(
            Runnable {
                for (listener in snapshot) {
                    listener.onCustomPhrasesChanged(index)
                }
            },
        )
    }

    companion object {
        private const val TAG = "CustomPhraseStore"
        private const val UTF8_BOM = '\uFEFF'

        private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
        private val DefaultMainPoster: (Runnable) -> Unit = { task ->
            if (Looper.myLooper() == Looper.getMainLooper()) {
                task.run()
            } else {
                mainHandler.post(task)
            }
        }

        private val sharedLock = Any()
        @Volatile
        private var sharedInstance: CustomPhraseStore? = null

        /** Returns the single process-wide [CustomPhraseStore] backed by [StoragePaths.customPhrasesFile]. */
        fun shared(context: Context): CustomPhraseStore {
            sharedInstance?.let { return it }
            return synchronized(sharedLock) {
                sharedInstance ?: CustomPhraseStore(
                    file = StoragePaths.customPhrasesFile(context.applicationContext),
                ).also { sharedInstance = it }
            }
        }

        /** Reads normalized entries from [file], tolerating missing files, UTF-8 BOM, and malformed rows. */
        fun readEntriesSafely(file: File): List<CustomPhrase> {
            if (!file.isFile) return emptyList()
            return try {
                val merged = LinkedHashMap<String, String>()
                file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    var firstLine = true
                    for (rawLine in lines) {
                        val line = if (firstLine) {
                            firstLine = false
                            if (rawLine.isNotEmpty() && rawLine[0] == UTF8_BOM) {
                                rawLine.substring(1)
                            } else {
                                rawLine
                            }
                        } else {
                            rawLine
                        }
                        if (line.isEmpty()) continue
                        val tab = line.indexOf('\t')
                        if (tab <= 0 || tab >= line.length - 1) continue
                        val trigger = CustomPhrase.normalizeTrigger(line.substring(0, tab)) ?: continue
                        val phrase = CustomPhrase.normalizePhrase(line.substring(tab + 1)) ?: continue
                        merged[trigger] = phrase
                    }
                }
                if (merged.isEmpty()) return emptyList()
                val sortedTriggers = merged.keys.sorted()
                val cappedCount = sortedTriggers.size.coerceAtMost(CustomPhrase.MAX_ENTRIES)
                val entries = ArrayList<CustomPhrase>(cappedCount)
                for (i in 0 until cappedCount) {
                    val trigger = sortedTriggers[i]
                    entries.add(CustomPhrase(trigger, merged[trigger]!!))
                }
                entries
            } catch (error: Throwable) {
                runCatching { android.util.Log.w(TAG, "failed reading custom phrases", error) }
                emptyList()
            }
        }
    }
}
