package com.copydeep.deepkey.keyboard.theme

import android.graphics.Typeface

/**
 * The keyboard's typeface entry point. Text uses the device's system
 * sans-serif family, so the APK does not bundle any font files. The system
 * family also supplies the CJK fallback and Emoji, which keeps mixed labels
 * within one platform font stack.
 */
internal object SystemTypefaces {

    val regular: Typeface = Typeface.SANS_SERIF

    /** Function-key labels use a slightly heavier weight than character keys. */
    val functionLabel: Typeface = Typeface.create(Typeface.SANS_SERIF, 425, false)

    /** Candidate strip and panel text share the same weight as function-key labels. */
    val candidate: Typeface = functionLabel

    /** Kaomoji key cap (`^_^`) is drawn smaller; a slight weight bump keeps its strokes crisp. */
    val kaomoji: Typeface = Typeface.create(Typeface.SANS_SERIF, 450, false)

    val medium: Typeface = Typeface.create(Typeface.SANS_SERIF, 500, false)
}
