package com.copydeep.deepkey.keyboard.candidate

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
            selectionDurationMs = 180L,
            typingDurationMs = 120L,
            invalidate = { invalidations++ },
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        val previous = listOf("I", "The", "I'm")
        controller.armSelection(slotIndex = 1, currentSuggestions = previous)
        controller.onSuggestionsChanged(previous, listOf("first", "only", "most"))

        assertTrue(controller.isActive)
        assertEquals(180L, fake.startedDuration)
        assertEquals(1, controller.snappedSlot)
        assertEquals(previous, controller.previousSuggestions)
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
    fun typingInsideLiteralTokenSnapsSlot0AndCrossfadesChangedCompletions() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            selectionDurationMs = 180L,
            typingDurationMs = 120L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        val prev = listOf("“h”", "have", "he")
        val next = listOf("“he”", "hello", "her")
        controller.onSuggestionsChanged(prev, next)

        assertTrue(controller.isActive)
        assertEquals(120L, fake.startedDuration)
        assertEquals(0, controller.snappedSlot)
        assertEquals(prev, controller.previousSuggestions)
    }

    @Test
    fun typingLiteralOnlyChangeSkipsCrossfadeWhenCompletionsStayIdentical() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            selectionDurationMs = 180L,
            typingDurationMs = 120L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        controller.onSuggestionsChanged(
            listOf("“hel”", "hello", "help"),
            listOf("“hell”", "hello", "help"),
        )

        assertFalse(controller.isActive)
        assertEquals(-1L, fake.startedDuration)
    }

    @Test
    fun wordBoundaryTransitionsCrossfadeAllChangedSlots() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            selectionDurationMs = 180L,
            typingDurationMs = 120L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        // Starting a word (predictions -> literal + completions)
        controller.onSuggestionsChanged(
            listOf("I", "The", "I'm"),
            listOf("“h”", "have", "he"),
        )
        assertTrue(controller.isActive)
        assertEquals(120L, fake.startedDuration)
        assertEquals(-1, controller.snappedSlot)

        fake.finish()

        // Spacing or deleting back across a word boundary (literal -> predictions)
        controller.onSuggestionsChanged(
            listOf("“hello”", "hellos"),
            listOf("there", "and", "to"),
        )
        assertTrue(controller.isActive)
        assertEquals(120L, fake.startedDuration)
        assertEquals(-1, controller.snappedSlot)
    }

    @Test
    fun midFadeInterruptionCarriesExactPerSlotStartAlpha() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            selectionDurationMs = 180L,
            typingDurationMs = 120L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        // Slot 1 stays "hello" (steady alpha 1f); slot 2 fades from "have" to "her".
        controller.onSuggestionsChanged(
            listOf("“h”", "hello", "have"),
            listOf("“he”", "hello", "her"),
        )
        fake.step(0.4f)

        // Rapid next keystroke / repeat delete interrupts mid-fade.
        controller.onSuggestionsChanged(
            listOf("“he”", "hello", "her"),
            listOf("“hel”", "help", "held"),
        )
        assertTrue(controller.isActive)
        assertEquals(1f, controller.previousStartAlphas[1], 0.0001f)
        assertEquals(0.4f, controller.previousStartAlphas[2], 0.0001f)
    }

    @Test
    fun resetAndSuppressNextSkipEditorSwitchWithoutBlockingFollowingTyping() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            selectionDurationMs = 180L,
            typingDurationMs = 120L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        controller.reset()
        // First refresh after editor focus or mode switch must snap immediately.
        controller.onSuggestionsChanged(listOf("old", "one", "two"), listOf("I", "The", "I'm"))
        assertFalse(controller.isActive)

        // Subsequent typing should crossfade normally.
        controller.onSuggestionsChanged(listOf("I", "The", "I'm"), listOf("“t”", "the", "to"))
        assertTrue(controller.isActive)
        assertEquals(120L, fake.startedDuration)
    }

    @Test
    fun consumeSuppressionClearsUnusedFlagWhenRefreshedListIsUnchanged() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            selectionDurationMs = 180L,
            typingDurationMs = 120L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        controller.suppressNextTransition()
        controller.consumeSuppression()
        controller.onSuggestionsChanged(listOf("I", "The", "I'm"), listOf("“h”", "have", "he"))
        assertTrue(controller.isActive)
    }

    @Test
    fun skipsAnimationWhenOnlyTappedSlotChanged() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            selectionDurationMs = 170L,
            typingDurationMs = 120L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        val previous = listOf("ever", "be", "get")
        controller.armSelection(0, previous)
        controller.onSuggestionsChanged(previous, listOf("get", "be", "get"))

        assertFalse(controller.isActive)
        assertEquals(-1L, fake.startedDuration)
    }

    @Test
    fun zeroDurationSkipsCrossfadeCleanly() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            selectionDurationMs = 0L,
            typingDurationMs = 0L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        val previous = listOf("I", "The", "I'm")
        controller.armSelection(1, previous)
        controller.onSuggestionsChanged(previous, listOf("first", "only", "most"))

        assertFalse(controller.isActive)
        assertEquals(-1L, fake.startedDuration)
    }

    @Test
    fun literalOnlyUpdateDuringActiveCompletionFadeKeepsFadeRunningSmoothly() {
        val fake = FakeAnimator()
        val controller = QuickTypeFadeController(
            selectionDurationMs = 180L,
            typingDurationMs = 120L,
            invalidate = {},
            runAnimation = fake::run,
            cancelAnimation = fake::cancel,
        )

        // Start a fade on slot 2 ("have" -> "her") while slot 0 snaps ("“h”" -> "“he”").
        controller.onSuggestionsChanged(
            listOf("“h”", "hello", "have"),
            listOf("“he”", "hello", "her"),
        )
        fake.step(0.4f)
        assertTrue(controller.isActive)

        // Next keystroke only changes literal slot 0; completion slots 1..2 stay identical.
        controller.onSuggestionsChanged(
            listOf("“he”", "hello", "her"),
            listOf("“hel”", "hello", "her"),
        )
        assertTrue("ongoing completion fade must not snap abruptly", controller.isActive)
        assertEquals(0.4f, controller.progress, 0.0001f)
        assertEquals(0, controller.snappedSlot)
        assertEquals(0, fake.cancelCount)
    }
}
