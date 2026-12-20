package com.copydeep.deepkey.keyboard.pack

import android.graphics.Canvas
import android.os.Handler
import android.view.MotionEvent
import android.view.View
import com.copydeep.deepkey.core.model.KeyPageId
import com.copydeep.deepkey.core.model.KeySpec
import com.copydeep.deepkey.core.model.KeyboardPackDescriptor
import com.copydeep.deepkey.core.model.KeyboardPackId
import com.copydeep.deepkey.core.model.KeyboardPackRegistry
import com.copydeep.deepkey.core.model.Plane
import com.copydeep.deepkey.core.spi.KeyboardPack
import com.copydeep.deepkey.core.spi.PackCustomEvent
import com.copydeep.deepkey.core.spi.PackSurfaceState
import com.copydeep.deepkey.core.spi.PageSwitchRequest
import com.copydeep.deepkey.keyboard.KeyRect
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.candidate.StripMode
import com.copydeep.deepkey.keyboard.core.FeedbackEvent
import com.copydeep.deepkey.keyboard.gesture.ModalGesture
import com.copydeep.deepkey.keyboard.gesture.PlaneSwitchController
import com.copydeep.deepkey.keyboard.overlay.SharedOverlayHost
import com.copydeep.deepkey.keyboard.render.KeyRenderState
import com.copydeep.deepkey.keyboard.style.KeyboardEnvironment
import com.copydeep.deepkey.keyboard.theme.KeyboardPaints
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning

/**
 * Host-level inputs supplied to a [HostKeyboardPack] when projecting key
 * rectangles for the active page.
 */
data class HostPageBuildContext(
    val environment: KeyboardEnvironment,
    val metrics: KeyboardMetrics,
    val composing: Boolean,
    val chineseInputAllowed: Boolean,
    val suggestionBarVisible: Boolean,
)

/**
 * Optional vertical/horizontal geometry override provided by packs whose
 * frame differs from the standard QWERTY [KeyboardMetrics] (for example,
 * portrait T9's 378pt frame with a persistent top pinyin bar, or landscape T9's
 * embedded left candidate/pinyin panel).
 */
data class HostFrameOverride(
    val totalHeightPx: Int,
    val candidateStripTopPx: Float,
    val candidateStripHeightPx: Float,
    val candidatePanelRowHeightPx: Float,
    val candidatePanelBottomPx: Float,
    val keyContentLeftPx: Float,
    val keyContentWidthPx: Float,
    val keyAreaTopPx: Float,
    val keyAreaBottomPx: Float,
)

/**
 * Narrow callback surface exposed by the keyboard host view to an optional
 * [PackSurfaceExtension].
 */
interface PackSurfaceHost {
    val hostView: View
    val handler: Handler
    val tuning: KeyboardTuning
    val paints: KeyboardPaints
    val overlayHost: SharedOverlayHost
    val environment: KeyboardEnvironment
    val metrics: KeyboardMetrics
    val theme: KeyboardTheme
    val moveSlopPx: Float
    val suggestionBarVisible: Boolean
    val stripMode: StripMode
    val suggestions: List<String>
    val selectedChineseCandidate: Int
    val trackpadFadeProgress: Float
    val isFullPageActive: Boolean
    val currentPageId: KeyPageId
    val isChinesePanelExpanded: Boolean
    val isPlaneSwitchActive: Boolean
    val planeSwitchActivePointerId: Int
    val planeSwitchMode: PlaneSwitchController.Mode?
    val planeSwitchTargetKeyId: String?

    fun hasExclusiveModalGesture(): Boolean
    fun cancelCompetingGestures(except: ModalGesture, keepPointerId: Int = -1)
    fun onPlaneSwitchChordInteraction()
    fun preserveExpandedPanelOnNextUpdate()
    fun dispatchStripCandidate(index: Int)
    fun emitPackCustomEvent(payload: PackCustomEvent)
    fun emitChar(text: String)
    fun feedback(event: FeedbackEvent)
    fun invalidate()
}

