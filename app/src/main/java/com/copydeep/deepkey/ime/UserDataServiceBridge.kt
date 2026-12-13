package com.copydeep.deepkey.ime

import com.copydeep.deepkey.ime.clipboard.ClipboardCoordinator
import com.copydeep.deepkey.ime.clipboard.ClipboardEntry
import com.copydeep.deepkey.ime.emoji.EmojiHistoryStore
import com.copydeep.deepkey.ime.kaomoji.KaomojiHistoryStore
import com.copydeep.deepkey.ime.prediction.ChineseHistorySnapshot
import com.copydeep.deepkey.ime.prediction.EnglishHistorySnapshot
import com.copydeep.deepkey.ime.prediction.FileChineseUserHistory
import com.copydeep.deepkey.ime.prediction.FileUserHistory
import com.copydeep.deepkey.keyboard.InputMode
import java.io.File

/**
 * Bridges [UserDataManager.LiveServiceHook] inspection and reset requests from
 * the Settings UI into the live [DeepKeyService] stores and Rime engine.
 */
internal class UserDataServiceBridge(
    private val englishHistory: FileUserHistory,
    private val chineseHistory: FileChineseUserHistory,
    private val emojiHistory: EmojiHistoryStore,
    private val kaomojiHistory: KaomojiHistoryStore,
    private val clipboard: ClipboardCoordinator,
    private val rime: RimeController,
    private val host: Host,
) : UserDataManager.LiveServiceHook {

    interface Host {
        val isDestroyed: Boolean
        val isKeyboardShown: Boolean
        val inputMode: InputMode
        fun prepareChineseEngineReset()
        fun refreshSuggestions()
        fun clearEmojiHistoryInView()
        fun refreshKaomojiIfActive()
    }

    override fun englishSnapshot(): EnglishHistorySnapshot =
        englishHistory.snapshot()

    override fun chineseHistorySnapshot(): ChineseHistorySnapshot =
        chineseHistory.snapshot()

    override fun emojiSnapshot(): List<Pair<String, Int>> =
        emojiHistory.snapshot()

    override fun kaomojiSnapshot(): List<Pair<String, Int>> =
        kaomojiHistory.snapshot()

    override fun clipboardSnapshot(): List<ClipboardEntry> =
        clipboard.entriesSnapshot()

    override fun clearEnglish(onComplete: (Boolean) -> Unit) {
        UserDataManager.runIo(
            task = { englishHistory.clearAndConfirm() },
            onComplete = { ok ->
                if (!host.isDestroyed) {
                    host.refreshSuggestions()
                }
                onComplete(ok)
            },
        )
    }

    override fun clearChinese(userDbDir: File, onComplete: (Boolean) -> Unit) {
        host.prepareChineseEngineReset()
        UserDataManager.runIo(
            task = { chineseHistory.clearAndConfirm() },
            onComplete = { historyOk ->
                if (host.isDestroyed) {
                    onComplete(false)
                    return@runIo
                }
                if (host.inputMode.isChinese && host.isKeyboardShown) {
                    host.refreshSuggestions()
                }
                resetChineseUserDb(userDbDir, localOk = historyOk, onComplete = onComplete)
            },
        )
    }

    override fun clearEmoji(onComplete: (Boolean) -> Unit) {
        UserDataManager.runIo(
            task = { emojiHistory.clear() },
            onComplete = { ok ->
                if (!host.isDestroyed) {
                    host.clearEmojiHistoryInView()
                }
                onComplete(ok)
            },
        )
    }

    override fun clearKaomoji(onComplete: (Boolean) -> Unit) {
        UserDataManager.runIo(
            task = { kaomojiHistory.clear() },
            onComplete = { ok ->
                if (!host.isDestroyed) {
                    host.refreshKaomojiIfActive()
                }
                onComplete(ok)
            },
        )
    }

    override fun clearClipboard(onComplete: (Boolean) -> Unit) {
        clipboard.clearAllAsync(onComplete)
    }

    override fun clearAll(userDbDir: File, onComplete: (Boolean) -> Unit) {
        host.prepareChineseEngineReset()
        UserDataManager.runIo(
            task = {
                val englishOk = englishHistory.clearAndConfirm()
                val chineseHistoryOk = chineseHistory.clearAndConfirm()
                val emojiOk = emojiHistory.clear()
                val kaomojiOk = kaomojiHistory.clear()
                val clipboardOk = clipboard.clearAllSync()
                englishOk && chineseHistoryOk && emojiOk && kaomojiOk && clipboardOk
            },
            onComplete = { localOk ->
                if (host.isDestroyed) {
                    onComplete(false)
                    return@runIo
                }
                clipboard.onClearedAllOnMain()
                host.clearEmojiHistoryInView()
                host.refreshKaomojiIfActive()
                host.refreshSuggestions()
                resetChineseUserDb(userDbDir, localOk = localOk, onComplete = onComplete)
            },
        )
    }

    private fun resetChineseUserDb(
        userDbDir: File,
        localOk: Boolean,
        onComplete: (Boolean) -> Unit,
    ) {
        val mode = host.inputMode
        rime.resetUserDb(
            userDbDir = userDbDir,
            restartAfter = mode.isChinese,
            restartSchema = mode.chineseSchema,
            onComplete = { rimeOk -> onComplete(localOk && rimeOk) },
        )
    }
}
