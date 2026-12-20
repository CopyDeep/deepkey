package com.copydeep.deepkey.ime.prediction

/**
 * Tracks consecutive Chinese commits within the active input field so local
 * association learning captures clean sentence starters and `(previous -> next)`
 * word pairs without guessing boundaries across arbitrary cursor jumps.
 */
class ChineseLearningTracker(
    private val history: ChineseUserHistory,
    private val matchedHeadProvider: (CharSequence?) -> String?,
) {

    private var lastCommittedWord: String? = null

    fun reset() {
        lastCommittedWord = null
    }

    /**
     * Records a Chinese word committed via Pinyin candidate or prediction tap.
     *
     * [contextBeforeWord] is the text immediately preceding [committed].
     * When [fromPrediction] is true and there is no tracked preceding commit
     * (e.g. after moving the cursor), falls back to [matchedHeadProvider].
     */
    fun onChineseCommitted(
        committed: String,
        contextBeforeWord: CharSequence?,
        fromPrediction: Boolean,
        learningAllowed: Boolean,
    ) {
        if (!learningAllowed) {
            lastCommittedWord = null
            return
        }
        val nextTracked = committed.takeIf(FileChineseUserHistory::isLearnableHead)
        if (!FileChineseUserHistory.isLearnableWord(committed)) {
            lastCommittedWord = nextTracked
            return
        }

        if (ChinesePredictor.isSentenceStartContext(contextBeforeWord)) {
            history.recordStarter(committed)
        } else {
            val previous = resolvePreviousHead(contextBeforeWord, fromPrediction)
            if (previous != null) {
                history.recordPair(previous, committed)
            }
        }
        lastCommittedWord = nextTracked
    }

    private fun resolvePreviousHead(
        contextBeforeWord: CharSequence?,
        fromPrediction: Boolean,
    ): String? {
        if (contextBeforeWord.isNullOrEmpty()) return null
        val tracked = lastCommittedWord
        if (tracked != null && endsWithExact(contextBeforeWord, tracked)) {
            return tracked
        }
        if (fromPrediction) {
            return matchedHeadProvider(contextBeforeWord)
                ?.takeIf(FileChineseUserHistory::isLearnableHead)
        }
        return null
    }

    internal companion object {
        /**
         * Strips the just-committed [committed] suffix from [afterCommit],
         * returning the preceding context or null if the editor text does not
         * end with [committed].
         */
        fun stripCommittedSuffix(
            afterCommit: CharSequence?,
            committed: String,
        ): CharSequence? {
            if (afterCommit == null || committed.isEmpty()) return null
            if (!endsWithExact(afterCommit, committed)) return null
            return afterCommit.subSequence(0, afterCommit.length - committed.length)
        }

        internal fun endsWithExact(text: CharSequence, suffix: String): Boolean {
            if (suffix.isEmpty() || text.length < suffix.length) return false
            val offset = text.length - suffix.length
            for (i in suffix.indices) {
                if (text[offset + i] != suffix[i]) return false
            }
            return true
        }
    }
}
