package com.copydeep.deepkey.ime.chinese

import android.content.Context
import android.util.Log
import com.copydeep.deepkey.core.model.CandidateSelection
import com.copydeep.deepkey.core.model.CandidateSource
import com.copydeep.deepkey.core.model.ChineseEngine
import com.copydeep.deepkey.core.model.ChineseSchema
import com.copydeep.deepkey.core.model.ComposingDeleteResult
import com.copydeep.deepkey.core.model.ComposingSegment
import com.copydeep.deepkey.core.model.ComposingState
import com.copydeep.deepkey.core.model.ComposingUndoEntry
import com.copydeep.deepkey.core.model.PinyinTapHint
import com.copydeep.deepkey.core.model.ResolvedCandidate
import com.copydeep.deepkey.ime.StoragePaths
import com.copydeep.deepkey.ime.phrase.CustomPhraseIndex
import com.copydeep.deepkey.ime.prediction.Lexicon
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/**
 * librime-backed [ChineseEngine] supporting both full-pinyin (`rime_ice`) and
 * 9-key (`t9`) schemas over the same shared dictionary and user database.
 *
 * Delegates cross-thread coalescing/barriers to [RimeQueryScheduler], candidate
 * extraction/filtering/shadow-correction merging to [RimeCandidatePipeline],
 * and provisional T9 echo to [T9ProvisionalEchoTracker].
 *
 * Mutable buffers (`qwertyBuffer`, `t9Buffer`), visible [state], and resolved
 * candidates remain strictly main-thread confined.
 */
