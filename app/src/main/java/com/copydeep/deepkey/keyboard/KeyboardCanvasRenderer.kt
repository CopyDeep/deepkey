package com.copydeep.deepkey.keyboard

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.copydeep.deepkey.keyboard.candidate.CandidateStripPainter
import com.copydeep.deepkey.keyboard.candidate.ChinesePanelPainter
import com.copydeep.deepkey.keyboard.clipboard.ClipboardPageLayout
import com.copydeep.deepkey.keyboard.clipboard.ClipboardPagePainter
import com.copydeep.deepkey.keyboard.clipboard.ClipboardRenderState
import com.copydeep.deepkey.keyboard.emoji.EmojiPagePainter
import com.copydeep.deepkey.keyboard.emoji.EmojiSearchLayout
import com.copydeep.deepkey.keyboard.emoji.EmojiSearchUiState
import com.copydeep.deepkey.keyboard.t9.T9LandscapePanelPainter
import com.copydeep.deepkey.keyboard.t9.T9Page
import com.copydeep.deepkey.keyboard.t9.T9PinyinBarPainter
import com.copydeep.deepkey.keyboard.theme.KeyPainter
import com.copydeep.deepkey.keyboard.theme.KeyRenderState
import com.copydeep.deepkey.keyboard.theme.KeyboardPaints
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.tuning.KeyboardStrings

/**
 * Owns shared [KeyboardPaints] and orchestrates canvas rendering for full-page
 * pickers, T9 portrait/landscape panels, candidate strip/panel, and keys.
 */
