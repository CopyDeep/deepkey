package com.copydeep.deepkey.keyboard.popup

import com.copydeep.deepkey.keyboard.KeyRect
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.core.DelayedTimer
import com.copydeep.deepkey.keyboard.core.FeedbackEvent
import com.copydeep.deepkey.keyboard.tuning.KeyboardStrings
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning
import com.copydeep.deepkey.keyboard.tuning.ResolvedCancelThresholds

/**
 * Long-press state for the globe key. A press held for the standard long-press
 * delay opens a five-row menu (Emoji, Keyboard Settings, One-Handed, Keyboards, Hide) with Hide selected by default; the
 * finger can slide between rows before lifting.
 */
internal class LanguageMenuController(
    private val view: KeyboardView,
    private val tuning: KeyboardTuning,
    private val isKeyStillPressed: (pointerId: Int, key: KeyRect) -> Boolean,
    private val canOpen: () -> Boolean,
    private val onOpened: (pointerId: Int) -> Unit,
) {

    companion object {
        const val EMOJI = 0
        const val SETTINGS = 1
        const val ONE_HANDED = 2
        const val KEYBOARDS = 3
        const val HIDE = 4
    }

    private var popup: LanguageMenuPopup? = null

    private var pointerId = -1
    val activePointerId: Int
        get() = pointerId
    private var key: KeyRect? = null
    private var downX = 0f
    private var downY = 0f
    private var cancelThresholds = ResolvedCancelThresholds()
    private val longPressTimer = DelayedTimer(view.handler)

    var isActive = false
        private set

    private var selected = HIDE

    fun start(pointerId: Int, key: KeyRect, x: Float, y: Float) {
        cancel()
        this.pointerId = pointerId
        this.key = key
        downX = x
        downY = y
        longPressTimer.schedule(tuning.gestures.longPressMs) {
            val pendingKey = this.key ?: return@schedule
            val currentKey = view.geometry.keyRects.firstOrNull { it.key.id == pendingKey.key.id }
                ?: return@schedule
            if (!isKeyStillPressed(pointerId, currentKey)) return@schedule
            if (!canOpen()) return@schedule
            val liveMetrics = view.metrics
            val labels = KeyboardStrings.globeMenuLabels(view.inputMode.isChinese)
            val menuPopup = popup ?: LanguageMenuPopup(view).also { popup = it }
            menuPopup.show(
                currentKey.rect,
                liveMetrics,
                view.theme,
                labels,
                HIDE,
            )
            if (view.isAttachedToWindow && !menuPopup.isShowing) {
                cancel()
                return@schedule
            }
            this.key = currentKey
            isActive = true
            selected = HIDE
            cancelThresholds = tuning.gestures.languageMenuCancel.resolve(
                landscape = liveMetrics.isLandscape,
                keyWidthPx = currentKey.rect.width(),
                keyHeightPx = currentKey.rect.height(),
                visualPtPx = liveMetrics.appearance.visualPtPx,
                contentWidthPx = liveMetrics.contentWidthPx,
            )
            onOpened(pointerId)
            view.feedback(FeedbackEvent.LONG_PRESS_OPEN)
        }
    }

    /**
     * Returns true while the menu owns the pointer. Before the menu appears,
     * moving beyond `moveSlopPt` cancels the pending long press and leaves the
     * normal key-slide behaviour alone.
     */
    fun move(pointerId: Int, x: Float, y: Float): Boolean {
        if (pointerId != this.pointerId) return false
        if (!isActive) {
            val slop = view.moveSlopPx
            val dx = x - downX
            val dy = y - downY
            if (dx * dx + dy * dy >= slop * slop) {
                longPressTimer.cancel()
            }
            return false
        }
        val menuRight = popup?.menuRightPx ?: Float.POSITIVE_INFINITY
        if (cancelThresholds.isExceeded(overflowRight = x - menuRight)) {
            cancel()
            return true
        }
        val index = popup?.indexAt(y) ?: -1
        if (index in EMOJI..HIDE) {
            if (index != selected) {
                selected = index
                popup?.updateSelection(index)
                view.feedback(FeedbackEvent.SELECTION_TICK)
            }
        }
        return true
    }

    /** Returns true when the release was consumed by the menu. */
    fun up(pointerId: Int): Boolean {
        if (pointerId != this.pointerId) return false
        val wasActive = isActive
        val choice = selected
        cancel()
        if (!wasActive) return false
        when (choice) {
            EMOJI -> view.listener?.onEmojiMenuSelected()
            SETTINGS -> view.listener?.onKeyboardSettingsMenuSelected()
            ONE_HANDED -> view.listener?.onOneHandedMenuSelected()
            KEYBOARDS -> view.listener?.onKeyboardMenuSelected()
            HIDE -> view.listener?.onHideKeyboardMenuSelected()
        }
        return true
    }

    fun cancel() {
        longPressTimer.cancel()
        popup?.dismiss()
        pointerId = -1
        key = null
        isActive = false
        selected = HIDE
        cancelThresholds = ResolvedCancelThresholds()
    }
}