/**
 * Optional stateful host-canvas extension owned by a [HostKeyboardPack].
 * Standard QWERTY packs return `null` from [HostKeyboardPack.createSurfaceExtension];
 * specialized grid packs (such as Chinese T9) plug their metrics, auxiliary bars,
 * flick/cross gesture engine, and [SharedOverlayHost] renderer through this contract.
 *
 * Every hook carries a safe no-op default so custom packs only override the
 * capabilities they actually need (lifecycle, frame override, auxiliary panels,
 * grid gestures, custom drawing, or surface state updates).
 */
interface PackSurfaceExtension {
    val frameOverride: HostFrameOverride? get() = null
    val isGridPageActive: Boolean get() = false
    val isCrossPopupActive: Boolean get() = false
    fun isCrossPopupActiveFor(pointerId: Int): Boolean = false

    /** Called when the owning pack becomes the active pack mounted in [com.copydeep.deepkey.keyboard.KeyboardView]. */
    fun onActivated() = Unit

    /** Called when switching away from the owning pack to another pack. */
    fun onDeactivated() = Unit

    fun onMetricsChanged(
        environment: KeyboardEnvironment,
        metrics: KeyboardMetrics,
        suggestionBarVisible: Boolean,
        orientationChanged: Boolean,
    ) = Unit

    fun onPageChanged(
        pageId: KeyPageId,
        leavingGrid: Boolean,
        preserveGridPointers: Boolean,
    ) = Unit

    fun onStripItemsChanged() = Unit
    fun onSuggestionBarVisibilityChanged(visible: Boolean) = Unit
    fun onEditorReset() = Unit
    fun onCancelTouch(detaching: Boolean) = Unit
    fun onDetached() = Unit
    fun cancelAuxiliaryPanels() = Unit
    fun clearGridGesturesAndOverlay() = Unit
    fun clearOtherGridPointers(keepPointerId: Int) = Unit
    fun syncOverlay() = Unit
    fun syncAuxiliaryLayouts() = Unit

    fun isFlickableKey(key: KeySpec): Boolean = false
    fun scheduleSlideCrossPopup(pointerId: Int, item: KeyRect, tapCommitText: String, x: Float, y: Float) = Unit
    fun cancelSlideCrossPopup(pointerId: Int) = Unit

    fun forEachActivePointer(track: (Int) -> Boolean): Boolean = false
    fun isKeyHighlighted(keyId: String): Boolean = false
    fun excludesKeyHitTest(x: Float, y: Float): Boolean = false

    fun onAuxiliaryPointerDown(event: MotionEvent): Boolean = false
    fun onAuxiliaryPointerMove(event: MotionEvent) = Unit
    fun onAuxiliaryPointerUp(event: MotionEvent): Boolean = false

    fun onGridPointerDown(
        event: MotionEvent,
        index: Int,
        item: KeyRect,
        labelOf: (KeySpec) -> String,
    ): Boolean = false

    fun onGridPointerMove(pointerId: Int, x: Float, y: Float): Boolean = false
    fun onGridPointerUp(pointerId: Int): Boolean = false

    fun drawAboveStrip(canvas: Canvas, metrics: KeyboardMetrics, theme: KeyboardTheme, contentAlpha: Float) = Unit
    fun drawBehindKeys(canvas: Canvas, metrics: KeyboardMetrics, theme: KeyboardTheme) = Unit
    fun configureKeyRenderState(state: KeyRenderState) = Unit

    /** Applies pack-private UI state updates (e.g., pinyin bar options or punctuation highlight). */
    fun onStateUpdate(payload: PackSurfaceState): Boolean = false

    /** Handles pack-specific special key taps (returns true when consumed). */
    fun onSpecialKeyTap(key: KeySpec): Boolean = false

    /** Handles plane-switch slide release onto a pack-specific key (returns true when consumed). */
    fun onSlidePerformKey(item: KeyRect): Boolean = false

    /** Confirms any active pack-level transient composing state before page/overlay/trackpad transitions. */
    fun onConfirmTransientInput() = Unit

    /** Notifies the extension when the host's expanded candidate panel opens or closes. */
    fun onCandidatePanelExpandedChanged(expanded: Boolean) = Unit

