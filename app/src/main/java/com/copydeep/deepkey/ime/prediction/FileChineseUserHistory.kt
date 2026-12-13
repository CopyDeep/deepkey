package com.copydeep.deepkey.ime.prediction

import com.copydeep.deepkey.ime.DebouncedSaveController
import com.copydeep.deepkey.ime.StoragePaths
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor

/** Read-only view of locally learned Chinese starters and association pairs. */
data class ChineseHistorySnapshot(
    val starters: List<Pair<String, Int>>,
    val bigrams: List<Triple<String, String, Int>>,
) {
    val isEmpty: Boolean get() = starters.isEmpty() && bigrams.isEmpty()

    val totalEntries: Int get() = starters.size + bigrams.size

    companion object {
        val Empty = ChineseHistorySnapshot(emptyList(), emptyList())
    }
}

/**
 * Compact on-device history store for Simplified Chinese next-word prediction.
 *
 * Mirrors [FileUserHistory]: keeps sentence starters and (previous -> next)
 * pairs in memory with frequency + last-used timestamps, writes atomically to
 * a plain TSV after a 2-second debounce, and never leaves the device.
 */
class FileChineseUserHistory private constructor(
    private val file: File,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    initiallyHydrated: Boolean = true,
) : ChineseUserHistory {

    private data class Record(
        val count: Int,
        val lastUsedSec: Long,
    )

    private val startersMap = HashMap<String, Record>()
    private val bigramsMap = HashMap<String, MutableMap<String, Record>>()
    private var clearedBeforeHydrate = false
    private val saveController = DebouncedSaveController(
        lock = this,
        delaySeconds = SAVE_DELAY_SECONDS,
        saveLocked = ::saveLocked,
        initiallyHydrated = initiallyHydrated,
    )

    @Synchronized
    override fun starters(limit: Int): List<ChineseHistoryEntry> {
        if (limit <= 0 || startersMap.isEmpty()) return emptyList()
        return startersMap.entries
            .sortedWith(ENTRY_COMPARATOR)
            .take(limit)
            .map { ChineseHistoryEntry(it.key, it.value.count) }
    }

    @Synchronized
    override fun continuations(head: String, limit: Int): List<ChineseHistoryEntry> {
        if (limit <= 0 || head.isEmpty()) return emptyList()
        val nexts = bigramsMap[head] ?: return emptyList()
        return nexts.entries
            .sortedWith(ENTRY_COMPARATOR)
            .take(limit)
            .map { ChineseHistoryEntry(it.key, it.value.count) }
    }

    @Synchronized
    override fun recordStarter(word: String) {
        if (saveController.isClosed) return
        if (!isLearnableWord(word)) return
        val now = clockSeconds()
        val prev = startersMap[word]
        startersMap[word] = Record((prev?.count ?: 0) + 1, now)
        saveController.markDirtyLocked()
    }

    @Synchronized
    override fun recordPair(previous: String, next: String) {
        if (saveController.isClosed) return
        if (!isLearnableHead(previous) || !isLearnableWord(next)) return
        val now = clockSeconds()
        val bucket = bigramsMap.getOrPut(previous) { HashMap() }
        val prev = bucket[next]
        bucket[next] = Record((prev?.count ?: 0) + 1, now)
        saveController.markDirtyLocked()
    }

    @Synchronized
    fun clearAndConfirm(): Boolean {
        startersMap.clear()
        bigramsMap.clear()
        clearedBeforeHydrate = true
        return saveController.clearAndSaveLocked()
    }

    @Synchronized
    fun snapshot(): ChineseHistorySnapshot = snapshotOf(startersMap, bigramsMap)

    /** Cancels any pending debounce timer and flushes once if dirty. */
    @Synchronized
    fun close() {
        saveController.closeLocked()
    }

    private fun saveLocked(): Boolean {
        prune()
        if (startersMap.isEmpty() && bigramsMap.isEmpty()) {
            return StoragePaths.deleteFileAndTemp(file)
        }
        return StoragePaths.writeAtomically(file) { writer ->
            writer.appendLine("v$SAVE_VERSION")
            startersMap.forEach { (word, rec) ->
                if (rec.count > 0) {
                    writer.appendLine("S\t$word\t${rec.count}\t${rec.lastUsedSec}")
                }
            }
            bigramsMap.forEach { (previous, nexts) ->
                nexts.forEach { (next, rec) ->
                    if (rec.count > 0) {
                        writer.appendLine("B\t$previous\t$next\t${rec.count}\t${rec.lastUsedSec}")
                    }
                }
            }
        }
    }

    private fun prune() {
        if (startersMap.size > MAX_STARTERS) {
            val kept = startersMap.entries
                .sortedWith(ENTRY_COMPARATOR)
                .take(MAX_STARTERS)
                .associate { it.key to it.value }
            startersMap.clear()
            startersMap.putAll(kept)
        }
        val pairCount = bigramsMap.values.sumOf { it.size }
        if (pairCount > MAX_BIGRAMS) {
            val kept = bigramsMap.entries
                .flatMap { (previous, nexts) ->
                    nexts.map { (next, rec) -> PairEntry(previous, next, rec) }
                }
                .sortedWith(PAIR_COMPARATOR)
                .take(MAX_BIGRAMS)
                .groupBy { it.previous }
                .mapValues { (_, entries) ->
                    entries.associate { it.next to it.record }.toMutableMap()
                }
            bigramsMap.clear()
            bigramsMap.putAll(kept)
        }
    }

    private fun read() {
        if (!file.isFile) return
        try {
            readInto(file, startersMap, bigramsMap)
        } catch (_: IOException) {
            startersMap.clear()
            bigramsMap.clear()
        }
    }

    @Synchronized
    private fun mergeLoaded(
        loadedStarters: Map<String, Record>,
        loadedBigrams: Map<String, Map<String, Record>>,
    ) {
        if (!clearedBeforeHydrate && (loadedStarters.isNotEmpty() || loadedBigrams.isNotEmpty())) {
            for ((word, rec) in loadedStarters) {
                if (rec.count <= 0) continue
                val existing = startersMap[word]
                startersMap[word] = if (existing == null) {
                    rec
                } else {
                    Record(existing.count + rec.count, maxOf(existing.lastUsedSec, rec.lastUsedSec))
                }
            }
            for ((previous, nexts) in loadedBigrams) {
                val target = bigramsMap.getOrPut(previous) { HashMap() }
                for ((next, rec) in nexts) {
                    if (rec.count <= 0) continue
                    val existing = target[next]
                    target[next] = if (existing == null) {
                        rec
                    } else {
                        Record(existing.count + rec.count, maxOf(existing.lastUsedSec, rec.lastUsedSec))
                    }
                }
            }
            prune()
        }
        saveController.markHydratedLocked()
    }

    private data class PairEntry(
        val previous: String,
        val next: String,
        val record: Record,
    )

    companion object {
        private const val MAX_STARTERS = 500
        private const val MAX_BIGRAMS = 2000
        private const val MAX_HEAD_LEN = 3
        private const val MAX_WORD_LEN = 4
        private const val SAVE_DELAY_SECONDS = 2L
        private const val SAVE_VERSION = 1

        private val ENTRY_COMPARATOR = compareByDescending<Map.Entry<String, Record>> { it.value.count }
            .thenByDescending { it.value.lastUsedSec }
            .thenBy { it.key }

        private val PAIR_COMPARATOR = compareByDescending<PairEntry> { it.record.count }
            .thenByDescending { it.record.lastUsedSec }
            .thenBy { it.previous }
            .thenBy { it.next }

        internal fun isLearnableWord(text: String): Boolean =
            text.length in 1..MAX_WORD_LEN && ChinesePredictor.isPureCjk(text)

        internal fun isLearnableHead(text: String): Boolean =
            text.length in 1..MAX_HEAD_LEN && ChinesePredictor.isPureCjk(text)

        fun load(
            file: File,
            clockSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
        ): FileChineseUserHistory {
            val history = FileChineseUserHistory(file, clockSeconds)
            history.read()
            return history
        }

        fun loadAsync(
            file: File,
            executor: Executor,
            onLoaded: () -> Unit = {},
            clockSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
        ): FileChineseUserHistory {
            val history = FileChineseUserHistory(file, clockSeconds, initiallyHydrated = false)
            executor.execute {
                val loadedStarters = HashMap<String, Record>()
                val loadedBigrams = HashMap<String, MutableMap<String, Record>>()
                if (file.isFile) {
                    try {
                        readInto(file, loadedStarters, loadedBigrams)
                    } catch (_: IOException) {
                        loadedStarters.clear()
                        loadedBigrams.clear()
                    }
                }
                history.mergeLoaded(loadedStarters, loadedBigrams)
                onLoaded()
            }
            return history
        }

        /** Reads a point-in-time snapshot directly from disk for Settings inspection. */
        fun readSnapshot(file: File): ChineseHistorySnapshot {
            if (!file.isFile) return ChineseHistorySnapshot.Empty
            val starters = HashMap<String, Record>()
            val bigrams = HashMap<String, MutableMap<String, Record>>()
            return try {
                readInto(file, starters, bigrams)
                snapshotOf(starters, bigrams)
            } catch (_: IOException) {
                ChineseHistorySnapshot.Empty
            }
        }

        private fun readInto(
            file: File,
            starters: MutableMap<String, Record>,
            bigrams: MutableMap<String, MutableMap<String, Record>>,
        ) {
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                reader.forEachLine { line ->
                    val parts = line.split('\t')
                    when (parts.firstOrNull()) {
                        "S" -> if (parts.size >= 3) {
                            val word = parts[1]
                            val count = parts[2].toIntOrNull() ?: return@forEachLine
                            val ts = parts.getOrNull(3)?.toLongOrNull() ?: 0L
                            if (count > 0 && isLearnableWord(word)) {
                                starters[word] = Record(count, ts)
                            }
                        }
                        "B" -> if (parts.size >= 4) {
                            val previous = parts[1]
                            val next = parts[2]
                            val count = parts[3].toIntOrNull() ?: return@forEachLine
                            val ts = parts.getOrNull(4)?.toLongOrNull() ?: 0L
                            if (count > 0 && isLearnableHead(previous) && isLearnableWord(next)) {
                                bigrams.getOrPut(previous) { HashMap() }[next] = Record(count, ts)
                            }
                        }
                    }
                }
            }
        }

        private fun snapshotOf(
            starters: Map<String, Record>,
            bigrams: Map<String, Map<String, Record>>,
        ): ChineseHistorySnapshot {
            val sortedStarters = starters.entries
                .filter { it.value.count > 0 }
                .sortedWith(ENTRY_COMPARATOR)
                .map { it.key to it.value.count }
            val sortedBigrams = bigrams.entries
                .flatMap { (previous, nexts) ->
                    nexts.entries
                        .filter { it.value.count > 0 }
                        .map { PairEntry(previous, it.key, it.value) }
                }
                .sortedWith(PAIR_COMPARATOR)
                .map { Triple(it.previous, it.next, it.record.count) }
            return ChineseHistorySnapshot(sortedStarters, sortedBigrams)
        }
    }
}
