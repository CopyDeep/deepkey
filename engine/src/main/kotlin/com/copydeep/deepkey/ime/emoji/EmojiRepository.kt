package com.copydeep.deepkey.ime.emoji

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import com.copydeep.deepkey.core.model.EmojiCategory
import com.copydeep.deepkey.core.model.EmojiData
import com.copydeep.deepkey.core.model.EmojiSection

/**
 * Loads the packaged Unicode 17.0 emoji list grouped into iOS 18 categories
 * and drops sequences the device's emoji font cannot render. The font is the
 * system fallback, so nothing emoji related ships in the APK.
 */
object EmojiRepository {

    private const val TAG = "EmojiRepository"
    private const val ASSET = "emoji/emoji.tsv"

    fun load(context: Context): EmojiData {
        val all = try {
            context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).useLines { lines ->
                var firstLine = true
                lines.mapNotNull { rawLine ->
                    val line = if (firstLine) {
                        firstLine = false
                        rawLine.removePrefix("\uFEFF")
                    } else {
                        rawLine
                    }
                    if (line.isBlank() || line.startsWith("#")) return@mapNotNull null
                    val tab = line.indexOf('\t')
                    if (tab <= 0 || tab >= line.length - 1) return@mapNotNull null
                    val group = line.substring(0, tab)
                    val glyph = line.substring(tab + 1)
                    val category = EmojiCategory.fromUnicodeGroup(group) ?: return@mapNotNull null
                    category to glyph
                }.toList()
            }
        } catch (error: Exception) {
            Log.w(TAG, "could not load $ASSET", error)
            return EmojiData.Empty
        }
        if (all.isEmpty()) return EmojiData.Empty

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT
            textSize = 64f
        }
        val wholeSequence = all.filter { (_, glyph) -> paint.hasGlyph(glyph) }
        // Keep exact whole-sequence filtering even on older Android fonts (API 28–30
        // typically cover ~65–80% of Unicode 17.0); only fall back to lead-codepoint
        // probing when the font appears broken and rejects almost the entire catalog.
        val usable = if (wholeSequence.size >= all.size * 0.25f) {
            wholeSequence
        } else {
            all.filter { (_, glyph) ->
                val first = glyph.codePointAt(0)
                paint.hasGlyph(String(Character.toChars(first)))
            }
        }
        val grouped = LinkedHashMap<EmojiCategory, MutableList<String>>(EmojiCategory.CATALOG.size)
        for (category in EmojiCategory.CATALOG) {
            grouped[category] = ArrayList()
        }
        for ((category, glyph) in usable) {
            grouped[category]?.add(glyph)
        }
        val sections = EmojiCategory.CATALOG.mapNotNull { category ->
            val items = grouped[category].orEmpty()
            if (items.isEmpty()) null else EmojiSection(category, items)
        }
        Log.d(
            TAG,
            "loaded ${all.size} emoji, whole=${wholeSequence.size}, using=${usable.size}, sections=${sections.size}",
        )
        return EmojiData(sections)
    }
}
