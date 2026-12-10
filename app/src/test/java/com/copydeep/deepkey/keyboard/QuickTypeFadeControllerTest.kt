package com.copydeep.deepkey.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickTypeFadeControllerTest {

    private class FakeAnimator {
        var startedDuration = -1L
        var cancelCount = 0
        private var updateCallback: ((Float) -> Unit)? = null
        private var endCallback: (() -> Unit)? = null

        fun run(durationMs: Long, onUpdate: (Float) -> Unit, onEnd: () -> Unit) {
            startedDuration = durationMs
            updateCallback = onUpdate
            endCallback = onEnd
        }

        fun cancel() {
            if (updateCallback != null || endCallback != null) cancelCount++
            updateCallback = null
            endCallback = null
        }

        fun step(value: Float) {
            updateCallback?.invoke(value)
        }

        fun finish() {
            val end = endCallback
            updateCallback = null
            endCallback = null
            end?.invoke()
        }
    }

    @Test
    fun pickingSuggestionCrossfadesNonTappedChangedSlotsAndSnapsTappedSlot() {
        val fake = FakeAnimator()
        var invalidations = 0
        val controller = QuickTypeFadeController(
            durationMs = 180L,
            invalidate = { invalidations++ },
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        controller.armSelection(slotIndex = 1, currentSuggestions = listOf("I", "The", "I'm"))
        controller.onSuggestionsChanged(listOf("first", "only", "most"))

        assertTrue(controller.isActive)
        assertEquals(180L, fake.startedDuration)
        assertEquals(1, controller.snappedSlot)
        assertEquals(listOf("I", "The", "I'm"), controller.previousSuggestions)
        assertEquals(0f, controller.progress, 0.0001f)

        fake.step(0.5f)
        assertEquals(0.5f, controller.progress, 0.0001f)
        assertTrue(invalidations > 0)

        fake.finish()
        assertFalse(controller.isActive)
        assertEquals(1f, controller.progress, 0.0001f)
        assertEquals(-1, controller.snappedSlot)
        assertTrue(controller.previousSuggestions.isEmpty())
    }

    @Test
    fun unarmedUpdateCancelsRunningFadeWithoutStartingNewOne() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            durationMs = 170L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        controller.armSelection(1, listOf("I", "The", "I'm"))
        controller.onSuggestionsChanged(listOf("first", "only", "most"))
        assertTrue(controller.isActive)

        // Typing a letter triggers onSuggestionsChanged without armSelection.
        controller.onSuggestionsChanged(listOf("\"f\"", "for", "from"))
        assertFalse(controller.isActive)
        assertTrue(controller.previousSuggestions.isEmpty())
        assertEquals(1f, controller.progress, 0.0001f)
    }

    @Test
    fun skipsAnimationWhenOnlyTappedSlotChanged() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            durationMs = 170L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        controller.armSelection(0, listOf("ever", "be", "get"))
        controller.onSuggestionsChanged(listOf("get", "be", "get"))

        assertFalse(controller.isActive)
        assertEquals(-1L, fake.startedDuration)
    }

    @Test
    fun resetAndClearArmWipeCachedSuggestionsImmediately() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            durationMs = 170L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        controller.armSelection(2, listOf("secret", "word", "here"))
        controller.onSuggestionsChanged(listOf("next", "one", "now"))
        assertTrue(controller.isActive)

        controller.reset()
        assertFalse(controller.isActive)
        assertTrue(controller.previousSuggestions.isEmpty())
        assertEquals(-1, controller.snappedSlot)
        assertEquals(1f, controller.progress, 0.0001f)
    }

    @Test
    fun zeroDurationSkipsCrossfadeCleanly() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            durationMs = 0L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        controller.armSelection(1, listOf("I", "The", "I'm"))
        controller.onSuggestionsChanged(listOf("first", "only", "most"))

        assertFalse(controller.isActive)
        assertEquals(-1L, fake.startedDuration)
    }
}
