package com.copydeep.deepkey.ime.emoji

/** One emoji and the lowercase English/pinyin keys that can find it. */
data class EmojiSearchEntry(
    val emoji: String,
    val keys: List<String>,
)

/**
 * Local search over the packaged Emoji catalog. Queries come from the picker's
 * letter pad, so they are ASCII letters/digits; Chinese names are matched
 * through their pinyin aliases in the packaged index.
 */
object EmojiSearch {

    fun normalizeQuery(raw: String): String =
        raw.lowercase().filter { it.isLetterOrDigit() }

    fun search(
        entries: List<EmojiSearchEntry>,
        query: String,
        limit: Int = 0,
    ): List<String> {
        val q = normalizeQuery(query)
        if (q.isEmpty()) return emptyList()
        val ranked = ArrayList<Pair<Int, String>>()
        for (entry in entries) {
            var rank = Int.MAX_VALUE
            for (key in entry.keys) {
                if (key == q) {
                    rank = 0
                    break
                }
                if (key.startsWith(q)) {
                    rank = minOf(rank, 1)
                } else if (rank > 2 && key.contains(q)) {
                    rank = 2
                }
            }
            if (rank != Int.MAX_VALUE) ranked += rank to entry.emoji
        }
        val ordered = ranked.sortedBy { it.first }.map { it.second }.distinct()
        return if (limit > 0) ordered.take(limit) else ordered
    }
}
