package com.copydeep.deepkey

import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.copydeep.deepkey.core.model.ChineseSchema
import com.copydeep.deepkey.core.spi.MainScheduler
import com.copydeep.deepkey.ime.ChineseInputController
import com.copydeep.deepkey.ime.EditorFieldKey
import com.copydeep.deepkey.ime.InputController
import com.copydeep.deepkey.ime.InputSession
import com.copydeep.deepkey.ime.chinese.RimeChineseEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Android EditText / EditableInputConnection verification for spacebar
 * trackpad cursor movement:
 * - Empty fields and start/end boundaries clamp cleanly without sending DPAD
 *   events (preventing ViewRootImpl focus escape onto neighboring widgets).
 * - Multi-codepoint emoji clusters step intact in both directions.
 * - Active selections collapse cleanly in the swipe direction.
 * - TYPE_NULL raw-key connections still receive touch-mode-safe DPAD events.
 */
@RunWith(AndroidJUnit4::class)
class CursorMoveIntegrationTest {

    @Test
    fun emptyAndBoundaryMovesNeverDispatchDpadOnRealEditText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        onMain {
            val edit = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT
                setText("")
                setSelection(0)
            }
            val info = EditorInfo()
            val rawIc = edit.onCreateInputConnection(info)
            assertNotNull(rawIc)

            val sentKeys = mutableListOf<KeyEvent>()
            val spyIc = object : InputConnectionWrapper(rawIc, false) {
                override fun sendKeyEvent(event: KeyEvent): Boolean {
                    sentKeys += event
                    return super.sendKeyEvent(event)
                }
            }
            val controller = InputController(
                connectionProvider = { spyIc },
            )
            controller.onSelectionChanged(info.initialSelStart, info.initialSelEnd)

            // 1. Empty field: moving left or right clamps with zero DPAD events.
            assertFalse(controller.moveCursor(-1, info))
            assertFalse(controller.moveCursor(1, info))
            assertEquals(0, edit.selectionStart)
            assertEquals(0, edit.selectionEnd)
            assertTrue("Empty field must not dispatch DPAD keys", sentKeys.isEmpty())

            // 2. Cursor after last character: moving right clamps; moving left works.
            edit.setText("hi")
            edit.setSelection(2)
            controller.onSelectionChanged(2, 2)

            assertFalse(controller.moveCursor(1, info))
            assertEquals(2, edit.selectionStart)
            assertTrue("End boundary must not dispatch DPAD keys", sentKeys.isEmpty())

            assertTrue(controller.moveCursor(-1, info))
            assertEquals(1, edit.selectionStart)
            assertTrue(controller.moveCursor(-1, info))
            assertEquals(0, edit.selectionStart)

