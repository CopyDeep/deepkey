package com.copydeep.deepkey.ime.prediction

import com.copydeep.deepkey.ime.DebouncedSaveController
import com.copydeep.deepkey.ime.StoragePaths
import com.copydeep.deepkey.ime.saturatingAdd
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor

/** Read-only view of locally learned English words and word pairs. */
data class EnglishHistorySnapshot(
    val words: List<Pair<String, Int>>,
    val bigrams: List<Triple<String, String, Int>>,
) {
    val isEmpty: Boolean get() = words.isEmpty() && bigrams.isEmpty()

    companion object {
        val Empty = EnglishHistorySnapshot(emptyList(), emptyList())
    }
}

/**
 * Very small on-device history store. Words and word pairs are kept in memory
 * and written to a plain TSV after a short debounce; nothing leaves the phone.
 */
class FileUserHistory private constructor(
    private val file: File,
    initiallyHydrated: Boolean = true,
) : UserHistory {

    private data class DiskSnapshot(
        val words: List<Pair<String, Int>>,
        val bigrams: List<Triple<String, String, Int>>,
    )

    private val words = HashMap<String, Int>()
    private val bigrams = HashMap<String, MutableMap<String, Int>>()
    private var clearedBeforeHydrate = false
    private val saveController = DebouncedSaveController(
        lock = this,
        delaySeconds = SAVE_DELAY_SECONDS,
        snapshotLocked = ::snapshotForDiskLocked,
        writeSnapshot = ::writeDiskSnapshot,
        initiallyHydrated = initiallyHydrated,
    )

    @Synchronized
    override fun wordCount(word: String): Int = words[asciiLower(word)] ?: 0

    @Synchronized
    override fun bigramCount(previousWord: String, word: String): Int =
        bigrams[asciiLower(previousWord)]?.get(asciiLower(word)) ?: 0

    @Synchronized
    override fun batchCounts(
        lowerPreviousWord: String?,
        entries: List<WordEntry>,
        outWordCounts: IntArray,
        outBigramCounts: IntArray,
    ) {
        val nextMap = if (lowerPreviousWord.isNullOrEmpty()) null else bigrams[asciiLower(lowerPreviousWord)]
        for (i in entries.indices) {
            val key = asciiLower(entries[i].word)
            outWordCounts[i] = words[key] ?: 0
            outBigramCounts[i] = nextMap?.get(key) ?: 0
        }
    }

    @Synchronized
    override fun record(previousWord: String?, word: String) {
        if (saveController.isClosed) return
        val normalized = sanitizeKey(word) ?: return
        words[normalized] = saturatingAdd(words[normalized] ?: 0, 1)
        val previous = previousWord?.let(::sanitizeKey)
        if (previous != null) {
            val next = bigrams.getOrPut(previous) { HashMap() }
            next[normalized] = saturatingAdd(next[normalized] ?: 0, 1)
        }
        saveController.markDirtyLocked()
    }

    override fun clear() {
        clearAndConfirm()
    }

    override fun clearAndConfirm(): Boolean {
        val prepared = synchronized(this) {
            words.clear()
            bigrams.clear()
            clearedBeforeHydrate = true
            saveController.prepareClearLocked()
        }
        return saveController.commitPrepared(prepared)
    }

    @Synchronized
    override fun snapshot(): EnglishHistorySnapshot = snapshotOf(words, bigrams)

    private fun snapshotForDiskLocked(): DiskSnapshot {
        prune()
        if (words.isEmpty() && bigrams.isEmpty()) {
            return DiskSnapshot(emptyList(), emptyList())
        }
        val wordList = ArrayList<Pair<String, Int>>(words.size)
        words.forEach { (word, count) ->
            if (count > 0) wordList += word to count
        }
        val bigramList = ArrayList<Triple<String, String, Int>>()
        bigrams.forEach { (previous, nexts) ->
            nexts.forEach { (word, count) ->
                if (count > 0) bigramList += Triple(previous, word, count)
            }
        }
        return DiskSnapshot(wordList, bigramList)
    }

    private fun writeDiskSnapshot(snapshot: DiskSnapshot): Boolean {
        if (snapshot.words.isEmpty() && snapshot.bigrams.isEmpty()) {
            return StoragePaths.deleteFileAndTemp(file)
        }
        return StoragePaths.writeAtomically(file) { writer ->
            writer.appendLine("v$SAVE_VERSION")
            for ((word, count) in snapshot.words) {
                writer.appendLine("W\t$word\t$count")
            }
            for ((previous, word, count) in snapshot.bigrams) {
                writer.appendLine("B\t$previous\t$word\t$count")
            }
        }
    }

    private fun prune() {
        if (words.size > MAX_WORDS) {
            val kept = words.entries
                .sortedByDescending { it.value }
                .take(MAX_WORDS)
                .associate { it.key to it.value }
            words.clear()
            words.putAll(kept)
        }
        val pairCount = bigrams.values.sumOf { it.size }
        if (pairCount > MAX_BIGRAMS) {
            val kept = bigrams.entries
                .flatMap { (previous, nexts) ->
                    nexts.map { (word, count) -> Triple(previous, word, count) }
                }
                .sortedByDescending { it.third }
                .take(MAX_BIGRAMS)
                .groupBy { it.first }
                .mapValues { (_, entries) ->
                    entries.associate { it.second to it.third }.toMutableMap()
                }
            bigrams.clear()
            bigrams.putAll(kept)
        }
    }

    /** Cancels any pending debounce timer and flushes once if dirty. */
    override fun close() = close(async = false)

    fun close(async: Boolean) {
        val prepared = synchronized(this) { saveController.prepareCloseLocked() }
        saveController.flushPrepared(prepared, async = async)
    }

    private fun read() {
        if (!file.isFile) return
        try {
            readInto(file, words, bigrams)
        } catch (_: IOException) {
            // A corrupt history is not worth blocking the keyboard over.
            words.clear()
            bigrams.clear()
        }
    }

    private fun mergeLoaded(
        loadedWords: Map<String, Int>,
        loadedBigrams: Map<String, Map<String, Int>>,
    ) {
        val prepared = synchronized(this) {
            if (!clearedBeforeHydrate && (loadedWords.isNotEmpty() || loadedBigrams.isNotEmpty())) {
                for ((word, count) in loadedWords) {
                    if (count > 0) words[word] = saturatingAdd(words[word] ?: 0, count)
                }
                for ((previous, nexts) in loadedBigrams) {
                    val target = bigrams.getOrPut(previous) { HashMap() }
                    for ((word, count) in nexts) {
                        if (count > 0) target[word] = saturatingAdd(target[word] ?: 0, count)
                    }
                }
                prune()
            }
            saveController.markHydratedLocked()
        }
        saveController.commitPrepared(prepared)
    }

    companion object {
        private const val MAX_WORDS = 2000
        private const val MAX_BIGRAMS = 2000
        private const val SAVE_DELAY_SECONDS = 2L
        private const val SAVE_VERSION = 1

        fun load(file: File): FileUserHistory {
            val history = FileUserHistory(file)
            history.read()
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
        ): FileUserHistory {
            val history = FileUserHistory(file, initiallyHydrated = false)
            executor.execute {
                val loadedWords = HashMap<String, Int>()
                val loadedBigrams = HashMap<String, MutableMap<String, Int>>()
                if (file.isFile) {
                    try {
                        readInto(file, loadedWords, loadedBigrams)
                    } catch (_: IOException) {
                        loadedWords.clear()
                        loadedBigrams.clear()
                    }
                }
                history.mergeLoaded(loadedWords, loadedBigrams)
                onLoaded()
            }
            return history
        }

        /** Reads a frequency-sorted snapshot without starting a writer thread. */
        fun readSnapshot(file: File): EnglishHistorySnapshot {
            if (!file.isFile) return EnglishHistorySnapshot.Empty
            val words = HashMap<String, Int>()
            val bigrams = HashMap<String, MutableMap<String, Int>>()
            try {
                readInto(file, words, bigrams)
            } catch (_: IOException) {
                return EnglishHistorySnapshot.Empty
            }
            return snapshotOf(words, bigrams)
        }

        private fun readInto(
            file: File,
            words: MutableMap<String, Int>,
            bigrams: MutableMap<String, MutableMap<String, Int>>,
        ) {
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    val parts = line.split('\t')
                    when {
                        parts.size == 3 && parts[0] == "W" -> {
                            val word = sanitizeKey(parts[1]) ?: return@forEach
                            val count = parts[2].toIntOrNull() ?: return@forEach
                            if (count > 0) words[word] = saturatingAdd(words[word] ?: 0, count)
                        }
                        parts.size == 4 && parts[0] == "B" -> {
                            val previous = sanitizeKey(parts[1]) ?: return@forEach
                            val word = sanitizeKey(parts[2]) ?: return@forEach
                            val count = parts[3].toIntOrNull() ?: return@forEach
                            if (count <= 0) return@forEach
                            val next = bigrams.getOrPut(previous) { HashMap() }
                            next[word] = saturatingAdd(next[word] ?: 0, count)
                        }
                    }
                }
            }
        }

        private fun sanitizeKey(raw: String): String? {
            if (raw.isEmpty()) return null
            for (ch in raw) {
                if (ch == '\t' || ch == '\n' || ch == '\r') return null
            }
            return asciiLower(raw)
        }

        private fun snapshotOf(
            words: Map<String, Int>,
            bigrams: Map<String, Map<String, Int>>,
        ): EnglishHistorySnapshot {
            val sortedWords = words.entries
                .asSequence()
                .filter { it.value > 0 }
                .sortedWith(
                    compareByDescending<Map.Entry<String, Int>> { it.value }
                        .thenBy { it.key },
                )
                .map { it.key to it.value }
                .toList()
            val sortedBigrams = bigrams.entries
                .asSequence()
                .flatMap { (prev, nexts) ->
                    nexts.entries.asSequence()
                        .filter { it.value > 0 }
                        .map { Triple(prev, it.key, it.value) }
                }
                .sortedWith(
                    compareByDescending<Triple<String, String, Int>> { it.third }
                        .thenBy { it.first }
                        .thenBy { it.second },
                )
                .toList()
            return EnglishHistorySnapshot(sortedWords, sortedBigrams)
        }
    }
}
