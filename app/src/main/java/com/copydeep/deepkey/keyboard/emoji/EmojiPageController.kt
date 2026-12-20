package com.copydeep.deepkey.keyboard.emoji

import android.view.MotionEvent
import com.copydeep.deepkey.ime.emoji.EmojiCategory
import com.copydeep.deepkey.ime.emoji.EmojiSearch
import com.copydeep.deepkey.ime.emoji.EmojiSearchEntry
import com.copydeep.deepkey.ime.emoji.EmojiSection
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.core.DelayedTapFeedback
import com.copydeep.deepkey.keyboard.core.FeedbackEvent
import com.copydeep.deepkey.keyboard.core.FlingScroller
import com.copydeep.deepkey.keyboard.gesture.DeleteRepeatController
import com.copydeep.deepkey.keyboard.tuning.KeyboardStrings
import kotlin.math.abs

/**
 * Touch and scroll state for the continuous-scroll emoji picker:
 *  - Smooth column-major horizontal scrolling with inertia ([FlingScroller])
 *    and rubber-band overscroll bounce at both ends.
 *  - Nine bottom category icons supporting both tap-to-jump and press-and-drag
 *    scrubbing across categories.
 *  - Symmetric left Return and right Delete (with two-phase repeat) controls.
 *  - Vertical drags never scroll the grid; they only cancel a pending tap.
 */
internal class EmojiPageController(private val view: KeyboardView) {

    private enum class Control { RETURN, DELETE }

    var scrollPx = 0f
        private set

    var pressedHit: EmojiHit? = null
        private set

    var isSearchActive = false
        private set

    var searchQuery = ""
        private set

    var searchLayout: EmojiPageLayout? = null
        private set

    var pressedSearchKey = -1
        private set

    private var searchEntries: List<EmojiSearchEntry> = emptyList()
    private var longPressRunnable: Runnable? = null
    private var tonePopup: EmojiTonePopup? = null
    private var searchFieldPressed = false
    private var savedScrollPx = 0f
    private var savedCategoryOverride: EmojiCategory? = null

    private var pointerId = -1
    private var downX = 0f
    private var downY = 0f
    private var isDragging = false
    private var verticalDrag = false
    private var startedOnControl = false
    private var pressedControl: Control? = null
    private var isCategoryDragging = false
    private var activeCategoryOverride: EmojiCategory? = null
    private var scrubCategoryIndex = -1

    val isReturnPressed: Boolean get() = pressedControl == Control.RETURN
    val isDeletePressed: Boolean get() = pressedControl == Control.DELETE

    private val tapFeedback = DelayedTapFeedback(
        handler = view.handler,
        delayMs = view.tuning.gestures.fullPagePressFeedbackDelayMs,
        onTrigger = { view.feedback(FeedbackEvent.HAPTIC_TAP) },
    )
    private var enteredWhileEmpty = false
    private var pendingRestore: EmojiPageSnapshot? = null

    private val deleteRepeat = DeleteRepeatController(
        view.createDeleteRepeatHost(FeedbackEvent.HAPTIC_TAP),
        view.tuning.deleteRepeat,
    )

    private val fling = FlingScroller(
        view = view,
        handler = view.handler,
        axis = FlingScroller.Axis.HORIZONTAL,
        fallbackFrameMs = view.tuning.animation.flingFrameMs,
        gestures = view.tuning.gestures,
        onScrollUpdate = { next ->
            scrollPx = next
            activeCategoryOverride = null
            if (!isSearchActive) view.onEmojiActiveCategoryUpdated(activeCategory())
            view.invalidate()
        },
    )

    private val layout: EmojiPageLayout?
        get() = if (isSearchActive) searchLayout else view.emojiPageLayout

    /** Position preserved across orientation changes. */
    internal data class EmojiPageSnapshot(
        val category: EmojiCategory,
        val firstIndex: Int,
    )

    fun activeCategory(): EmojiCategory =
        activeCategoryOverride ?: layout?.activeCategory(scrollPx) ?: EmojiCategory.HISTORY

    fun isViewingHistory(): Boolean = activeCategory() == EmojiCategory.HISTORY

    fun resetForEntry() {
        cancel()
        isSearchActive = false
        searchQuery = ""
        searchLayout = null
        savedScrollPx = 0f
        savedCategoryOverride = null
        pendingRestore = null
        val currentLayout = layout
        val hasCatalog = currentLayout?.hasCatalogEmoji == true
        enteredWhileEmpty = !hasCatalog
        scrollPx = currentLayout?.defaultScrollPx() ?: 0f
        activeCategoryOverride = null
        pressedHit = null
    }

