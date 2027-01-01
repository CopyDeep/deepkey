package com.copydeep.deepkey.ime.chinese

import com.copydeep.deepkey.core.spi.PackCustomEvent
import com.copydeep.deepkey.core.spi.PackInputDriver
import com.copydeep.deepkey.core.spi.PackKeyEvent
import com.copydeep.deepkey.ime.ChineseInputController

/**
 * Shared host contract implemented by `:app` for Chinese composing keyboard
 * packs (`:packs:zh-qwerty`, `:packs:zh-t9`, or custom Chinese packs).
 */
interface ChineseDriverHost {
    val chineseInput: ChineseInputController
    fun canCompose(): Boolean
    fun isLearningAllowed(): Boolean
    fun commit(text: String)
    fun delete(isRepeat: Boolean): Boolean
    fun space()
    fun performReturn()
    fun moveCursor(direction: Int): Boolean
    fun onBeforeCandidateSelect() = Unit
    fun exitKaomoji()
    fun openKaomojiStrip(): Boolean
    fun recordKaomoji(text: String)
    fun refreshSuggestions(refreshAutoCaps: Boolean = true)
}

/**
 * Shared [PackInputDriver] base encapsulating the common Chinese composing,
 * accent commit, Return 确认, offline next-word prediction, and kaomoji
 * handling shared by [com.copydeep.deepkey.packs.zhqwerty.ZhQwertyInputDriver]
 * and [com.copydeep.deepkey.packs.zht9.ZhT9InputDriver].
 */
