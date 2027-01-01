package com.copydeep.deepkey.ime.phrase

import com.copydeep.deepkey.core.model.CustomPhrase
import java.io.File
import java.util.ArrayDeque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CustomPhraseStoreAndIndexTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun indexMatchesExactCaseInsensitiveAndPreservesVerbatimPhrase() {
        val index = CustomPhraseIndex.from(
            listOf(
                CustomPhrase("YX", "alice@example.com"),
                CustomPhrase("omw", "On my way!"),
                CustomPhrase("dz", "北京市朝阳区建国门外大街 1 号"),
            ),
        )

        assertEquals(listOf("dz", "omw", "yx"), index.entries.map { it.trigger })
        assertEquals("alice@example.com", index.matchExact("yx"))
        assertEquals("alice@example.com", index.matchExact("Yx"))
        assertEquals("alice@example.com", index.matchExact("YX"))
        assertEquals("On my way!", index.matchExact("OMW"))
        assertNull(index.matchExact("y"))
        assertNull(index.matchExact("yxx"))
        assertNull(index.matchExact("yx1"))
        assertNull(index.matchExact("y'x"))
    }

    @Test
    fun indexMatchesT9DigitsExactLettersAndLockedSyllables() {
        val index = CustomPhraseIndex.from(
            listOf(
                CustomPhrase("yx", "alice@example.com"),     // 99
                CustomPhrase("zz", "北京市朝阳区"),            // 99
                CustomPhrase("nihao", "你好，很高兴认识你！"), // 64426
                CustomPhrase("migao", "米糕配方"),            // 64426
                CustomPhrase("email", "work@company.org"),   // 36245
            ),
        )

        // Pure digits match all colliding triggers in alphabetical trigger order.
        assertEquals(
            listOf("alice@example.com", "北京市朝阳区"),
            index.matchT9("99"),
        )
        // Explicit delimiter does not break digit matching.
        assertEquals(
            listOf("alice@example.com", "北京市朝阳区"),
            index.matchT9("9'9"),
        )
        // Exact flicked letter narrows the bucket cleanly.
        assertEquals(listOf("alice@example.com"), index.matchT9("y9"))
        assertEquals(listOf("北京市朝阳区"), index.matchT9("z9"))
        assertEquals(emptyList<String>(), index.matchT9("w9"))

        // Locked pinyin syllable (`ni'426`) filters out `migao`.
        assertEquals(listOf("你好，很高兴认识你！"), index.matchT9("ni'426"))
        assertEquals(listOf("米糕配方"), index.matchT9("mi'426"))
        assertEquals(listOf("你好，很高兴认识你！", "米糕配方").sortedBy {
            if (it == "米糕配方") "migao" else "nihao"
        }, index.matchT9("64426"))

        // Non-pinyin digit sequence matches cleanly.
        assertEquals(listOf("work@company.org"), index.matchT9("36245"))
        // Partial / too-short sequences never match.
        assertEquals(emptyList<String>(), index.matchT9("9"))
        assertEquals(emptyList<String>(), index.matchT9("999"))
    }

    @Test
    fun storePersistsAtomicallyHandlesBomDuplicateAndRenameAndDeletesEmptyFile() {
        val file = File(tempFolder.root, "phrases/custom_phrases.tsv")
        val directIo: (Runnable) -> Boolean = { task ->
            task.run()
            true
        }
        val directNotify: (Runnable) -> Unit = { it.run() }

        val store = CustomPhraseStore(file, ioExecute = directIo, notifyExecutor = directNotify)
        store.loadSync()

        val notified = ArrayList<CustomPhraseIndex>()
        store.addListener { notified.add(it) }

        val saved1 = store.save("YX", "alice@example.com")
        assertTrue(saved1 is CustomPhraseStore.SaveResult.Saved)
        assertTrue(file.isFile)
        assertEquals(1, notified.size)

        // Duplicate trigger rejected on add.
        assertEquals(
            CustomPhraseStore.SaveResult.DuplicateTrigger,
            store.save("yx", "other@example.com"),
        )

        // Editing same trigger updates phrase in place.
        val updated = store.save("yx", "bob@example.com", editingTrigger = "yx")
        assertTrue(updated is CustomPhraseStore.SaveResult.Saved)
        assertEquals("bob@example.com", store.currentIndex.matchExact("yx"))

        // Add second entry and verify rename rejects collision with another entry.
        assertTrue(store.save("dz", "上海市浦东新区") is CustomPhraseStore.SaveResult.Saved)
        assertEquals(
            CustomPhraseStore.SaveResult.DuplicateTrigger,
            store.save("dz", "bob@example.com", editingTrigger = "yx"),
        )

        // Rename `yx` -> `mail` removes `yx`.
        assertTrue(store.save("mail", "bob@example.com", editingTrigger = "yx") is CustomPhraseStore.SaveResult.Saved)
        assertNull(store.currentIndex.matchExact("yx"))
        assertEquals("bob@example.com", store.currentIndex.matchExact("mail"))

        // Reload in a fresh store instance (with UTF-8 BOM + corrupt line injected).
        val content = "\uFEFF" + file.readText(Charsets.UTF_8) + "badline_without_tab\n1\tinvalid\n\n"
        file.writeText(content, Charsets.UTF_8)
        val reloaded = CustomPhraseStore(file, ioExecute = directIo, notifyExecutor = directNotify)
        reloaded.loadSync()
        assertEquals(
            listOf(
                CustomPhrase("dz", "上海市浦东新区"),
                CustomPhrase("mail", "bob@example.com"),
            ),
            reloaded.currentIndex.entries,
        )

        // Deleting all entries removes the backing TSV file cleanly.
        assertTrue(reloaded.delete("dz"))
        assertTrue(file.isFile)
        assertTrue(reloaded.delete("mail"))
        assertFalse(file.isFile)
        assertFalse(reloaded.delete("mail"))
    }

    @Test
    fun storeValidatesAgainstDiskEntriesEvenWhenMutatedBeforeAsyncHydrationCompletes() {
        val file = File(tempFolder.root, "phrases/custom_phrases.tsv")
        file.parentFile!!.mkdirs()
        file.writeText("dz\t北京市\nyx\told@example.com\n", Charsets.UTF_8)

        val ioQueue = ArrayDeque<Runnable>()
        val store = CustomPhraseStore(
            file = file,
            ioExecute = {
                ioQueue.addLast(it)
                true
            },
            notifyExecutor = { it.run() },
        )

        var hydratedResult: CustomPhraseIndex? = null
        store.ensureHydratedAsync { hydratedResult = it }

        // Duplicate trigger on disk MUST be rejected rather than silently overwritten!
        assertEquals(
            CustomPhraseStore.SaveResult.DuplicateTrigger,
            store.save("yx", "overwrite@example.com"),
        )
        assertTrue(store.isHydrated)
        assertEquals("old@example.com", store.currentIndex.matchExact("yx"))
        assertEquals(
            listOf(
                CustomPhrase("dz", "北京市"),
                CustomPhrase("yx", "old@example.com"),
            ),
            hydratedResult?.entries,
        )

        // Subsequent valid mutations merge cleanly with disk entries.
        assertTrue(store.save("omw", "On my way!") is CustomPhraseStore.SaveResult.Saved)
        assertTrue(store.delete("yx"))
        assertFalse(store.delete("missing"))

        // Draining the previously queued async hydration task must be a safe no-op.
        while (ioQueue.isNotEmpty()) ioQueue.pollFirst()!!.run()

        assertEquals(
            listOf(
                CustomPhrase("dz", "北京市"),
                CustomPhrase("omw", "On my way!"),
            ),
            store.currentIndex.entries,
        )
        assertEquals(
            listOf(
                CustomPhrase("dz", "北京市"),
                CustomPhrase("omw", "On my way!"),
            ),
            CustomPhraseStore.readEntriesSafely(file),
        )
    }

    @Test
    fun storeRejectsPreHydrationSaveWhenDiskIsAlreadyAtMaxEntries() {
        val file = File(tempFolder.root, "phrases/full_phrases.tsv")
        file.parentFile!!.mkdirs()
        file.bufferedWriter(Charsets.UTF_8).use { writer ->
            for (i in 0 until CustomPhrase.MAX_ENTRIES) {
                val a = ('a'.code + (i / 26)).toChar()
                val b = ('a'.code + (i % 26)).toChar()
                writer.write("$a$b\tphrase_$i\n")
            }
        }

        val store = CustomPhraseStore(
            file = file,
            ioExecute = { false }, // even if background executor rejects, mutation still hydrates & validates safely
            notifyExecutor = { it.run() },
        )

        assertEquals(
            CustomPhraseStore.SaveResult.LimitReached,
            store.save("zzz", "overflow"),
        )
        assertEquals(CustomPhrase.MAX_ENTRIES, store.currentIndex.size)
        assertNull(store.currentIndex.matchExact("zzz"))
    }
}