    fun setSearchEntries(entries: List<EmojiSearchEntry>) {
        searchEntries = entries
        if (isSearchActive) rebuildSearchLayout(resetScroll = false)
    }

    fun enterSearch() {
        if (isSearchActive) return
        savedScrollPx = scrollPx
        savedCategoryOverride = activeCategoryOverride
        isSearchActive = true
        searchQuery = ""
        pressedSearchKey = -1
        searchFieldPressed = false
        pressedHit = null
        scrollPx = 0f
        activeCategoryOverride = null
        fling.reset()
        rebuildSearchLayout(resetScroll = true)
        view.invalidate()
    }

    fun exitSearch() {
        if (!isSearchActive) return
        cancel()
        isSearchActive = false
        searchQuery = ""
        searchLayout = null
        pressedSearchKey = -1
        searchFieldPressed = false
        scrollPx = savedScrollPx.coerceIn(0f, view.emojiPageLayout?.maxScrollPx ?: 0f)
        activeCategoryOverride = savedCategoryOverride
        savedCategoryOverride = null
        view.invalidate()
    }

    private fun rebuildSearchLayout(resetScroll: Boolean) {
        val geometry = EmojiSearchLayout.compute(view.metrics.emojiPage)
        val results = EmojiSearch.search(searchEntries, searchQuery)
        searchLayout = if (results.isEmpty()) {
            EmojiPageLayout(
                catalogSections = emptyList(),
                metrics = geometry.resultsMetrics,
                includeHistory = false,
            )
        } else {
            EmojiPageLayout(
                catalogSections = listOf(EmojiSection(EmojiCategory.SMILEYS_PEOPLE, results)),
                metrics = geometry.resultsMetrics,
                includeHistory = false,
            )
        }
        if (resetScroll) {
            scrollPx = 0f
        } else {
            scrollPx = scrollPx.coerceIn(0f, searchLayout?.maxScrollPx ?: 0f)
        }
    }

    private fun applySearchKey(key: EmojiSearchKey) {
        if (key.delete) {
            if (searchQuery.isNotEmpty()) searchQuery = searchQuery.dropLast(1)
        } else if (key.text.isNotEmpty() && searchQuery.length < MAX_SEARCH_QUERY_CHARS) {
            searchQuery += key.text
        } else {
            return
        }
        rebuildSearchLayout(resetScroll = true)
        view.invalidate()
    }

    private companion object {
        const val MAX_SEARCH_QUERY_CHARS = 32
    }

    internal fun snapshot(): EmojiPageSnapshot {
        val currentLayout = layout
            ?: return EmojiPageSnapshot(EmojiCategory.SMILEYS_PEOPLE, 0)
        val (category, index) = currentLayout.visibleAnchor(scrollPx)
        return EmojiPageSnapshot(category = category, firstIndex = index)
    }

    internal fun restore(snapshot: EmojiPageSnapshot) {
        cancel()
        val currentLayout = layout
        if (currentLayout == null) {
            pendingRestore = snapshot
            return
        }
        if (snapshot.category != EmojiCategory.HISTORY && !currentLayout.hasCatalogEmoji) {
            pendingRestore = snapshot
            enteredWhileEmpty = true
            scrollPx = 0f
            activeCategoryOverride = null
            return
        }
        pendingRestore = null
        enteredWhileEmpty = false
        applyCategoryScroll(
            currentLayout = currentLayout,
            targetScrollPx = currentLayout.scrollForPosition(snapshot.category, snapshot.firstIndex),
            category = snapshot.category,
        )
    }

    /** Keeps the same logical emoji anchor when layout metrics or catalog change. */
    fun onLayoutChanged(previousAnchor: Pair<EmojiCategory, Int>) {
        if (isSearchActive) {
            rebuildSearchLayout(resetScroll = false)
            return
        }
        val currentLayout = layout
        val hasCatalog = currentLayout?.hasCatalogEmoji == true
        cancel()
        if (currentLayout == null) {
            scrollPx = 0f
            activeCategoryOverride = null
            return
        }
        val restoreTarget = pendingRestore
        if (restoreTarget != null && (hasCatalog || restoreTarget.category == EmojiCategory.HISTORY)) {
            pendingRestore = null
            enteredWhileEmpty = false
            applyCategoryScroll(
                currentLayout = currentLayout,
                targetScrollPx = currentLayout.scrollForPosition(restoreTarget.category, restoreTarget.firstIndex),
                category = restoreTarget.category,
            )
            return
        }
        if (enteredWhileEmpty && hasCatalog) {
            enteredWhileEmpty = false
            scrollPx = currentLayout.defaultScrollPx()
            activeCategoryOverride = null
            return
        }
        scrollPx = currentLayout.scrollForPosition(previousAnchor.first, previousAnchor.second)
        activeCategoryOverride = null
    }

