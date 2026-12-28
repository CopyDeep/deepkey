package com.copydeep.deepkey.keyboard

import android.graphics.Canvas
import com.copydeep.deepkey.keyboard.candidate.CandidateStripPainter
import com.copydeep.deepkey.keyboard.candidate.ChinesePanelPainter
import com.copydeep.deepkey.keyboard.render.KeyPainter
import com.copydeep.deepkey.keyboard.render.KeyRenderState
import com.copydeep.deepkey.keyboard.theme.KeyboardPaints
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme

/**
 * Owns shared [KeyboardPaints] and orchestrates pure read-only canvas
 * rendering for global full-page pickers, pack auxiliary surfaces, candidate
 * strip/panel, and keys.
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

    fun draw(canvas: Canvas) {
        if (view.fullPageHost.drawActive(canvas, view.metrics, view.theme, view.chromeLanguageTag)) {
            return
        }

        val theme = view.theme
        val metrics = view.metrics
        canvas.drawColor(theme.background)

        val stripTop = view.candidateStripTopPx
        val stripHeight = view.candidateStripHeightPx
        val stripContentAlpha = 1f - view.trackpadFadeProgress.coerceIn(0f, 1f)
        val renderFacet = view.activeRenderFacet
        renderFacet?.drawAboveStrip(canvas, metrics, theme, stripContentAlpha)

        if (view.candidates.chinesePanelExpanded &&
            view.candidateLayouts.isPanelStrip(view.suggestionBarVisible, view.stripMode) &&
            view.suggestions.isNotEmpty()
        ) {
            drawExpandedCandidatePanel(canvas, metrics, theme, stripTop, stripHeight)
        } else {
            if (view.suggestionBarVisible && stripHeight > 0f) {
                drawCandidateStrip(canvas, metrics, theme, stripTop, stripHeight, stripContentAlpha)
            }
            renderFacet?.drawBehindKeys(canvas, metrics, theme)
            keyRenderState.apply {
                shiftState = view.shiftState
                plane = view.plane
                returnLabel = view.strip.returnLabel
                returnActive = view.strip.returnActive
                trackpadContentFade = view.trackpadFadeProgress
                calloutKey = view.popupController.calloutKey
                accentKey = view.popupController.accentKey
                accentActive = view.popupController.accentActive
                highlightCharKeysOnPress = false
                toggledMoreActive = false
                charFontSizeOverridePx = 0f
                groupLetterFontSizeOverridePx = 0f
                functionFontSizeOverridePx = 0f
                groupLetterSpacingEm = 0f
                dimInactiveKeys = false
                focusedOverlayKeyId = null
                blankKeyId = null
                activeCycleKeyId = null
                spaceHintActive = view.spaceHint.isActive
                spaceHintLabel = view.spaceHint.label
                spaceHintTextAlpha = view.spaceHint.hintTextAlpha
                spaceHintNormalAlpha = view.spaceHint.normalLabelAlpha
                spaceHintSpanKeyId = view.spaceHint.spanKeyId
            }
            renderFacet?.configureKeyRenderState(keyRenderState)
            keyPainter.drawKeys(
                canvas = canvas,
                keys = view.geometry.keyRects,
                metrics = metrics,
                theme = theme,
                state = keyRenderState,
            )
        }
    }

    private fun drawExpandedCandidatePanel(
        canvas: Canvas,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        stripTop: Float,
        stripHeight: Float,
    ) {
        val panelHeight = (view.candidatePanelBottomPx - stripTop).coerceAtLeast(0f)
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
        if (view.stripMode.isScrollable) {
            val layout = view.candidateLayouts.cachedStripLayout
            if (layout != null) {
                stripPainter.drawChineseStrip(
                    canvas = canvas,
                    metrics = metrics,
                    theme = theme,
                    barHeight = stripHeight,
                    layout = layout,
                    suggestions = view.suggestions,
                    selectedIndex = view.candidates.selectedChineseCandidate,
                    pressedIndex = view.candidates.pressedSuggestion,
                    scrollPx = view.candidates.stripScrollPx,
                    chevronPressed = view.candidates.chineseExpandPressed,
                    contentAlpha = stripContentAlpha,
                )
            }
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
                preEllipsizedLabels = view.candidateLayouts.quickTypeLabels,
                preEllipsizedPreviousLabels = view.candidateLayouts.previousQuickTypeLabels,
            )
        }
        canvas.restore()
    }
}
