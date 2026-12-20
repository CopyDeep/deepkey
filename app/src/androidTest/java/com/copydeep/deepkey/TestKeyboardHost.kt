package com.copydeep.deepkey

import android.content.Context
import android.graphics.RectF
import com.copydeep.deepkey.core.model.KeyPageId
import com.copydeep.deepkey.core.model.KeySpec
import com.copydeep.deepkey.core.model.KeyboardPackId
import com.copydeep.deepkey.core.model.Plane
import com.copydeep.deepkey.core.model.T9Page
import com.copydeep.deepkey.ime.DefaultKeyboardPacks
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.style.KeyboardStyles
import com.copydeep.deepkey.keyboard.style.LayoutSpec
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning
import com.copydeep.deepkey.packs.enqwerty.EnQwertyPack
import com.copydeep.deepkey.packs.zhqwerty.ZhQwertyPack
import com.copydeep.deepkey.packs.zht9.T9CrossPopupSelection
import com.copydeep.deepkey.packs.zht9.T9FlickOption
import com.copydeep.deepkey.packs.zht9.T9Metrics
import com.copydeep.deepkey.packs.zht9.T9PageIds
import com.copydeep.deepkey.packs.zht9.ZhT9Surface
import com.copydeep.deepkey.packs.zht9.ZhT9SurfaceState

/** Constructs a [KeyboardView] mounted with the production 3-pack registry. */
internal fun createTestKeyboardView(
    context: Context,
    tuning: KeyboardTuning = KeyboardTuning.Default,
): KeyboardView = KeyboardView(
    context = context,
    tuning = tuning,
    packRegistry = DefaultKeyboardPacks.registry(),
)

/** Builds QWERTY key rows for instrumentation tests via the owning pack. */
internal fun testPackRows(
    plane: Plane,
    packId: KeyboardPackId = KeyboardPackId.EN_QWERTY,
    layout: LayoutSpec = KeyboardStyles.forLandscape(false).layout,
): List<List<KeySpec>> {
    val pageId = when (plane) {
        Plane.LETTERS -> KeyPageId.LETTERS
        Plane.NUMBERS -> KeyPageId.NUMBERS
        Plane.SYMBOLS -> KeyPageId.SYMBOLS
    }
    return when (packId) {
        KeyboardPackId.EN_QWERTY -> EnQwertyPack.rows(pageId, layout)
        else -> ZhQwertyPack.rows(pageId, layout)
    }
}

// --- Typed ZhT9Surface inspection / control helpers for T9 instrumentation tests ---

internal val KeyboardView.t9Surface: ZhT9Surface?
    get() = activePackExtension as? ZhT9Surface

internal val KeyboardView.t9Metrics: T9Metrics?
    get() = t9Surface?.t9Metrics

internal val KeyboardView.t9Page: T9Page
    get() = T9PageIds.toT9Page(pageId)

internal val KeyboardView.isPortraitT9: Boolean
    get() = t9Surface?.isPortrait == true

internal val KeyboardView.isPortraitT9Grid: Boolean
    get() = t9Surface?.isPortraitGrid == true

internal val KeyboardView.isLandscapeT9Grid: Boolean
    get() = t9Surface?.isLandscapeGrid == true

internal fun KeyboardView.switchT9Page(page: T9Page, exitKaomoji: Boolean = true) {
    switchPage(T9PageIds.toPageId(page), exitKaomoji = exitKaomoji)
}

internal fun KeyboardView.setT9PinyinOptions(options: List<String>, selectedIndex: Int = -1) {
    updatePackState(ZhT9SurfaceState.PinyinOptions(options, selectedIndex))
}

internal fun KeyboardView.setT9PunctuationState(
    activeKeyId: String?,
    stripCandidates: List<String>?,
) {
    setPackPunctuationStrip(
        candidates = stripCandidates,
        statePayload = ZhT9SurfaceState.ActivePunctuationKey(activeKeyId),
    )
}

internal fun KeyboardView.isT9CrossPopupActiveForTest(): Boolean =
    t9Surface?.isCrossPopupActive == true

internal fun KeyboardView.t9CrossPopupSelectedForTest(): T9CrossPopupSelection? =
    t9Surface?.crossPopupSelectedForTest

internal fun KeyboardView.t9FlickBubbleOptionForTest(): T9FlickOption? =
    t9Surface?.flickBubbleOptionForTest

internal fun KeyboardView.t9ActivePunctKeyIdForTest(): String? =
    t9Surface?.activePunctKeyId

internal fun KeyboardView.isT9KeyHighlightedForTest(keyId: String): Boolean =
    t9Surface?.isKeyHighlightedForTest(keyId) == true

internal fun KeyboardView.t9LandscapeCandidateRectForTest(index: Int): RectF? =
    t9Surface?.landscapeCandidateRectForTest(index)

internal fun KeyboardView.t9LandscapePinyinRectForTest(index: Int): RectF? =
    t9Surface?.landscapePinyinRectForTest(index)

internal fun KeyboardView.t9LandscapeCandidateScrollForTest(): Float =
    t9Surface?.landscapeCandidateScrollPxForTest ?: 0f

internal fun KeyboardView.t9LandscapePinyinScrollForTest(): Float =
    t9Surface?.landscapePinyinScrollPxForTest ?: 0f