internal class KeyboardCanvasRenderer(
    private val view: KeyboardView,
) {
    val paints = KeyboardPaints()
    private val keyPainter = KeyPainter(paints, view.tuning)
    private val isKeyPressedCallback: (KeyRect) -> Boolean = { view.isKeyPressed(it) }
    private val keyRenderState = KeyRenderState(isPressed = isKeyPressedCallback)
    private val stripPainter = CandidateStripPainter(paints)
    private val panelPainter = ChinesePanelPainter(paints, stripPainter)
    private val t9PinyinBarPainter = T9PinyinBarPainter(paints)
    private val t9LandscapePanelPainter = T9LandscapePanelPainter(paints)
    private val emojiPainter = EmojiPagePainter(paints)
    private val clipboardPainter = ClipboardPagePainter(paints)
    private val clipboardRenderState = ClipboardRenderState()
    private val bottomBarPainter = BottomBarPainter()
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val backgroundPath = Path()
    private val backgroundRect = RectF()

    fun clipboardViewerMaxScrollPx(text: String, layout: ClipboardPageLayout): Float =
        clipboardPainter.viewerMaxScrollPx(text, view.metrics.emojiPage, layout)

    fun clearClipboardCaches() {
        clipboardPainter.clearCaches()
    }

    fun draw(canvas: Canvas) {
        when (view.activePage) {
            KeyboardPage.EMOJI -> {
                drawEmojiPage(canvas)
                return
            }
            KeyboardPage.CLIPBOARD -> {
                drawClipboardPage(canvas)
                return
            }
            null -> Unit
        }

        val theme = view.theme
        val metrics = view.metrics
        drawKeyboardBackground(canvas, theme.background)

        val stripTop = view.candidateStripTopPx
        val stripHeight = view.candidateStripHeightPx
        val stripContentAlpha = 1f - view.trackpadFadeProgress.coerceIn(0f, 1f)
        if (view.isPortraitT9 && view.suggestionBarVisible) {
            drawPortraitT9PinyinBar(canvas, metrics, theme, stripContentAlpha)
        }

        if (view.candidates.chinesePanelExpanded &&
            view.candidateLayouts.isPanelStrip(view.suggestionBarVisible, view.stripMode) &&
            view.suggestions.isNotEmpty()
        ) {
            drawExpandedCandidatePanel(canvas, metrics, theme, stripTop, stripHeight)
        } else {
            if (view.suggestionBarVisible && stripHeight > 0f) {
                drawCandidateStrip(canvas, metrics, theme, stripTop, stripHeight, stripContentAlpha)
            }
            val t9Cross = if (view.isT9Grid) view.t9Gesture.crossPopupState else null
            val t9Flick = if (view.isT9Grid && t9Cross == null) view.t9Gesture.flickBubbleState else null
            if (view.isLandscapeT9Grid) {
                drawLandscapeT9Panel(canvas, metrics, theme)
            }
            keyRenderState.apply {
                shiftState = view.shiftState
                plane = view.plane
                returnLabel = view.strip.returnLabel
                returnActive = view.strip.returnActive
                trackpadContentFade = view.trackpadFadeProgress
                calloutKey = view.popupController.calloutKey
                accentKey = view.popupController.accentKey
                accentActive = view.popupController.accentActive
                isT9Grid = view.isT9Grid
                t9MoreActive = view.t9Page == T9Page.NUMBERS_MORE
                t9Metrics = view.t9Metrics
                t9DimOtherKeys = t9Cross != null
                t9CrossPopupKeyId = t9Cross?.keyId
                t9BlankKeyId = t9Flick?.keyId
                t9ActivePunctKeyId = view.strip.t9ActivePunctKeyId
                swipeUpKeyId = view.swipeUpKeyId
                chineseKeyboard = view.inputMode.isChinese
            }
            keyPainter.drawKeys(
                canvas = canvas,
                keys = view.geometry.keyRects,
                metrics = metrics,
                theme = theme,
                state = keyRenderState,
            )
            bottomBarPainter.draw(
                canvas = canvas,
                context = view.context,
                metrics = metrics,
                theme = theme,
                pressedButton = view.pressedBottomBarButton,
                paints = paints,
            )
        }
    }

    /**
     * iOS 26 keyboard surface: top corners are rounded while the bottom stays
     * docked to the screen edge. Corners are painted transparent so the host
     * app's surface can show through.
     */
    private fun drawKeyboardBackground(canvas: Canvas, color: Int) {
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        if (width <= 0f || height <= 0f) return
        val radius = view.metrics.appearance.visualPtPx * KEYBOARD_TOP_CORNER_PT
        backgroundRect.set(0f, 0f, width, height)
        backgroundPath.reset()
        backgroundPath.addRoundRect(
            backgroundRect,
            floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f),
            Path.Direction.CW,
        )
        backgroundPaint.color = color
        canvas.drawPath(backgroundPath, backgroundPaint)
    }

    private fun drawEmojiPage(canvas: Canvas) {
        val searchActive = view.emojiPage.isSearchActive
        if (!searchActive && view.emojiPageLayout == null) view.geometry.rebuildEmojiLayout()
        val layout = if (searchActive) view.emojiPage.searchLayout else view.emojiPageLayout
        if (layout == null) return
        val chinese = view.inputMode.isChinese
        val geometry = EmojiSearchLayout.compute(view.metrics.emojiPage)
        emojiPainter.draw(
            canvas = canvas,
            context = view.context,
            metrics = view.metrics.emojiPage,
            theme = view.theme,
            layout = layout,
            scrollPx = view.emojiPage.scrollPx,
            activeCategory = view.emojiPage.activeCategory(),
            pressedHit = view.emojiPage.pressedHit,
            emptyHistoryLabel = view.emojiPage.emptyHistoryLabel(chinese),
            returnPressed = view.emojiPage.isReturnPressed,
            deletePressed = view.emojiPage.isDeletePressed,
            geometry = geometry,
            search = EmojiSearchUiState(
                active = searchActive,
                query = view.emojiPage.searchQuery,
                hint = KeyboardStrings.emojiSearchHint(chinese),
                cancelLabel = KeyboardStrings.emojiSearchCancel(chinese),
                emptyLabel = KeyboardStrings.emojiSearchEmpty(chinese),
                pressedKey = view.emojiPage.pressedSearchKey,
            ),
        )
    }

    private fun drawClipboardPage(canvas: Canvas) {
        if (view.clipboardPageLayout == null) view.geometry.rebuildClipboardLayout()
        val layout = view.clipboardPageLayout ?: return
        view.clipboardPage.fillRenderState(
            state = clipboardRenderState,
            layout = layout,
            chinese = view.inputMode.isChinese,
        )
        clipboardPainter.draw(
            canvas = canvas,
            context = view.context,
            keyboardMetrics = view.metrics,
            theme = view.theme,
            layout = layout,
            state = clipboardRenderState,
        )

    }

    private fun drawPortraitT9PinyinBar(
        canvas: Canvas,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        stripContentAlpha: Float,
    ) {
        val t9 = view.t9Metrics ?: return
        val isGrid = view.isPortraitT9Grid
        val pinyinLayout = if (isGrid && view.t9PinyinBar.options.isNotEmpty()) {
            view.t9PinyinBar.layoutFor(t9)
        } else {
            null
        }
        t9PinyinBarPainter.draw(
            canvas = canvas,
            t9Metrics = t9,
            metrics = metrics,
            theme = theme,
            layout = pinyinLayout,
            selectedIndex = if (isGrid) view.t9PinyinBar.selectedIndex else -1,
            pressedIndex = if (isGrid) view.t9PinyinBar.pressedIndex else -1,
            scrollPx = if (isGrid) view.t9PinyinBar.scrollPx else 0f,
            contentAlpha = stripContentAlpha,
        )
    }

    private fun drawExpandedCandidatePanel(
        canvas: Canvas,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        stripTop: Float,
        stripHeight: Float,
    ) {
        val panelHeight = (view.candidatePanelBottomPx - stripTop).coerceAtLeast(0f)
        if (view.candidateLayouts.panelLayout == null) {
            view.candidateLayouts.rebuildPanel(
                metrics = metrics,
                suggestionBarVisible = view.suggestionBarVisible,
                stripMode = view.stripMode,
                suggestions = view.suggestions,
                headerHeightPx = stripHeight,
                rowHeightPx = view.candidatePanelRowHeightPx,
                panelHeightPx = panelHeight,
            )
        }
        val layout = view.candidateLayouts.panelLayout ?: return
        canvas.save()
        if (stripTop > 0f) canvas.translate(0f, stripTop)
        panelPainter.draw(
            canvas = canvas,
            metrics = metrics,
            theme = theme,
            layout = layout,
            selectedIndex = view.candidates.selectedChineseCandidate,
            pressedIndex = view.candidates.chinesePanelPressedIndex,
            scrollPx = view.candidates.chinesePanelScrollPx,
            progress = view.candidates.chinesePanelProgress,
            closing = view.candidates.chinesePanelClosing,
            chevronPressed = view.candidates.chinesePanelChevronPressed,
            panelHeightPx = panelHeight,
            headerHeightPx = stripHeight,
            rowHeightPx = view.candidatePanelRowHeightPx,
        )
        canvas.restore()
    }

    private fun drawCandidateStrip(
        canvas: Canvas,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        stripTop: Float,
        stripHeight: Float,
        stripContentAlpha: Float,
    ) {
        canvas.save()
        if (stripTop > 0f) canvas.translate(0f, stripTop)
        // A Chinese candidate strip or the kaomoji list: both use
        // the same scrollable strip and expandable panel layout.
        if (view.stripMode.isScrollable) {
            stripPainter.drawChineseStrip(
                canvas = canvas,
                metrics = metrics,
                theme = theme,
                barHeight = stripHeight,
                layout = view.candidateLayouts.stripLayout(metrics, view.stripMode, view.suggestions),
                suggestions = view.suggestions,
                selectedIndex = view.candidates.selectedChineseCandidate,
                pressedIndex = view.candidates.pressedSuggestion,
                scrollPx = view.candidates.stripScrollPx,
                chevronPressed = view.candidates.chineseExpandPressed,
                contentAlpha = stripContentAlpha,
                secondaryStartIndex = if (view.stripMode == KeyboardView.StripMode.CHINESE) {
                    view.chineseSecondaryStartIndex
                } else {
                    -1
                },
            )
        } else {
            stripPainter.drawQuickType(
                canvas = canvas,
                metrics = metrics,
                theme = theme,
                barHeight = stripHeight,
                suggestions = view.suggestions,
                pressedIndex = view.candidates.pressedSuggestion,
                previousSuggestions = view.quickTypeFade.previousSuggestions,
                previousStartAlphas = view.quickTypeFade.previousStartAlphas,
                fadeSnappedSlot = view.quickTypeFade.snappedSlot,
                fadeProgress = view.quickTypeFade.progress,
                contentAlpha = stripContentAlpha,
                spellCheckError = view.spellCheckError,
            )
        }
        canvas.restore()
    }

    private fun drawLandscapeT9Panel(
        canvas: Canvas,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
    ) {
        val panel = view.t9Metrics?.landscapePanel ?: return
        val panelCandidates = if (view.suggestionBarVisible) view.suggestions else emptyList()
        val panelPinyin = if (view.suggestionBarVisible) view.t9PinyinBar.options else emptyList()
        val layout = view.t9LandscapePanel.candidateLayoutFor(
            panel = panel,
            metrics = metrics,
            stripMode = view.stripMode,
            candidates = panelCandidates,
        )
        val selectedCandidate = if (view.stripMode == KeyboardView.StripMode.CHINESE && panelCandidates.isNotEmpty()) {
            view.candidates.selectedChineseCandidate.coerceAtLeast(0)
        } else {
            -1
        }
        t9LandscapePanelPainter.draw(
            canvas = canvas,
            panel = panel,
            metrics = metrics,
            theme = theme,
            candidateLayout = layout,
            selectedCandidateIndex = selectedCandidate,
            pressedCandidateIndex = view.t9LandscapePanel.pressedCandidateIndex,
            candidateScrollPx = view.t9LandscapePanel.candidateScrollPx,
            pinyinOptions = panelPinyin,
            selectedPinyinIndex = if (view.suggestionBarVisible) view.t9PinyinBar.selectedIndex else -1,
            pressedPinyinIndex = view.t9LandscapePanel.pressedPinyinIndex,
            pinyinScrollPx = view.t9LandscapePanel.pinyinScrollPx,
            trackpadFade = view.trackpadFadeProgress,
        )
    }

    private companion object {
        const val KEYBOARD_TOP_CORNER_PT = 10f
    }
}