    fun emptyHistoryLabel(chinese: Boolean): String =
        KeyboardStrings.emojiRecentEmpty(chinese)

    fun currentAnchor(): Pair<EmojiCategory, Int> =
        layout?.visibleAnchor(scrollPx) ?: (EmojiCategory.SMILEYS_PEOPLE to 0)

    fun cancel(notifyDeleteEnded: Boolean = true) {
        cancelToneLongPress()
        tonePopup?.dismiss()
        tonePopup = null
        tapFeedback.cancel()
        fling.reset()
        deleteRepeat.cancel(notifyEnded = notifyDeleteEnded)
        pointerId = -1
        startedOnControl = false
        pressedControl = null
        pressedHit = null
        isDragging = false
        verticalDrag = false
        isCategoryDragging = false
        scrubCategoryIndex = -1
        searchFieldPressed = false
        pressedSearchKey = -1
        val maxScroll = layout?.maxScrollPx ?: 0f
        scrollPx = scrollPx.coerceIn(0f, maxScroll)
        view.invalidate()
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> handleDown(event)
            MotionEvent.ACTION_POINTER_DOWN -> Unit // one finger owns the page
            MotionEvent.ACTION_MOVE -> handleMove(event)
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP,
            -> if (event.getPointerId(event.actionIndex) == pointerId) {
                handleUp(event)
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }

    private fun handleDown(event: MotionEvent) {
        if (tonePopup?.isShowing == true) {
            tonePopup?.dismiss()
            return
        }
        if (pointerId >= 0) return
        fling.stop()
        val index = event.actionIndex
        val id = event.getPointerId(index)
        val x = event.getX(index)
        val y = event.getY(index)
        pointerId = id
        downX = x
        downY = y
        verticalDrag = false
        isDragging = false
        isCategoryDragging = false
        startedOnControl = false
        pressedHit = null
        pressedControl = null
        scrubCategoryIndex = -1

        val searchGeometry = EmojiSearchLayout.compute(view.metrics.emojiPage)
        if (isSearchActive) {
            if (searchGeometry.searchFieldRect.contains(x, y)) {
                searchFieldPressed = true
                fling.recycleTracker()
                view.invalidate()
                return
            }
            val keyIndex = searchGeometry.letterKeys.indexOfFirst { it.rect.contains(x, y) }
            if (keyIndex >= 0) {
                pressedSearchKey = keyIndex
                view.feedback(FeedbackEvent.HAPTIC_TAP)
                fling.recycleTracker()
                view.invalidate()
                return
            }
        } else if (searchGeometry.searchFieldRect.contains(x, y)) {
            searchFieldPressed = true
            fling.recycleTracker()
            view.invalidate()
            return
        }

        val pageMetrics = view.metrics.emojiPage
        if (!isSearchActive) {
            val control = controlAt(x, y)
            if (control != null) {
                startedOnControl = true
                pressedControl = control
                view.feedback(FeedbackEvent.HAPTIC_TAP)
                if (control == Control.DELETE) deleteRepeat.start(id)
                fling.recycleTracker()
                view.invalidate()
                return
            }

            val currentLayout = layout
            val categoryCount = currentLayout?.categories?.size ?: 0
            val categoryIndex = pageMetrics.categoryIndexAt(x, y, categoryCount)
            if (categoryIndex >= 0) {
                isCategoryDragging = true
                scrubCategoryIndex = categoryIndex
                jumpToCategoryIndex(categoryIndex, vibrate = true)
                fling.recycleTracker()
                view.invalidate()
                return
            }
        }

        val hit = layout?.hitTest(scrollPx, x, y)
        if (hit != null) {
            pressedHit = hit
            // Delay the press haptic so a horizontal swipe starting on an
            // emoji does not trigger tap feedback.
            schedulePressFeedback()
            if (view.emojiTones[hit.emoji]?.isNotEmpty() == true) {
                scheduleToneLongPress(hit)
            }
        }
        fling.startTracking(event)
        view.invalidate()
    }

    private fun handleMove(event: MotionEvent) {
        val index = event.findPointerIndex(pointerId)
        if (index < 0) return
        val x = event.getX(index)
        val y = event.getY(index)
        val dx = x - downX
        val dy = y - downY
        fling.addMovement(event)

        if (searchFieldPressed) {
            val field = EmojiSearchLayout.compute(view.metrics.emojiPage).searchFieldRect
            if (!field.contains(x, y)) {
                searchFieldPressed = false
                view.invalidate()
            }
            return
        }
        if (tonePopup?.isShowing == true) return
        if (pressedSearchKey >= 0) {
            val keys = EmojiSearchLayout.compute(view.metrics.emojiPage).letterKeys
            if (keys.getOrNull(pressedSearchKey)?.rect?.contains(x, y) != true) {
                pressedSearchKey = -1
                view.invalidate()
            }
            return
        }

        if (isCategoryDragging) {
            val count = layout?.categories?.size ?: 0
            val catIndex = view.metrics.emojiPage.categoryIndexForX(x, count)
            if (catIndex >= 0 && catIndex != scrubCategoryIndex) {
                scrubCategoryIndex = catIndex
                jumpToCategoryIndex(catIndex, vibrate = true)
                view.invalidate()
            }
            return
        }

        if (startedOnControl) {
            val control = pressedControl
            if (control != null && controlAt(x, y) != control) {
                if (control == Control.DELETE) deleteRepeat.cancel()
                pressedControl = null
                view.invalidate()
            }
            return
        }

        if (verticalDrag) return
        val slop = view.moveSlopPx
        if (abs(dx) >= slop || abs(dy) >= slop) cancelToneLongPress()
        if (!isDragging) {
            if (abs(dy) >= slop && abs(dy) > abs(dx)) {
                verticalDrag = true
                pressedHit = null
                tapFeedback.cancel()
                view.invalidate()
                return
            }
            if (abs(dx) >= slop && abs(dx) >= abs(dy)) {
                isDragging = true
                pressedHit = null
                tapFeedback.cancel()
                fling.beginDrag(
                    currentScrollPx = scrollPx,
                    downCoordPx = downX,
                    currentCoordPx = x,
                    slopPx = slop,
                    maxScrollPx = layout?.maxScrollPx ?: 0f,
                    viewportSpanPx = view.metrics.emojiPage.gridWidthPx,
                )
                activeCategoryOverride = null
            }
        }
        if (isDragging) {
            val next = fling.dragTo(
                coordPx = x,
                maxScrollPx = layout?.maxScrollPx ?: 0f,
                viewportSpanPx = view.metrics.emojiPage.gridWidthPx,
            )
            if (next != scrollPx) {
                scrollPx = next
                if (!isSearchActive) view.onEmojiActiveCategoryUpdated(activeCategory())
                view.invalidate()
            }
        }
    }

    private fun handleUp(event: MotionEvent) {
        val index = event.findPointerIndex(pointerId)
        val id = pointerId
        if (index < 0) {
            cancel()
            return
        }
        val x = event.getX(index)
        val y = event.getY(index)
        fling.addMovement(event)

        val searchGeometry = EmojiSearchLayout.compute(view.metrics.emojiPage)
        if (searchFieldPressed) {
            val inField = searchGeometry.searchFieldRect.contains(x, y)
            val inCancel = searchGeometry.cancelRect.contains(x, y)
            searchFieldPressed = false
            cleanupPointer()
            if (!isSearchActive && inField) {
                enterSearch()
            } else if (isSearchActive && inCancel) {
                exitSearch()
            }
            return
        }
        if (pressedSearchKey >= 0) {
            val keys = searchGeometry.letterKeys
            val pressed = pressedSearchKey
            val released = keys.indexOfFirst { it.rect.contains(x, y) }
            pressedSearchKey = -1
            cleanupPointer()
            if (pressed == released && keys.getOrNull(pressed) != null) {
                applySearchKey(keys[pressed])
            }
            return
        }

        if (isCategoryDragging) {
            isCategoryDragging = false
            cleanupPointer()
            fling.springBackIfOverscrolled(scrollPx, layout?.maxScrollPx ?: 0f)
            return
        }

        if (startedOnControl) {
            val control = pressedControl
            deleteRepeat.cancel()
            val closed = control == Control.RETURN && controlAt(x, y) == Control.RETURN
            if (closed) {
                view.closeEmojiPage()
            }
            cleanupPointer()
            if (!closed) {
                fling.springBackIfOverscrolled(scrollPx, layout?.maxScrollPx ?: 0f)
            }
            return
        }

        if (tonePopup?.isShowing == true) {
            cleanupPointer()
            return
        }
        if (isDragging) {
            val maxScroll = layout?.maxScrollPx ?: 0f
            val velocity = fling.dominantAxisVelocity(id)
            cleanupPointer()
            fling.endDrag(
                currentScrollPx = scrollPx,
                velocityPxPerSec = velocity,
                maxScrollPx = maxScroll,
                viewportSpanPx = view.metrics.emojiPage.gridWidthPx,
            )
            return
        }

        val initialHit = pressedHit
        if (!verticalDrag && initialHit != null) {
            val currentHit = layout?.hitTest(scrollPx, x, y)
            if (currentHit != null &&
                currentHit.sectionIndex == initialHit.sectionIndex &&
                currentHit.itemIndex == initialHit.itemIndex
            ) {
                tapFeedback.triggerIfNeeded()
                commitEmoji(initialHit.emoji)
                if (isSearchActive) {
                    cleanupPointer()
                    exitSearch()
                    return
                }
            }
        }
        cleanupPointer()
        fling.springBackIfOverscrolled(scrollPx, layout?.maxScrollPx ?: 0f)
    }

    private fun commitEmoji(emoji: String) {
        view.listener?.onEmoji(emoji)
    }

    private fun scheduleToneLongPress(hit: EmojiHit) {
        cancelToneLongPress()
        val runnable = Runnable {
            longPressRunnable = null
            if (pointerId < 0 || pressedHit?.emoji != hit.emoji || isDragging || verticalDrag ||
                startedOnControl || searchFieldPressed || pressedSearchKey >= 0
            ) {
                return@Runnable
            }
            showTonePopup(hit)
            pressedHit = null
            tapFeedback.cancel()
            view.invalidate()
        }
        longPressRunnable = runnable
        view.handler.postDelayed(runnable, view.tuning.gestures.longPressMs)
    }

    private fun cancelToneLongPress() {
        longPressRunnable?.let { view.handler.removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun showTonePopup(hit: EmojiHit) {
        val variants = view.emojiTones[hit.emoji].orEmpty()
        if (variants.isEmpty()) return
        val currentLayout = layout ?: return
        val section = currentLayout.sections.getOrNull(hit.sectionIndex) ?: return
        val choices = listOf(hit.emoji) + variants
        val anchorX = currentLayout.metrics.gridLeftPx +
            section.startXPx + (hit.column + 0.5f) * currentLayout.metrics.cellWidthPx - scrollPx
        val anchorY = currentLayout.metrics.gridTopPx + (hit.row + 0.5f) * currentLayout.metrics.cellHeightPx
        tonePopup?.dismiss()
        tonePopup = EmojiTonePopup(view, choices, view.theme) { chosen ->
            commitEmoji(chosen)
            if (isSearchActive) exitSearch()
        }.also { it.show(anchorX, anchorY) }
        view.feedback(FeedbackEvent.HAPTIC_TAP)
    }

    private fun cleanupPointer() {
        cancelToneLongPress()
        pointerId = -1
        tapFeedback.cancel()
        fling.recycleTracker()
        isDragging = false
        verticalDrag = false
        startedOnControl = false
        pressedControl = null
        pressedHit = null
        scrubCategoryIndex = -1
        searchFieldPressed = false
        pressedSearchKey = -1
        view.invalidate()
    }

    private fun schedulePressFeedback() {
        tapFeedback.schedule {
            pointerId >= 0 &&
                pressedHit != null &&
                !isDragging &&
                !verticalDrag &&
                !isCategoryDragging &&
                !startedOnControl
        }
    }

    private fun jumpToCategoryIndex(index: Int, vibrate: Boolean) {
        val currentLayout = layout ?: return
        val category = currentLayout.categories.getOrNull(index) ?: return
        val target = currentLayout.scrollForCategory(category)
        if (target < 0f) return
        enteredWhileEmpty = false
        fling.stop()
        pressedHit = null
        applyCategoryScroll(currentLayout, target, category)
        view.onEmojiActiveCategoryUpdated(category)
        if (vibrate) view.feedback(FeedbackEvent.SELECTION_TICK)
    }

    private fun applyCategoryScroll(
        currentLayout: EmojiPageLayout,
        targetScrollPx: Float,
        category: EmojiCategory,
    ) {
        scrollPx = targetScrollPx
        activeCategoryOverride = if (currentLayout.activeCategory(targetScrollPx) == category) {
            null
        } else {
            category
        }
    }

    private fun controlAt(x: Float, y: Float): Control? {
        val pageMetrics = view.metrics.emojiPage
        return when {
            pageMetrics.hitReturnControl(x, y) -> Control.RETURN
            pageMetrics.hitDeleteControl(x, y) -> Control.DELETE
            else -> null
        }
    }

    internal fun scrollPxForTest(): Float = scrollPx

    internal fun activeCategoryForTest(): EmojiCategory = activeCategory()

    internal fun pressedHitForTest(): EmojiHit? = pressedHit

    internal fun isAnimatingForTest(): Boolean = fling.isRunning
}
