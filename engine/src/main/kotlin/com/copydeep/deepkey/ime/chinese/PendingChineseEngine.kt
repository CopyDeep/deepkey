package com.copydeep.deepkey.ime.chinese

import com.copydeep.deepkey.core.model.ChineseSchema
import com.copydeep.deepkey.core.model.ChineseEngine
import com.copydeep.deepkey.core.model.ComposingState
import com.copydeep.deepkey.core.model.CandidateSelection

/**
 * Lightweight placeholder engine used during the brief cold-start window while
 * librime is starting (or if the native engine is unavailable).
 *
 * Keeps typed input buffered in the editor's composing span without producing
 * fake candidates; once [RimeChineseEngine] becomes ready, the buffered state
 * is restored into Rime so the user never loses input.
 */
class PendingChineseEngine(
    initialSchema: ChineseSchema = ChineseSchema.QWERTY,
) : ChineseEngine {

    private var activeSchema = initialSchema
    private var qwertyBuffer = ""
    private val t9Buffer = T9InputBuffer()
    private var state: ComposingState? = null

    override val schema: ChineseSchema
        get() = activeSchema

    override val composing: ComposingState?
        get() = state

    override fun setSchema(schema: ChineseSchema): Boolean {
        if (activeSchema == schema) return true
        reset()
        activeSchema = schema
        return true
    }

    override fun input(letter: Char): ComposingState? {
        if (activeSchema == ChineseSchema.T9) {
            if (!t9Buffer.append(letter)) return state
            return publishT9()
        }
        val lower = letter.lowercaseChar()
        if (lower !in 'a'..'z' || qwertyBuffer.length >= ChineseEngine.MAX_BUFFER) return state
        qwertyBuffer += lower
        return ComposingState(qwertyBuffer, emptyList()).also { state = it }
    }

    override fun backspace(): ComposingState? {
        if (activeSchema == ChineseSchema.T9) {
            if (!t9Buffer.backspace()) return null
            return publishT9()
        }
        if (qwertyBuffer.isEmpty()) return null
        qwertyBuffer = qwertyBuffer.dropLast(1)
        state = if (qwertyBuffer.isEmpty()) null else ComposingState(qwertyBuffer, emptyList())
        return state
    }

    override fun selectPinyin(index: Int): ComposingState? {
        if (activeSchema != ChineseSchema.T9) return state
        if (!t9Buffer.selectPinyin(index)) return state
        return publishT9()
    }

    override fun cyclePinyin(): ComposingState? {
        if (activeSchema != ChineseSchema.T9) return state
        if (!t9Buffer.cyclePinyin()) return state
        return publishT9()
    }

    override fun select(index: Int): CandidateSelection? = null

    override fun commit(): String? {
        val raw = if (activeSchema == ChineseSchema.T9) t9Buffer.rimeInput else qwertyBuffer
        if (raw.isEmpty()) return null
        reset()
        return raw
    }

    override fun restore(buffer: String, lockedPinyin: String?): ComposingState? {
        reset()
        if (activeSchema == ChineseSchema.T9) {
            if (!t9Buffer.restore(buffer, lockedPinyin)) return null
            return publishT9()
        }
        val sanitized = ChineseEngine.sanitizePinyinBuffer(buffer)
        if (sanitized.isEmpty()) return null
        qwertyBuffer = sanitized
        return ComposingState(sanitized, emptyList()).also { state = it }
    }

    override fun reset() {
        qwertyBuffer = ""
        t9Buffer.clear()
        state = null
    }

    private fun publishT9(): ComposingState? {
        if (t9Buffer.isEmpty) {
            state = null
            return null
        }
        return ComposingState(
            text = t9Buffer.rimeInput,
            candidates = emptyList(),
            pinyinOptions = t9Buffer.pinyinOptions,
            selectedPinyinIndex = t9Buffer.selectedPinyinIndex,
            rawBuffer = t9Buffer.rawInput,
            lockedPinyin = t9Buffer.lockedPinyinSpec,
        ).also { state = it }
    }
}
