package com.copydeep.deepkey.packs.zht9

import com.copydeep.deepkey.keyboard.kit.CrossPopupCells
import com.copydeep.deepkey.keyboard.kit.CrossPopupSelection
import com.copydeep.deepkey.keyboard.kit.CrossPopupState
import com.copydeep.deepkey.keyboard.kit.FlickBubbleState
import com.copydeep.deepkey.keyboard.kit.FlickGridController
import com.copydeep.deepkey.keyboard.kit.GridRect
import com.copydeep.deepkey.keyboard.tuning.GestureTuning

/** Pure-Kotlin axis-aligned bounds used by [T9GestureController] and cross-popup geometry. */
typealias T9Rect = GridRect

/** Selection target inside an open T9 cross / inverted-T long-press popup. */
typealias T9CrossPopupSelection = CrossPopupSelection

/** Resolved rectangles for the center cell and valid arms of a T9 cross / inverted-T popup. */
typealias T9CrossPopupCells = CrossPopupCells

/** Snapshot of an open T9 cross / inverted-T long-press popup for rendering. */
typealias T9CrossPopupState = CrossPopupState

/** Snapshot of an active 4-way T9 flick pointed bubble for rendering. */
typealias T9FlickBubbleState = FlickBubbleState

/**
 * T9 binding over the host's reusable [FlickGridController] backed by [T9FlickSpec].
 */
class T9GestureController(
    host: Host,
    longPressMs: Long = GestureTuning().longPressMs,
) : FlickGridController(
    host = host,
    spec = T9FlickSpec,
    longPressMs = longPressMs,
) {
    interface Host : FlickGridController.Host
}
