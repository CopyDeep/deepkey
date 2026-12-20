package com.copydeep.deepkey.packs.zht9

import com.copydeep.deepkey.core.model.KeyPageId
import com.copydeep.deepkey.core.model.T9Page
import com.copydeep.deepkey.core.spi.PackCustomEvent
import com.copydeep.deepkey.core.spi.PackSurfaceState

/** Pack-private input events routed to [ZhT9InputDriver]. */
sealed interface ZhT9Event : PackCustomEvent {
    data class Token(val token: Char) : ZhT9Event
    data class PinyinSelected(val index: Int) : ZhT9Event
    data object PinyinCycle : ZhT9Event
    data class PunctuationTap(val keyId: String) : ZhT9Event
    data class PunctuationCandidateSelected(val text: String) : ZhT9Event
    data object PunctuationConfirm : ZhT9Event
    data class PunctuationPanelExpandedChanged(val expanded: Boolean) : ZhT9Event
}

/** Pack-private visual state updates routed to [ZhT9Surface.onStateUpdate]. */
sealed interface ZhT9SurfaceState : PackSurfaceState {
    data class PinyinOptions(
        val options: List<String>,
        val selectedIndex: Int,
    ) : ZhT9SurfaceState

    data class ActivePunctuationKey(
        val keyId: String?,
    ) : ZhT9SurfaceState
}

/** Canonical mapping between [T9Page] and host-level [KeyPageId]. */
object T9PageIds {
    fun toPageId(page: T9Page): KeyPageId = when (page) {
        T9Page.LETTERS -> KeyPageId.LETTERS
        T9Page.NUMBERS -> KeyPageId.NUMBERS
        T9Page.NUMBERS_MORE -> KeyPageId.NUMBERS_MORE
        T9Page.SYMBOLS_PRIMARY -> KeyPageId.SYMBOLS_PRIMARY
        T9Page.SYMBOLS_SECONDARY -> KeyPageId.SYMBOLS_SECONDARY
    }

    fun toT9Page(pageId: KeyPageId): T9Page = when (pageId) {
        KeyPageId.LETTERS -> T9Page.LETTERS
        KeyPageId.NUMBERS -> T9Page.NUMBERS
        KeyPageId.NUMBERS_MORE -> T9Page.NUMBERS_MORE
        KeyPageId.SYMBOLS_PRIMARY -> T9Page.SYMBOLS_PRIMARY
        KeyPageId.SYMBOLS_SECONDARY -> T9Page.SYMBOLS_SECONDARY
        else -> T9Page.LETTERS
    }

    fun isGridPage(pageId: KeyPageId): Boolean =
        pageId == KeyPageId.LETTERS ||
            pageId == KeyPageId.NUMBERS ||
            pageId == KeyPageId.NUMBERS_MORE
}
