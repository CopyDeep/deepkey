package com.copydeep.deepkey.ime.chinese

/**
 * Spatial touch metadata captured for one QWERTY Chinese letter keystroke.
 *
 * [secondaryChar] is the physically closest adjacent ASCII letter key (`a`–`z`)
 * when the touch landed within neighbor range, and [edgeBias] in `0f..1f`
 * measures how close the touch was to that neighbor's boundary (`0f` = key
 * center or no neighbor, `1f` = midpoint boundary between primary and neighbor).
 */
data class PinyinTapHint(
    val primaryChar: Char,
    val secondaryChar: Char? = null,
    val edgeBias: Float = 0f,
)
