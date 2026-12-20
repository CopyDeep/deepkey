package com.copydeep.deepkey.ime.prediction

import android.content.Context
import java.io.BufferedReader

/** Additional top-N words per pinyin key for word-level pinyin correction. */
class PinyinCorrectionExtraLexicon private constructor(
    private val table: Map<String, List<WordEntry>>,
) {
    fun lookup(pinyin: String): List<WordEntry> =
        table[pinyin.lowercase()].orEmpty()

    companion object {
        private const val ASSET = "prediction/zh_pinyin_correction_extra.tsv"

        fun load(context: Context): PinyinCorrectionExtraLexicon =
            context.assets.open(ASSET).use { input ->
                parse(input.bufferedReader(Charsets.UTF_8))
            }

        internal fun parse(reader: BufferedReader): PinyinCorrectionExtraLexicon {
            val table = HashMap<String, MutableList<WordEntry>>()
            reader.forEachLine { line ->
                if (line.isEmpty() || line.startsWith("#")) return@forEachLine
                val parts = line.split('\t')
                if (parts.size < 3) return@forEachLine
                val weight = parts[2].toLongOrNull() ?: return@forEachLine
                table.getOrPut(parts[0]) { ArrayList(2) }
                    .add(WordEntry(parts[0], weight, parts[1]))
            }
            return PinyinCorrectionExtraLexicon(table)
        }
    }
}