class RimeChineseEngine constructor(
    private val session: Long,
    initialSchema: ChineseSchema = ChineseSchema.QWERTY,
    initialFuzzyPinyin: Boolean = true,
    initialPinyinCorrection: Boolean = true,
    initialMixedEnglish: Boolean = true,
    initialFallbackEnglishLexicon: Lexicon? = null,
    initialCustomPhrases: CustomPhraseIndex = CustomPhraseIndex.EMPTY,
    queryExecutor: Executor? = null,
    mainExecutor: Executor? = null,
    private val onAsyncStateUpdated: ((ComposingState) -> Unit)? = null,
    private val bridge: NativeBridge = RealNativeBridge,
) : ChineseEngine {

    interface NativeBridge {
        fun selectSchema(session: Long, schemaId: String): Boolean
        fun setOption(session: Long, option: String, value: Boolean)
        fun setInput(session: Long, input: String): Boolean
        fun menu(session: Long, limit: Int, spans: IntArray, comments: Array<String?>?): Array<String>?
        fun select(session: Long, index: Int): String?
        fun clear(session: Long)
        fun destroySession(session: Long)
    }

    private object RealNativeBridge : NativeBridge {
        override fun selectSchema(session: Long, schemaId: String): Boolean =
            RimeNative.nativeSelectSchema(session, schemaId)

        override fun setOption(session: Long, option: String, value: Boolean) =
            RimeNative.nativeSetOption(session, option, value)

        override fun setInput(session: Long, input: String): Boolean =
            RimeNative.nativeSetInput(session, input)

        override fun menu(
            session: Long,
            limit: Int,
            spans: IntArray,
            comments: Array<String?>?,
        ): Array<String>? = RimeNative.nativeMenu(session, limit, spans, comments)

        override fun select(session: Long, index: Int): String? =
            RimeNative.nativeSelect(session, index)

        override fun clear(session: Long) = RimeNative.nativeClear(session)

        override fun destroySession(session: Long) = RimeNative.nativeDestroySession(session)
    }

    private val scheduler = RimeQueryScheduler(queryExecutor, mainExecutor)
    private val pipeline = RimeCandidatePipeline()
    private val t9Echo = T9ProvisionalEchoTracker()

    // Main-thread confined state.
    private var activeSchema: ChineseSchema = initialSchema
    private var fuzzyPinyinEnabled: Boolean = initialFuzzyPinyin
    private var pinyinCorrectionEnabled: Boolean = initialPinyinCorrection
    private var mixedEnglishEnabled: Boolean = initialMixedEnglish

    @Volatile
    private var desiredSchemaId: String = initialSchema.resolveSchemaId(initialFuzzyPinyin)
    // Guarded by scheduler's nativeLock.
    private var appliedSchemaId: String = desiredSchemaId

    @Volatile
    private var fallbackEnglishLexicon: Lexicon? = initialFallbackEnglishLexicon
    @Volatile
    private var customPhrases: CustomPhraseIndex = initialCustomPhrases
    private val qwertyBuffer = QwertyComposingBuffer()
    private val t9Buffer = T9InputBuffer()
    private var state: ComposingState? = null
    private var resolvedCandidates: List<ResolvedCandidate> = emptyList()
    private var resolvedCandidatesQuery: String? = null
    private var lastIssuedQuery: String? = null
    private var learningEnabled = true
    private var currentQueryLimit: Int = 0
    private var currentQueryHasMore: Boolean = false
    private var currentQueryReusedSession: Boolean = false
    private var expansionRequestedForSeq: Long = -1L

    override val schema: ChineseSchema
        get() = activeSchema

    override val composing: ComposingState?
        get() = if (scheduler.isClosing) null else state

    override val supportsInComposingCursor: Boolean
        get() = !scheduler.isClosing

    override val isPrefixQueryActive: Boolean
        get() = !isT9 && !scheduler.isClosing && qwertyBuffer.prefixQueryMode

    override fun literalText(): String? {
        if (scheduler.isClosing) return null
        val current = state ?: return null
        return if (isT9) t9Echo.literalText(current.text) else current.text
    }

    private val isT9: Boolean
        get() = activeSchema == ChineseSchema.T9

    override fun setSchema(schema: ChineseSchema): Boolean =
        configure(schema, fuzzyPinyinEnabled, pinyinCorrectionEnabled, mixedEnglishEnabled)

    override fun setFuzzyPinyinEnabled(enabled: Boolean): Boolean =
        configure(activeSchema, enabled, pinyinCorrectionEnabled, mixedEnglishEnabled)

    override fun setPinyinCorrectionEnabled(enabled: Boolean): Boolean =
        configure(activeSchema, fuzzyPinyinEnabled, enabled, mixedEnglishEnabled)

    override fun setMixedEnglishEnabled(enabled: Boolean): Boolean =
        configure(activeSchema, fuzzyPinyinEnabled, pinyinCorrectionEnabled, enabled)

    override fun configure(
        schema: ChineseSchema,
        fuzzyPinyin: Boolean,
        pinyinCorrection: Boolean,
        mixedEnglish: Boolean,
    ): Boolean {
        if (scheduler.isClosing || session == 0L) return false
        if (activeSchema == schema &&
            fuzzyPinyinEnabled == fuzzyPinyin &&
            pinyinCorrectionEnabled == pinyinCorrection &&
            mixedEnglishEnabled == mixedEnglish
        ) {
            return true
        }
        val prevSchemaId = activeSchema.resolveSchemaId(fuzzyPinyinEnabled)
        val nextSchemaId = schema.resolveSchemaId(fuzzyPinyin)
        if (prevSchemaId == nextSchemaId) {
            val qwertyOptionChanged = activeSchema == ChineseSchema.QWERTY &&
                schema == ChineseSchema.QWERTY &&
                (mixedEnglishEnabled != mixedEnglish || pinyinCorrectionEnabled != pinyinCorrection)
            activeSchema = schema
            fuzzyPinyinEnabled = fuzzyPinyin
            pinyinCorrectionEnabled = pinyinCorrection
            mixedEnglishEnabled = mixedEnglish
            if (qwertyOptionChanged && state != null) {
                reset()
            }
            return true
        }
        val ok = selectCompiledSchema(nextSchemaId)
        if (ok) {
            activeSchema = schema
            fuzzyPinyinEnabled = fuzzyPinyin
            pinyinCorrectionEnabled = pinyinCorrection
            mixedEnglishEnabled = mixedEnglish
        }
        return ok
    }

    private fun selectCompiledSchema(schemaId: String): Boolean {
        val prevDesired = desiredSchemaId
        val seq = scheduler.nextEpochSeq()
        clearLocalState()
        desiredSchemaId = schemaId
        if (scheduler.isAsync) {
            val scheduled = scheduler.scheduleNativeWork(seq) {
                ensureSchemaAppliedLocked()
            }
            if (scheduled) return true
        }
        val ok = scheduler.withNativeLock {
            if (scheduler.isClosing) return@withNativeLock false
            ensureSchemaAppliedLocked()
        }
        if (!ok) {
            desiredSchemaId = prevDesired
        }
        return ok
    }

    private fun ensureSchemaAppliedLocked(): Boolean {
        val target = desiredSchemaId
        if (appliedSchemaId == target) return true
        scheduler.invalidateNativeCacheLocked()
        bridge.clear(session)
        if (!bridge.selectSchema(session, target)) return false
        bridge.setOption(session, "ascii_mode", false)
        appliedSchemaId = target
        return true
    }

    override fun setLearningEnabled(enabled: Boolean) {
        learningEnabled = enabled
    }

    /** Attaches the shared read-only English QuickType lexicon for Layer 2 mixed-English fallback. */
    fun setFallbackEnglishLexicon(lexicon: Lexicon?) {
        val previous = fallbackEnglishLexicon
        fallbackEnglishLexicon = lexicon
        if (previous !== lexicon &&
            lexicon != null &&
            !lexicon.isEmpty &&
            !scheduler.isClosing &&
            !scheduler.deferredQueryPending &&
            !isT9 &&
            mixedEnglishEnabled &&
            state != null &&
            currentQuery().length >= MixedEnglishCatalog.MIN_KEY_LENGTH
        ) {
            refreshAfterEdit(T9ProvisionalEchoTracker.EditHint.Flush)
        }
    }

    /** Updates the immutable user-defined custom phrase index across QWERTY and T9 modes. */
    fun setCustomPhrases(index: CustomPhraseIndex) {
        val previous = customPhrases
        customPhrases = index
        if (previous != index &&
            !scheduler.isClosing &&
            !scheduler.deferredQueryPending &&
            state != null
        ) {
            refreshAfterEdit(T9ProvisionalEchoTracker.EditHint.Flush, bumpResetEpoch = true)
        }
    }

    override fun input(letter: Char): ComposingState? = input(letter, tapHint = null)

    override fun input(letter: Char, tapHint: PinyinTapHint?): ComposingState? {
        if (scheduler.isClosing) return null
        scheduler.deferredQueryPending = false
        if (isT9) {
            val midSpanInsert = !t9Buffer.isEmpty && !t9Buffer.isCaretAtTail()
            if (!t9Buffer.append(letter)) return state
            val hint = if (midSpanInsert) {
                T9ProvisionalEchoTracker.EditHint.WholeRequery
            } else {
                T9ProvisionalEchoTracker.EditHint.Input(letter.lowercaseChar())
            }
            return refreshAfterEdit(hint)
        }
        val wasPrefixMode = qwertyBuffer.prefixQueryMode
        if (!qwertyBuffer.insert(letter, tapHint)) return state
        return refreshAfterEdit(
            hint = T9ProvisionalEchoTracker.EditHint.Input(letter.lowercaseChar()),
            bumpResetEpoch = wasPrefixMode,
        )
    }

    override fun backspace(): ComposingState? = backspace(deferQuery = false)

    override fun backspace(deferQuery: Boolean): ComposingState? =
        when (val result = backspaceWithResult(deferQuery)) {
            ComposingDeleteResult.NotComposing,
            ComposingDeleteResult.Cleared,
            is ComposingDeleteResult.AutoCommitted,
            -> null
            ComposingDeleteResult.BlockedAtStart -> state
            is ComposingDeleteResult.Updated -> result.state
        }

    override fun backspaceWithResult(deferQuery: Boolean): ComposingDeleteResult {
        if (scheduler.isClosing) return ComposingDeleteResult.NotComposing
        if (isT9) {
            val beforeLen = t9Buffer.rawInput.length
            val caretAtTail = t9Buffer.isCaretAtTail()
            when (t9Buffer.deleteAtCaret()) {
                T9DeleteOutcome.NOT_COMPOSING -> return ComposingDeleteResult.NotComposing
                T9DeleteOutcome.BLOCKED_AT_START -> return ComposingDeleteResult.BlockedAtStart
                T9DeleteOutcome.CHANGED -> Unit
            }
            val rawShrank = t9Buffer.rawInput.length < beforeLen
            val hint = if (!caretAtTail) {
                T9ProvisionalEchoTracker.EditHint.WholeRequery
            } else {
                T9ProvisionalEchoTracker.EditHint.Backspace(rawShrank)
            }
            if (currentQuery().isEmpty()) {
                val seq = scheduler.nextEpochSeq()
                clearLocalState()
                scheduler.scheduleClearNative(seq, session, bridge)
                return ComposingDeleteResult.Cleared
            }
            if (deferQuery) {
                scheduler.nextSeq()
                scheduler.deferredQueryPending = true
                val provisional = buildProvisionalState(state, hint)
                state = provisional
                return ComposingDeleteResult.Updated(provisional)
            }
            scheduler.deferredQueryPending = false
            val next = refreshAfterEdit(hint)
            return if (next == null) {
                ComposingDeleteResult.Cleared
            } else {
                ComposingDeleteResult.Updated(next)
            }
        }

        if (qwertyBuffer.isEmpty) {
            return ComposingDeleteResult.NotComposing
        }
        val wasPrefixMode = qwertyBuffer.prefixQueryMode
        return when (val outcome = qwertyBuffer.backspace()) {
            QwertyComposingBuffer.BackspaceOutcome.NotComposing -> ComposingDeleteResult.NotComposing
            QwertyComposingBuffer.BackspaceOutcome.BlockedAtStart -> ComposingDeleteResult.BlockedAtStart
            QwertyComposingBuffer.BackspaceOutcome.Cleared -> {
                val seq = scheduler.nextEpochSeq()
                clearLocalState()
                scheduler.scheduleClearNative(seq, session, bridge)
                ComposingDeleteResult.Cleared
            }
            is QwertyComposingBuffer.BackspaceOutcome.AutoCommitted -> {
                val seq = scheduler.nextEpochSeq()
                clearLocalState()
                scheduler.scheduleClearNative(seq, session, bridge)
                ComposingDeleteResult.AutoCommitted(outcome.text)
            }
            is QwertyComposingBuffer.BackspaceOutcome.UndidSelection -> {
                val hint = T9ProvisionalEchoTracker.EditHint.Flush
                if (deferQuery) {
                    scheduler.nextSeq(bumpResetEpoch = true)
                    scheduler.deferredQueryPending = true
                    val provisional = buildProvisionalState(state, hint)
                    state = provisional
                    ComposingDeleteResult.Updated(provisional)
                } else {
                    scheduler.deferredQueryPending = false
                    val next = refreshAfterEdit(hint, bumpResetEpoch = true)
                    if (next == null) ComposingDeleteResult.Cleared else ComposingDeleteResult.Updated(next)
                }
            }
            is QwertyComposingBuffer.BackspaceOutcome.DeletedChar -> {
                val hint = T9ProvisionalEchoTracker.EditHint.Backspace(rawShrank = true)
                if (deferQuery) {
                    scheduler.nextSeq(bumpResetEpoch = wasPrefixMode)
                    scheduler.deferredQueryPending = true
                    val provisional = buildProvisionalState(state, hint)
                    state = provisional
                    ComposingDeleteResult.Updated(provisional)
                } else {
                    scheduler.deferredQueryPending = false
                    val next = refreshAfterEdit(hint, bumpResetEpoch = wasPrefixMode)
                    if (next == null) ComposingDeleteResult.Cleared else ComposingDeleteResult.Updated(next)
                }
            }
        }
    }

    override fun moveComposingCaret(direction: Int): Int? {
        if (scheduler.isClosing) return null
        if (isT9) {
            if (t9Buffer.isEmpty) return null
            val nextCaret = t9Buffer.moveCaret(direction) ?: return null
            state = state?.copy(caretIndex = nextCaret)
            return nextCaret
        }
        if (qwertyBuffer.isEmpty) return null
        val nextCaret = qwertyBuffer.moveCaretTrackpad(direction) ?: return null
        state = state?.copy(caretIndex = nextCaret)
        return nextCaret
    }

    override fun finishTrackpadCursorMove(): ComposingState? =
        finishTrackpadCursorMoveInternal(verifiedCaret = null)

    override fun finishTrackpadCursorMoveAt(verifiedCaret: Int): ComposingState? =
        finishTrackpadCursorMoveInternal(verifiedCaret = verifiedCaret)

    private fun finishTrackpadCursorMoveInternal(verifiedCaret: Int?): ComposingState? {
        if (scheduler.isClosing) return state
        if (isT9) {
            if (verifiedCaret != null && !t9Buffer.isEmpty) {
                t9Buffer.syncCaretFromEditor(verifiedCaret)
            }
            val updated = state?.copy(caretIndex = t9Buffer.caretIndex)
            state = updated
            return updated
        }
        if (qwertyBuffer.isEmpty) return state
        return when (val outcome = qwertyBuffer.finishTrackpadMove(verifiedCaret)) {
            QwertyComposingBuffer.TrackpadFinishOutcome.NoNetMove -> {
                val synced = state?.copy(caretIndex = qwertyBuffer.caretIndex)
                state = synced
                synced
            }
            is QwertyComposingBuffer.TrackpadFinishOutcome.Moved -> {
                val nextQuery = currentQuery()
                val needsRefresh = outcome.queryChanged ||
                    scheduler.deferredQueryPending ||
                    nextQuery != lastIssuedQuery ||
                    resolvedCandidatesQuery != nextQuery
                if (!needsRefresh) {
                    val updated = state?.copy(caretIndex = qwertyBuffer.caretIndex)
                    state = updated
                    updated
                } else {
                    scheduler.deferredQueryPending = false
                    refreshAfterEdit(
                        hint = T9ProvisionalEchoTracker.EditHint.Flush,
                        bumpResetEpoch = true,
                    )
                }
            }
        }
    }

    override fun syncComposingCaret(caretIndex: Int): ComposingState? {
        if (scheduler.isClosing) return null
        if (isT9) {
            if (!t9Buffer.syncCaretFromEditor(caretIndex)) return null
            val updated = state?.copy(caretIndex = t9Buffer.caretIndex)
            state = updated
            return updated
        }
        if (qwertyBuffer.isEmpty) return null
        if (!qwertyBuffer.syncCaretFromEditor(caretIndex)) return null
        val nextQuery = currentQuery()
        val needsRefresh = scheduler.deferredQueryPending ||
            nextQuery != lastIssuedQuery ||
            resolvedCandidatesQuery != nextQuery
        if (!needsRefresh) {
            val updated = state?.copy(caretIndex = qwertyBuffer.caretIndex)
            state = updated
            return updated
        }
        scheduler.deferredQueryPending = false
        return refreshAfterEdit(
            hint = T9ProvisionalEchoTracker.EditHint.Flush,
            bumpResetEpoch = true,
        )
    }

    override fun flushDeferredQuery(): ComposingState? {
        if (scheduler.isClosing) return null
        if (!scheduler.deferredQueryPending) return state
        scheduler.deferredQueryPending = false
        if (currentQuery().isEmpty()) return null
        return refreshAfterEdit(T9ProvisionalEchoTracker.EditHint.Flush)
    }

    override fun selectPinyin(index: Int): ComposingState? {
        if (scheduler.isClosing) return null
        if (!isT9) return state
        if (!t9Buffer.selectPinyin(index)) return state
        scheduler.deferredQueryPending = false
        return refreshAfterEdit(T9ProvisionalEchoTracker.EditHint.PinyinChange)
    }

    override fun cyclePinyin(): ComposingState? {
        if (scheduler.isClosing) return null
        if (!isT9) return state
        if (!t9Buffer.cyclePinyin()) return state
        scheduler.deferredQueryPending = false
        return refreshAfterEdit(T9ProvisionalEchoTracker.EditHint.PinyinChange)
    }

    override fun expandCandidates(): ComposingState? {
        if (scheduler.isClosing || scheduler.deferredQueryPending || state == null) return state
        val query = currentQuery()
        if (query.isEmpty()) return state
        val inFlight = scheduler.needsSyncBarrier()
        if (!inFlight && (!currentQueryHasMore || currentQueryLimit >= RimeCandidatePipeline.MENU_LIMIT)) {
            return state
        }
        val activeSeq = scheduler.currentQuerySeq
        if (expansionRequestedForSeq == activeSeq) return state
        val reuseSession = if (inFlight) {
            scheduler.pendingReuseSession
        } else {
            currentQueryReusedSession
        }
        val next = if (scheduler.isAsync) {
            refreshAsync(
                reuseSession = reuseSession,
                hint = T9ProvisionalEchoTracker.EditHint.Expand,
                bumpResetEpoch = false,
                menuLimit = RimeCandidatePipeline.MENU_LIMIT,
                allowSameQuerySkipSetInput = !inFlight,
            )
        } else {
            refreshSync(
                reuseSession = reuseSession,
                bumpResetEpoch = false,
                menuLimit = RimeCandidatePipeline.MENU_LIMIT,
                allowSameQuerySkipSetInput = !inFlight,
            )
        }
        expansionRequestedForSeq = scheduler.currentQuerySeq
        return next
    }

    override fun select(index: Int): CandidateSelection? =
        selectInternal(
            index = index,
            allowAsyncRemaining = scheduler.isAsync,
            menuLimit = defaultTypingMenuLimit(),
        )

    private fun selectInternal(
        index: Int,
        allowAsyncRemaining: Boolean,
        menuLimit: Int,
    ): CandidateSelection? {
        if (scheduler.isClosing) return null
        val qwertySliceBefore = if (!isT9) qwertyBuffer.activeQuerySlice() else null
        val query = if (isT9) t9Buffer.rimeInput else qwertySliceBefore?.query.orEmpty()
        if (query.isEmpty()) return null
        val targetSeq = scheduler.currentQuerySeq
        val needsSync = scheduler.needsSyncBarrier() || resolvedCandidatesQuery != query
        val reuseSession = scheduler.pendingReuseSession &&
            !scheduler.deferredQueryPending &&
            lastIssuedQuery == query
        val hintsSnapshot = if (needsSync && !reuseSession) snapshotTapHints(qwertySliceBefore) else emptyList()
        val correctionEnabled = pinyinCorrectionEnabled && !reuseSession
        val fuzzyEnabled = fuzzyPinyinEnabled
        val mixedEnabled = mixedEnglishEnabled
        val fallbackLexicon = fallbackEnglishLexicon
        val phrasesSnapshot = customPhrases
        val effectiveMenuLimit = if (index >= menuLimit) {
            RimeCandidatePipeline.MENU_LIMIT
        } else {
            menuLimit
        }

        // Pre-compute strategy outside nativeLock whenever a cache reuse cannot happen
        // (deferredQueryPending is true) or after a fast lock probe misses the cache.
        var precomputedStrategy: RimeCandidatePipeline.QueryStrategy? =
            if (needsSync && scheduler.deferredQueryPending) {
                pipeline.resolveStrategy(
                    query = query,
                    t9 = isT9,
                    tapHints = hintsSnapshot,
                    correctionEnabled = correctionEnabled,
                    fuzzyEnabled = fuzzyEnabled,
                    mixedEnglishEnabled = mixedEnabled,
                    fallbackEnglishLexicon = fallbackLexicon,
                )
            } else {
                null
            }
        if (needsSync && precomputedStrategy == null) {
            val hitCached = scheduler.withNativeLock {
                if (scheduler.isClosing) return null
                scheduler.tryReuseCompletedLocked(targetSeq, query) != null
            }
            if (!hitCached) {
                precomputedStrategy = pipeline.resolveStrategy(
                    query = query,
                    t9 = isT9,
                    tapHints = hintsSnapshot,
                    correctionEnabled = correctionEnabled,
                    fuzzyEnabled = fuzzyEnabled,
                    mixedEnglishEnabled = mixedEnabled,
                    fallbackEnglishLexicon = fallbackLexicon,
                )
            }
        }

        var chosen: ResolvedCandidate? = null
        var syncResult: RimeCandidatePipeline.QueryResult? = null
        var syncSeq = targetSeq
        var earlyFail = false

        scheduler.withNativeLock {
            if (scheduler.isClosing) return null
            if (!ensureSchemaAppliedLocked()) {
                earlyFail = true
                return@withNativeLock
            }
            if (needsSync) {
                val cached = scheduler.tryReuseCompletedLocked(targetSeq, query)
                if (cached != null && (index < cached.candidates.size || !cached.hasMoreCandidates)) {
                    syncResult = cached
                    syncSeq = targetSeq
                } else {
                    syncSeq = scheduler.nextSeq()
                    val strategy = precomputedStrategy ?: pipeline.resolveStrategy(
                        query = query,
                        t9 = isT9,
                        tapHints = hintsSnapshot,
                        correctionEnabled = correctionEnabled,
                        fuzzyEnabled = fuzzyEnabled,
                        mixedEnglishEnabled = mixedEnabled,
                        fallbackEnglishLexicon = fallbackLexicon,
                    )
                    val executed = pipeline.executeQueryLocked(
                        session = session,
                        bridge = bridge,
                        query = query,
                        t9 = isT9,
                        reuseSession = reuseSession,
                        strategy = strategy,
                        onSessionQueryUpdated = { scheduler.nativeSessionQuery = it },
                        menuLimit = effectiveMenuLimit,
                        customPhrases = phrasesSnapshot,
                    )
                    scheduler.recordCompletedLocked(syncSeq, query, executed)
                    syncResult = executed
                }
            }
            val candidates = syncResult?.candidates ?: resolvedCandidates
            val item = candidates.getOrNull(index)
            if (item == null) {
                earlyFail = true
                return@withNativeLock
            }
            chosen = item
            if (learningEnabled) {
                when (val source = item.source) {
                    is CandidateSource.RimeRaw -> {
                        if (scheduler.nativeSessionQuery != query) {
                            pipeline.prepareSelectionMenuLocked(session, bridge, query, source.originalIndex)
                        }
                        scheduler.invalidateNativeCacheLocked()
                        if (bridge.select(session, source.originalIndex) == null) {
                            earlyFail = true
                            return@withNativeLock
                        }
                    }
                    is CandidateSource.RimeShadow -> {
                        if (scheduler.nativeSessionQuery != source.shadowQuery) {
                            pipeline.prepareSelectionMenuLocked(
                                session,
                                bridge,
                                source.shadowQuery,
                                source.originalIndex,
                            )
                        }
                        scheduler.invalidateNativeCacheLocked()
                        if (bridge.select(session, source.originalIndex) == null) {
                            earlyFail = true
                            return@withNativeLock
                        }
                    }
                    CandidateSource.MixedEnglish,
                    CandidateSource.CustomPhrase,
                    -> {
                        // Pure-Kotlin injected candidates stay out of Rime's Chinese userdb.
                    }
                }
            }
        }

        if (earlyFail) {
            val updated = syncResult?.let { applyExactQueryResult(syncSeq, query, it) }
            scheduler.deferredQueryPending = false
            scheduler.pendingReuseSession = false
            if (updated != null) onAsyncStateUpdated?.invoke(updated)
            return null
        }

        val item = chosen ?: return null
        syncResult?.let { applyExactQueryResult(syncSeq, query, it) }
        scheduler.deferredQueryPending = false
        scheduler.pendingReuseSession = false
        expansionRequestedForSeq = -1L

        val consumed = if (item.consumedRawLength <= 0) {
            query.length
        } else {
            item.consumedRawLength.coerceAtMost(query.length)
        }
        if (isT9) {
            t9Buffer.consumeRimePrefix(consumed)
            val remaining = currentQuery()
            if (remaining.isEmpty()) {
                val seq = scheduler.nextEpochSeq()
                clearLocalState()
                scheduler.scheduleClearNative(seq, session, bridge)
                return CandidateSelection(item.text, null)
            }
            val selectedWasRaw = item.source is CandidateSource.RimeRaw
            val canReuseSession = learningEnabled &&
                selectedWasRaw &&
                query.substring(consumed) == remaining
            val next = if (allowAsyncRemaining) {
                refreshAsync(
                    reuseSession = canReuseSession,
                    hint = T9ProvisionalEchoTracker.EditHint.PrefixRemaining,
                    bumpResetEpoch = true,
                    menuLimit = menuLimit,
                )
            } else {
                refreshSync(
                    reuseSession = canReuseSession,
                    bumpResetEpoch = true,
                    menuLimit = menuLimit,
                )
            }
            return CandidateSelection(item.text, next)
        }

        val outcome = qwertyBuffer.applyCandidateSelection(
            candidateText = item.text,
            consumedRawLength = consumed,
        ) ?: return null
        return when (outcome) {
            is QwertyComposingBuffer.SelectionOutcome.Finished -> {
                val seq = scheduler.nextEpochSeq()
                clearLocalState()
                scheduler.scheduleClearNative(seq, session, bridge)
                CandidateSelection(outcome.committedText, null)
            }
            is QwertyComposingBuffer.SelectionOutcome.Remaining -> {
                val selectedWasRaw = item.source is CandidateSource.RimeRaw
                val wasPrefixSlice = qwertySliceBefore?.isPrefixSlice == true
                val canReuseSession = learningEnabled &&
                    selectedWasRaw &&
                    !wasPrefixSlice &&
                    outcome.remainingInSameSegment &&
                    query.substring(consumed) == outcome.remainingQuery
                val next = if (allowAsyncRemaining) {
                    refreshAsync(
                        reuseSession = canReuseSession,
                        hint = T9ProvisionalEchoTracker.EditHint.PrefixRemaining,
                        bumpResetEpoch = true,
                        menuLimit = menuLimit,
                    )
                } else {
                    refreshSync(
                        reuseSession = canReuseSession,
                        bumpResetEpoch = true,
                        menuLimit = menuLimit,
                    )
                }
                CandidateSelection("", next)
            }
        }
    }

    override fun commit(): String? {
        if (scheduler.isClosing || currentQuery().isEmpty()) return null
        if (!isT9) {
            val prevQuery = currentQuery()
            val exitedPrefix = qwertyBuffer.exitPrefixQueryModeForFullCommit()
            val nextQuery = currentQuery()
            if (exitedPrefix || nextQuery != prevQuery) {
                scheduler.nextEpochSeq()
                scheduler.pendingReuseSession = false
            }
        }
        val out = StringBuilder()
        var guard = 0
        while (guard++ < MAX_COMMIT_STEPS) {
            val selection = selectInternal(
                index = 0,
                allowAsyncRemaining = false,
                menuLimit = RimeCandidatePipeline.COMMIT_MENU_LIMIT,
            ) ?: break
            out.append(selection.committed)
            val remainingState = selection.state
            if (remainingState == null || remainingState.text.isEmpty()) {
                return out.toString().ifEmpty { null }
            }
        }
        out.append(state?.text.orEmpty())
        reset()
        return out.toString().ifEmpty { null }
    }

    override fun restore(buffer: String, lockedPinyin: String?): ComposingState? =
        restore(buffer, lockedPinyin, emptyList(), emptyList())

    override fun restore(
        buffer: String,
        lockedPinyin: String?,
        segments: List<ComposingSegment>,
    ): ComposingState? = restore(buffer, lockedPinyin, segments, emptyList())

    override fun restore(
        buffer: String,
        lockedPinyin: String?,
        segments: List<ComposingSegment>,
        undoStack: List<ComposingUndoEntry>,
    ): ComposingState? {
        if (scheduler.isClosing) return null
        val seq = scheduler.nextEpochSeq()
        clearLocalState()
        if (isT9) {
            if (!t9Buffer.restore(buffer, lockedPinyin)) {
                scheduler.scheduleClearNative(seq, session, bridge)
                return null
            }
            return refreshSync(reuseSession = false, bumpResetEpoch = true)
        }
        val restored = if (segments.isNotEmpty()) {
            qwertyBuffer.restoreSegments(segments, savedUndoStack = undoStack)
        } else {
            qwertyBuffer.restore(buffer)
        }
        if (!restored) {
            scheduler.scheduleClearNative(seq, session, bridge)
            return null
        }
        return refreshSync(reuseSession = false, bumpResetEpoch = true)
    }

    override fun reset() {
        val seq = scheduler.nextEpochSeq()
        clearLocalState()
        if (!scheduler.isClosing && session != 0L) {
            scheduler.scheduleClearNative(seq, session, bridge)
        }
    }

    fun markClosing() {
        scheduler.markClosing()
        clearLocalState()
    }

    override fun close() {
        scheduler.closeSession(session, bridge)
    }

    fun markClosedLocally() {
        scheduler.markClosedLocally()
    }

    private fun currentQuery(): String =
        if (isT9) t9Buffer.rimeInput else qwertyBuffer.activeQuerySlice()?.query.orEmpty()

    private fun defaultTypingMenuLimit(): Int =
        if (scheduler.isAsync) {
            RimeCandidatePipeline.INITIAL_MENU_LIMIT
        } else {
            RimeCandidatePipeline.MENU_LIMIT
        }

    private fun refreshAfterEdit(
        hint: T9ProvisionalEchoTracker.EditHint,
        bumpResetEpoch: Boolean = false,
    ): ComposingState? {
        expansionRequestedForSeq = -1L
        return if (scheduler.isAsync) {
            refreshAsync(
                reuseSession = false,
                hint = hint,
                bumpResetEpoch = bumpResetEpoch,
                menuLimit = RimeCandidatePipeline.INITIAL_MENU_LIMIT,
            )
        } else {
            refreshSync(
                reuseSession = false,
                bumpResetEpoch = bumpResetEpoch,
                menuLimit = RimeCandidatePipeline.MENU_LIMIT,
            )
        }
    }

    private fun refreshAsync(
        reuseSession: Boolean,
        hint: T9ProvisionalEchoTracker.EditHint,
        bumpResetEpoch: Boolean,
        menuLimit: Int = RimeCandidatePipeline.INITIAL_MENU_LIMIT,
        allowSameQuerySkipSetInput: Boolean = false,
    ): ComposingState? {
        if (scheduler.isClosing) return null
        val query = currentQuery()
        val seq = scheduler.nextSeq(bumpResetEpoch = bumpResetEpoch)
        if (query.isEmpty()) {
            scheduler.advanceResetEpoch(seq)
            clearLocalState()
            scheduler.scheduleClearNative(seq, session, bridge)
            return null
        }
        val previous = if (hint == T9ProvisionalEchoTracker.EditHint.PrefixRemaining) null else state
        val provisional = buildProvisionalState(previous, hint)
        state = provisional
        lastIssuedQuery = query
        scheduler.pendingReuseSession = reuseSession
        currentQueryReusedSession = reuseSession

        val t9 = isT9
        val hintsSnapshot = if (reuseSession) emptyList() else snapshotTapHints()
        val correctionEnabled = pinyinCorrectionEnabled && !reuseSession
        val fuzzyEnabled = fuzzyPinyinEnabled
        val mixedEnabled = mixedEnglishEnabled
        val fallbackLexicon = fallbackEnglishLexicon
        val phrasesSnapshot = customPhrases
        val queued = scheduler.enqueueAsyncQuery(
            seq = seq,
            query = query,
            computeOutsideLock = {
                pipeline.resolveStrategy(
                    query = query,
                    t9 = t9,
                    tapHints = hintsSnapshot,
                    correctionEnabled = correctionEnabled,
                    fuzzyEnabled = fuzzyEnabled,
                    mixedEnglishEnabled = mixedEnabled,
                    fallbackEnglishLexicon = fallbackLexicon,
                )
            },
            runLocked = { strategy ->
                if (!ensureSchemaAppliedLocked()) return@enqueueAsyncQuery null
                val effectiveReuse = reuseSession ||
                    (allowSameQuerySkipSetInput && scheduler.nativeSessionQuery == query)
                pipeline.executeQueryLocked(
                    session = session,
                    bridge = bridge,
                    query = query,
                    t9 = t9,
                    reuseSession = effectiveReuse,
                    strategy = strategy,
                    onSessionQueryUpdated = { scheduler.nativeSessionQuery = it },
                    menuLimit = menuLimit,
                    customPhrases = phrasesSnapshot,
                )
            },
            deliverOnMain = { result ->
                deliverAsyncResult(seq, query, result)
            },
        )
        if (!queued) {
            return refreshSync(
                reuseSession = reuseSession,
                bumpResetEpoch = bumpResetEpoch,
                menuLimit = menuLimit,
                allowSameQuerySkipSetInput = allowSameQuerySkipSetInput,
            )
        }
        return provisional
    }

    private fun buildProvisionalState(
        previous: ComposingState?,
        hint: T9ProvisionalEchoTracker.EditHint,
    ): ComposingState {
        val keptCandidates = previous?.candidates.orEmpty()
        val keptHasMore = previous?.hasMoreCandidates ?: false
        if (!isT9) {
            val display = qwertyBuffer.displayText()
            return ComposingState(
                text = display,
                candidates = keptCandidates,
                rawBuffer = display,
                hasMoreCandidates = keptHasMore,
                caretIndex = qwertyBuffer.caretIndex,
                segments = qwertyBuffer.snapshotSegments(),
                undoStack = qwertyBuffer.snapshotUndoStack(),
            )
        }
        val displayText = t9Echo.buildProvisionalText(
            previousText = previous?.text,
            hint = hint,
            pendingQueryCount = scheduler.pendingCount,
            t9Buffer = t9Buffer,
        )
        t9Buffer.installDisplayText(displayText)
        return ComposingState(
            text = displayText,
            candidates = keptCandidates,
            pinyinOptions = t9Buffer.pinyinOptions,
            selectedPinyinIndex = t9Buffer.selectedPinyinIndex,
            rawBuffer = t9Buffer.rawInput,
            lockedPinyin = t9Buffer.lockedPinyinSpec,
            hasMoreCandidates = keptHasMore,
            caretIndex = t9Buffer.caretIndex,
        )
    }

    private fun deliverAsyncResult(
        seq: Long,
        queryAtIssue: String,
        result: RimeCandidatePipeline.QueryResult,
    ) {
        if (state == null || scheduler.isStaleDelivery(seq)) return
        if (scheduler.isExactDelivery(seq)) {
            val next = applyExactQueryResult(seq, queryAtIssue, result)
            onAsyncStateUpdated?.invoke(next)
            return
        }
        val liveQuery = currentQuery()
        if (!liveQuery.startsWith(queryAtIssue)) return
        scheduler.markProgressiveDisplayed(seq)
        t9Echo.clear()
        val next = buildComposingState(result)
        state = next
        onAsyncStateUpdated?.invoke(next)
    }

    private fun refreshSync(
        reuseSession: Boolean,
        bumpResetEpoch: Boolean,
        menuLimit: Int = defaultTypingMenuLimit(),
        allowSameQuerySkipSetInput: Boolean = false,
    ): ComposingState? {
        if (scheduler.isClosing) return null
        val query = currentQuery()
        val seq = scheduler.nextSeq(bumpResetEpoch = bumpResetEpoch)
        if (query.isEmpty()) {
            scheduler.advanceResetEpoch(seq)
            clearLocalState()
            scheduler.withNativeLock {
                if (scheduler.isClosing) return@withNativeLock
                scheduler.invalidateNativeCacheLocked()
                bridge.clear(session)
            }
            return null
        }
        currentQueryReusedSession = reuseSession
        lastIssuedQuery = query
        val strategy = pipeline.resolveStrategy(
            query = query,
            t9 = isT9,
            tapHints = if (reuseSession) emptyList() else snapshotTapHints(),
            correctionEnabled = pinyinCorrectionEnabled && !reuseSession,
            fuzzyEnabled = fuzzyPinyinEnabled,
            mixedEnglishEnabled = mixedEnglishEnabled,
            fallbackEnglishLexicon = fallbackEnglishLexicon,
        )
        val phrasesSnapshot = customPhrases
        val result = scheduler.withNativeLock {
            if (scheduler.isClosing || !ensureSchemaAppliedLocked()) return@withNativeLock null
            val effectiveReuse = reuseSession ||
                (allowSameQuerySkipSetInput && scheduler.nativeSessionQuery == query)
            val executed = pipeline.executeQueryLocked(
                session = session,
                bridge = bridge,
                query = query,
                t9 = isT9,
                reuseSession = effectiveReuse,
                strategy = strategy,
                onSessionQueryUpdated = { scheduler.nativeSessionQuery = it },
                menuLimit = menuLimit,
                customPhrases = phrasesSnapshot,
            )
            scheduler.recordCompletedLocked(seq, query, executed)
            executed
        } ?: return null
        return applyExactQueryResult(seq, query, result)
    }

    private fun snapshotTapHints(
        slice: QwertyComposingBuffer.ActiveQuery? = if (!isT9) qwertyBuffer.activeQuerySlice() else null,
    ): List<PinyinTapHint> =
        if (!isT9 && pinyinCorrectionEnabled && slice != null && slice.tapHints.isNotEmpty()) {
            slice.tapHints
        } else {
            emptyList()
        }

    private fun applyExactQueryResult(
        seq: Long,
        query: String,
        result: RimeCandidatePipeline.QueryResult,
    ): ComposingState {
        resolvedCandidates = result.candidates
        resolvedCandidatesQuery = query
        lastIssuedQuery = query
        currentQueryLimit = result.menuLimit
        currentQueryHasMore = result.hasMoreCandidates
        scheduler.markExactApplied(seq)
        t9Echo.clear()
        val next = buildComposingState(result)
        state = next
        return next
    }

    private fun buildComposingState(result: RimeCandidatePipeline.QueryResult): ComposingState =
        if (isT9) {
            ComposingState(
                text = t9Buffer.formatDisplayText(result.firstComment, result.firstEnd),
                candidates = result.texts,
                pinyinOptions = t9Buffer.pinyinOptions,
                selectedPinyinIndex = t9Buffer.selectedPinyinIndex,
                rawBuffer = t9Buffer.rawInput,
                lockedPinyin = t9Buffer.lockedPinyinSpec,
                hasMoreCandidates = result.hasMoreCandidates,
                caretIndex = t9Buffer.caretIndex,
            )
        } else {
            val display = qwertyBuffer.displayText()
            ComposingState(
                text = display,
                candidates = result.texts,
                rawBuffer = display,
                hasMoreCandidates = result.hasMoreCandidates,
                caretIndex = qwertyBuffer.caretIndex,
                segments = qwertyBuffer.snapshotSegments(),
                undoStack = qwertyBuffer.snapshotUndoStack(),
            )
        }

    private fun clearLocalState() {
        qwertyBuffer.clear()
        t9Buffer.clear()
        state = null
        resolvedCandidates = emptyList()
        resolvedCandidatesQuery = null
        lastIssuedQuery = null
        currentQueryLimit = 0
        currentQueryHasMore = false
        currentQueryReusedSession = false
        expansionRequestedForSeq = -1L
        scheduler.clearMainThreadTracking()
        t9Echo.clear()
    }

    companion object {
        private const val TAG = "RimeChineseEngine"
        private const val MAX_COMMIT_STEPS = ChineseEngine.MAX_BUFFER

        internal fun isEnglishCandidate(text: String): Boolean =
            RimeCandidatePipeline.isEnglishCandidate(text)

        internal fun prepare(
            context: Context,
            version: String,
            executor: Executor,
            mainExecutor: Executor? = null,
            initialSchema: ChineseSchema = ChineseSchema.QWERTY,
            initialFuzzyPinyin: Boolean = true,
            initialPinyinCorrection: Boolean = true,
            initialMixedEnglish: Boolean = true,
            shouldContinue: () -> Boolean = { true },
            onNativeStarted: () -> Unit = {},
            onNativeStopped: () -> Unit = {},
            onAsyncStateUpdated: ((ComposingState) -> Unit)? = null,
            onReady: (RimeChineseEngine) -> Unit,
            onError: (RimeAssets.Error) -> Unit,
        ) {
            val app = context.applicationContext
            RimeAssets.ensure(
                app,
                onReady = {
                    if (!shouldContinue()) return@ensure
                    try {
                        executor.execute {
                            if (!shouldContinue()) return@execute
                            try {
                                val shared = StoragePaths.rimeSharedDir(app)
                                val user = StoragePaths.rimeUserDir(app)
                                user.mkdirs()

                                if (!RimeNative.nativeStart(shared.path, user.path, version)) {
                                    onNativeStopped()
                                    onError(RimeAssets.Error.EXTRACT_FAILED)
                                    return@execute
                                }
                                onNativeStarted()
                                val session = RimeNative.nativeCreateSession()
                                if (session == 0L) {
                                    RimeNative.nativeStop()
                                    onNativeStopped()
                                    onError(RimeAssets.Error.EXTRACT_FAILED)
                                    return@execute
                                }
                                if (!RimeNative.nativeSelectSchema(
                                        session,
                                        initialSchema.resolveSchemaId(initialFuzzyPinyin),
                                    )
                                ) {
                                    RimeNative.nativeDestroySession(session)
                                    RimeNative.nativeStop()
                                    onNativeStopped()
                                    onError(RimeAssets.Error.EXTRACT_FAILED)
                                    return@execute
                                }
                                RimeNative.nativeSetOption(session, "ascii_mode", false)
                                onReady(
                                    RimeChineseEngine(
                                        session = session,
                                        initialSchema = initialSchema,
                                        initialFuzzyPinyin = initialFuzzyPinyin,
                                        initialPinyinCorrection = initialPinyinCorrection,
                                        initialMixedEnglish = initialMixedEnglish,
                                        queryExecutor = if (mainExecutor != null) executor else null,
                                        mainExecutor = mainExecutor,
                                        onAsyncStateUpdated = onAsyncStateUpdated,
                                    ),
                                )
                            } catch (error: Throwable) {
                                Log.w(TAG, "prepare failed", error)
                                RimeNative.nativeStop()
                                onNativeStopped()
                                onError(RimeAssets.Error.EXTRACT_FAILED)
                            }
                        }
                    } catch (_: RejectedExecutionException) {
                        onError(RimeAssets.Error.EXTRACT_FAILED)
                    }
                },
                onError = onError,
            )
        }
    }
}
