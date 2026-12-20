package com.copydeep.deepkey.ime

import java.io.File
import java.io.IOException
import java.util.concurrent.Executor

/**
 * On-device frequency + recency store shared by emoji and kaomoji history.
 *
 * Entries are ordered by use count descending and then by last-used timestamp
 * descending, capped at [maxEntries], debounced on disk, and stored atomically
 * as UTF-8 TSV (`v1` header + `<key>\t<count>\t<lastUsed>`). Nothing leaves
 * the device.
 */
class FrequencyHistoryStore private constructor(
    private val file: File,
    private val maxEntries: Int,
    initiallyHydrated: Boolean = true,
) {

    private data class Entry(var count: Int, var lastUsed: Long)

    private data class DiskEntry(val key: String, val count: Int, val lastUsed: Long)

    private val entries = HashMap<String, Entry>()
    private var clearedBeforeHydrate = false
    private val saveController = DebouncedSaveController(
        lock = this,
        delaySeconds = SAVE_DELAY_SECONDS,
        snapshotLocked = ::snapshotForDiskLocked,
        writeSnapshot = ::writeDiskSnapshot,
        initiallyHydrated = initiallyHydrated,
    )

    @Synchronized
    fun record(key: String, now: Long = System.currentTimeMillis()) {
        if (saveController.isClosed || key.isEmpty() || !isSafeTsvKey(key)) return
        val entry = entries.getOrPut(key) { Entry(0, 0L) }
        entry.count = saturatingAdd(entry.count, 1)
        entry.lastUsed = now
        prune(protectedKey = key)
        saveController.markDirtyLocked()
    }

    private fun isSafeTsvKey(key: String): Boolean {
        for (i in 0 until key.length) {
            val ch = key[i]
            if (ch == '\t' || ch == '\n' || ch == '\r') return false
        }
        return true
    }

    /** Frequency first, most recently used first when counts tie. */
    @Synchronized
    fun sorted(): List<String> = snapshot().map { it.first }

    /**
     * Places recorded items that exist in [catalog] ahead of the rest in
     * frequency-then-recency order, preserving [catalog]'s curated order for
     * every unused item.
     */
    fun orderCatalog(catalog: List<String>): List<String> {
        val used = sorted()
        if (used.isEmpty() || catalog.isEmpty()) return catalog
        val catalogSet = catalog.toHashSet()
        val ordered = ArrayList<String>(catalog.size)
        val placed = HashSet<String>(used.size)
        for (item in used) {
            if (item in catalogSet && placed.add(item)) ordered += item
        }
        if (placed.isEmpty()) return catalog
        for (item in catalog) {
            if (item !in placed) ordered += item
        }
        return ordered
    }

    /** Frequency-ordered keys with their local use counts. */
    @Synchronized
    fun snapshot(): List<Pair<String, Int>> = snapshotOf(entries, maxEntries)

    fun clear(): Boolean {
        val prepared = synchronized(this) {
            entries.clear()
            clearedBeforeHydrate = true
            saveController.prepareClearLocked()
        }
        return saveController.commitPrepared(prepared)
    }

    private fun snapshotForDiskLocked(): List<DiskEntry> {
        prune()
        if (entries.isEmpty()) return emptyList()
        val list = ArrayList<DiskEntry>(entries.size)
        entries.forEach { (key, entry) ->
            list += DiskEntry(key, entry.count, entry.lastUsed)
        }
        return list
    }

    private fun writeDiskSnapshot(snapshot: List<DiskEntry>): Boolean {
        if (snapshot.isEmpty()) {
            return StoragePaths.deleteFileAndTemp(file)
        }
        return StoragePaths.writeAtomically(file) { writer ->
            writer.appendLine("v$SAVE_VERSION")
            for (entry in snapshot) {
                writer.appendLine("${entry.key}\t${entry.count}\t${entry.lastUsed}")
            }
        }
    }

    private fun prune(protectedKey: String? = null) {
        if (entries.size <= maxEntries) return
        val protectedEntry = protectedKey?.let { key -> entries[key]?.let { key to it } }
        val remainingLimit = (maxEntries - if (protectedEntry != null) 1 else 0).coerceAtLeast(0)
        val retained = ArrayList<Pair<String, Entry>>(maxEntries)
        if (protectedEntry != null) retained += protectedEntry
        entries.entries
            .asSequence()
            .filter { it.key != protectedKey }
            .sortedWith(
                compareByDescending<Map.Entry<String, Entry>> { it.value.count }
                    .thenByDescending { it.value.lastUsed },
            )
            .take(remainingLimit)
            .forEach { retained += it.key to it.value }
        entries.clear()
        for ((key, value) in retained) {
            entries[key] = value
        }
    }

    /** Cancels any pending debounce timer and flushes once if dirty. */
    fun close(async: Boolean = false) {
        val prepared = synchronized(this) { saveController.prepareCloseLocked() }
        saveController.flushPrepared(prepared, async = async)
    }

    private fun read() {
        if (!file.isFile) return
        try {
            readInto(file, entries)
            prune()
        } catch (_: IOException) {
            entries.clear()
        }
    }

    private fun mergeLoaded(loaded: Map<String, Entry>) {
        val prepared = synchronized(this) {
            if (!clearedBeforeHydrate && loaded.isNotEmpty()) {
                for ((key, disk) in loaded) {
                    val existing = entries[key]
                    if (existing == null) {
                        entries[key] = Entry(disk.count, disk.lastUsed)
                    } else {
                        existing.count = saturatingAdd(existing.count, disk.count)
                        existing.lastUsed = maxOf(existing.lastUsed, disk.lastUsed)
                    }
                }
                prune()
            }
            saveController.markHydratedLocked()
        }
        saveController.commitPrepared(prepared)
    }

    companion object {
        private const val SAVE_DELAY_SECONDS = 1L
        private const val SAVE_VERSION = 1

        fun load(file: File, maxEntries: Int): FrequencyHistoryStore {
            val store = FrequencyHistoryStore(file, maxEntries)
            store.read()
            return store
        }

        /**
         * Creates a live store immediately without blocking the caller thread
         * and merges any on-disk entries on [executor].
         */
        fun loadAsync(
            file: File,
            maxEntries: Int,
            executor: Executor,
            onLoaded: () -> Unit = {},
        ): FrequencyHistoryStore {
            val store = FrequencyHistoryStore(file, maxEntries, initiallyHydrated = false)
            executor.execute {
                val loaded = HashMap<String, Entry>()
                if (file.isFile) {
                    try {
                        readInto(file, loaded)
                    } catch (_: IOException) {
                        loaded.clear()
                    }
                }
                store.mergeLoaded(loaded)
                onLoaded()
            }
            return store
        }

        /** Reads a frequency-ordered snapshot without starting a writer thread. */
        fun readSnapshot(file: File, maxEntries: Int): List<Pair<String, Int>> {
            if (!file.isFile) return emptyList()
            val loaded = HashMap<String, Entry>()
            try {
                readInto(file, loaded)
            } catch (_: IOException) {
                return emptyList()
            }
            return snapshotOf(loaded, maxEntries)
        }

        private fun readInto(file: File, target: MutableMap<String, Entry>) {
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    if (line == "v$SAVE_VERSION") return@forEach
                    val parts = line.split('\t')
                    if (parts.size != 3) return@forEach
                    val count = parts[1].toIntOrNull() ?: return@forEach
                    val lastUsed = parts[2].toLongOrNull() ?: return@forEach
                    if (count <= 0 || parts[0].isEmpty()) return@forEach
                    target[parts[0]] = Entry(count, lastUsed)
                }
            }
        }

        private fun snapshotOf(
            map: Map<String, Entry>,
            maxEntries: Int,
        ): List<Pair<String, Int>> =
            map.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Entry>> { it.value.count }
                        .thenByDescending { it.value.lastUsed },
                )
                .take(maxEntries)
                .map { it.key to it.value.count }
    }
}
