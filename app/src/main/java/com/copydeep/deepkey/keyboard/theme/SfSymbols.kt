package com.copydeep.deepkey.keyboard.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.min

/**
 * Renders the Apple SF Symbols used by the keyboard chrome and the clipboard
 * picker from their original SVG path data stored in `assets/sf_symbols/`.
 *
 * The exported symbols use only absolute `M`, `L`, `Q` and `Z` commands with a
 * `scale(1,-1) translate(0,-height)` group transform, so a small local parser
 * is enough and no third-party icon library or hand-authored glyph is needed.
 */
object SfSymbols {

    private class Symbol(val path: Path, val width: Float, val height: Float)

    private val cache = HashMap<String, Symbol?>()

    private val widthRegex = Regex("width='([0-9.]+)px'")
    private val heightRegex = Regex("height='([0-9.]+)px'")
    private val dataRegex = Regex("d='(.*?)'", RegexOption.DOT_MATCHES_ALL)

    /**
     * Draws [name] centered at ([centerX], [centerY]) inside the given pixel
     * box, preserving the symbol's aspect ratio. Returns false when the asset
     * cannot be loaded.
     */
    fun draw(
        canvas: Canvas,
        context: Context,
        name: String,
        centerX: Float,
        centerY: Float,
        maxWidthPx: Float,
        maxHeightPx: Float,
        color: Int,
        alpha: Int,
        paint: Paint,
    ): Boolean {
        val symbol = load(context, name) ?: return false
        if (symbol.width <= 0f || symbol.height <= 0f) return false
        val scale = min(maxWidthPx / symbol.width, maxHeightPx / symbol.height)
        if (scale <= 0f) return false

        val oldStyle = paint.style
        val oldStrokeWidth = paint.strokeWidth
        val oldCap = paint.strokeCap
        val oldJoin = paint.strokeJoin
        val oldColor = paint.color
        val oldAlpha = paint.alpha
        paint.style = Paint.Style.FILL_AND_STROKE
        paint.strokeWidth = 1f
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.MITER
        paint.color = color
        paint.alpha = alpha

        val save = canvas.save()
        // The SVG group flips Y and translates by the viewport height.
        canvas.translate(
            centerX - symbol.width * scale / 2f,
            centerY + symbol.height * scale / 2f,
        )
        canvas.scale(scale, -scale)
        canvas.drawPath(symbol.path, paint)
        canvas.restoreToCount(save)

        paint.style = oldStyle
        paint.strokeWidth = oldStrokeWidth
        paint.strokeCap = oldCap
        paint.strokeJoin = oldJoin
        paint.color = oldColor
        paint.alpha = oldAlpha
        return true
    }

    private fun load(context: Context, name: String): Symbol? {
        if (cache.containsKey(name)) return cache[name]
        val text = runCatching {
            context.assets.open("sf_symbols/$name.svg").bufferedReader().use { it.readText() }
        }.getOrNull()
        val symbol = if (text == null) {
            null
        } else {
            val width = widthRegex.find(text)?.groupValues?.get(1)?.toFloatOrNull()
            val height = heightRegex.find(text)?.groupValues?.get(1)?.toFloatOrNull()
            val data = dataRegex.find(text)?.groupValues?.get(1)
            if (width == null || height == null || data == null) {
                null
            } else {
                runCatching { Symbol(parsePathData(data), width, height) }.getOrNull()
            }
        }
        cache[name] = symbol
        return symbol
    }

    /** Parses absolute SVG `M`/`L`/`Q`/`Z` path data (the export's full grammar). */
    internal fun parsePathData(data: String): Path {
        val tokens = Regex("[MLQZ]|-?(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)")
            .findAll(data)
            .map { it.value }
            .toList()
        val path = Path()
        var index = 0
        var command = ' '
        fun nextFloat(): Float = tokens[index++].toFloat()
        while (index < tokens.size) {
            val token = tokens[index]
            if (token.length == 1 && token[0] in "MLQZ") {
                command = token[0]
                index++
                if (command == 'Z') {
                    path.close()
                    continue
                }
            }
            when (command) {
                'M' -> {
                    path.moveTo(nextFloat(), nextFloat())
                    // Subsequent coordinate pairs after M are implicit line-tos.
                    command = 'L'
                }
                'L' -> path.lineTo(nextFloat(), nextFloat())
                'Q' -> path.quadTo(nextFloat(), nextFloat(), nextFloat(), nextFloat())
                'Z' -> path.close()
                else -> index++
            }
        }
        return path
    }
}
