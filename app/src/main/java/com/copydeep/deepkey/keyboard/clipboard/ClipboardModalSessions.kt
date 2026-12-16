package com.copydeep.deepkey.keyboard.clipboard

import android.view.MotionEvent
import com.copydeep.deepkey.ime.clipboard.ClipboardTab
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.core.FeedbackEvent
import com.copydeep.deepkey.keyboard.core.FlingScroller
import com.copydeep.deepkey.keyboard.tuning.KeyboardStrings
import kotlin.math.abs

/** Destructive clipboard action awaiting user confirmation. */
internal sealed interface ClipboardConfirm {
    data class DeleteItem(val tab: ClipboardTab, val text: String) : ClipboardConfirm
    data class ClearTab(val tab: ClipboardTab) : ClipboardConfirm
}

/**
 * Inline bottom-bar confirmation session for deleting a single clipboard card
 * or clearing an entire tab (`Cancel | prompt | Confirm`).
 */
internal class ClipboardConfirmSession(private val view: KeyboardView) {

    var pending: ClipboardConfirm? = null
        private set

    var pressedButton: Int = -1
        private set

    val isActive: Boolean get() = pending != null

    private var pointerId = -1
    private var downButton = -1

    fun open(confirm: ClipboardConfirm) {
        pending = confirm
        pressedButton = -1
        downButton = -1
        pointerId = -1
        view.invalidate()
    }

