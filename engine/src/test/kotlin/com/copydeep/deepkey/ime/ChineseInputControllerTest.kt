package com.copydeep.deepkey.ime

import com.copydeep.deepkey.core.model.ChineseSchema
import com.copydeep.deepkey.core.spi.ComposingCaretVerification
import com.copydeep.deepkey.core.spi.ComposingReplaceResult
import com.copydeep.deepkey.core.spi.EditorGateway
import com.copydeep.deepkey.core.spi.MainScheduler
import com.copydeep.deepkey.ime.ChineseInputController.InputAction
import com.copydeep.deepkey.ime.chinese.FakeChineseEngine
import com.copydeep.deepkey.ime.chinese.PendingChineseEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChineseInputControllerTest {

    private class FakeEditorGateway : EditorGateway {
        val committed = StringBuilder()
        var composing: String = ""
        var caretInComposing: Int = 0
        var finishCalls = 0
        var editorWriteCalls = 0
        var verifyCaretCalls = 0
        var allowInComposingSelection = true
        var connectionInactive = false
        var verificationOverride: ((String, Int, Int) -> ComposingCaretVerification)? = null

        override fun textBeforeCursor(maxChars: Int): CharSequence? =
            if (connectionInactive) {
                null
            } else {
                (committed.toString() + composing.substring(0, caretInComposing.coerceIn(0, composing.length))).takeLast(maxChars)
            }

        override fun textAfterCursor(maxChars: Int): CharSequence? =
            if (connectionInactive) {
                null
            } else {
                composing.substring(caretInComposing.coerceIn(0, composing.length)).take(maxChars)
            }

        override fun commit(text: String) {
            editorWriteCalls++
            composing = ""
            caretInComposing = 0
            committed.append(text)
        }

        override fun batchEdit(block: () -> Unit) = block()

        override fun setComposingText(text: String) {
            editorWriteCalls++
            composing = text
            caretInComposing = text.length
        }

        override fun setComposingTextWithCaret(text: String, caretIndex: Int): Boolean {
            editorWriteCalls++
            composing = text
            caretInComposing = if (allowInComposingSelection) caretIndex.coerceIn(0, text.length) else text.length
            return allowInComposingSelection
        }

        override fun setSelectionInComposing(
            caretIndex: Int,
            expectedText: String,
            previousCaretIndex: Int,
        ): Boolean {
            editorWriteCalls++
            if (!allowInComposingSelection || composing != expectedText) return false
            caretInComposing = caretIndex.coerceIn(0, composing.length)
            return true
        }

        override fun verifyComposingCaret(
            expectedText: String,
            expectedCaret: Int,
            anchorCaret: Int,
        ): ComposingCaretVerification {
            verifyCaretCalls++
            verificationOverride?.let { return it(expectedText, expectedCaret, anchorCaret) }
            return ComposingCaretVerification.Verified(expectedCaret.coerceIn(0, expectedText.length))
        }

        var failReplace = false
        var unavailableReplace = false

        override fun replaceWithComposing(text: String, existingText: String) {
            if (composing.isEmpty() && committed.endsWith(existingText)) {
                committed.setLength(committed.length - existingText.length)
            }
            composing = text
            caretInComposing = text.length
        }

        override fun tryReplaceWithComposing(text: String, existingText: String): Boolean {
            if (failReplace || unavailableReplace) return false
            replaceWithComposing(text, existingText)
            return true
        }

        override fun tryReplaceWithComposingWithCaret(
            text: String,
            existingText: String,
            caretIndex: Int,
            existingCaretIndex: Int,
        ): Boolean = when (
            tryReplaceWithComposingWithCaretResult(
                text = text,
                existingText = existingText,
                caretIndex = caretIndex,
                existingCaretIndex = existingCaretIndex,
            )
        ) {
            ComposingReplaceResult.REPLACED_AT_END,
            ComposingReplaceResult.REPLACED_AT_CARET,
            -> true
            ComposingReplaceResult.FAILED,
            ComposingReplaceResult.CONNECTION_UNAVAILABLE,
            -> false
        }

        override fun tryReplaceWithComposingWithCaretResult(
            text: String,
            existingText: String,
            caretIndex: Int,
            existingCaretIndex: Int,
        ): ComposingReplaceResult {
            if (unavailableReplace || connectionInactive) return ComposingReplaceResult.CONNECTION_UNAVAILABLE
            if (failReplace) return ComposingReplaceResult.FAILED
            val clampedExisting = existingCaretIndex.coerceIn(0, existingText.length)
            val beforePart = existingText.substring(0, clampedExisting)
            val afterPart = existingText.substring(clampedExisting)
            if (composing.isEmpty() && committed.toString().endsWith(beforePart) && afterPart.isEmpty()) {
                committed.setLength(committed.length - beforePart.length)
            } else if (composing == existingText) {
                // In-place replace
            }
            composing = text
            val clampedNew = caretIndex.coerceIn(0, text.length)
            return if (clampedNew < text.length && allowInComposingSelection) {
                caretInComposing = clampedNew
                ComposingReplaceResult.REPLACED_AT_CARET
            } else {
                caretInComposing = text.length
                ComposingReplaceResult.REPLACED_AT_END
            }
        }

        override fun clearComposing() {
            editorWriteCalls++
            composing = ""
            caretInComposing = 0
        }

        override fun finishComposing() {
            editorWriteCalls++
            committed.append(composing)
            composing = ""
            caretInComposing = 0
            finishCalls++
        }

        override fun space() {
            commit(" ")
        }
    }

    private class FakeScheduler : MainScheduler {
        val scheduled = mutableListOf<Runnable>()
        override fun post(runnable: Runnable) {
            scheduled += runnable
        }
        override fun postDelayed(runnable: Runnable, delayMs: Long) {
            scheduled += runnable
        }
        override fun removeCallbacks(runnable: Runnable) {
            scheduled.remove(runnable)
        }
    }

    @Test
    fun controllerComposesSelectsPrefixAndRestoresAcrossRotation() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val engine = FakeChineseEngine()
        val session = InputSession(chinese = engine)
        var clearedCandidates = 0
        val fieldKey = EditorFieldKey("com.app", 1, 1, null)

        val controller = ChineseInputController(
            editor = editor,
            onClearCandidates = { clearedCandidates++ },
            sessionProvider = { session },
            scheduler = scheduler,
            settleMs = 1500L,
            isChineseMode = { true },
            canCompose = { true },
        )
        controller.onStartInputView(fieldKey)

        // Lowercase pinyin composes; uppercase commits literal pinyin first and returns false.
        assertTrue(controller.inputChar("n"))
        assertTrue(controller.inputChar("i"))
        assertTrue(controller.isComposing)
        assertEquals("ni", editor.composing)

        // Rotation preserves composing and re-marks text on the same field.
        controller.onConfigurationChanged()
        controller.onFinishInputView() // ignored during rotation
        assertEquals(0, clearedCandidates)
        editor.finishComposing() // simulate framework committing text on view recreation
        assertEquals("ni", editor.committed.toString())

        controller.onStartInputView(fieldKey, restarting = true)
        assertEquals("ni", editor.composing)
        assertTrue(controller.isComposing)

        // Candidate selection commits Chinese cleanly.
        assertTrue(controller.selectCandidate(0))
        assertFalse(controller.isComposing)
        assertEquals("你", editor.committed.toString())

        // Normal finish clears candidates.
        controller.reset()
        controller.onFinishInputView()
        assertEquals(1, clearedCandidates)
    }

    @Test
    fun lowercaseAsciiLettersComposePinyin() {
        for (ch in 'a'..'z') {
            assertEquals(
                "lowercase '$ch' should compose pinyin",
                InputAction.PINYIN_LETTER,
                ChineseInputController.classifyInput(ch.toString()),
            )
        }
    }

    @Test
    fun uppercaseAsciiLettersCommitAsLiteralCharacters() {
        for (ch in 'A'..'Z') {
            assertEquals(
                "uppercase '$ch' should commit directly",
                InputAction.UPPERCASE_LITERAL,
                ChineseInputController.classifyInput(ch.toString()),
            )
        }
    }

    @Test
    fun digitsPunctuationAndMultiCharStringsAreNonLetters() {
        for (sample in listOf("", "0", "9", "，", "。", "?", "AB", "ni", "Ā", "ü")) {
            assertEquals(
                "sample '$sample' should classify as non-letter",
                InputAction.NON_LETTER,
                ChineseInputController.classifyInput(sample),
            )
        }
    }

    @Test
    fun editorFieldKeyDistinguishesImeOptionsAndFieldName() {
        val a = EditorFieldKey("com.app", 1, 0, null, imeOptions = 2, fieldName = "user")
        val b = EditorFieldKey("com.app", 1, 0, null, imeOptions = 6, fieldName = "user")
        val c = EditorFieldKey("com.app", 1, 0, null, imeOptions = 2, fieldName = "email")
        assertNotEquals(a, b)
        assertNotEquals(a, c)
    }

    @Test
    fun t9TapCaretSyncTrackpadMoveAndDeleteUseInComposingPosition() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val engine = PendingChineseEngine(ChineseSchema.T9)
        val session = InputSession(chinese = engine)
        val fieldKey = EditorFieldKey("com.app", 1, 1, null)
        val controller = ChineseInputController(
            editor = editor,
            onClearCandidates = {},
            sessionProvider = { session },
            scheduler = scheduler,
            settleMs = 1500L,
            isChineseMode = { true },
            canCompose = { true },
        )
        controller.onStartInputView(fieldKey)
        for (digit in "64426") assertTrue(controller.inputT9Token(digit))
        assertEquals("64426", editor.composing)
        assertEquals(5, editor.caretInComposing)

        // Direct editor tap inside the marked span syncs the T9 caret.
        assertTrue(controller.onEditorSelectionInsideComposing(0, 5, 2, 2))
        assertEquals(2, session.chineseComposing?.caretIndex)

        // Trackpad left moves inside the composing span without committing it.
        assertEquals(
            ChineseInputController.MoveInComposingResult.MOVED,
            controller.moveCursorInComposing(-1),
        )
        assertEquals(1, editor.caretInComposing)
        assertEquals("64426", editor.composing)
        assertEquals("", editor.committed.toString())
        assertTrue(controller.finishTrackpadCursorMove())
        assertEquals("64426", editor.composing)

        // Delete removes the raw token before the caret instead of the tail.
        assertTrue(controller.delete())
        assertEquals("4426", editor.composing)
        assertEquals(0, editor.caretInComposing)
        assertEquals("64426".length - 1, editor.composing.length)
    }

    @Test
    fun onEngineReadyPreservesT9MidSpanCaretWithoutPullingTailCaretBackward() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val pending = PendingChineseEngine(ChineseSchema.T9)
        val session = InputSession(chinese = pending)
        val fieldKey = EditorFieldKey("com.app", 1, 1, null)
        val controller = ChineseInputController(
            editor = editor,
            onClearCandidates = {},
            sessionProvider = { session },
            scheduler = scheduler,
            settleMs = 1500L,
            isChineseMode = { true },
            canCompose = { true },
        )
        controller.onStartInputView(fieldKey)
        for (digit in "64426") assertTrue(controller.inputT9Token(digit))
        val bufferedTail = session.chineseComposing!!
        assertEquals("64426", bufferedTail.text)
        assertEquals(5, bufferedTail.caretIndex)

        // Swap in a cursor-capable engine whose restored display expands to "ni hao" (len 6).
        fun createExpandedT9Engine(): com.copydeep.deepkey.core.model.ChineseEngine {
            var current: com.copydeep.deepkey.core.model.ComposingState? = null
            return object : com.copydeep.deepkey.core.model.ChineseEngine {
                override val schema = ChineseSchema.T9
                override val composing get() = current
                override val supportsInComposingCursor = true
                override fun literalText(): String? = current?.text
                override fun input(letter: Char) = current
                override fun backspace() = current
                override fun select(index: Int) = null
                override fun commit(): String? = null
                override fun syncComposingCaret(caretIndex: Int): com.copydeep.deepkey.core.model.ComposingState? {
                    val state = current ?: return null
                    val clamped = caretIndex.coerceIn(0, state.text.length)
                    current = state.copy(caretIndex = clamped)
                    return current
                }
                override fun restore(buffer: String, lockedPinyin: String?): com.copydeep.deepkey.core.model.ComposingState {
                    val restored = com.copydeep.deepkey.core.model.ComposingState(
                        text = "ni hao",
                        candidates = listOf("你好"),
                        rawBuffer = buffer,
                        lockedPinyin = lockedPinyin,
                        caretIndex = "ni hao".length,
                    )
                    current = restored
                    return restored
                }
                override fun reset() {
                    current = null
                }
            }
        }

        // Case 1: Tail caret during cold start must stay at the expanded tail (6), not pull to 5.
        session.replaceChineseEngine(createExpandedT9Engine())
        controller.onEngineReady(
            bufferedPinyin = bufferedTail.rawBuffer,
            lockedPinyin = bufferedTail.lockedPinyin,
            bufferedText = bufferedTail.text,
            bufferedCaretIndex = bufferedTail.caretIndex,
        )
        assertEquals("ni hao", editor.composing)
        assertEquals(6, editor.caretInComposing)

        // Case 2: Genuine mid-span caret (2 in "64426") is preserved across engine handoff.
        session.replaceChineseEngine(createExpandedT9Engine())
        controller.onEngineReady(
            bufferedPinyin = "64426",
            lockedPinyin = null,
            bufferedText = "64426",
            bufferedCaretIndex = 2,
        )
        assertEquals("ni hao", editor.composing)
        assertEquals(2, editor.caretInComposing)
    }

    @Test
    fun restoreMatchesProvisionalT9EditorTextWhenRestoredStateExpandsToFullPinyin() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        var currentState: com.copydeep.deepkey.core.model.ComposingState? = null
        val t9Engine = object : com.copydeep.deepkey.core.model.ChineseEngine {
            override val schema = com.copydeep.deepkey.core.model.ChineseSchema.T9
            override val composing get() = currentState
            override val supportsInComposingCursor = true
            override fun literalText(): String? = currentState?.text
            override fun syncComposingCaret(caretIndex: Int): com.copydeep.deepkey.core.model.ComposingState? {
                val state = currentState ?: return null
                currentState = state.copy(caretIndex = caretIndex.coerceIn(0, state.text.length))
                return currentState
            }
            override fun input(letter: Char) = input(letter, null)
            override fun input(
                letter: Char,
                tapHint: com.copydeep.deepkey.core.model.PinyinTapHint?,
            ): com.copydeep.deepkey.core.model.ComposingState {
                // Simulate provisional/pending echo displaying "64426" before full Rime resolves.
                val raw = (currentState?.rawBuffer.orEmpty()) + letter
                val next = com.copydeep.deepkey.core.model.ComposingState(
                    text = raw,
                    candidates = emptyList(),
                    rawBuffer = raw,
                )
                currentState = next
                return next
            }
            override fun backspace() = null
            override fun select(index: Int) = null
            override fun commit(): String? = null
            override fun restore(buffer: String, lockedPinyin: String?): com.copydeep.deepkey.core.model.ComposingState {
                // After rotation, Rime resolves the raw T9 digits into full spaced pinyin.
                val restored = com.copydeep.deepkey.core.model.ComposingState(
                    text = "ni hao",
                    candidates = listOf("你好"),
                    rawBuffer = buffer,
                    lockedPinyin = lockedPinyin,
                )
                currentState = restored
                return restored
            }
            override fun reset() {
                currentState = null
            }
        }
        val session = InputSession(chinese = t9Engine)
        val fieldKey = EditorFieldKey("com.app", 1, 1, null)
        val controller = ChineseInputController(
            editor = editor,
            onClearCandidates = {},
            sessionProvider = { session },
            scheduler = scheduler,
            settleMs = 1500L,
            isChineseMode = { true },
            canCompose = { true },
        )
        controller.onStartInputView(fieldKey)
        for (digit in "64426") {
            assertTrue(controller.inputT9Token(digit))
        }
        assertEquals("64426", editor.composing)

        // Rotation that runs onFinishInputView before onStartInputView commits "64426" to editor
        // and resets the engine session while keeping pendingComposition ("64426").
        controller.onFinishInputView()
        assertEquals("64426", editor.committed.toString())
        assertFalse(controller.isComposing)

        controller.onStartInputView(fieldKey, restarting = true)
        assertTrue("composition should be restored instead of dropped", controller.isComposing)
        assertEquals("ni hao", editor.composing)
        assertEquals(6, editor.caretInComposing)
        assertEquals("provisional digits must be replaced without duplication", "", editor.committed.toString())
    }

    @Test
    fun activityRecreationRotationCallingOnFinishInputPreservesChineseComposition() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val engine = FakeChineseEngine()
        val session = InputSession(chinese = engine)
        val fieldKey = EditorFieldKey("com.app", 1, 1, null)
        val controller = ChineseInputController(
            editor = editor,
            onClearCandidates = {},
            sessionProvider = { session },
            scheduler = scheduler,
            settleMs = 1500L,
            isChineseMode = { true },
            canCompose = { true },
        )

        controller.onStartInputView(fieldKey)
        assertTrue(controller.inputChar("n"))
        assertTrue(controller.inputChar("i"))
        assertEquals("ni", editor.composing)

        // Standard Activity recreation order on rotation:
        // onConfigurationChanged -> onFinishInputView -> onFinishInput -> onStartInputView.
        controller.onConfigurationChanged()
        controller.onFinishInputView()
        controller.onFinishInput()
        editor.finishComposing()
        assertEquals("ni", editor.committed.toString())

        controller.onStartInputView(fieldKey, restarting = false)
        assertTrue("composition must survive onFinishInput during rotation", controller.isComposing)
        assertEquals("ni", editor.composing)
        assertEquals("", editor.committed.toString())

        // Non-rotation onFinishInput clears the active Rime session cleanly.
        controller.reset()
        assertTrue(controller.inputChar("n"))
        assertTrue(controller.isComposing)
        controller.onFinishInput()
        assertFalse("non-rotation onFinishInput must reset active composing session", controller.isComposing)
    }

    @Test
    fun rotationRestoreResetsChineseSessionWhenReplaceWithComposingFails() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val engine = FakeChineseEngine()
        val session = InputSession(chinese = engine)
        val fieldKey = EditorFieldKey("com.app", 1, 1, null)
        val controller = ChineseInputController(
            editor = editor,
            onClearCandidates = {},
            sessionProvider = { session },
            scheduler = scheduler,
            settleMs = 1500L,
            isChineseMode = { true },
            canCompose = { true },
        )

        controller.onStartInputView(fieldKey)
        assertTrue(controller.inputChar("n"))
        assertTrue(controller.inputChar("i"))
        controller.onConfigurationChanged()
        controller.onFinishInputView()
        editor.finishComposing()

        editor.failReplace = true
        controller.onStartInputView(fieldKey, restarting = false)
        assertFalse("failed replaceWithComposing must reset composing instead of risking duplicate text", controller.isComposing)
        assertEquals("", editor.composing)
    }

    @Test
    fun qwertyTrackpadClampsInComposingSpaceSelectsPrefixAndUndoRestoresPinyin() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val bridge = object : com.copydeep.deepkey.ime.chinese.RimeChineseEngine.NativeBridge {
            var current = ""
            private val menuMap = mapOf(
                "nihao" to listOf("你好" to 5, "你" to 2),
                "ni" to listOf("你" to 2, "拟" to 2),
                "hao" to listOf("好" to 3),
                "nih" to listOf("你" to 2),
                "h" to listOf("和" to 1),
            )
            override fun selectSchema(session: Long, schemaId: String) = true
            override fun setOption(session: Long, option: String, value: Boolean) = Unit
            override fun setInput(session: Long, input: String): Boolean {
                current = input
                return true
            }
            override fun menu(session: Long, limit: Int, spans: IntArray, comments: Array<String?>?): Array<String> {
                val rows = menuMap[current].orEmpty().take(limit)
                spans[0] = 0
                return Array(rows.size) { i ->
                    spans[i + 1] = rows[i].second
                    rows[i].first
                }
            }
            override fun select(session: Long, index: Int): String {
                val row = menuMap[current]?.getOrNull(index) ?: return ""
                current = current.substring(row.second.coerceAtMost(current.length))
                return row.first
            }
            override fun clear(session: Long) { current = "" }
            override fun destroySession(session: Long) = Unit
        }
        val engine = com.copydeep.deepkey.ime.chinese.RimeChineseEngine(
            session = 1L,
            initialSchema = com.copydeep.deepkey.core.model.ChineseSchema.QWERTY,
            initialPinyinCorrection = false,
            initialMixedEnglish = false,
            bridge = bridge,
        )
        val session = InputSession(chinese = engine)
        val controller = ChineseInputController(
            editor = editor,
            onClearCandidates = {},
            sessionProvider = { session },
            scheduler = scheduler,
            settleMs = 1500L,
            isChineseMode = { true },
            canCompose = { true },
        )
        controller.onStartInputView(EditorFieldKey("com.app", 1, 1, null))

        for (ch in "nihao") assertTrue(controller.inputChar(ch.toString()))
        assertEquals("nihao", editor.composing)
        assertEquals(5, editor.caretInComposing)

        // Trackpad right at end clamps cleanly without exiting composing.
        assertEquals(ChineseInputController.MoveInComposingResult.CLAMPED, controller.moveCursorInComposing(1))

        // Trackpad left 3 steps -> `ni|hao`, release -> queries prefix "ni".
        assertEquals(ChineseInputController.MoveInComposingResult.MOVED, controller.moveCursorInComposing(-1))
        assertEquals(ChineseInputController.MoveInComposingResult.MOVED, controller.moveCursorInComposing(-1))
        assertEquals(ChineseInputController.MoveInComposingResult.MOVED, controller.moveCursorInComposing(-1))
        assertEquals(2, editor.caretInComposing)
        assertTrue(controller.finishTrackpadCursorMove())
        assertTrue(session.isChinesePrefixQueryActive)
        assertEquals(listOf("你", "拟"), session.chineseComposing?.candidates)

        // Space in prefixQueryMode selects "你" -> keeps composing as `你hao|` with caret at end!
        assertTrue(controller.space())
        assertTrue(controller.isComposing)
        assertEquals("你hao", editor.composing)
        assertEquals(4, editor.caretInComposing)
        assertFalse(session.isChinesePrefixQueryActive)
        assertEquals(listOf("好"), session.chineseComposing?.candidates)

        // Own selection echo `(4, 4)` from setComposingText("你hao") must NOT wipe undo memory.
        assertFalse(controller.onEditorSelectionInsideComposing(0, 4, 4, 4))

        // Zero-net-displacement trackpad drag (left 1 then back right 1) preserves undo memory!
        assertEquals(ChineseInputController.MoveInComposingResult.MOVED, controller.moveCursorInComposing(-1))
        assertEquals(ChineseInputController.MoveInComposingResult.MOVED, controller.moveCursorInComposing(1))
        assertTrue(controller.finishTrackpadCursorMove())

        // Immediate Delete restores "你" back to "ni" -> `nihao|` with caret at end!
        assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
        assertEquals("nihao", editor.composing)
        assertEquals(5, editor.caretInComposing)
        assertEquals(listOf("你好", "你"), session.chineseComposing?.candidates)

        // Direct tap at start `|nihao` (caret = 0): Delete returns BLOCKED_AT_START with ZERO editor calls!
        assertFalse(controller.onEditorSelectionInsideComposing(0, 5, 5, 5)) // consume own echo
        assertTrue(controller.onEditorSelectionInsideComposing(0, 5, 0, 0))
        val writesBeforeBlockedDelete = editor.editorWriteCalls
        assertEquals(ChineseInputController.DeleteResult.BLOCKED_AT_START, controller.deleteWithResult())
        assertEquals("Blocked delete at caret 0 must not touch editor", writesBeforeBlockedDelete, editor.editorWriteCalls)
        assertEquals("nihao", editor.composing)

        // Mixed `你hao|` + Return (commitTypedLetters) commits literal "你hao".
        assertTrue(controller.selectCandidate(1)) // picks "你" -> `你hao|`
        assertEquals("你hao", editor.composing)
        assertTrue(controller.commitTypedLetters())
        assertFalse(controller.isComposing)
        assertEquals("你hao", editor.committed.toString())

        // Auto-commit when deleting final remaining pinyin after undo memory was cleared.
        editor.committed.setLength(0)
        for (ch in "nih") assertTrue(controller.inputChar(ch.toString()))
        assertTrue(controller.selectCandidate(0)) // picks "你" -> `你h|`
        assertFalse(controller.onEditorSelectionInsideComposing(0, 2, 2, 2)) // own echo
        assertTrue(controller.onEditorSelectionInsideComposing(0, 2, 1, 1)) // move cursor clears undo
        assertTrue(controller.onEditorSelectionInsideComposing(0, 2, 2, 2)) // back to end
        assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
        assertFalse(controller.isComposing)
        assertEquals("你", editor.committed.toString())
    }

    @Test
    fun nonBatchingIntermediateEndEchoDoesNotSnapCaretBackToEnd() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val bridge = object : com.copydeep.deepkey.ime.chinese.RimeChineseEngine.NativeBridge {
            var current = ""
            override fun selectSchema(session: Long, schemaId: String) = true
            override fun setOption(session: Long, option: String, value: Boolean) = Unit
            override fun setInput(session: Long, input: String): Boolean { current = input; return true }
            override fun menu(session: Long, limit: Int, spans: IntArray, comments: Array<String?>?): Array<String> =
                arrayOf("你好").also { spans[0] = 0; spans[1] = current.length }
            override fun select(session: Long, index: Int): String = "你好"
            override fun clear(session: Long) { current = "" }
            override fun destroySession(session: Long) = Unit
        }
        val engine = com.copydeep.deepkey.ime.chinese.RimeChineseEngine(
            session = 1L,
            initialSchema = com.copydeep.deepkey.core.model.ChineseSchema.QWERTY,
            initialPinyinCorrection = false,
            initialMixedEnglish = false,
            bridge = bridge,
        )
        val session = InputSession(chinese = engine)
        val controller = ChineseInputController(
            editor = editor,
            onClearCandidates = {},
            sessionProvider = { session },
            scheduler = scheduler,
            settleMs = 1500L,
            isChineseMode = { true },
            canCompose = { true },
        )
        controller.onStartInputView(EditorFieldKey("com.app", 1, 1, null))

        for (ch in "nihao") controller.inputChar(ch.toString())
        controller.onEditorSelectionInsideComposing(0, 5, 5, 5) // consume own echo
        assertTrue(controller.onEditorSelectionInsideComposing(0, 5, 2, 2)) // user taps `ni|hao`
        assertTrue(controller.inputChar("m")) // `nim|hao`, caret = 3, spanLen = 6

        // Non-batching editor emits transient end `(6, 6)` before `(6, 3)` -> both must be ignored as echoes!
        assertFalse(controller.onEditorSelectionInsideComposing(0, 6, 6, 6))
        assertEquals(3, session.chineseComposing?.caretIndex)
        assertFalse(controller.onEditorSelectionInsideComposing(0, 6, 3, 3))
        assertEquals(3, session.chineseComposing?.caretIndex)

        // Subsequent genuine user tap at `(6, 1)` IS processed.
        assertTrue(controller.onEditorSelectionInsideComposing(0, 6, 1, 1))
        assertEquals(1, session.chineseComposing?.caretIndex)
    }

    @Test
    fun expiredPendingOwnSelectionDoesNotSwallowLaterGenuineUserTap() {
        var nowMs = 1000L
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val bridge = object : com.copydeep.deepkey.ime.chinese.RimeChineseEngine.NativeBridge {
            var current = ""
            override fun selectSchema(session: Long, schemaId: String) = true
            override fun setOption(session: Long, option: String, value: Boolean) = Unit
            override fun setInput(session: Long, input: String): Boolean { current = input; return true }
            override fun menu(session: Long, limit: Int, spans: IntArray, comments: Array<String?>?): Array<String> =
                arrayOf("你").also { spans[0] = 0; spans[1] = current.length }
            override fun select(session: Long, index: Int): String = "你"
            override fun clear(session: Long) { current = "" }
            override fun destroySession(session: Long) = Unit
        }
        val engine = com.copydeep.deepkey.ime.chinese.RimeChineseEngine(
            session = 1L,
            initialSchema = com.copydeep.deepkey.core.model.ChineseSchema.QWERTY,
            initialPinyinCorrection = false,
            initialMixedEnglish = false,
            bridge = bridge,
        )
        val session = InputSession(chinese = engine)
        val controller = ChineseInputController(
            editor = editor,
            onClearCandidates = {},
            sessionProvider = { session },
            scheduler = scheduler,
            settleMs = 1500L,
            isChineseMode = { true },
            canCompose = { true },
            clockMs = { nowMs },
        )
        controller.onStartInputView(EditorFieldKey("com.app", 1, 1, null))

        for (ch in "nihao") controller.inputChar(ch.toString())
        // Simulate trackpad overshoot 5 -> 2 -> 1 -> 2, and editor coalescing directly to (5, 2)
        // which leaves a dangling (5, 1) entry from the intermediate step.
        controller.moveCursorInComposing(-1)
        controller.moveCursorInComposing(-1)
        controller.moveCursorInComposing(-1) // caret 2
        controller.moveCursorInComposing(-1) // caret 1
        controller.moveCursorInComposing(1)  // caret 2
        controller.finishTrackpadCursorMove()
        assertFalse(controller.onEditorSelectionInsideComposing(0, 5, 2, 2))

        // After echo timeout (> 500ms), a genuine finger tap at caret = 1 MUST be processed, not swallowed.
        nowMs += 600L
        assertTrue(controller.onEditorSelectionInsideComposing(0, 5, 1, 1))
        assertEquals(1, session.chineseComposing?.caretIndex)
    }

    @Test
    fun matchVerifiedCaretResolvesNormalRejectedClampedAndUnreadableContext() {
        // Host moved as requested (expectedCaret preferred even for repeated characters).
        assertEquals(2, InputController.matchVerifiedCaret("aaaa", "aa", "aa", expectedCaret = 2, anchorCaret = 4))
        // Host silently rejected setSelection (D3 scenario: cursor stayed at end = 5).
        assertEquals(5, InputController.matchVerifiedCaret("nihao", "nihao", "", expectedCaret = 0, anchorCaret = 5))
        // Host rejected setSelection with getSurroundingText=null fallback (partial null safe).
        assertEquals(5, InputController.matchVerifiedCaret("nihao", "前nihao", null, expectedCaret = 0, anchorCaret = 5))
        // Host clamped setSelection to max=2 (`ni|hao`).
        assertEquals(2, InputController.matchVerifiedCaret("nihao", "ni", "hao", expectedCaret = 4, anchorCaret = 5))
        // Host returned null/empty context (`raw_strict` / `empty_echo_raw`) -> null (Unverified).
        assertEquals(null, InputController.matchVerifiedCaret("nihao", null, null, expectedCaret = 0, anchorCaret = 5))
        assertEquals(null, InputController.matchVerifiedCaret("nihao", "", "", expectedCaret = 0, anchorCaret = 5))
    }

    @Test
    fun finishTrackpadSkipsVerificationIpcWhenEchoAlreadyAcked() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val engine = newRealQwertyEngine()
        val session = InputSession(chinese = engine)
        val controller = newRealController(editor, session, scheduler)

        for (ch in "nihao") controller.inputChar(ch.toString())
        controller.moveCursorInComposing(-1)
        controller.moveCursorInComposing(-1) // caret 3
        // Editor already echoed back final caret = 3 before finger release.
        assertFalse(controller.onEditorSelectionInsideComposing(0, 5, 3, 3))

        editor.verifyCaretCalls = 0
        assertTrue(controller.finishTrackpadCursorMove())
        assertEquals(0, editor.verifyCaretCalls)
        assertEquals(3, session.chineseComposing?.caretIndex)
    }

    @Test
    fun finishTrackpadReconcilesSilentlyRejectedSetSelectionAndRestoresDeleteAndUndo() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val engine = newRealQwertyEngine()
        val session = InputSession(chinese = engine)
        val controller = newRealController(editor, session, scheduler)

        // Create a partial selection with active undo memory: `你hao|` (len = 4, caret = 4).
        for (ch in "nihao") controller.inputChar(ch.toString())
        assertTrue(controller.selectCandidate(0))
        assertEquals("你hao", session.chineseComposing?.text)
        assertEquals(4, session.chineseComposing?.caretIndex)

        // Simulate cross-process Binder IPC: setSelectionInComposing returns true
        // optimistically while the host silently rejects setSelection (cursor stays at 4).
        editor.verificationOverride = { _, _, anchor -> ComposingCaretVerification.Corrected(anchor) }
        repeat(4) { controller.moveCursorInComposing(-1) }
        assertEquals(0, session.chineseComposing?.caretIndex) // optimistic during drag

        assertTrue(controller.finishTrackpadCursorMove())
        assertEquals(1, editor.verifyCaretCalls)
        // Caret reconciled back to 4 (NoNetMove), undo memory preserved!
        assertEquals(4, session.chineseComposing?.caretIndex)
        assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
        assertEquals("nihao", session.chineseComposing?.text)
        assertEquals(5, session.chineseComposing?.caretIndex)

        // Drag to 0 again on plain "nihao" while host rejects setSelection -> Delete MUST delete 'o', NOT block!
        repeat(5) { controller.moveCursorInComposing(-1) }
        assertTrue(controller.finishTrackpadCursorMove())
        assertEquals(5, session.chineseComposing?.caretIndex)
        assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
        assertEquals("niha", session.chineseComposing?.text)
    }

    @Test
    fun finishTrackpadReconcilesClampedSetSelectionAndUnverifiedContextFallback() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val engine = newRealQwertyEngine()
        val session = InputSession(chinese = engine)
        val controller = newRealController(editor, session, scheduler)

        for (ch in "nihao") controller.inputChar(ch.toString())
        // Host clamps setSelection(4, 4) -> 2 (`ni|hao`).
        editor.verificationOverride = { _, _, _ -> ComposingCaretVerification.Corrected(2) }
        controller.moveCursorInComposing(-1) // expects 4
        // Even if host emitted a mismatched clamped echo during drag, release still verifies.
        assertFalse(controller.onEditorSelectionInsideComposing(0, 5, 2, 2))
        assertTrue(controller.finishTrackpadCursorMove())
        assertEquals(2, session.chineseComposing?.caretIndex)
        assertTrue(session.isChinesePrefixQueryActive)

        // Host rejects setSelection AND returns Unverified (e.g. raw_strict null context) -> commitTypedLetters().
        editor.verificationOverride = { _, _, _ -> ComposingCaretVerification.Unverified }
        controller.moveCursorInComposing(-1)
        assertTrue(controller.finishTrackpadCursorMove())
        assertFalse(controller.isComposing)
        assertEquals("nihao", editor.committed.toString())
    }

    @Test
    fun midSpanEditReconcilesRejectedSetSelectionBeforeNextDelete() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val engine = newRealQwertyEngine()
        val session = InputSession(chinese = engine)
        val controller = newRealController(editor, session, scheduler)

        for (ch in "nihao") controller.inputChar(ch.toString())
        // User taps directly at `ni|hao` (handled by host EditText, not IC.setSelection).
        assertTrue(controller.onEditorSelectionInsideComposing(0, 5, 2, 2))
        assertEquals(2, session.chineseComposing?.caretIndex)

        // Insert 'm' -> `setComposingTextWithCaret("nimhao", 3)`. Host rejects IC.setSelection(3, 3)
        // and echoes sel=6 (swallowed by allowIntermediateEnd), keeping caret=3 unacked.
        controller.inputChar("m")
        assertEquals("nimhao", session.chineseComposing?.text)
        assertEquals(3, session.chineseComposing?.caretIndex)
        assertFalse(controller.onEditorSelectionInsideComposing(0, 6, 6, 6))

        // Next Delete reconciles via FIFO sync barrier -> detects real caret = 6 -> deletes 'o' instead of 'm'!
        editor.verificationOverride = { _, _, _ -> ComposingCaretVerification.Corrected(6) }
        assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
        assertEquals("nimha", session.chineseComposing?.text)
        assertEquals(5, session.chineseComposing?.caretIndex)
    }

    @Test
    fun midSpanEditImmediatelySyncsEngineToEndWhenSetSelectionReturnsFalse() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val engine = newRealQwertyEngine()
        val session = InputSession(chinese = engine)
        val controller = newRealController(editor, session, scheduler)

        for (ch in "nihao") controller.inputChar(ch.toString())
        // User taps directly at `ni|hao`.
        assertTrue(controller.onEditorSelectionInsideComposing(0, 5, 2, 2))
        assertEquals(2, session.chineseComposing?.caretIndex)

        // Host explicitly rejects InputConnection.setSelection() (returns false).
        editor.allowInComposingSelection = false
        controller.inputChar("m")

        // Text became "nimhao", editor caret landed at end (6), and engine MUST immediately
        // sync to 6 (not remain at 3) so subsequent delete/insert act on the true end!
        assertEquals("nimhao", editor.composing)
        assertEquals(6, editor.caretInComposing)
        assertEquals("nimhao", session.chineseComposing?.text)
        assertEquals(6, session.chineseComposing?.caretIndex)
        assertFalse(session.isChinesePrefixQueryActive)

        // Even after host echoes end selection, next delete removes trailing 'o' (not mid 'm').
        assertFalse(controller.onEditorSelectionInsideComposing(0, 6, 6, 6))
        assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
        assertEquals("nimha", session.chineseComposing?.text)
        assertEquals(5, session.chineseComposing?.caretIndex)

        // Next insert appends at end (not mid-span).
        controller.inputChar("o")
        assertEquals("nimhao", session.chineseComposing?.text)
        assertEquals(6, session.chineseComposing?.caretIndex)
    }

    @Test
    fun rotationRestoreHandlesExplicitAndSilentMidSpanSetSelectionRejection() {
        val fieldKey = EditorFieldKey("com.app", 1, 1, null)

        // Case 1: explicit rejection (REPLACED_AT_END) immediately syncs engine caret to end.
        run {
            val editor = FakeEditorGateway()
            val scheduler = FakeScheduler()
            val engine = newRealQwertyEngine()
            val session = InputSession(chinese = engine)
            val controller = newRealController(editor, session, scheduler)

            for (ch in "nihao") controller.inputChar(ch.toString())
            assertTrue(controller.onEditorSelectionInsideComposing(0, 5, 2, 2))
            editor.caretInComposing = 2

            controller.onConfigurationChanged()
            controller.onFinishInputView()
            editor.allowInComposingSelection = false
            controller.onStartInputView(fieldKey, restarting = true)

            assertEquals("nihao", session.chineseComposing?.text)
            assertEquals(5, session.chineseComposing?.caretIndex)
            assertFalse(session.isChinesePrefixQueryActive)

            // Next delete removes trailing 'o' rather than mid-span 'i'.
            assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
            assertEquals("niha", session.chineseComposing?.text)
            assertEquals(4, session.chineseComposing?.caretIndex)
        }

        // Case 2: optimistic true (REPLACED_AT_CARET) while host silently left caret at end ->
        // midSpanCaretUnacked is armed so next delete runs FIFO verifyComposingCaret and reconciles to end.
        run {
            val editor = FakeEditorGateway()
            val scheduler = FakeScheduler()
            val engine = newRealQwertyEngine()
            val session = InputSession(chinese = engine)
            val controller = newRealController(editor, session, scheduler)

            for (ch in "nihao") controller.inputChar(ch.toString())
            assertTrue(controller.onEditorSelectionInsideComposing(0, 5, 2, 2))
            editor.caretInComposing = 2

            controller.onConfigurationChanged()
            controller.onFinishInputView()
            controller.onStartInputView(fieldKey, restarting = true)
            assertEquals(2, session.chineseComposing?.caretIndex)

            editor.verifyCaretCalls = 0
            editor.verificationOverride = { _, _, _ -> ComposingCaretVerification.Corrected(5) }
            assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
            assertEquals(1, editor.verifyCaretCalls)
            assertEquals("niha", session.chineseComposing?.text)
            assertEquals(4, session.chineseComposing?.caretIndex)
        }
    }

    @Test
    fun rotationRestoreFromPendingSnapshotPreservesCommittedMixedEnglishAndCustomPhraseCasing() {
        val fieldKey = EditorFieldKey("com.app", 1, 1, null)

        // Scenario 1: Real MixedEnglish ("iPhone") selected inside composing span + remaining "hao".
        run {
            val editor = FakeEditorGateway()
            val scheduler = FakeScheduler()
            val bridge = object : com.copydeep.deepkey.ime.chinese.RimeChineseEngine.NativeBridge {
                var current = ""
                override fun selectSchema(session: Long, schemaId: String) = true
                override fun setOption(session: Long, option: String, value: Boolean) = Unit
                override fun setInput(session: Long, input: String): Boolean { current = input; return true }
                override fun menu(session: Long, limit: Int, spans: IntArray, comments: Array<String?>?): Array<String> =
                    when (current) {
                        "wodeiphonehao" -> arrayOf("我的").also { spans[0] = 0; spans[1] = 4 }
                        "hao" -> arrayOf("好").also { spans[0] = 0; spans[1] = 3 }
                        else -> emptyArray()
                    }
                override fun select(session: Long, index: Int): String = when (current) {
                    "wodeiphonehao" -> { current = "iphonehao"; "我的" }
                    "hao" -> { current = ""; "好" }
                    else -> ""
                }
                override fun clear(session: Long) { current = "" }
                override fun destroySession(session: Long) = Unit
            }
            val engine = com.copydeep.deepkey.ime.chinese.RimeChineseEngine(
                session = 1L,
                initialSchema = com.copydeep.deepkey.core.model.ChineseSchema.QWERTY,
                initialPinyinCorrection = false,
                initialMixedEnglish = true,
                bridge = bridge,
            )
            val session = InputSession(chinese = engine)
            val controller = newRealController(editor, session, scheduler)

            for (ch in "wodeiphonehao") controller.inputChar(ch.toString())
            assertTrue(controller.selectCandidate(0)) // -> "我的iphonehao"
            // Tap inside composing at `我的iphone|hao` (caret = 8) so MixedEnglish surfaces "iPhone".
            assertTrue(controller.onEditorSelectionInsideComposing(0, 11, 8, 8))
            assertEquals("iPhone", session.chineseComposing?.candidates?.firstOrNull())
            assertTrue(controller.selectCandidate(0)) // -> "我的iPhonehao"
            assertEquals("我的iPhonehao", session.chineseComposing?.text)
            assertEquals("我的iPhonehao", editor.composing)

            // Simulate rotation where the live session state was cleared, forcing restore from pending snapshot.
            controller.onConfigurationChanged()
            session.resetChinese()
            editor.finishComposing()
            assertEquals("我的iPhonehao", editor.committed.toString())

            controller.onStartInputView(fieldKey, restarting = true)

            assertTrue(controller.isComposing)
            assertEquals("我的iPhonehao", session.chineseComposing?.text)
            assertEquals("我的iPhonehao", editor.composing)
            assertEquals(listOf("好"), session.chineseComposing?.candidates)

            // Selecting candidate 0 resolves only the remaining "hao" and commits exact "我的iPhone好".
            assertTrue(controller.selectCandidate(0))
            assertFalse(controller.isComposing)
            assertEquals("我的iPhone好", editor.committed.toString())
        }

        // Scenario 2: Real CustomPhrase ("alice@example.com") selected inside composing span + remaining "hao".
        run {
            val editor = FakeEditorGateway()
            val scheduler = FakeScheduler()
            val bridge = object : com.copydeep.deepkey.ime.chinese.RimeChineseEngine.NativeBridge {
                var current = ""
                override fun selectSchema(session: Long, schemaId: String) = true
                override fun setOption(session: Long, option: String, value: Boolean) = Unit
                override fun setInput(session: Long, input: String): Boolean { current = input; return true }
                override fun menu(session: Long, limit: Int, spans: IntArray, comments: Array<String?>?): Array<String> =
                    when (current) {
                        "hao" -> arrayOf("好").also { spans[0] = 0; spans[1] = 3 }
                        else -> emptyArray()
                    }
                override fun select(session: Long, index: Int): String = when (current) {
                    "hao" -> { current = ""; "好" }
                    else -> ""
                }
                override fun clear(session: Long) { current = "" }
                override fun destroySession(session: Long) = Unit
            }
            val phrases = com.copydeep.deepkey.ime.phrase.CustomPhraseIndex.from(
                listOf(com.copydeep.deepkey.core.model.CustomPhrase("yx", "alice@example.com")),
            )
            val engine = com.copydeep.deepkey.ime.chinese.RimeChineseEngine(
                session = 1L,
                initialSchema = com.copydeep.deepkey.core.model.ChineseSchema.QWERTY,
                initialPinyinCorrection = false,
                initialMixedEnglish = false,
                bridge = bridge,
            )
            val session = InputSession(chinese = engine).apply {
                setCustomPhrases(phrases)
            }
            val controller = newRealController(editor, session, scheduler)

            for (ch in "yxhao") controller.inputChar(ch.toString())
            // Tap inside composing at `yx|hao` (caret = 2) -> CustomPhrase injects "alice@example.com" at slot 0.
            assertTrue(controller.onEditorSelectionInsideComposing(0, 5, 2, 2))
            assertEquals("alice@example.com", session.chineseComposing?.candidates?.firstOrNull())
            assertTrue(controller.selectCandidate(0)) // -> "alice@example.comhao"
            assertEquals("alice@example.comhao", session.chineseComposing?.text)

            controller.onConfigurationChanged()
            session.resetChinese()
            editor.finishComposing()

            controller.onStartInputView(fieldKey, restarting = true)

            assertTrue(controller.isComposing)
            assertEquals("alice@example.comhao", session.chineseComposing?.text)
            assertEquals(listOf("好"), session.chineseComposing?.candidates)
            assertTrue(controller.selectCandidate(0))
            assertFalse(controller.isComposing)
            assertEquals("alice@example.com好", editor.committed.toString())
        }
    }

    @Test
    fun rotationRetriesOnLiveConnectionAfterInitialStartHitsInactiveOldConnection() {
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val engine = newRealQwertyEngine()
        val session = InputSession(chinese = engine)
        val fieldKey = EditorFieldKey("com.copydeep.keyslate", 1, 0x7f050059, "单行文本输入…", imeOptions = 0x10000006)
        val controller = ChineseInputController(
            editor = editor,
            onClearCandidates = {},
            sessionProvider = { session },
            scheduler = scheduler,
            settleMs = 1000L,
            isChineseMode = { true },
            canCompose = { true },
        )

        controller.onStartInputView(fieldKey)
        for (ch in "nihao") controller.inputChar(ch.toString())
        assertTrue(controller.onEditorSelectionInsideComposing(0, 5, 2, 2))
        editor.caretInComposing = 2
        assertEquals("nihao", editor.composing)

        // Simulate real Android rotation sequence:
        // 1. Host deactivates old IC (finishComposing removes underline; old IC returns null on reads).
        editor.finishComposing()
        editor.connectionInactive = true

        // 2. IME receives onConfigurationChanged() -> resetStateForNewConfiguration() runs
        //    onStartInputView #1 against the still-attached inactive old IC.
        controller.onConfigurationChanged()
        assertTrue("must suppress super.finishComposingText while preserving across rotation", controller.isPreservingAcrossRotation)
        controller.onStartInputView(fieldKey, restarting = false)
        assertFalse("inactive first start must not claim active composing", controller.isComposing)
        assertTrue("deferred pending snapshot must remain protected during rotation settle", controller.isPreservingAcrossRotation)

        // 3. IMMS delivers finish + new live IC via onStartInputView #2 ~25ms later.
        controller.onFinishInputView()
        controller.onFinishInput()
        editor.connectionInactive = false
        // Restore editor cursor position to match host's preserved caret at index 2 (`ni|hao`).
        editor.committed.setLength(0)
        editor.committed.append("ni")
        // Verify end-of-span retry too when host moved caret to end (`nihao|`).
        editor.committed.append("hao")
        controller.onStartInputView(fieldKey, restarting = false)

        assertTrue("second start on live IC must restore pending composition", controller.isComposing)
        assertEquals("nihao", editor.composing)
        assertEquals("", editor.committed.toString())
        assertEquals(listOf("你"), session.chineseComposing?.candidates)
    }

    @Test
    fun rotationRetriesAfterTransientWriteUnavailableButAbortsOnRealTextMismatch() {
        val fieldKey = EditorFieldKey("com.app", 1, 0x7f050001, null)

        // Transient write failure (CONNECTION_UNAVAILABLE) keeps pending snapshot for next start.
        run {
            val editor = FakeEditorGateway()
            val scheduler = FakeScheduler()
            val engine = FakeChineseEngine()
            val session = InputSession(chinese = engine)
            val controller = ChineseInputController(
                editor = editor,
                onClearCandidates = {},
                sessionProvider = { session },
                scheduler = scheduler,
                settleMs = 1000L,
                isChineseMode = { true },
                canCompose = { true },
            )
            controller.onStartInputView(fieldKey)
            controller.inputChar("n")
            controller.inputChar("i")
            editor.finishComposing()

            controller.onConfigurationChanged()
            editor.unavailableReplace = true
            controller.onStartInputView(fieldKey, restarting = false)
            assertFalse(controller.isComposing)

            editor.unavailableReplace = false
            controller.onStartInputView(fieldKey, restarting = false)
            assertTrue("live IC retry must succeed after CONNECTION_UNAVAILABLE", controller.isComposing)
            assertEquals("ni", editor.composing)
            assertEquals("", editor.committed.toString())
        }

        // Definite text mismatch on live IC clears pending snapshot and never resurrects.
        run {
            val editor = FakeEditorGateway()
            val scheduler = FakeScheduler()
            val engine = FakeChineseEngine()
            val session = InputSession(chinese = engine)
            val controller = ChineseInputController(
                editor = editor,
                onClearCandidates = {},
                sessionProvider = { session },
                scheduler = scheduler,
                settleMs = 1000L,
                isChineseMode = { true },
                canCompose = { true },
            )
            controller.onStartInputView(fieldKey)
            controller.inputChar("n")
            controller.inputChar("i")
            editor.finishComposing()
            editor.committed.setLength(0)
            editor.committed.append("other")

            controller.onConfigurationChanged()
            controller.onStartInputView(fieldKey, restarting = false)
            assertFalse("mismatch on live IC must abort restore", controller.isComposing)

            // Even if editor text later happens to end with "ni", pending was already cleared.
            editor.committed.setLength(0)
            editor.committed.append("ni")
            controller.onStartInputView(fieldKey, restarting = false)
            assertFalse("cleared pending snapshot must not resurrect later", controller.isComposing)
        }
    }

    @Test
    fun externalComposingCancelSurvivesRotationWindowAndShortPreRotationGraceOnly() {
        val fieldKey = EditorFieldKey("com.app", 1, 0x7f050001, null)

        // Case 1: external (-1, -1) arrives just before onConfigurationChanged (within 250ms grace).
        run {
            var nowMs = 1000L
            val editor = FakeEditorGateway()
            val scheduler = FakeScheduler()
            val engine = FakeChineseEngine()
            val session = InputSession(chinese = engine)
            val controller = ChineseInputController(
                editor = editor,
                onClearCandidates = {},
                sessionProvider = { session },
                scheduler = scheduler,
                settleMs = 1000L,
                isChineseMode = { true },
                canCompose = { true },
                clockMs = { nowMs },
            )
            controller.onStartInputView(fieldKey)
            controller.inputChar("n")
            controller.inputChar("i")
            editor.finishComposing()

            controller.onExternalComposingCancelled()
            assertFalse("external cancel immediately ends live composing", controller.isComposing)

            nowMs += 30L
            controller.onConfigurationChanged()
            controller.onStartInputView(fieldKey, restarting = false)
            assertTrue("rotation within grace window must recover externally finished span", controller.isComposing)
            assertEquals("ni", editor.composing)
        }

        // Case 2: external (-1, -1) followed by rotation AFTER grace window (>250ms) does not resurrect.
        run {
            var nowMs = 1000L
            val editor = FakeEditorGateway()
            val scheduler = FakeScheduler()
            val engine = FakeChineseEngine()
            val session = InputSession(chinese = engine)
            val controller = ChineseInputController(
                editor = editor,
                onClearCandidates = {},
                sessionProvider = { session },
                scheduler = scheduler,
                settleMs = 1000L,
                isChineseMode = { true },
                canCompose = { true },
                clockMs = { nowMs },
            )
            controller.onStartInputView(fieldKey)
            controller.inputChar("n")
            controller.inputChar("i")
            editor.finishComposing()

            controller.onExternalComposingCancelled()
            nowMs += 400L
            controller.onConfigurationChanged()
            controller.onStartInputView(fieldKey, restarting = false)
            assertFalse("expired external cancel must not resurrect on later rotation", controller.isComposing)
        }

        // Case 3: external (-1, -1) during an active rotation settle window preserves pending snapshot.
        run {
            val editor = FakeEditorGateway()
            val scheduler = FakeScheduler()
            val engine = FakeChineseEngine()
            val session = InputSession(chinese = engine)
            val controller = ChineseInputController(
                editor = editor,
                onClearCandidates = {},
                sessionProvider = { session },
                scheduler = scheduler,
                settleMs = 1000L,
                isChineseMode = { true },
                canCompose = { true },
            )
            controller.onStartInputView(fieldKey)
            controller.inputChar("n")
            controller.inputChar("i")
            controller.onConfigurationChanged()
            editor.finishComposing()
            controller.onExternalComposingCancelled()
            assertFalse(controller.isComposing)

            controller.onStartInputView(fieldKey, restarting = false)
            assertTrue("external cancel inside rotation window must not wipe pending snapshot", controller.isComposing)
            assertEquals("ni", editor.composing)
        }
    }

    @Test
    fun rotationAllowsDynamicFieldIdAndImeOptionsDriftButBlocksDistinctXmlIdsAndVariations() {
        val portraitDynamic = EditorFieldKey("com.compose.app", inputType = 1, fieldId = 101, hint = "Search", imeOptions = 0x00000003)
        val landscapeDynamic = EditorFieldKey("com.compose.app", inputType = 1, fieldId = 205, hint = "Search", imeOptions = 0x10000003)
        assertTrue(portraitDynamic.matchesAcrossRotation(landscapeDynamic))

        // Distinct compiled XML resource IDs (0x7f...) must never match.
        val xmlFieldA = EditorFieldKey("com.app", inputType = 1, fieldId = 0x7f050001, hint = null)
        val xmlFieldB = EditorFieldKey("com.app", inputType = 1, fieldId = 0x7f050002, hint = null)
        assertFalse(xmlFieldA.matchesAcrossRotation(xmlFieldB))

        // Same XML resource ID with orientation-dependent imeOptions matches.
        val xmlFieldALandscape = xmlFieldA.copy(imeOptions = 0x10000006)
        assertTrue(xmlFieldA.matchesAcrossRotation(xmlFieldALandscape))

        // Incompatible inputType variation (normal text vs password 0x81) must never match.
        val passwordField = portraitDynamic.copy(inputType = 0x00000081)
        assertFalse(portraitDynamic.matchesAcrossRotation(passwordField))

        // End-to-end restore across dynamic fieldId change when editor text matches.
        val editor = FakeEditorGateway()
        val scheduler = FakeScheduler()
        val engine = FakeChineseEngine()
        val session = InputSession(chinese = engine)
        val controller = ChineseInputController(
            editor = editor,
            onClearCandidates = {},
            sessionProvider = { session },
            scheduler = scheduler,
            settleMs = 1000L,
            isChineseMode = { true },
            canCompose = { true },
        )
        controller.onStartInputView(portraitDynamic)
        controller.inputChar("n")
        controller.inputChar("i")
        controller.onConfigurationChanged()
        editor.finishComposing()

        controller.onStartInputView(landscapeDynamic, restarting = false)
        assertTrue("dynamic fieldId recreation with matching text must restore", controller.isComposing)
        assertEquals("ni", editor.composing)
    }

    @Test
    fun rotationThroughInactiveConnectionPreservesPartialSelectionUndoAndClearsOnNewEdit() {
        val fieldKey = EditorFieldKey("com.copydeep.keyslate", 1, 0x7f05006f, null)

        fun buildSession(): InputSession {
            val bridge = object : com.copydeep.deepkey.ime.chinese.RimeChineseEngine.NativeBridge {
                var current = ""
                override fun selectSchema(session: Long, schemaId: String) = true
                override fun setOption(session: Long, option: String, value: Boolean) = Unit
                override fun setInput(session: Long, input: String): Boolean { current = input; return true }
                override fun menu(session: Long, limit: Int, spans: IntArray, comments: Array<String?>?): Array<String> =
                    when (current) {
                        "nimenhao" -> arrayOf("你").also { spans[0] = 0; spans[1] = 2 }
                        "menhao" -> arrayOf("们").also { spans[0] = 0; spans[1] = 3 }
                        "hao" -> arrayOf("好").also { spans[0] = 0; spans[1] = 3 }
                        "haoa" -> arrayOf("好").also { spans[0] = 0; spans[1] = 3 }
                        "nihao" -> arrayOf("你好", "你").also { spans[0] = 0; spans[1] = 5; spans[2] = 2 }
                        else -> emptyArray()
                    }
                override fun select(session: Long, index: Int): String = when (current) {
                    "nimenhao" -> { current = "menhao"; "你" }
                    "menhao" -> { current = "hao"; "们" }
                    "hao" -> { current = ""; "好" }
                    "nihao" -> if (index == 1) { current = "hao"; "你" } else { current = ""; "你好" }
                    else -> ""
                }
                override fun clear(session: Long) { current = "" }
                override fun destroySession(session: Long) = Unit
            }
            val engine = com.copydeep.deepkey.ime.chinese.RimeChineseEngine(
                session = 1L,
                initialSchema = com.copydeep.deepkey.core.model.ChineseSchema.QWERTY,
                initialPinyinCorrection = false,
                initialMixedEnglish = false,
                bridge = bridge,
            )
            return InputSession(chinese = engine)
        }

        // Case 1: multi-level partial selection ("你们hao") -> rotation via dead old IC -> live new IC ->
        // immediate Deletes unwind "们" then "你" back to "nimenhao".
        run {
            val editor = FakeEditorGateway()
            val scheduler = FakeScheduler()
            val session = buildSession()
            val controller = ChineseInputController(
                editor = editor,
                onClearCandidates = {},
                sessionProvider = { session },
                scheduler = scheduler,
                settleMs = 1000L,
                isChineseMode = { true },
                canCompose = { true },
            )
            controller.onStartInputView(fieldKey)
            for (ch in "nimenhao") controller.inputChar(ch.toString())
            assertTrue(controller.selectCandidate(0)) // -> "你menhao"
            assertTrue(controller.selectCandidate(0)) // -> "你们hao"
            assertEquals("你们hao", editor.composing)

            // Real rotation handoff: old IC deactivates -> #1 hits ConnectionUnavailable -> #2 restores on live IC.
            editor.finishComposing()
            editor.connectionInactive = true
            controller.onConfigurationChanged()
            controller.onStartInputView(fieldKey, restarting = false)
            assertFalse(controller.isComposing)

            editor.connectionInactive = false
            controller.onStartInputView(fieldKey, restarting = false)
            assertTrue(controller.isComposing)
            assertEquals("你们hao", editor.composing)

            // Direct Delete unwinds "们" -> "你menhao", then "你" -> "nimenhao".
            assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
            assertEquals("你menhao", editor.composing)
            assertEquals("你menhao", session.chineseComposing?.text)

            assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
            assertEquals("nimenhao", editor.composing)
            assertEquals("nimenhao", session.chineseComposing?.text)
        }

        // Case 2: after rotating with partial selection ("你hao"), typing a new character clears undo
        // so Delete performs normal character deletion rather than unwinding "你".
        run {
            val editor = FakeEditorGateway()
            val scheduler = FakeScheduler()
            val session = buildSession()
            val controller = ChineseInputController(
                editor = editor,
                onClearCandidates = {},
                sessionProvider = { session },
                scheduler = scheduler,
                settleMs = 1000L,
                isChineseMode = { true },
                canCompose = { true },
            )
            controller.onStartInputView(fieldKey)
            for (ch in "nihao") controller.inputChar(ch.toString())
            assertTrue(controller.selectCandidate(1)) // -> "你hao"
            assertEquals("你hao", editor.composing)

            editor.finishComposing()
            editor.connectionInactive = true
            controller.onConfigurationChanged()
            controller.onStartInputView(fieldKey, restarting = false)

            editor.connectionInactive = false
            controller.onStartInputView(fieldKey, restarting = false)
            assertEquals("你hao", editor.composing)

            // New input clears undo memory.
            assertTrue(controller.inputChar("a"))
            assertEquals("你haoa", editor.composing)
            assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
            assertEquals("你hao", editor.composing)
            assertEquals(ChineseInputController.DeleteResult.CONSUMED, controller.deleteWithResult())
            assertEquals("你ha", editor.composing)
        }
    }

    private fun newRealQwertyEngine(): com.copydeep.deepkey.ime.chinese.RimeChineseEngine {
        val bridge = object : com.copydeep.deepkey.ime.chinese.RimeChineseEngine.NativeBridge {
            var current = ""
            override fun selectSchema(session: Long, schemaId: String) = true
            override fun setOption(session: Long, option: String, value: Boolean) = Unit
            override fun setInput(session: Long, input: String): Boolean { current = input; return true }
            override fun menu(session: Long, limit: Int, spans: IntArray, comments: Array<String?>?): Array<String> =
                if (current == "nihao") {
                    arrayOf("你").also { spans[0] = 0; spans[1] = 2 }
                } else {
                    arrayOf("你").also { spans[0] = 0; spans[1] = current.length }
                }
            override fun select(session: Long, index: Int): String = "你"
            override fun clear(session: Long) { current = "" }
            override fun destroySession(session: Long) = Unit
        }
        return com.copydeep.deepkey.ime.chinese.RimeChineseEngine(
            session = 1L,
            initialSchema = com.copydeep.deepkey.core.model.ChineseSchema.QWERTY,
            initialPinyinCorrection = false,
            initialMixedEnglish = false,
            bridge = bridge,
        )
    }

    private fun newRealController(
        editor: FakeEditorGateway,
        session: InputSession,
        scheduler: FakeScheduler,
    ): ChineseInputController = ChineseInputController(
        editor = editor,
        onClearCandidates = {},
        sessionProvider = { session },
        scheduler = scheduler,
        settleMs = 1500L,
        isChineseMode = { true },
        canCompose = { true },
    ).apply {
        onStartInputView(EditorFieldKey("com.app", 1, 1, null))
    }
}
