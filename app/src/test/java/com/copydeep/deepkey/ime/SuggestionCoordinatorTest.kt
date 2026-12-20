package com.copydeep.deepkey.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.copydeep.deepkey.ime.chinese.PendingChineseEngine
import com.copydeep.deepkey.ime.prediction.AssetLexicon
import com.copydeep.deepkey.ime.prediction.ChineseAssetLexicon
import com.copydeep.deepkey.ime.prediction.ChinesePredictor
import com.copydeep.deepkey.ime.prediction.EnglishPredictor
import com.copydeep.deepkey.keyboard.InputMode
import com.copydeep.deepkey.keyboard.gesture.ShiftState
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestionCoordinatorTest {

    private class FakeTarget : SuggestionCoordinator.Target {
        override var isEmojiPageActive = false
        override var isClipboardPageActive = false
        override var isTrackpadActive = false
        override var isDeleteRepeating = false
        override var shiftState = ShiftState.OFF

        var chineseInputState = false
        var showsChinesePredictionsFlag = true
        var barVisible = false
        var autoCaps: Boolean? = null
        var chineseComposing = false
            private set
        var returnLabel: String? = null
            private set
        var returnActive = false
            private set
        var pinyinOptions: List<String> = emptyList()
            private set
        var pinyinSelected = -1
            private set
        var chineseCandidates: List<String> = emptyList()
            private set
        var chinesePredictions: List<String> = emptyList()
            private set
        var englishSuggestions: List<String> = emptyList()
            private set

        override fun isChineseInputState(): Boolean = chineseInputState
        override fun showsChinesePredictions(): Boolean = showsChinesePredictionsFlag
        override fun setSuggestionBarVisible(visible: Boolean) {
            barVisible = visible
        }

        override fun setAutoCaps(on: Boolean) {
            autoCaps = on
        }

        override fun setChineseComposing(active: Boolean) {
            chineseComposing = active
        }

        override fun setReturnKey(label: String, active: Boolean) {
            returnLabel = label
            returnActive = active
        }

        override fun setT9PinyinOptions(options: List<String>, selectedIndex: Int) {
            pinyinOptions = options
            pinyinSelected = selectedIndex
        }

        override fun setChineseCandidates(list: List<String>) {
            chineseCandidates = list
        }

        override fun setChinesePredictions(list: List<String>) {
            chinesePredictions = list
        }

        override fun setSuggestions(list: List<String>) {
            englishSuggestions = list
        }

        override fun setSpellCheckError(error: Boolean) = Unit
    }

    private fun fakeConnection(beforeText: String, onRead: () -> Unit): InputConnection =
        Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java),
        ) { _, method, _ ->
            if (method.name == "getTextBeforeCursor") {
                onRead()
                beforeText
            } else {
                false
            }
        } as InputConnection

    private fun textEditorInfo(inputType: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES): EditorInfo =
        EditorInfo().apply {
            this.inputType = inputType
            this.imeOptions = EditorInfo.IME_ACTION_SEND
        }

    @Test
    fun englishRefreshSharesSingleBeforeCursorIpcBetweenAutoCapsAndQuickType() {
        val target = FakeTarget()
        val lexicon = AssetLexicon.fromData(words = mapOf("hello" to 500L, "help" to 400L))
        val session = InputSession(
            predictor = EnglishPredictor(lexicon),
            chinese = PendingChineseEngine(),
        )
        val info = textEditorInfo()
        session.updateEditorPolicy(info)
        var ipcReads = 0
        val coordinator = SuggestionCoordinator.forTarget(
            targetProvider = { target },
            sessionProvider = { session },
            editorInfoProvider = { info },
            inputModeProvider = { InputMode.ENGLISH },
            connectionProvider = { fakeConnection("Hello. ") { ipcReads++ } },
        )

        coordinator.refresh(refreshAutoCaps = true)

        assertEquals("AutoCaps + QuickType must share a single getTextBeforeCursor IPC", 1, ipcReads)
        assertTrue(target.barVisible)
        assertEquals(true, target.autoCaps)
        assertTrue(target.englishSuggestions.isNotEmpty())
    }

    @Test
    fun contextualEmojiJoinsEnglishQuickTypeSuggestions() {
        val target = FakeTarget()
        val session = InputSession(
            predictor = EnglishPredictor(AssetLexicon.fromData(words = mapOf("happy" to 500L))),
            chinese = PendingChineseEngine(),
        )
        val info = textEditorInfo()
        session.updateEditorPolicy(info)
        val coordinator = SuggestionCoordinator.forTarget(
            targetProvider = { target },
            sessionProvider = { session },
            editorInfoProvider = { info },
            inputModeProvider = { InputMode.ENGLISH },
            connectionProvider = { fakeConnection("happy") {} },
            emojiSuggestionProvider = { listOf("😀") },
        )

        coordinator.refresh(refreshAutoCaps = true)

        assertTrue(target.englishSuggestions.contains("😀"))
    }

    @Test
    fun tappingAnnotatedWordShowsRestoreCandidate() {
        val target = FakeTarget()
        val session = InputSession(
            predictor = EnglishPredictor(AssetLexicon.fromData(words = mapOf("hello" to 500L))),
            chinese = PendingChineseEngine(),
        )
        val info = textEditorInfo()
        session.updateEditorPolicy(info)
        val coordinator = SuggestionCoordinator.forTarget(
            targetProvider = { target },
            sessionProvider = { session },
            editorInfoProvider = { info },
            inputModeProvider = { InputMode.ENGLISH },
            connectionProvider = { fakeConnection("hello ") {} },
        )

        coordinator.annotateCorrection(start = 0, end = 5, original = "helo")
        assertTrue(coordinator.onSelectionUpdateForAnnotation(2, -1, -1))
        assertEquals(listOf("helo"), target.englishSuggestions)
        assertEquals("helo", coordinator.takeAnnotationSuggestion(0)?.commitText)
    }

    @Test
    fun fullPagePickerAndTrackpadFreezeSkipPredictionIpcs() {
        val target = FakeTarget().apply { isEmojiPageActive = true }
        val session = InputSession(
            predictor = EnglishPredictor(AssetLexicon.fromData(words = mapOf("hi" to 100L))),
            chinese = PendingChineseEngine(),
        )
        val info = textEditorInfo()
        session.updateEditorPolicy(info)
        var ipcReads = 0
        val coordinator = SuggestionCoordinator.forTarget(
            targetProvider = { target },
            sessionProvider = { session },
            editorInfoProvider = { info },
            inputModeProvider = { InputMode.ENGLISH },
            connectionProvider = { fakeConnection("hi") { ipcReads++ } },
        )

        coordinator.refresh()
        assertEquals(0, ipcReads)
        assertEquals(null, target.autoCaps)

        // Trackpad active updates Return/composing without reading editor text.
        target.isEmojiPageActive = false
        target.isTrackpadActive = true
        coordinator.refresh()
        assertEquals(0, ipcReads)
        assertEquals(null, target.autoCaps)
        assertTrue(target.returnActive)
    }

    @Test
    fun chineseIdleModeFetchesPredictionsOnlyWhenPlaneAllowsThem() {
        val target = FakeTarget()
        val chineseLexicon = ChineseAssetLexicon.fromData(
            starters = listOf("我", "你"),
            commaContinuations = emptyList(),
            table = mapOf("今天" to listOf("天气", "晚上")),
        )
        val predictor = ChinesePredictor(chineseLexicon)
        val session = InputSession(chinese = PendingChineseEngine())
        val info = textEditorInfo(InputType.TYPE_CLASS_TEXT)
        var ipcReads = 0
        val coordinator = SuggestionCoordinator.forTarget(
            targetProvider = { target },
            sessionProvider = { session },
            editorInfoProvider = { info },
            inputModeProvider = { InputMode.CHINESE_PINYIN },
            connectionProvider = { fakeConnection("今天") { ipcReads++ } },
            chinesePredictorProvider = { predictor },
        )

        coordinator.refresh()
        assertEquals(1, ipcReads)
        assertTrue(target.barVisible)
        assertEquals(false, target.autoCaps)
        assertEquals(listOf("天气", "晚上"), target.chinesePredictions)

        // On non-letter planes where idle predictions are hidden, strip clears without IPC.
        target.showsChinesePredictionsFlag = false
        coordinator.refresh()
        assertEquals(1, ipcReads)
        assertTrue(target.chinesePredictions.isEmpty())
    }

    @Test
    fun passwordFieldHidesEnglishBarAndDisablesAutoCaps() {
        val target = FakeTarget()
        val session = InputSession(
            predictor = EnglishPredictor(AssetLexicon.fromData(words = mapOf("secret" to 100L))),
            chinese = PendingChineseEngine(),
        )
        val info = textEditorInfo(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        var ipcReads = 0
        val coordinator = SuggestionCoordinator.forTarget(
            targetProvider = { target },
            sessionProvider = { session },
            editorInfoProvider = { info },
            inputModeProvider = { InputMode.ENGLISH },
            connectionProvider = { fakeConnection("sec") { ipcReads++ } },
        )

        coordinator.onEditorInfoChanged(info)
        assertFalse(target.barVisible)
        coordinator.refresh()
        assertEquals(0, ipcReads)
        assertFalse(target.barVisible)
        assertEquals(false, target.autoCaps)
        assertTrue(target.englishSuggestions.isEmpty())
    }

    @Test
    fun visiblePasswordOverrideAllowsChineseBarWithoutReadingIdlePredictionContext() {
        val target = FakeTarget()
        val chineseLexicon = ChineseAssetLexicon.fromData(
            starters = listOf("我", "你"),
            commaContinuations = emptyList(),
            table = mapOf("今天" to listOf("天气", "晚上")),
        )
        val predictor = ChinesePredictor(chineseLexicon)
        val session = InputSession(chinese = PendingChineseEngine())
        val info = textEditorInfo(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        )
        var ipcReads = 0
        val coordinator = SuggestionCoordinator.forTarget(
            targetProvider = { target },
            sessionProvider = { session },
            editorInfoProvider = { info },
            inputModeProvider = { InputMode.CHINESE_PINYIN },
            connectionProvider = { fakeConnection("今天") { ipcReads++ } },
            chinesePredictorProvider = { predictor },
        )

        coordinator.onEditorInfoChanged(info)
        coordinator.refresh()
        assertTrue(target.barVisible)
        assertEquals(0, ipcReads)
        assertTrue(target.chinesePredictions.isEmpty())
    }

    @Test
    fun implicitClasslessMultilineShowsBothChineseIdlePredictionsAndEnglishQuickType() {
        val target = FakeTarget()
        val chineseLexicon = ChineseAssetLexicon.fromData(
            starters = listOf("我"),
            commaContinuations = emptyList(),
            table = mapOf("今天" to listOf("天气")),
        )
        val englishLexicon = AssetLexicon.fromData(words = mapOf("hello" to 500L))
        val session = InputSession(
            predictor = EnglishPredictor(englishLexicon),
            chinese = PendingChineseEngine(),
        )
        val info = textEditorInfo(InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        var mode = InputMode.CHINESE_PINYIN
        val coordinator = SuggestionCoordinator.forTarget(
            targetProvider = { target },
            sessionProvider = { session },
            editorInfoProvider = { info },
            inputModeProvider = { mode },
            connectionProvider = {
                fakeConnection(if (mode.isChinese) "今天" else "hel") {}
            },
            chinesePredictorProvider = { ChinesePredictor(chineseLexicon) },
        )

        coordinator.onEditorInfoChanged(info)
        coordinator.refresh()
        assertTrue(target.barVisible)
        assertEquals(listOf("天气"), target.chinesePredictions)

        mode = InputMode.ENGLISH
        coordinator.onEditorInfoChanged(info)
        coordinator.refresh()
        assertTrue(target.barVisible)
        assertTrue(target.englishSuggestions.contains("hello"))
    }
}