    fun dismiss() {
        pending = null
        pressedButton = -1
        downButton = -1
        pointerId = -1
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        val confirm = pending ?: return true
        val currentLayout = view.clipboardPageLayout ?: run {
            dismiss()
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (pointerId >= 0) return true
                val idx = event.actionIndex
                val hit = currentLayout.confirmBarButtonAt(event.getX(idx), event.getY(idx))
                if (hit >= 0) {
                    pointerId = event.getPointerId(idx)
                    downButton = hit
                    pressedButton = hit
                    view.feedback(FeedbackEvent.HAPTIC_TAP)
                    view.invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (pointerId < 0 || downButton < 0 || pressedButton < 0) return true
                val idx = event.findPointerIndex(pointerId)
                if (idx < 0) return true
                // Sliding off Cancel/Confirm permanently cancels that press.
                if (currentLayout.confirmBarButtonAt(event.getX(idx), event.getY(idx)) != downButton) {
                    pressedButton = -1
                    view.invalidate()
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP,
            -> {
                if (pointerId < 0 || event.getPointerId(event.actionIndex) != pointerId) return true
                val idx = event.findPointerIndex(pointerId)
                val x = if (idx >= 0) event.getX(idx) else -1f
                val y = if (idx >= 0) event.getY(idx) else -1f
                val committed = if (pressedButton >= 0 &&
                    pressedButton == downButton &&
                    currentLayout.confirmBarButtonAt(x, y) == downButton
                ) {
                    downButton
                } else {
                    -1
                }
                resetTouch()
                when (committed) {
                    ClipboardPageLayout.CONFIRM_BUTTON_CANCEL -> dismiss()
                    ClipboardPageLayout.CONFIRM_BUTTON_CONFIRM -> {
                        dismiss()
                        when (confirm) {
                            is ClipboardConfirm.DeleteItem ->
                                view.listener?.onClipboardDelete(confirm.tab, confirm.text)
                            is ClipboardConfirm.ClearTab ->
                                view.listener?.onClipboardClear(confirm.tab)
                        }
                    }
                }
                view.invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                resetTouch()
                view.invalidate()
            }
        }
        return true
    }

    private fun resetTouch() {
        pointerId = -1
        downButton = -1
        pressedButton = -1
    }
}

/**
 * Full-text read-only viewer session for inspecting long clipboard entries with
 * vertical inertial scrolling, bottom-left return, and bottom-right send/paste.
 */
internal class ClipboardViewerSession(private val view: KeyboardView) {

    var viewingText: String? = null
        private set

    var scrollPx: Float = 0f
        private set

    var returnPressed: Boolean = false
        private set

    var pastePressed: Boolean = false
        private set

    val isOpen: Boolean get() = viewingText != null

    private var pointerId = -1
    private var downY = 0f
    private var startedOnReturn = false
    private var startedOnPaste = false
    private var isScrolling = false

    private val fling = FlingScroller(
        view = view,
        handler = view.handler,
        axis = FlingScroller.Axis.VERTICAL,
        fallbackFrameMs = view.tuning.animation.flingFrameMs,
        gestures = view.tuning.gestures,
        onScrollUpdate = { scroll ->
            scrollPx = scroll
            view.invalidate()
        },
    )

    fun open(text: String) {
        fling.reset()
        viewingText = text
        scrollPx = 0f
        returnPressed = false
        pastePressed = false
        resetTouch()
        view.invalidate()
    }

    fun close() {
        if (viewingText == null) return
        cancel()
        view.invalidate()
    }

    fun cancel() {
        fling.reset()
        viewingText = null
        scrollPx = 0f
        returnPressed = false
        pastePressed = false
        resetTouch()
    }

    fun onMetricsChanged() {
        if (viewingText == null) return
        fling.reset()
        scrollPx = scrollPx.coerceIn(0f, currentMaxScroll())
        returnPressed = false
        pastePressed = false
        resetTouch()
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        val metrics = view.metrics.emojiPage
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (pointerId >= 0) return true
                fling.stop()
                val idx = event.actionIndex
                pointerId = event.getPointerId(idx)
                val x = event.getX(idx)
                downY = event.getY(idx)
                startedOnReturn = metrics.hitReturnControl(x, downY)
                startedOnPaste = !startedOnReturn && metrics.hitClearControl(x, downY)
                returnPressed = startedOnReturn
                pastePressed = startedOnPaste
                isScrolling = false
                if (startedOnReturn || startedOnPaste) {
                    view.feedback(FeedbackEvent.HAPTIC_TAP)
                } else {
                    fling.startTracking(event)
                }
                view.invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(pointerId)
                if (idx < 0) return true
                val x = event.getX(idx)
                val y = event.getY(idx)
                if (startedOnReturn) {
                    if (returnPressed && !metrics.hitReturnControl(x, y)) {
                        returnPressed = false
                        view.invalidate()
                    }
                    return true
                }
                if (startedOnPaste) {
                    if (pastePressed && !metrics.hitClearControl(x, y)) {
                        pastePressed = false
                        view.invalidate()
                    }
                    return true
                }
                fling.addMovement(event)
                val dy = y - downY
                val slop = view.moveSlopPx
                if (!isScrolling && abs(dy) >= slop) {
                    isScrolling = true
                    fling.beginDrag(
                        currentScrollPx = scrollPx,
                        downCoordPx = downY,
                        currentCoordPx = y,
                        slopPx = slop,
                        maxScrollPx = currentMaxScroll(),
                        viewportSpanPx = viewerViewportHeightPx(),
                    )
                }
                if (isScrolling) {
                    val next = fling.dragTo(
                        coordPx = y,
                        maxScrollPx = currentMaxScroll(),
                        viewportSpanPx = viewerViewportHeightPx(),
                    )
                    if (next != scrollPx) {
                        scrollPx = next
                        view.invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP,
            -> {
                if (event.getPointerId(event.actionIndex) != pointerId) return true
                val idx = event.findPointerIndex(pointerId)
                val id = pointerId
                val x = if (idx >= 0) event.getX(idx) else -1f
                val y = if (idx >= 0) event.getY(idx) else -1f
                val wasReturn = startedOnReturn
                val wasReturnPressed = returnPressed
                val wasPaste = startedOnPaste
                val wasPastePressed = pastePressed
                val wasScrolling = isScrolling
                if (!wasReturn && !wasPaste) fling.addMovement(event)
                val velocity = if (!wasReturn && !wasPaste) fling.dominantAxisVelocity(id) else 0f
                resetTouch()
                returnPressed = false
                pastePressed = false
                fling.recycleTracker()

                if (wasReturn) {
                    if (wasReturnPressed && metrics.hitReturnControl(x, y)) {
                        close()
                    } else {
                        fling.springBackIfOverscrolled(scrollPx, currentMaxScroll())
                    }
                } else if (wasPaste) {
                    if (wasPastePressed && metrics.hitClearControl(x, y)) {
                        viewingText?.let { view.listener?.onClipboardEntry(it) }
                    }
                    fling.springBackIfOverscrolled(scrollPx, currentMaxScroll())
                } else if (wasScrolling) {
                    fling.endDrag(
                        currentScrollPx = scrollPx,
                        velocityPxPerSec = velocity,
                        maxScrollPx = currentMaxScroll(),
                        viewportSpanPx = viewerViewportHeightPx(),
                    )
                } else {
                    fling.springBackIfOverscrolled(scrollPx, currentMaxScroll())
                }
                view.invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                fling.reset()
                scrollPx = scrollPx.coerceIn(0f, currentMaxScroll())
                resetTouch()
                returnPressed = false
                pastePressed = false
                view.invalidate()
            }
        }
        return true
    }

    private fun resetTouch() {
        pointerId = -1
        startedOnReturn = false
        startedOnPaste = false
        isScrolling = false
    }

    private fun currentMaxScroll(): Float {
        val text = viewingText ?: return 0f
        val currentLayout = view.clipboardPageLayout ?: return 0f
        return view.clipboardViewerMaxScrollPx(text, currentLayout)
    }

    private fun viewerViewportHeightPx(): Float {
        val bounds = view.clipboardPageLayout?.viewerCardBounds() ?: return 0f
        return (bounds.bottom - bounds.top).coerceAtLeast(0f)
    }
}

/**
 * Horizontal capsule context menu session for long-pressed clipboard cards.
 * Opens with zero default selection, supports hold-and-slide selection, and
 * latches open on in-place lift for tap selection or outside-tap dismissal.
 */
internal class ClipboardMenuSession(
    private val view: KeyboardView,
    private val onReleaseHoldPointer: () -> Unit,
    private val onAction: (ClipboardMenuAction, ClipboardTab, String) -> Unit,
) {
    private var popup: ClipboardMenuPopup? = null
    private var tab = ClipboardTab.RECENT
    private var text = ""
    private var items: List<ClipboardMenuItem> = emptyList()
    private var selectedIndex = -1
    private var holdPointerId = -1
    private var enteredDuringHold = false
    private var tapPointerId = -1

    var isOpen: Boolean = false
        private set

    fun open(tab: ClipboardTab, index: Int, pointerId: Int): Boolean {
        val currentLayout = view.clipboardPageLayout ?: return false
        val tabItems = currentLayout.itemsFor(tab)
        val itemText = tabItems.getOrNull(index) ?: return false
        val bounds = currentLayout.cellBounds(tab, index) ?: return false
        val chinese = view.inputMode.isChinese
        val actions = when (tab) {
            ClipboardTab.RECENT -> listOf(
                ClipboardMenuItem(ClipboardMenuAction.VIEW, KeyboardStrings.clipboardMenuView(chinese)),
                ClipboardMenuItem(ClipboardMenuAction.FAVORITE, KeyboardStrings.clipboardMenuFavorite(chinese)),
                ClipboardMenuItem(
                    ClipboardMenuAction.DELETE,
                    KeyboardStrings.clipboardMenuDelete(chinese),
                    destructive = true,
                ),
            )
            ClipboardTab.FAVORITES -> listOf(
                ClipboardMenuItem(ClipboardMenuAction.VIEW, KeyboardStrings.clipboardMenuView(chinese)),
                ClipboardMenuItem(
                    ClipboardMenuAction.MOVE_PREV,
                    KeyboardStrings.clipboardMenuMovePrev(chinese),
                    enabled = index > 0,
                ),
                ClipboardMenuItem(
                    ClipboardMenuAction.MOVE_NEXT,
                    KeyboardStrings.clipboardMenuMoveNext(chinese),
                    enabled = index < tabItems.lastIndex,
                ),
                ClipboardMenuItem(
                    ClipboardMenuAction.DELETE,
                    KeyboardStrings.clipboardMenuDelete(chinese),
                    destructive = true,
                ),
            )
        }
        val menuPopup = popup ?: ClipboardMenuPopup(view).also { popup = it }
        menuPopup.show(
            cardBounds = bounds,
            row = currentLayout.rowOf(index),
            metrics = view.metrics,
            theme = view.theme,
            items = actions,
            areaLeftPx = currentLayout.cardsLeftPx,
            areaRightPx = currentLayout.cardsRightPx,
        )
        if (view.isAttachedToWindow && !menuPopup.isShowing) {
            dismiss()
            return false
        }
        isOpen = true
        this.tab = tab
        this.text = itemText
        this.items = actions
        selectedIndex = -1
        holdPointerId = pointerId
        enteredDuringHold = false
        tapPointerId = -1
        view.feedback(FeedbackEvent.LONG_PRESS_OPEN)
        view.invalidate()
        return true
    }

    fun dismiss() {
        popup?.dismiss()
        isOpen = false
        items = emptyList()
        selectedIndex = -1
        holdPointerId = -1
        enteredDuringHold = false
        tapPointerId = -1
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        val currentPopup = popup ?: run {
            dismiss()
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val idx = event.actionIndex
                val id = event.getPointerId(idx)
                val hit = enabledIndexAt(currentPopup, event.getX(idx), event.getY(idx))
                if (hit >= 0) {
                    tapPointerId = id
                    selectedIndex = hit
                    currentPopup.updateSelection(hit)
                    view.feedback(FeedbackEvent.HAPTIC_TAP)
                } else {
                    dismiss()
                    view.invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val activeId = if (holdPointerId >= 0) holdPointerId else tapPointerId
                if (activeId < 0) return true
                val idx = event.findPointerIndex(activeId)
                if (idx < 0) return true
                val hit = enabledIndexAt(currentPopup, event.getX(idx), event.getY(idx))
                if (holdPointerId >= 0 && hit >= 0) {
                    enteredDuringHold = true
                }
                if (hit != selectedIndex) {
                    selectedIndex = hit
                    currentPopup.updateSelection(hit)
                    if (hit >= 0) view.feedback(FeedbackEvent.SELECTION_TICK)
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP,
            -> {
                val liftedId = event.getPointerId(event.actionIndex)
                if (liftedId == holdPointerId) {
                    val selected = selectedIndex
                    val entered = enteredDuringHold
                    holdPointerId = -1
                    onReleaseHoldPointer()
                    if (selected in items.indices && items[selected].enabled) {
                        val action = items[selected].action
                        val targetTab = tab
                        val targetText = text
                        dismiss()
                        onAction(action, targetTab, targetText)
                    } else if (entered) {
                        // Slid into menu and slid back out to cancel.
                        dismiss()
                    } else {
                        // Released in place: keep menu latched open with no selection.
                        selectedIndex = -1
                        currentPopup.updateSelection(-1)
                    }
                    view.invalidate()
                } else if (liftedId == tapPointerId) {
                    val action = items.getOrNull(selectedIndex)?.takeIf { it.enabled }?.action
                    val targetTab = tab
                    val targetText = text
                    tapPointerId = -1
                    dismiss()
                    if (action != null) onAction(action, targetTab, targetText)
                    view.invalidate()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                dismiss()
                onReleaseHoldPointer()
                view.invalidate()
            }
        }
        return true
    }

    fun containsForTest(x: Float, y: Float): Boolean = popup?.contains(x, y) == true

    fun indexAtForTest(x: Float, y: Float): Int = popup?.indexAt(x, y) ?: -1

    private fun enabledIndexAt(popup: ClipboardMenuPopup, x: Float, y: Float): Int {
        val index = popup.indexAt(x, y)
        return if (index in items.indices && items[index].enabled) index else -1
    }
}
