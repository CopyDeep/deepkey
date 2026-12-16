package com.copydeep.deepkey.ime

import com.copydeep.deepkey.ime.chinese.ChineseSchema
import com.copydeep.deepkey.ime.clipboard.ClipboardEntry
import com.copydeep.deepkey.ime.emoji.EmojiHistoryStore
import com.copydeep.deepkey.ime.kaomoji.KaomojiHistoryStore
import com.copydeep.deepkey.ime.prediction.FileChineseUserHistory
import com.copydeep.deepkey.ime.prediction.FileUserHistory
import com.copydeep.deepkey.keyboard.InputMode
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserDataServiceBridgeTest {

    private class FakeHost(
        override var isDestroyed: Boolean = false,
        override var isKeyboardShown: Boolean = false,
        override var inputMode: InputMode = InputMode.CHINESE_T9,
        override var fuzzyPinyinEnabled: Boolean = false,
    ) : UserDataServiceBridge.Host {
        var preparedResets = 0
        var refreshedSuggestions = 0
        var clearedEmojiView = 0
        var refreshedKaomoji = 0

        override fun prepareChineseEngineReset() {
            preparedResets++
        }

        override fun refreshSuggestions() {
            refreshedSuggestions++
        }

        override fun clearEmojiHistoryInView() {
            clearedEmojiView++
        }

        override fun refreshKaomojiIfActive() {
            refreshedKaomoji++
        }
    }

    private data class RimeResetCall(
        val dir: File,
        val restartAfter: Boolean,
        val schema: ChineseSchema,
        val fuzzyPinyin: Boolean,
    )

    @Test
    fun clearChineseRespectsKeyboardVisibilityForRimeRestart() {
        val dir = Files.createTempDirectory("bridge-zh-test").toFile()
        try {
            val english = FileUserHistory.load(File(dir, "en.tsv"))
            val chinese = FileChineseUserHistory.load(File(dir, "zh.tsv"))
            val emoji = EmojiHistoryStore.load(File(dir, "emoji.tsv"))
            val kaomoji = KaomojiHistoryStore.load(File(dir, "kaomoji.tsv"))
            val host = FakeHost(
                isKeyboardShown = false,
                inputMode = InputMode.CHINESE_T9,
                fuzzyPinyinEnabled = false,
            )
            val rimeCalls = mutableListOf<RimeResetCall>()
            val bridge = UserDataServiceBridge(
                englishHistory = english,
                chineseHistory = chinese,
                emojiHistory = emoji,
                kaomojiHistory = kaomoji,
                clipboardSnapshotProvider = { emptyList() },
                clearClipboardAsync = { it(true) },
                clearClipboardSync = { true },
                onClipboardClearedMain = {},
                resetRimeUserDb = { userDbDir, restartAfter, schema, fuzzy, onComplete ->
                    rimeCalls += RimeResetCall(userDbDir, restartAfter, schema, fuzzy)
                    onComplete(true)
                },
                host = host,
                runIo = { task, onComplete -> onComplete(task()) },
            )

            chinese.recordStarter("你好")
            assertEquals(1, bridge.chineseHistorySnapshot().starters.size)

            // Fullscreen settings (keyboard hidden): do NOT restart Rime immediately.
            val userDb = File(dir, "rime_user")
            var result = false
            bridge.clearChinese(userDb) { result = it }
            assertTrue(result)
            assertEquals(1, host.preparedResets)
            assertEquals(0, host.refreshedSuggestions)
            assertTrue(bridge.chineseHistorySnapshot().isEmpty)
            assertEquals(
                listOf(RimeResetCall(userDb, restartAfter = false, ChineseSchema.T9, fuzzyPinyin = false)),
                rimeCalls,
            )

            // Split-screen (keyboard shown in Chinese mode): restart Rime & refresh strip.
            host.isKeyboardShown = true
            host.inputMode = InputMode.CHINESE_PINYIN
            host.fuzzyPinyinEnabled = true
            bridge.clearChinese(userDb) { result = it }
            assertTrue(result)
            assertEquals(1, host.refreshedSuggestions)
            assertEquals(
                RimeResetCall(userDb, restartAfter = true, ChineseSchema.QWERTY, fuzzyPinyin = true),
                rimeCalls.last(),
            )

            english.close()
            chinese.close()
            emoji.close()
            kaomoji.close()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun clearAllClearsEveryStoreAndPropagatesRimeFailure() {
        val dir = Files.createTempDirectory("bridge-all-test").toFile()
        try {
            val english = FileUserHistory.load(File(dir, "en.tsv"))
            val chinese = FileChineseUserHistory.load(File(dir, "zh.tsv"))
            val emoji = EmojiHistoryStore.load(File(dir, "emoji.tsv"))
            val kaomoji = KaomojiHistoryStore.load(File(dir, "kaomoji.tsv"))
            english.record(null, "hello")
            chinese.recordStarter("今天")
            emoji.record("😀")
            kaomoji.record("(^_^)")

            val host = FakeHost(isKeyboardShown = false, inputMode = InputMode.ENGLISH)
            var clipboardClearedSync = 0
            var clipboardClearedMain = 0
            var rimeOk = false
            val clip = ClipboardEntry(text = "abc", timestamp = 1L, favorite = false)
            val bridge = UserDataServiceBridge(
                englishHistory = english,
                chineseHistory = chinese,
                emojiHistory = emoji,
                kaomojiHistory = kaomoji,
                clipboardSnapshotProvider = { listOf(clip) },
                clearClipboardAsync = { it(true) },
                clearClipboardSync = {
                    clipboardClearedSync++
                    true
                },
                onClipboardClearedMain = { clipboardClearedMain++ },
                resetRimeUserDb = { _, _, _, _, onComplete -> onComplete(rimeOk) },
                host = host,
                runIo = { task, onComplete -> onComplete(task()) },
            )

            assertEquals(1, bridge.clipboardSnapshot().size)
            assertEquals(1, bridge.emojiSnapshot().size)
            assertEquals(1, bridge.kaomojiSnapshot().size)

            var overallOk = true
            bridge.clearAll(File(dir, "rime_user")) { overallOk = it }
            assertFalse("Rime failure must make clearAll return false", overallOk)
            assertEquals(1, clipboardClearedSync)
            assertEquals(1, clipboardClearedMain)
            assertEquals(1, host.preparedResets)
            assertEquals(1, host.clearedEmojiView)
            assertEquals(1, host.refreshedKaomoji)
            assertEquals(1, host.refreshedSuggestions)
            assertTrue(bridge.englishSnapshot().isEmpty)
            assertTrue(bridge.chineseHistorySnapshot().isEmpty)
            assertTrue(bridge.emojiSnapshot().isEmpty())
            assertTrue(bridge.kaomojiSnapshot().isEmpty())

            rimeOk = true
            bridge.clearAll(File(dir, "rime_user")) { overallOk = it }
            assertTrue(overallOk)

            english.close()
            chinese.close()
            emoji.close()
            kaomoji.close()
        } finally {
            dir.deleteRecursively()
        }
    }
}
