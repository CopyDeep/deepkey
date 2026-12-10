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
import com.copydeep.deepkey.ime.InputController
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
                sendEnterKey = {},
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
                sendEnterKey = {},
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
                sendEnterKey = {},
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

    private fun <T> onMain(block: () -> T): T {
        var result: Any? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
}
