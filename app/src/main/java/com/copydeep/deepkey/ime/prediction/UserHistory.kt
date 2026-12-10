package com.copydeep.deepkey.ime.prediction

/** Local, offline-only learning counts. */
interface UserHistory {

    fun wordCount(word: String): Int

    fun bigramCount(previousWord: String, word: String): Int

    fun record(previousWord: String?, word: String)

    fun clear() {}

    fun clearAndConfirm(): Boolean {
        clear()
        return true
    }

    fun snapshot(): EnglishHistorySnapshot? = null

    fun close() {}
}
