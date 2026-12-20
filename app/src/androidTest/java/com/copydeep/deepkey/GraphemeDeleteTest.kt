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
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.copydeep.deepkey.core.text.GraphemeText
import com.copydeep.deepkey.ime.InputController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies deletion end-to-end against real Android editors and terminal-style
 * InputConnections:
 * - Multi-codepoint emoji clusters delete intact via [InputController.delete].
 * - Termux-style `BaseInputConnection(view, true)` (cleared Editable returning
 *   `""`, under `TYPE_NULL` or classless `enforce-char-based-input`) always
 *   receives standard virtual `KEYCODE_DEL` and DPAD key events on both tap
 *   and hold-repeat.
 * - Normal `EditText` at confirmed `[0, 0]` sends a safe `deleteSurroundingText(1, 0)`
 *   compatibility ping on tap without leaking `KEYCODE_DEL` and stops repeat cleanly.
 */
@RunWith(AndroidJUnit4::class)
class GraphemeDeleteTest {

    @Test
    fun deleteRemovesWholeEmojiCluster() {
        val cases = listOf(
            "👨🏻‍🎤" to 7, // skin tone + ZWJ profession
            "👨‍👩‍👧‍👦" to 11, // family ZWJ sequence
            "🇨🇳" to 4, // flag
            "1️⃣" to 3, // keycap
            "👍🏽" to 4, // skin tone
            "👨‍💻" to 5, // person + laptop
        )
        ActivityScenario.launch(SetupActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val edit = EditText(activity)
                activity.setContentView(edit)
                edit.requestFocus()
                val info = EditorInfo()
                val connection = edit.onCreateInputConnection(info)
                assertNotNull(connection)
                val controller = InputController(
                    connectionProvider = { connection },
                )
                for ((value, expectedLength) in cases) {
                    edit.setText("x$value")
                    edit.setSelection(edit.text.length)
                    controller.onSelectionChanged(edit.selectionStart, edit.selectionEnd)
                    val before = connection!!.getTextBeforeCursor(64, 0)!!
                    assertEquals("cluster length for $value", expectedLength, GraphemeText.lastClusterLength(before))
                    assertTrue(
                        "delete failed for $value",
                        controller.delete(info, isRepeat = false),
                    )
                    assertEquals("leftover for $value", "x", edit.text.toString())
                }
            }
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }

    @Test
    fun termuxStyleFullEditorBaseInputConnectionReceivesVirtualDelAndDpadKeys() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        onMain {
            val sentKeys = mutableListOf<KeyEvent>()
            // Mirrors Termux TerminalView.onCreateInputConnection: fullEditor=true
            // with editable cleared on every commit, so getTextBeforeCursor() returns "".
            val termuxIc: InputConnection = object : BaseInputConnection(View(context), true) {
                override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                    super.commitText(text, newCursorPosition)
                    editable?.clear()
                    return true
                }

                override fun sendKeyEvent(event: KeyEvent): Boolean {
                    sentKeys += event
                    return true
                }
            }
            termuxIc.commitText("ls", 1)
            assertEquals("", termuxIc.getTextBeforeCursor(64, 0)?.toString())

            val controller = InputController(
                connectionProvider = { termuxIc },
            )
            // Even if selection were reported as [0, 0] from the empty Editable,
            // raw-key editors must still dispatch KEYCODE_DEL on tap and repeat.
            controller.onSelectionChanged(0, 0)

            val rawInfos = listOf(
                EditorInfo().apply {
                    inputType = InputType.TYPE_NULL
                    imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN
                },
                // Termux enforce-char-based-input (class bits == 0).
                EditorInfo().apply {
                    inputType = InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN
                },
            )