abstract class BaseChineseInputDriver(
    protected val chineseHost: ChineseDriverHost,
) : PackInputDriver {

    override val isComposing: Boolean
        get() = chineseHost.chineseInput.isComposing

    protected open fun finishPackTransientBeforeInput() {
        chineseHost.exitKaomoji()
    }

    protected open fun handleDeleteBeforeChinese(isRepeat: Boolean): Boolean = false

    protected open fun onBeforeKaomojiOpen() = Unit

    protected open fun handleCustomEvent(payload: PackCustomEvent): Boolean = false

    protected open fun onAfterReset() = Unit

    override fun onEvent(event: PackKeyEvent): Boolean = when (event) {
        is PackKeyEvent.CharTap -> {
            finishPackTransientBeforeInput()
            if (chineseHost.chineseInput.inputChar(event.text, event.tapHint)) {
                chineseHost.refreshSuggestions()
            } else {
                chineseHost.commit(event.text)
                chineseHost.refreshSuggestions()
            }
            true
        }
        is PackKeyEvent.AccentSelected -> {
            finishPackTransientBeforeInput()
            // Tone-marked Latin letters keep typed pinyin as literal text;
            // Chinese numerals (一~九/壹~玖) and punctuation variants commit the
            // default candidate first.
            if (containsLatinLetter(event.text)) {
                chineseHost.chineseInput.commitTypedLetters()
            } else {
                chineseHost.chineseInput.commitPending()
            }
            chineseHost.commit(event.text)
            chineseHost.refreshSuggestions()
            true
        }
        is PackKeyEvent.Delete -> {
            chineseHost.exitKaomoji()
            if (handleDeleteBeforeChinese(event.isRepeat)) {
                chineseHost.refreshSuggestions()
                true
            } else {
                when (chineseHost.chineseInput.deleteWithResult(isRepeat = event.isRepeat)) {
                    ChineseInputController.DeleteResult.CONSUMED -> {
                        chineseHost.refreshSuggestions()
                        true
                    }
                    ChineseInputController.DeleteResult.BLOCKED_AT_START -> {
                        // Clamped at start of composing span: do not delete external
                        // text, do not touch InputConnection, and stop hold-repeat.
                        false
                    }
                    ChineseInputController.DeleteResult.NOT_COMPOSING -> {
                        val deleted = chineseHost.delete(event.isRepeat)
                        chineseHost.refreshSuggestions()
                        deleted
                    }
                }
            }
        }
        PackKeyEvent.DeleteRepeatEnded -> {
            chineseHost.chineseInput.finishDeleteRepeat()
            chineseHost.refreshSuggestions()
            true
        }
        PackKeyEvent.Space -> {
            finishPackTransientBeforeInput()
            if (chineseHost.chineseInput.space()) {
                chineseHost.refreshSuggestions()
            } else {
                chineseHost.space()
                chineseHost.refreshSuggestions()
            }
            true
        }
        PackKeyEvent.Return -> {
            val wasComposing = chineseHost.chineseInput.isComposing
            finishPackTransientBeforeInput()
            val committedPinyin = chineseHost.chineseInput.commitTypedLetters()
            if (wasComposing && committedPinyin) {
                chineseHost.refreshSuggestions()
            } else {
                chineseHost.performReturn()
                chineseHost.refreshSuggestions()
            }
            true
        }
        is PackKeyEvent.MoveCursor -> {
            finishPackTransientBeforeInput()
            when (chineseHost.chineseInput.moveCursorInComposing(event.direction)) {
                ChineseInputController.MoveInComposingResult.MOVED -> true
                ChineseInputController.MoveInComposingResult.CLAMPED -> false
                ChineseInputController.MoveInComposingResult.NOT_HANDLED,
                ChineseInputController.MoveInComposingResult.FALLBACK_COMMIT_AND_MOVE,
                -> {
                    val committedPinyin = chineseHost.chineseInput.commitTypedLetters()
                    val moved = chineseHost.moveCursor(event.direction)
                    if (committedPinyin || moved) {
                        chineseHost.refreshSuggestions()
                    }
                    committedPinyin || moved
                }
            }
        }
        PackKeyEvent.TrackpadEnded -> {
            chineseHost.chineseInput.finishTrackpadCursorMove()
            chineseHost.refreshSuggestions()
            true
        }
        is PackKeyEvent.SuggestionSelected -> false
        is PackKeyEvent.CandidateSelected -> {
            // ChineseInputController.selectCandidate() resets the observed
            // composing span via onComposingSpanEnded() only after the pick
            // succeeds, so a failed selection leaves external-cancel tracking intact.
            val selected = chineseHost.chineseInput.selectCandidate(event.index)
            if (selected) chineseHost.refreshSuggestions()
            selected
        }
        is PackKeyEvent.PredictionSelected -> {
            finishPackTransientBeforeInput()
            chineseHost.commit(event.text)
            chineseHost.refreshSuggestions()
            true
        }
        PackKeyEvent.KaomojiOpen -> {
            if (!chineseHost.canCompose()) {
                false
            } else {
                onBeforeKaomojiOpen()
                chineseHost.chineseInput.commitPending()
                val opened = chineseHost.openKaomojiStrip()
                if (opened) chineseHost.refreshSuggestions()
                opened
            }
        }
        is PackKeyEvent.KaomojiSelected -> {
            if (chineseHost.isLearningAllowed()) {
                chineseHost.recordKaomoji(event.text)
            }
            chineseHost.commit(event.text)
            chineseHost.exitKaomoji()
            chineseHost.refreshSuggestions()
            true
        }
        PackKeyEvent.KaomojiClosed -> {
            chineseHost.refreshSuggestions()
            true
        }
        is PackKeyEvent.PageChanged,
        is PackKeyEvent.ShiftChanged,
        -> {
            chineseHost.refreshSuggestions(refreshAutoCaps = false)
            true
        }
        is PackKeyEvent.Custom -> handleCustomEvent(event.payload)
    }

    override fun onCommitTransient(commitTypedLetters: Boolean) {
        finishPackTransientBeforeInput()
        if (commitTypedLetters) {
            chineseHost.chineseInput.commitTypedLetters()
        } else {
            chineseHost.chineseInput.commitPending()
        }
    }

    override fun onExternalComposingCancelled() {
        chineseHost.exitKaomoji()
        onAfterReset()
        chineseHost.chineseInput.onExternalComposingCancelled()
    }

    override fun onReset() {
        chineseHost.exitKaomoji()
        onAfterReset()
        chineseHost.chineseInput.reset()
    }

    companion object {
        internal fun containsLatinLetter(text: String): Boolean {
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN) return true
                i += Character.charCount(cp)
            }
            return false
        }
    }
}
