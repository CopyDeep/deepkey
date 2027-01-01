package com.copydeep.deepkey.ime.prediction

import com.copydeep.deepkey.ime.FileHistoryPersistence
import com.copydeep.deepkey.ime.HistoryRetention
import com.copydeep.deepkey.ime.StoragePaths
import com.copydeep.deepkey.ime.saturatingAdd
import java.io.File
import java.util.concurrent.Executor

/** Read-only view of locally learned English words. */
data class EnglishHistorySnapshot(
    val words: List<Pair<String, Int>>,
) {
    val isEmpty: Boolean get() = words.isEmpty()

    companion object {
        val Empty = EnglishHistorySnapshot(emptyList())
    }
}

/**
 * Compact on-device English unigram history store. Learned words keep
 * frequency, last-used timestamps, and optional AutoCaps-immune OOV display
 * casing (`DeepKey`, `ColorOS`, `LGTM`) in memory and flush atomically to TSV
 * (`v2`, backward-compatible with legacy `v1` and auto-scrubbing legacy `B`
 * bigram lines on load) after a 2-second debounce. Nothing leaves the device.
 */
class FileUserHistory private constructor(
    private val file: File,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    initiallyHydrated: Boolean = true,
) : UserHistory {

    private data class WordRecord(
        val count: Int,
        val lastUsedSec: Long,
        val display: String? = null,
    )

    private data class LoadedData(
        val words: Map<String, WordRecord>,
        val sawLegacyBigrams: Boolean,
    )

    private data class DiskWordEntry(
        val word: String,
        val record: WordRecord,
    )

    private data class DiskSnapshot(
        val words: List<DiskWordEntry>,
    )

    private val words = HashMap<String, WordRecord>()
    private val persistence = FileHistoryPersistence(
        lock = this,
        file = file,
        delaySeconds = SAVE_DELAY_SECONDS,
        initiallyHydrated = initiallyHydrated,
        clearInMemoryLocked = {
            words.clear()
        },
        pruneLocked = ::prune,
        readLoadedFromDisk = {
            val loadedWords = HashMap<String, WordRecord>()
            val sawLegacyBigrams = readInto(file, loadedWords, fallbackTimestampSec = clockSeconds())
            if (loadedWords.isEmpty() && !sawLegacyBigrams) {
                null
            } else {
                LoadedData(loadedWords, sawLegacyBigrams)
            }
        },
        mergeLoadedLocked = ::mergeLoadedLocked,
        snapshotLocked = ::snapshotForDiskLocked,
        writeSnapshot = ::writeDiskSnapshot,
    )

    @Synchronized
    override fun wordCount(word: String): Int = words[asciiLower(word)]?.count ?: 0

    @Synchronized
    override fun batchWordCounts(
        entries: List<WordEntry>,
        outWordCounts: IntArray,
    ) {
        for (i in entries.indices) {
            val key = asciiLower(entries[i].word)
            outWordCounts[i] = words[key]?.count ?: 0
        }
    }

    @Synchronized
    override fun batchDecayedWordCounts(
        entries: List<WordEntry>,
        outWordScores: DoubleArray,
    ) {
        val now = clockSeconds()
        for (i in entries.indices) {
            val key = asciiLower(entries[i].word)
            val wordRec = words[key]
            outWordScores[i] = if (wordRec != null) {
                HistoryRetention.decayedScore(wordRec.count, wordRec.lastUsedSec, now, HALF_LIFE_SECONDS)
            } else {
                0.0
            }
        }
    }

    @Synchronized
    override fun completions(
        lowerPrefix: String,
        limit: Int,
        minCount: Int,
    ): List<EnglishHistoryEntry> {
        if (limit <= 0 || lowerPrefix.isEmpty() || words.isEmpty()) return emptyList()
        val prefix = asciiLower(lowerPrefix)
        val now = clockSeconds()
        val top = ArrayList<RankedHistoryEntry>(minOf(limit, words.size))
        for ((key, rec) in words) {
            if (rec.count < minCount || !key.startsWith(prefix)) continue
            val score = HistoryRetention.decayedScore(rec.count, rec.lastUsedSec, now, HALF_LIFE_SECONDS)
            top.insertTopK(
                limit,
                RankedHistoryEntry(key, rec.count, rec.lastUsedSec, score, rec.display),
                ::isBetterRanked,
            )
        }
        return ArrayList<EnglishHistoryEntry>(top.size).apply {
            for (i in 0 until top.size) {
                val item = top[i]
                add(EnglishHistoryEntry(item.word, item.count, item.score, item.display))
            }
        }
    }

    override fun record(word: String) {
        record(word, display = null, clearNonCamelDisplay = false)
    }

    @Synchronized
    override fun record(
        word: String,
        display: String?,
        clearNonCamelDisplay: Boolean,
    ) {
        if (persistence.isClosed) return
        val normalized = sanitizeKey(word) ?: return
        val now = clockSeconds()
        val prevWord = words[normalized]
        val incomingDisplay = display?.let { sanitizeDisplay(it, normalized) }
        val resolvedDisplay = resolveRecordedDisplay(
            existing = prevWord?.display,
            incoming = incomingDisplay,
            clearNonCamelDisplay = clearNonCamelDisplay,
        )
        words[normalized] = WordRecord(
            count = saturatingAdd(prevWord?.count ?: 0, 1),
            lastUsedSec = now,
            display = resolvedDisplay,
        )
        persistence.markDirtyLocked()
    }

    override fun clear() {
        clearAndConfirm()
    }

    override fun clearAndConfirm(): Boolean = persistence.clearAndConfirm()

    @Synchronized
    override fun snapshot(): EnglishHistorySnapshot = snapshotOf(words)

    private fun snapshotForDiskLocked(): DiskSnapshot {
        prune()
        if (words.isEmpty()) {
            return DiskSnapshot(emptyList())
        }
        val wordList = ArrayList<DiskWordEntry>(words.size)
        words.forEach { (word, rec) ->
            if (rec.count > 0) wordList += DiskWordEntry(word, rec)
        }
        return DiskSnapshot(wordList)
    }

    private fun writeDiskSnapshot(snapshot: DiskSnapshot): Boolean {
        if (snapshot.words.isEmpty()) {
            return StoragePaths.deleteFileAndTemp(file)
        }
        return StoragePaths.writeAtomically(file) { writer ->
            writer.appendLine("v$SAVE_VERSION")
            for (entry in snapshot.words) {
                val rec = entry.record
                if (rec.display != null) {
                    writer.appendLine("W\t${entry.word}\t${rec.count}\t${rec.lastUsedSec}\t${rec.display}")
                } else {
                    writer.appendLine("W\t${entry.word}\t${rec.count}\t${rec.lastUsedSec}")
                }
            }
        }
    }

    private fun prune() {
        val now = clockSeconds()
        if (words.size > MAX_WORDS) {
            val scored = words.entries.map { (word, rec) ->
                ScoredWord(
                    word = word,
                    record = rec,
                    score = HistoryRetention.decayedScore(rec.count, rec.lastUsedSec, now, HALF_LIFE_SECONDS),
                )
            }
            val kept = HistoryRetention.selectRetained(
                items = scored,
                maxEntries = MAX_WORDS,
                now = now,
                graceWindow = GRACE_WINDOW_SECONDS,
                lastUsedOf = { it.record.lastUsedSec },
                scoreComparator = SCORED_WORD_COMPARATOR,
                recencyComparator = RECENT_WORD_COMPARATOR,
            )
            words.clear()
            for (item in kept) {
                words[item.word] = item.record
            }
        }
    }

    /** Cancels any pending debounce timer and flushes once if dirty. */
    override fun close() = close(async = false)

    fun close(async: Boolean) = persistence.close(async = async)

    private fun mergeLoadedLocked(loaded: LoadedData) {
        for ((word, rec) in loaded.words) {
            if (rec.count > 0) {
                words[word] = mergeWordRecord(words[word], rec)
            }
        }
        if (loaded.sawLegacyBigrams) {
            persistence.markDirtyLocked()
        }
    }

    private data class RankedHistoryEntry(
        val word: String,
        val count: Int,
        val lastUsedSec: Long,
        val score: Double,
        val display: String?,
    )

    private data class ScoredWord(
        val word: String,
        val record: WordRecord,
        val score: Double,
    )

    companion object {
        private const val MAX_WORDS = 2000
        private const val SAVE_DELAY_SECONDS = 2L
        private const val SAVE_VERSION = 2
        private const val HALF_LIFE_SECONDS = HistoryRetention.DEFAULT_HALF_LIFE_SECONDS
        private const val GRACE_WINDOW_SECONDS = HistoryRetention.DEFAULT_GRACE_WINDOW_SECONDS

        private val SCORED_WORD_COMPARATOR = compareByDescending<ScoredWord> { it.score }
            .thenByDescending { it.record.lastUsedSec }
            .thenBy { it.word }

        private val RECENT_WORD_COMPARATOR = compareByDescending<ScoredWord> { it.record.lastUsedSec }
            .thenByDescending { it.score }
            .thenBy { it.word }

        private fun isBetterRanked(a: RankedHistoryEntry, b: RankedHistoryEntry): Boolean {
            if (a.score != b.score) return a.score > b.score
            if (a.lastUsedSec != b.lastUsedSec) return a.lastUsedSec > b.lastUsedSec
            return a.word < b.word
        }

        fun load(
            file: File,
            clockSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
        ): FileUserHistory {
            val history = FileUserHistory(file, clockSeconds)
            history.persistence.readSync()
            return history
        }

        /**
         * Creates a live history store immediately without blocking the caller
         * thread and merges any on-disk records on [executor].
         */
        fun loadAsync(
            file: File,
            executor: Executor,
            onLoaded: () -> Unit = {},
            clockSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
        ): FileUserHistory {
            val history = FileUserHistory(file, clockSeconds, initiallyHydrated = false)
            history.persistence.hydrateAsync(executor, onLoaded)
            return history
        }

        /** Reads a frequency-sorted snapshot without starting a writer thread. */
        fun readSnapshot(file: File): EnglishHistorySnapshot {
            if (!file.isFile) return EnglishHistorySnapshot.Empty
            val words = HashMap<String, WordRecord>()
            try {
                readInto(file, words, fallbackTimestampSec = 0L)
            } catch (_: Throwable) {
                return EnglishHistorySnapshot.Empty
            }
            return snapshotOf(words)
        }

        private fun resolveRecordedDisplay(
            existing: String?,
            incoming: String?,
            clearNonCamelDisplay: Boolean,
        ): String? = when {
            incoming != null && isCamelCaseDisplay(incoming) -> incoming
            incoming != null -> if (existing != null && isCamelCaseDisplay(existing)) existing else incoming
            clearNonCamelDisplay -> if (existing != null && isCamelCaseDisplay(existing)) existing else null
            else -> existing
        }

        private fun mergeWordRecord(existing: WordRecord?, incoming: WordRecord): WordRecord {
            if (existing == null) return incoming
            val mergedDisplay = when {
                existing.display == null -> incoming.display
                incoming.display == null -> existing.display
                isCamelCaseDisplay(existing.display) && !isCamelCaseDisplay(incoming.display) -> existing.display
                isCamelCaseDisplay(incoming.display) && !isCamelCaseDisplay(existing.display) -> incoming.display
                incoming.lastUsedSec > existing.lastUsedSec -> incoming.display
                else -> existing.display
            }
            return WordRecord(
                count = saturatingAdd(existing.count, incoming.count),
                lastUsedSec = maxOf(existing.lastUsedSec, incoming.lastUsedSec),
                display = mergedDisplay,
            )
        }

        private fun readInto(
            file: File,
            words: MutableMap<String, WordRecord>,
            fallbackTimestampSec: Long,
        ): Boolean {
            var sawLegacyBigrams = false
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                var firstLine = true
                lines.forEach { rawLine ->
                    val line = if (firstLine) {
                        firstLine = false
                        rawLine.removePrefix("\uFEFF")
                    } else {
                        rawLine
                    }
                    val parts = line.split('\t')
                    when (parts.firstOrNull()) {
                        "W" -> if (parts.size >= 3) {
                            val word = sanitizeKey(parts[1]) ?: return@forEach
                            val count = parts[2].toIntOrNull() ?: return@forEach
                            if (count <= 0) return@forEach
                            val ts = parts.getOrNull(3)?.toLongOrNull()?.takeIf { it > 0L }
                                ?: fallbackTimestampSec
                            val display = parts.getOrNull(4)?.let { sanitizeDisplay(it, word) }
                            words[word] = mergeWordRecord(words[word], WordRecord(count, ts, display))
                        }
                        "B" -> {
                            // Ignore legacy bigram rows; callers mark dirty to scrub them on rewrite.
                            sawLegacyBigrams = true
                        }
                    }
                }
            }
            return sawLegacyBigrams
        }

        private fun sanitizeKey(raw: String): String? {
            if (raw.isEmpty()) return null
            for (ch in raw) {
                if (ch == '\t' || ch == '\n' || ch == '\r') return null
            }
            return asciiLower(raw)
        }

        private fun sanitizeDisplay(raw: String, lowerWord: String): String? {
            if (raw.isEmpty() || raw == lowerWord) return null
            for (ch in raw) {
                if (ch == '\t' || ch == '\n' || ch == '\r') return null
            }
            if (asciiLower(raw) != lowerWord) return null
            return if (isEligibleOovDisplay(raw, allowAllCaps = true)) raw else null
        }

        private fun snapshotOf(
            words: Map<String, WordRecord>,
        ): EnglishHistorySnapshot {
            val sortedWords = words.entries
                .asSequence()
                .filter { it.value.count > 0 }
                .sortedWith(
                    compareByDescending<Map.Entry<String, WordRecord>> { it.value.count }
                        .thenByDescending { it.value.lastUsedSec }
                        .thenBy { it.key },
                )
                .map { (it.value.display ?: it.key) to it.value.count }
                .toList()
            return EnglishHistorySnapshot(sortedWords)
        }
    }
}