            for (info in rawInfos) {
                sentKeys.clear()
                assertTrue(controller.delete(info, isRepeat = false))
                assertTrue(controller.delete(info, isRepeat = true))
                assertEquals(4, sentKeys.size)
                assertEquals(KeyEvent.KEYCODE_DEL, sentKeys[0].keyCode)
                assertEquals(KeyEvent.ACTION_DOWN, sentKeys[0].action)
                assertEquals(KeyEvent.KEYCODE_DEL, sentKeys[1].keyCode)
                assertEquals(KeyEvent.ACTION_UP, sentKeys[1].action)
                assertEquals(KeyEvent.KEYCODE_DEL, sentKeys[2].keyCode)
                assertEquals(KeyEvent.ACTION_DOWN, sentKeys[2].action)
                assertEquals(KeyEvent.KEYCODE_DEL, sentKeys[3].keyCode)
                assertEquals(KeyEvent.ACTION_UP, sentKeys[3].action)
                assertVirtualSoftKeyEvents(sentKeys)

                sentKeys.clear()
                assertTrue(controller.moveCursor(-1, info))
                assertEquals(2, sentKeys.size)
                assertEquals(KeyEvent.KEYCODE_DPAD_LEFT, sentKeys[0].keyCode)
                assertEquals(KeyEvent.KEYCODE_DPAD_LEFT, sentKeys[1].keyCode)
                assertVirtualSoftKeyEvents(sentKeys)
            }
        }
    }

    @Test
    fun editTextAtConfirmedStartUsesSafeCompatPingOnTapAndStopsRepeat() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        onMain {
            val edit = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT
                setText("a")
                setSelection(1)
            }
            val info = EditorInfo()
            val rawIc = edit.onCreateInputConnection(info)
            assertNotNull(rawIc)

            val sentKeys = mutableListOf<KeyEvent>()
            var deleteSurroundingCalls = 0
            val spyIc = object : InputConnectionWrapper(rawIc, false) {
                override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                    deleteSurroundingCalls++
                    return super.deleteSurroundingText(beforeLength, afterLength)
                }

                override fun sendKeyEvent(event: KeyEvent): Boolean {
                    sentKeys += event
                    return super.sendKeyEvent(event)
                }
            }
            val controller = InputController(
                connectionProvider = { spyIc },
            )
            controller.onSelectionChanged(info.initialSelStart, info.initialSelEnd)

            // Deleting the last character succeeds and updates tracked selection to [0, 0].
            assertTrue(controller.delete(info, isRepeat = false))
            assertEquals("", edit.text.toString())
            assertEquals(1, deleteSurroundingCalls)
            assertTrue(sentKeys.isEmpty())

            // Hold-repeat tick at confirmed [0, 0] stops immediately without extra IPC or KeyEvent.
            assertFalse(controller.delete(info, isRepeat = true))
            assertEquals(1, deleteSurroundingCalls)
            assertTrue(sentKeys.isEmpty())

            // Fresh tap at confirmed [0, 0] issues one safe deleteSurroundingText(1, 0)
            // compatibility ping without leaking KEYCODE_DEL and does not start repeat.
            assertFalse(controller.delete(info, isRepeat = false))
            assertEquals(2, deleteSurroundingCalls)
            assertTrue(sentKeys.isEmpty())
        }
    }

    @Test
    fun malformedClasslessMultilineEditTextUsesStandardGraphemeDeleteAndClampedCursorMove() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        onMain {
            val family = "👨‍👩‍👧‍👦"
            val edit = EditText(context).apply {
                // Mirrors Douyin livestream comment EditText (0x20000: MULTI_LINE without TYPE_CLASS_TEXT).
                inputType = InputType.TYPE_TEXT_FLAG_MULTI_LINE
                setText(family)
                setSelection(family.length)
            }
            val info = EditorInfo()
            val rawIc = edit.onCreateInputConnection(info)
            assertNotNull(rawIc)
            info.inputType = InputType.TYPE_TEXT_FLAG_MULTI_LINE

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
            controller.onSelectionChanged(family.length, family.length)

            // Cursor move clamps at right boundary without leaking DPAD keys.
            assertFalse(controller.moveCursor(1, info))
            assertTrue(sentKeys.isEmpty())

            // Backspace deletes the full multi-codepoint emoji cluster via deleteSurroundingText,
            // then hold-repeat stops at confirmed [0, 0] with zero raw KeyEvents.
            assertTrue(controller.delete(info, isRepeat = false))
            assertEquals("", edit.text.toString())
            assertFalse(controller.delete(info, isRepeat = true))
            assertTrue(sentKeys.isEmpty())
        }
    }

    private fun assertVirtualSoftKeyEvents(events: List<KeyEvent>) {
        for (ev in events) {
            assertEquals(KeyCharacterMap.VIRTUAL_KEYBOARD, ev.deviceId)
            assertTrue("Expected non-zero eventTime", ev.eventTime > 0L)
            assertTrue("Expected FLAG_SOFT_KEYBOARD", ev.flags and KeyEvent.FLAG_SOFT_KEYBOARD != 0)
            assertTrue("Expected FLAG_KEEP_TOUCH_MODE", ev.flags and KeyEvent.FLAG_KEEP_TOUCH_MODE != 0)
        }
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Any? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
}