            // 3. Cursor at start: moving left clamps with zero DPAD events.
            assertFalse(controller.moveCursor(-1, info))
            assertEquals(0, edit.selectionStart)
            assertTrue("Start boundary must not dispatch DPAD keys", sentKeys.isEmpty())
        }
    }

    @Test
    fun emojiGraphemeSteppingAndSelectionCollapseWorkOnRealEditText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        onMain {
            val family = "👨‍👩‍👧‍👦" // 11 UTF-16 code units
            val flag = "🇨🇳" // 4 UTF-16 code units
            val text = "a${family}${flag}z"
            val edit = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT
                setText(text)
                setSelection(0)
            }
            val info = EditorInfo()
            val rawIc = edit.onCreateInputConnection(info)
            assertNotNull(rawIc)

            val sentKeys = mutableListOf<KeyEvent>()
            val spyIc = object : InputConnectionWrapper(rawIc, false) {
                override fun sendKeyEvent(event: KeyEvent): Boolean {
                    sentKeys += event
                    return super.sendKeyEvent(event)
                }
            }
            val controller = InputController(
                connectionProvider = { spyIc },
            )
            controller.onSelectionChanged(0, 0)

            // Step right across 'a', family emoji, flag emoji, 'z', then clamp at end.
            assertTrue(controller.moveCursor(1, info))
            assertEquals(1, edit.selectionStart)

            assertTrue(controller.moveCursor(1, info))
            assertEquals(1 + family.length, edit.selectionStart)

            assertTrue(controller.moveCursor(1, info))
            assertEquals(1 + family.length + flag.length, edit.selectionStart)

            assertTrue(controller.moveCursor(1, info))
            assertEquals(text.length, edit.selectionStart)

            assertFalse(controller.moveCursor(1, info))
            assertEquals(text.length, edit.selectionStart)

            // Step back left across 'z', flag, family.
            assertTrue(controller.moveCursor(-1, info))
            assertEquals(1 + family.length + flag.length, edit.selectionStart)

            assertTrue(controller.moveCursor(-1, info))
            assertEquals(1 + family.length, edit.selectionStart)

            assertTrue(controller.moveCursor(-1, info))
            assertEquals(1, edit.selectionStart)

            // Active selection collapses to start on left, end on right.
            edit.setSelection(1, 1 + family.length)
            controller.onSelectionChanged(1, 1 + family.length)
            assertTrue(controller.moveCursor(1, info))
            assertEquals(1 + family.length, edit.selectionStart)
            assertEquals(1 + family.length, edit.selectionEnd)

            edit.setSelection(1, 1 + family.length)
            controller.onSelectionChanged(1, 1 + family.length)
            assertTrue(controller.moveCursor(-1, info))
            assertEquals(1, edit.selectionStart)
            assertEquals(1, edit.selectionEnd)

            assertTrue("Normal EditText moves must use setSelection, never DPAD", sentKeys.isEmpty())
        }
    }

    @Test
    fun typeNullEditorReceivesTouchModePreservingDpadKeys() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        onMain {
            val received = mutableListOf<KeyEvent>()
            val rawIc: InputConnection = object : BaseInputConnection(View(context), false) {
                override fun sendKeyEvent(event: KeyEvent): Boolean {
                    received += event
                    return true
                }
            }
            val nullInfo = EditorInfo().apply {
                inputType = InputType.TYPE_NULL
                imeOptions = EditorInfo.IME_NULL
            }
            val controller = InputController(
                connectionProvider = { rawIc },
            )

            assertTrue(controller.moveCursor(1, nullInfo))
            assertEquals(2, received.size)
            assertEquals(KeyEvent.KEYCODE_DPAD_RIGHT, received[0].keyCode)
            assertEquals(KeyEvent.ACTION_DOWN, received[0].action)
            assertEquals(KeyEvent.KEYCODE_DPAD_RIGHT, received[1].keyCode)
            assertEquals(KeyEvent.ACTION_UP, received[1].action)
            for (ev in received) {
                assertEquals(KeyCharacterMap.VIRTUAL_KEYBOARD, ev.deviceId)
                assertTrue(ev.flags and KeyEvent.FLAG_SOFT_KEYBOARD != 0)
                assertTrue(ev.flags and KeyEvent.FLAG_KEEP_TOUCH_MODE != 0)
            }
        }
    }

    @Test
    fun inComposingCursorEditPartialSelectUndoAndStartClampPreserveRealEditTextSpan() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        onMain {
            val edit = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT
                setText("前面")
                setSelection(2)
            }
            val info = EditorInfo()
            val rawIc = edit.onCreateInputConnection(info)
            assertNotNull(rawIc)

            var icCalls = 0
            val spyIc = object : InputConnectionWrapper(rawIc, false) {
                override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                    icCalls++
                    return super.setComposingText(text, newCursorPosition)
                }

                override fun setSelection(start: Int, end: Int): Boolean {
                    icCalls++
                    return super.setSelection(start, end)
                }

                override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                    icCalls++
                    return super.deleteSurroundingText(beforeLength, afterLength)
                }

                override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                    icCalls++
                    return super.commitText(text, newCursorPosition)
                }
            }

            val inputController = InputController(connectionProvider = { spyIc })
            inputController.onSelectionChanged(2, 2)

            val bridge = object : RimeChineseEngine.NativeBridge {
                var current = ""
                private val menus = mapOf(
                    "nihao" to listOf("你好" to 5, "你" to 2),
                    "ni" to listOf("你" to 2, "拟" to 2),
                    "hao" to listOf("好" to 3),
                    "nimhao" to listOf("你妈好" to 6),
                )
                override fun selectSchema(session: Long, schemaId: String) = true
                override fun setOption(session: Long, option: String, value: Boolean) = Unit
                override fun setInput(session: Long, input: String): Boolean { current = input; return true }
                override fun menu(session: Long, limit: Int, spans: IntArray, comments: Array<String?>?): Array<String> {
                    val rows = menus[current].orEmpty().take(limit)
                    spans[0] = 0
                    return Array(rows.size) { i ->
                        spans[i + 1] = rows[i].second
                        rows[i].first
                    }
                }
                override fun select(session: Long, index: Int): String {
                    val row = menus[current]?.getOrNull(index) ?: return ""
                    current = current.substring(row.second.coerceAtMost(current.length))
                    return row.first
                }
                override fun clear(session: Long) { current = "" }
                override fun destroySession(session: Long) = Unit
            }
            val engine = RimeChineseEngine(
                session = 1L,
                initialSchema = ChineseSchema.QWERTY,
                initialPinyinCorrection = false,
                initialMixedEnglish = false,
                bridge = bridge,
            )
            val session = InputSession(chinese = engine)
            val noopScheduler = object : MainScheduler {
                override fun post(runnable: Runnable) = runnable.run()
                override fun postDelayed(runnable: Runnable, delayMs: Long) = Unit
                override fun removeCallbacks(runnable: Runnable) = Unit
            }
            val chinese = ChineseInputController(
                editor = inputController,
                onClearCandidates = {},
                sessionProvider = { session },
                scheduler = noopScheduler,
                settleMs = 1500L,
                isChineseMode = { true },
                canCompose = { true },
            )
            chinese.onStartInputView(EditorFieldKey("com.test", 1, 1, null))

            // 1. Type "nihao" after committed prefix "前面".
            for (ch in "nihao") assertTrue(chinese.inputChar(ch.toString()))
            assertEquals("前面nihao", edit.text.toString())
            assertEquals(2, BaseInputConnection.getComposingSpanStart(edit.text))
            assertEquals(7, BaseInputConnection.getComposingSpanEnd(edit.text))
            assertEquals(7, edit.selectionStart)

            // 2. Move caret left 3 steps via trackpad (`前面ni|hao`): composing span stays intact!
            repeat(3) {
                assertEquals(ChineseInputController.MoveInComposingResult.MOVED, chinese.moveCursorInComposing(-1))
            }
            assertEquals(4, edit.selectionStart)
            assertEquals(4, edit.selectionEnd)
            assertEquals(2, BaseInputConnection.getComposingSpanStart(edit.text))
            assertEquals(7, BaseInputConnection.getComposingSpanEnd(edit.text))
            assertTrue(chinese.finishTrackpadCursorMove())
            assertTrue(session.isChinesePrefixQueryActive)

            // 3. Space selects "你" into composing (`前面你hao|`), span stays alive, cursor moves to end.
            assertTrue(chinese.space())
            assertEquals("前面你hao", edit.text.toString())
            assertEquals(2, BaseInputConnection.getComposingSpanStart(edit.text))
            assertEquals(6, BaseInputConnection.getComposingSpanEnd(edit.text))
            assertEquals(6, edit.selectionStart)

            // 4. Immediate Delete undoes "你" -> restores `前面nihao|` with span intact.
            assertEquals(ChineseInputController.DeleteResult.CONSUMED, chinese.deleteWithResult())
            assertEquals("前面nihao", edit.text.toString())
            assertEquals(2, BaseInputConnection.getComposingSpanStart(edit.text))
            assertEquals(7, BaseInputConnection.getComposingSpanEnd(edit.text))
            assertEquals(7, edit.selectionStart)

            // 5. Move caret to `前面ni|hao` and insert 'm' -> `前面nim|hao` keeps span [2, 8) and caret at 5.
            repeat(3) {
                assertEquals(ChineseInputController.MoveInComposingResult.MOVED, chinese.moveCursorInComposing(-1))
            }
            assertTrue(chinese.finishTrackpadCursorMove())
            assertTrue(chinese.inputChar("m"))
            assertEquals("前面nimhao", edit.text.toString())
            assertEquals(2, BaseInputConnection.getComposingSpanStart(edit.text))
            assertEquals(8, BaseInputConnection.getComposingSpanEnd(edit.text))
            assertEquals(5, edit.selectionStart)

            // 6. Move caret to composing start (`前面|nimhao`), clamp left, and verify Delete issues ZERO IC calls.
            repeat(3) {
                assertEquals(ChineseInputController.MoveInComposingResult.MOVED, chinese.moveCursorInComposing(-1))
            }
            assertEquals(ChineseInputController.MoveInComposingResult.CLAMPED, chinese.moveCursorInComposing(-1))
            assertTrue(chinese.finishTrackpadCursorMove())
            assertEquals(2, edit.selectionStart)

            val callsBeforeBlockedDelete = icCalls
            assertEquals(ChineseInputController.DeleteResult.BLOCKED_AT_START, chinese.deleteWithResult())
            assertEquals("Delete at composing start must not call InputConnection", callsBeforeBlockedDelete, icCalls)
            assertEquals("前面nimhao", edit.text.toString())
            assertEquals(2, BaseInputConnection.getComposingSpanStart(edit.text))
            assertEquals(8, BaseInputConnection.getComposingSpanEnd(edit.text))
        }
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Any? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
}
