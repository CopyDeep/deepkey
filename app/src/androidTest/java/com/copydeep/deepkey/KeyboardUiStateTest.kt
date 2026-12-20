package com.copydeep.deepkey

import android.content.Context
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.copydeep.deepkey.core.model.ClipboardTab
import com.copydeep.deepkey.core.model.EmojiCategory
import com.copydeep.deepkey.core.model.KeyPageId
import com.copydeep.deepkey.core.model.KeyboardPackId
import com.copydeep.deepkey.keyboard.KeyboardPage
import com.copydeep.deepkey.keyboard.KeyboardUiState
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.core.model.Plane
import com.copydeep.deepkey.keyboard.emoji.EmojiPageController
import com.copydeep.deepkey.core.model.ShiftState
import com.copydeep.deepkey.keyboard.style.KeyboardEnvironment
import com.copydeep.deepkey.core.model.T9Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Snapshot/restore of the navigation state used across a rotation. */
@RunWith(AndroidJUnit4::class)
class KeyboardUiStateTest {

    private lateinit var context: Context
    private lateinit var view: KeyboardView
    private var width = 0

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        width = context.resources.displayMetrics.widthPixels
        onMain {
            view = createTestKeyboardView(context)
            view.onEditorInfo(editorInfo())
            measure()
        }
    }

    @Test
    fun restoresTheNumbersPlane() {
        val state = onMain {
            view.restoreUiState(KeyboardUiState(Plane.NUMBERS))
            view.snapshotUiState()
        }
        assertEquals(Plane.NUMBERS, state.plane)

        onMain { view.onEditorInfo(editorInfo()) }
        assertEquals(Plane.LETTERS, onMain { view.plane })

        onMain { view.restoreUiState(state) }
        assertEquals(Plane.NUMBERS, onMain { view.plane })
    }

    @Test
    fun restoresTheEmojiPagePosition() {
        val expectedScroll = onMain {
            view.setEmojiData((0 until 200).map { "e$it" })
            view.setEmojiHistory(listOf("h1", "h2"))
            view.showEmojiPage()
            view.emojiPage.restore(
                EmojiPageController.EmojiPageSnapshot(
                    category = EmojiCategory.SMILEYS_PEOPLE,
                    firstIndex = 40,
                ),
            )
            view.emojiPage.scrollPxForTest()
        }
        val state = onMain { view.snapshotUiState() }
        assertEquals(KeyboardPage.EMOJI, state.page)
        assertEquals(EmojiCategory.SMILEYS_PEOPLE, state.emojiCategory)

        onMain {
            view.onEditorInfo(editorInfo())
            view.restoreUiState(state)
        }
        assertTrue(onMain { view.isEmojiPageActive })
        assertEquals(expectedScroll, onMain { view.emojiPage.scrollPxForTest() }, 1f)
    }

    @Test
    fun restoresTheEmojiHistoryPage() {
        onMain {
            view.setEmojiData((0 until 10).map { "e$it" })
            view.setEmojiHistory(listOf("h1", "h2"))
            view.showEmojiPage()
            view.emojiPage.restore(
                EmojiPageController.EmojiPageSnapshot(
                    category = EmojiCategory.HISTORY,
                    firstIndex = 0,
                ),
            )
        }
        val state = onMain { view.snapshotUiState() }
        assertEquals(EmojiCategory.HISTORY, state.emojiCategory)

        onMain {
            view.onEditorInfo(editorInfo())
            view.restoreUiState(state)
        }
        assertEquals(
            EmojiCategory.HISTORY,
            onMain { view.emojiPage.activeCategoryForTest() },
        )
        assertEquals(0f, onMain { view.emojiPage.scrollPxForTest() }, 0.01f)
    }

    @Test
    fun restoresTheClipboardPageWithActiveTabAndFavorites() {
        val recent = listOf("one", "two")
        val favorites = listOf("fav one")
        onMain {
            view.setClipboardEntries(recent, favorites)
            view.showClipboardPage()
            view.clipboardPage.selectTab(ClipboardTab.FAVORITES)
        }
        val state = onMain { view.snapshotUiState() }
        assertEquals(KeyboardPage.CLIPBOARD, state.page)
        assertEquals(ClipboardTab.FAVORITES, state.clipboardTab)

        onMain {
            view.onEditorInfo(editorInfo())
            view.setClipboardEntries(recent, favorites)
            view.restoreUiState(state)
        }
        assertTrue(onMain { view.isClipboardPageActive })
        assertEquals(ClipboardTab.FAVORITES, onMain { view.clipboardPage.activeTabForTest() })
        assertEquals(favorites, onMain { view.clipboardPageLayout!!.favoriteItems })
    }

    @Test
    fun restoresShiftAndKaomojiStrip() {
        val kaomoji = listOf("^_^", "T_T")
        onMain {
            view.restoreShift(ShiftState.CAPS, false)
            view.setKaomojiCandidates(kaomoji)
        }
        val state = onMain { view.snapshotUiState() }
        assertEquals(ShiftState.CAPS, state.shiftState)
        assertTrue(state.kaomojiActive)

        onMain {
            view.onEditorInfo(editorInfo())
            view.restoreUiState(state)
            view.restoreShift(state.shiftState, state.shiftManual)
            view.setKaomojiCandidates(kaomoji)
        }
        assertEquals(ShiftState.CAPS, onMain { view.shiftState })
        assertTrue(onMain { view.isKaomojiActive })
    }

    @Test
    fun closingFullPageRestoresSourcePlaneEvenAcrossRotation() {
        // QWERTY: SYMBOLS -> Clipboard -> simulate rotation -> close -> returns to SYMBOLS.
        val clipState = onMain {
            view.restoreUiState(KeyboardUiState(Plane.SYMBOLS))
            view.setClipboardEntries(listOf("abc"), emptyList())
            view.showClipboardPage()
            view.snapshotUiState()
        }
        assertEquals(KeyboardPage.CLIPBOARD, clipState.page)
        assertEquals(Plane.SYMBOLS, clipState.plane)

        onMain {
            view.onEditorInfo(editorInfo())
            view.setClipboardEntries(listOf("abc"), emptyList())
            view.restoreUiState(clipState)
            view.closeClipboardPage(notify = false)
        }
        assertFalse(onMain { view.isClipboardPageActive })
        assertEquals(Plane.SYMBOLS, onMain { view.plane })

        // QWERTY: NUMBERS -> Emoji -> simulate rotation -> close -> returns to NUMBERS.
        val emojiState = onMain {
            view.restoreUiState(KeyboardUiState(Plane.NUMBERS))
            view.setEmojiData(listOf("😀", "😃"))
            view.showEmojiPage()
            view.snapshotUiState()
        }
        assertEquals(KeyboardPage.EMOJI, emojiState.page)
        assertEquals(Plane.NUMBERS, emojiState.plane)

        onMain {
            view.onEditorInfo(editorInfo())
            view.setEmojiData(listOf("😀", "😃"))
            view.restoreUiState(emojiState)
            view.closeEmojiPage(notify = false)
        }
        assertFalse(onMain { view.isEmojiPageActive })
        assertEquals(Plane.NUMBERS, onMain { view.plane })
    }

    @Test
    fun closingFullPageInT9RestoresSourceT9PageAcrossRotation() {
        onMain {
            view.setPack(KeyboardPackId.ZH_T9)
            view.onEditorInfo(editorInfo())
            view.setSuggestionBarVisible(true)
            measure()
        }

        // T9 NUMBERS_MORE -> Emoji -> simulate rotation -> close -> returns to NUMBERS_MORE.
        val emojiState = onMain {
            view.switchT9Page(T9Page.NUMBERS_MORE)
            view.setEmojiData(listOf("😀", "😃"))
            view.showEmojiPage()
            view.snapshotUiState()
        }
        assertEquals(KeyboardPage.EMOJI, emojiState.page)
        assertEquals(KeyPageId.NUMBERS_MORE, emojiState.pageId)

        onMain {
            view.onEditorInfo(editorInfo())
            view.setEmojiData(listOf("😀", "😃"))
            view.restoreUiState(emojiState)
            view.closeEmojiPage(notify = false)
        }
        assertFalse(onMain { view.isEmojiPageActive })
        assertEquals(T9Page.NUMBERS_MORE, onMain { view.t9Page })

        // T9 SYMBOLS_SECONDARY -> Clipboard -> close -> returns to SYMBOLS_SECONDARY.
        onMain {
            view.switchT9Page(T9Page.SYMBOLS_SECONDARY)
            view.setClipboardEntries(listOf("one"), emptyList())
            view.showClipboardPage()
            view.closeClipboardPage(notify = false)
        }
        assertFalse(onMain { view.isClipboardPageActive })
        assertEquals(T9Page.SYMBOLS_SECONDARY, onMain { view.t9Page })
    }

    @Test
    fun t9PagesAndKaomojiSurvivePortraitToLandscapeRotationAndBack() {
        val portraitEnv = KeyboardEnvironment.synthetic(1272, 3.5f, 1272, 2800, landscape = false)
        val landscapeEnv = KeyboardEnvironment.synthetic(2800, 3.5f, 2800, 1272, landscape = true)

        onMain {
            view.setPack(KeyboardPackId.ZH_T9)
            view.onEditorInfo(editorInfo())
            view.setSuggestionBarVisible(true)
            view.setEnvironmentOverrideForTest(portraitEnv)
            measureFor(portraitEnv.windowWidthPx)
        }

        // Portrait NUMBERS_MORE -> snapshot -> rotate to landscape -> restore -> stays NUMBERS_MORE in landscape grid.
        val moreSnapshot = onMain {
            view.switchT9Page(T9Page.NUMBERS_MORE)
            view.snapshotUiState()
        }
        onMain {
            view.setEnvironmentOverrideForTest(landscapeEnv)
            view.onEditorInfo(editorInfo())
            view.restoreUiState(moreSnapshot)
            measureFor(landscapeEnv.windowWidthPx)
        }
        assertTrue(onMain { view.isLandscapeT9Grid })
        assertEquals(T9Page.NUMBERS_MORE, onMain { view.t9Page })

        // Landscape LETTERS + kaomoji -> snapshot -> rotate back to portrait -> restore -> kaomoji & LETTERS preserved.
        val kaoList = listOf("^_^", "T_T")
        val kaoSnapshot = onMain {
            view.switchT9Page(T9Page.LETTERS)
            view.setKaomojiCandidates(kaoList)
            view.snapshotUiState()
        }
        assertTrue(kaoSnapshot.kaomojiActive)
        onMain {
            view.setEnvironmentOverrideForTest(portraitEnv)
            view.onEditorInfo(editorInfo())
            view.restoreUiState(kaoSnapshot)
            view.setKaomojiCandidates(kaoList)
            measureFor(portraitEnv.windowWidthPx)
        }
        assertTrue(onMain { view.isPortraitT9Grid })
        assertEquals(T9Page.LETTERS, onMain { view.t9Page })
        assertTrue(onMain { view.isKaomojiActive })
    }

    private fun measureFor(widthPx: Int) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        view.layout(0, 0, widthPx, view.measuredHeight)
    }

    private fun editorInfo() = EditorInfo().apply {
        inputType = EditorInfo.TYPE_CLASS_TEXT
    }

    private fun measure() {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        view.layout(0, 0, width, view.measuredHeight)
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Any? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
}
