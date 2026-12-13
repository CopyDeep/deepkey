package com.copydeep.deepkey.ime.prediction

import com.copydeep.deepkey.ime.DebouncedSaveController
import com.copydeep.deepkey.ime.StoragePaths
import java.io.File
import java.io.IOException
import java.util.Locale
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

    private val words = HashMap<String, Int>()
    private val bigrams = HashMap<String, MutableMap<String, Int>>()
    private var clearedBeforeHydrate = false
    private val saveController = DebouncedSaveController(
        lock = this,
        delaySeconds = SAVE_DELAY_SECONDS,
        saveLocked = ::saveLocked,
        initiallyHydrated = initiallyHydrated,
    )

    @Synchronized
    override fun wordCount(word: String): Int = words[word.lowercase(Locale.ROOT)] ?: 0

    @Synchronized
    override fun bigramCount(previousWord: String, word: String): Int =
        bigrams[previousWord.lowercase(Locale.ROOT)]?.get(word.lowercase(Locale.ROOT)) ?: 0

    @Synchronized
    override fun record(previousWord: String?, word: String) {
        if (saveController.isClosed) return
        val normalized = word.lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return
        words[normalized] = (words[normalized] ?: 0) + 1
        if (!previousWord.isNullOrEmpty()) {
            val previous = previousWord.lowercase(Locale.ROOT)
            val next = bigrams.getOrPut(previous) { HashMap() }
            next[normalized] = (next[normalized] ?: 0) + 1
        }
        saveController.markDirtyLocked()
    }

    @Synchronized
    override fun clear() {
        clearAndConfirm()
    }

    @Synchronized
    override fun clearAndConfirm(): Boolean {
        words.clear()
        bigrams.clear()
        clearedBeforeHydrate = true
        return saveController.clearAndSaveLocked()
    }

    @Synchronized
    override fun snapshot(): EnglishHistorySnapshot = snapshotOf(words, bigrams)

    private fun saveLocked(): Boolean {
        prune()
        if (words.isEmpty() && bigrams.isEmpty()) {
            return StoragePaths.deleteFileAndTemp(file)
        }
        return StoragePaths.writeAtomically(file) { writer ->
            writer.appendLine("v$SAVE_VERSION")
            words.forEach { (word, count) ->
                if (count > 0) writer.appendLine("W\t$word\t$count")
            }
            bigrams.forEach { (previous, nexts) ->
                nexts.forEach { (word, count) ->
                    if (count > 0) writer.appendLine("B\t$previous\t$word\t$count")
                }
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
    @Synchronized
    override fun close() {
        saveController.closeLocked()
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

    @Synchronized
    private fun mergeLoaded(
        loadedWords: Map<String, Int>,
        loadedBigrams: Map<String, Map<String, Int>>,
    ) {
        if (!clearedBeforeHydrate && (loadedWords.isNotEmpty() || loadedBigrams.isNotEmpty())) {
            for ((word, count) in loadedWords) {
                if (count > 0) words[word] = (words[word] ?: 0) + count
            }
            for ((previous, nexts) in loadedBigrams) {
                val target = bigrams.getOrPut(previous) { HashMap() }
                for ((word, count) in nexts) {
                    if (count > 0) target[word] = (target[word] ?: 0) + count
                }
            }
            prune()
        }
        saveController.markHydratedLocked()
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
                            val count = parts[2].toIntOrNull() ?: return@forEach
                            if (count > 0) words[parts[1]] = count
                        }
                        parts.size == 4 && parts[0] == "B" -> {
                            val count = parts[3].toIntOrNull() ?: return@forEach
                            if (count <= 0) return@forEach
                            val next = bigrams.getOrPut(parts[1]) { HashMap() }
                            next[parts[2]] = count
                        }
                    }
                }
            }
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