    /** Handles selection of an item from a pack-owned punctuation/auxiliary candidate strip. */
    fun onPackStripCandidateSelected(text: String): Boolean = false
}

/**
 * Canvas-host extension of `:core-contract`'s pure-JVM [KeyboardPack].
 * Every pluggable keyboard pack module implements this interface so the
 * `:keyboard-host` view remains completely pack-agnostic.
 */
interface HostKeyboardPack : KeyboardPack {

    fun descriptor(): KeyboardPackDescriptor = KeyboardPackDescriptor(
        id = id,
        group = group,
        capabilities = capabilities,
    )

    /** True when the pack displays the host's top horizontal suggestion strip in [environment]. */
    fun usesTopSuggestionBar(environment: KeyboardEnvironment): Boolean = true

    /**
     * Resolves a page switch request with field-level Chinese eligibility
     * (used by packs whose symbol pages fall back to a numeric page when
     * Chinese input is disallowed).
     */
    fun resolvePageSwitch(
        current: KeyPageId,
        request: PageSwitchRequest,
        chineseInputAllowed: Boolean,
    ): KeyPageId? = resolvePageSwitch(current, request)

    /** Builds projected pixel [KeyRect]s for [pageId] under [context]. */
    fun buildKeyRects(
        pageId: KeyPageId,
        context: HostPageBuildContext,
        extension: PackSurfaceExtension?,
    ): List<KeyRect>

    /** Optional stateful canvas/gesture extension (`null` for standard QWERTY packs). */
    fun createSurfaceExtension(host: PackSurfaceHost): PackSurfaceExtension? = null

    /** Maps [pageId] to the coarse QWERTY [Plane] used by label/popup painters. */
    fun effectivePlane(pageId: KeyPageId): Plane = when (pageId) {
        KeyPageId.LETTERS -> Plane.LETTERS
        KeyPageId.SYMBOLS, KeyPageId.SYMBOLS_SECONDARY -> Plane.SYMBOLS
        else -> Plane.NUMBERS
    }

    /** True when [pageId] is a temporary numbers/symbols page that may auto-return. */
    fun isSymbolOrNumberPage(pageId: KeyPageId): Boolean = pageId != defaultPageId

    /** True when idle next-word predictions may populate the candidate strip on [pageId]. */
    fun showsIdlePredictions(pageId: KeyPageId): Boolean = pageId == defaultPageId

    /** True when QWERTY spatial tap-hint capture should run on [pageId]. */
    fun allowsTapHint(pageId: KeyPageId): Boolean = false

    /** Target page when auto-returning from a numbers/symbols page. */
    fun returnPageId(chineseInputAllowed: Boolean): KeyPageId = defaultPageId

    /** True when committing [baseKey] on [pageId] should auto-return to [returnPageId]. */
    fun shouldCharJumpBack(
        pageId: KeyPageId,
        baseKey: String,
        chineseInputAllowed: Boolean,
    ): Boolean = false

    /** True when pressing Space on [pageId] should auto-return to [returnPageId]. */
    fun shouldSpaceJumpBack(
        pageId: KeyPageId,
        composing: Boolean,
        chineseInputAllowed: Boolean,
    ): Boolean = false
}

/**
 * Host-level registry pairing concrete [HostKeyboardPack] implementations with
 * `:core-contract`'s pure [KeyboardPackRegistry].
 */
class HostKeyboardPackRegistry(
    packs: List<HostKeyboardPack>,
) {
    val packs: List<HostKeyboardPack> = packs.distinctBy { it.id }
    private val byId: Map<KeyboardPackId, HostKeyboardPack> = this.packs.associateBy { it.id }
    val coreRegistry: KeyboardPackRegistry = KeyboardPackRegistry(this.packs.map { it.descriptor() })

    fun packOf(id: KeyboardPackId): HostKeyboardPack? = byId[id]

    fun requirePack(id: KeyboardPackId): HostKeyboardPack =
        byId[id] ?: error("Keyboard pack not registered: ${id.value}")

    fun defaultPack(): HostKeyboardPack = requirePack(coreRegistry.fallbackSafePackId())

    fun contains(id: KeyboardPackId): Boolean = id in byId
}
