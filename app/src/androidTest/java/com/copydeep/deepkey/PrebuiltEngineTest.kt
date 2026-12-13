package com.copydeep.deepkey

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.copydeep.deepkey.ime.chinese.ChineseSchema
import com.copydeep.deepkey.ime.chinese.RimeAssets
import com.copydeep.deepkey.ime.chinese.RimeChineseEngine
import com.copydeep.deepkey.ime.chinese.RimeNative
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Loads the shipped prebuilt tree in a temporary directory and queries it
 * through librime. This is the end-to-end guard that the APK no longer needs
 * an on-device deploy and that all runtime files are packaged.
 */
@RunWith(AndroidJUnit4::class)
class PrebuiltEngineTest {

    private lateinit var context: Context
    private lateinit var root: File
    private var session = 0L

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        RimeNative.nativeStop()
        root = File(context.cacheDir, "prebuilt-engine-test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        if (session != 0L) {
            RimeNative.nativeDestroySession(session)
            session = 0L
        }
        RimeNative.nativeStop()
        root.deleteRecursively()
    }

    @Test
    fun prebuiltTreeLoadsAndProducesCandidates() {
        assertTrue("librime native library did not load", RimeNative.available)
        val manifest = RimeAssets.loadManifest(context)
        val shared = RimeAssets.installTo(context, root, manifest)
        val user = File(root, "user").apply { mkdirs() }

        assertTrue(
            "prebuilt tree must not contain a user/build that shadows it",
            !File(user, "build").exists(),
        )
        assertTrue("shared/build must contain the compiled table", File(shared, "build/rime_ice.table.bin").isFile)

        assertTrue(RimeNative.nativeStart(shared.path, user.path, "test"))
        session = RimeNative.nativeCreateSession()
        assertTrue("librime did not create a session", session != 0L)
        assertTrue(
            "rime_ice did not load from the prebuilt tree",
            RimeNative.nativeSelectSchema(session, "rime_ice"),
        )

        assertCandidates("nihao", "你好")
        assertCandidates("xiexie", "谢谢")
        assertNullCommentsMenu("nihao", "你好")

        // Mixed Chinese-English phrases from en_dicts/cn_en.txt remain intact,
        // while pruned melt_eng no longer emits pure-English completions.
        assertCandidates("adgainai", "AD钙奶")
        assertCandidates("macosban", "macOS版")
        assertCandidates("docklan", "Dock栏")
        assertCandidatesAbsent("hello", "hello", limit = 20)

        // Bidirectional zh/z, ch/c, sh/s fuzzy pinyin (via fuzz algebra rules).
        assertCandidates("zongguo", "中国")
        assertCandidates("cifan", "吃饭")
        assertCandidates("sijie", "世界")
        assertCandidates("zhiji", "自己")
        assertCandidates("chongming", "聪明")
        assertCandidates("shiji", "司机")
        assertCandidates("zi", "字", "只", limit = 20)
        assertCandidates("zhi", "知", "字", limit = 20)
        assertCandidates("ci", "次", "吃", limit = 20)
        assertCandidates("chi", "吃", "次", limit = 20)
        assertCandidates("si", "四", "是", limit = 20)
        assertCandidates("shi", "是", "四", limit = 20)

        // Bidirectional en/eng and in/ing fuzzy pinyin (exact spellings stay preferred).
        assertCandidates("penyou", "朋友")
        assertCandidates("chengong", "成功")
        assertCandidates("renzheng", "认真")
        assertCandidates("minzi", "名字")
        assertCandidates("mintian", "明天")
        assertCandidates("xingqing", "心情")
        assertCandidatesOrdered("ren", "人", "仍", limit = 20)
        assertCandidatesOrdered("zhen", "真", "正", limit = 20)
        assertCandidatesOrdered("zheng", "正", "真", limit = 20)
        assertCandidatesOrdered("jin", "进", "经", limit = 20)
        assertCandidatesOrdered("jing", "经", "进", limit = 20)
        assertCandidates("min", "民", "明", limit = 20)
        assertCandidatesOrdered("min", "民", "名", limit = 20)
        assertCandidatesOrdered("ming", "明", "民", limit = 20)

        // Other fuzzy pairs (l/n, an/ang) must remain disabled.
        assertCandidatesAbsent("lai", "奶", limit = 20)
        assertCandidatesAbsent("fan", "方", limit = 20)

        // Unpaired UTF-16 surrogates must not crash or corrupt the JNI boundary.
        RimeNative.nativeSetInput(session, "ni\uD800hao\uDC00")
        RimeNative.nativeClear(session)
    }

    @Test
    fun t9SchemaProducesCandidatesSupportsPinyinLockingAndFuzzyPinyin() {
        assertTrue("librime native library did not load", RimeNative.available)
        val manifest = RimeAssets.loadManifest(context)
        val shared = RimeAssets.installTo(context, root, manifest)
        val user = File(root, "user").apply { mkdirs() }

        assertTrue("shared/build must contain t9.prism.bin", File(shared, "build/t9.prism.bin").isFile)
        assertTrue("shared/build must contain t9.schema.yaml", File(shared, "build/t9.schema.yaml").isFile)

        assertTrue(RimeNative.nativeStart(shared.path, user.path, "test"))
        session = RimeNative.nativeCreateSession()
        assertTrue("librime did not create a session", session != 0L)
        assertTrue(
            "t9 did not load from the prebuilt tree",
            RimeNative.nativeSelectSchema(session, ChineseSchema.T9.schemaId),
        )
        RimeNative.nativeSetOption(session, "ascii_mode", false)

        // Direct native T9 queries: digits, locked pinyin, flicked letters, mixed same-key, fuzzy.
        assertCandidates("64426", "你好")
        assertCandidates("mi'426", "米糕", "蜜柑")
        assertCandidates("cabz", "擦杯子", "擦鼻子")
        // Same-key flick initial + tapped digits (via tail-digit derive rules).
        assertCandidates("c2", "擦", limit = 20)
        assertCandidates("d3", "的", limit = 20)
        assertCandidates("f36", "分", limit = 20)
        assertCandidates("b264", "帮", limit = 20)
        // Bidirectional zh/z, ch/c, sh/s fuzzy pinyin on T9.
        assertCandidates("9664486", "中国", limit = 20)   // zongguo -> 中国
        assertCandidates("24326", "吃饭", limit = 20)     // cifan -> 吃饭
        assertCandidates("74543", "世界", limit = 20)     // sijie -> 世界
        assertCandidates("94454", "自己", limit = 20)     // zhiji -> 自己
        assertCandidates("c4", "吃", "次", limit = 20)    // ci <-> chi
        assertCandidates("s4", "是", "四", limit = 20)    // si <-> shi
        assertCandidates("z4", "知", "字", limit = 20)    // zi <-> zhi
        // Bidirectional en/eng and in/ing fuzzy pinyin on T9.
        assertCandidates("736968", "朋友", limit = 20)    // penyou -> 朋友
        assertCandidates("24364664", "成功", limit = 20)  // chengong -> 成功
        assertCandidates("73694364", "认真", limit = 20)  // renzheng -> 认真
        assertCandidates("64694", "名字", limit = 20)     // minzi -> 名字
        assertCandidates("6468426", "明天", limit = 20)   // mintian -> 明天
        assertCandidates("94647464", "心情", limit = 20)  // xingqing -> 心情
        assertCandidates("m46", "民", "明", limit = 20)   // min <-> ming
        assertCandidates("m464", "明", "民", limit = 20)  // ming <-> min

        // End-to-end RimeChineseEngine in T9 mode + schema switching on the same session.
        val engine = RimeChineseEngine(session, ChineseSchema.T9)
        session = 0L // owned by engine now; tearDown closes via nativeStop
        try {
            var state = typeAll(engine, "64426")
            assertNotNull(state)
            assertTrue("64426 candidates should include 你好: ${state!!.candidates}", "你好" in state.candidates)
            assertEquals("ni hao", state.text)
            assertEquals(listOf("mi", "ni", "m", "n", "o"), state.pinyinOptions)
            assertEquals(-1, state.selectedPinyinIndex)

            // Cycle pinyin -> index 0 ("mi") -> mi'426 -> 米糕/蜜柑, display text "mi' ..."
            state = engine.cyclePinyin()
            assertNotNull(state)
            assertEquals("~mi", state!!.lockedPinyin)
            assertEquals(0, state.selectedPinyinIndex)
            assertTrue("mi'426 candidates should include 米糕: ${state.candidates}", "米糕" in state.candidates)
            assertTrue("display text should start with mi': ${state.text}", state.text.startsWith("mi' "))

            // Rotation restore preserves both the cycled highlight and Rime candidates losslessly.
            val restored = engine.restore(state.rawBuffer, state.lockedPinyin)
            assertNotNull(restored)
            assertEquals("~mi", restored!!.lockedPinyin)
            assertEquals(0, restored.selectedPinyinIndex)
            assertTrue("restored mi'426 should include 米糕: ${restored.candidates}", "米糕" in restored.candidates)
            state = restored

            // Prefix selection from locked "mi'426": pick "米", remaining "426" should produce "高"/"好".
            val miIndex = state.candidates.indexOf("米")
            assertTrue("mi'426 candidates should include single-char prefix 米: ${state.candidates}", miIndex >= 0)
            val prefixSel = engine.select(miIndex)
            assertNotNull(prefixSel)
            assertEquals("米", prefixSel!!.committed)
            assertNotNull("remaining 426 should keep composing", prefixSel.state)
            assertEquals("426", prefixSel.state!!.rawBuffer)
            assertNull(prefixSel.state!!.lockedPinyin)
            assertTrue(
                "remaining 426 should offer 高 or 好: ${prefixSel.state!!.candidates}",
                "高" in prefixSel.state!!.candidates || "好" in prefixSel.state!!.candidates,
            )

            // Flicked exact letters cabz -> 擦杯子 / 擦鼻子
            engine.reset()
            state = typeAll(engine, "cabz")
            assertNotNull(state)
            assertTrue("cabz should include 擦杯子: ${state!!.candidates}", "擦杯子" in state.candidates)

            // Switch schema back to QWERTY on the same session and verify full pinyin works.
            assertTrue(engine.setSchema(ChineseSchema.QWERTY))
            assertEquals(ChineseSchema.QWERTY, engine.schema)
            state = typeAll(engine, "nihao")
            assertNotNull(state)
            assertTrue("QWERTY nihao should include 你好: ${state!!.candidates}", "你好" in state.candidates)
            assertEquals("nihao", state.text)
            assertTrue(state.pinyinOptions.isEmpty())
        } finally {
            engine.close()
        }
    }

    private fun typeAll(engine: RimeChineseEngine, sequence: String) =
        sequence.fold(engine.composing) { _, ch -> engine.input(ch) }

    private fun assertCandidates(input: String, vararg expected: String, limit: Int = 12) {
        assertTrue(RimeNative.nativeSetInput(session, input))
        val spans = IntArray(limit + 1)
        val comments = arrayOfNulls<String>(limit)
        val menu = RimeNative.nativeMenu(session, limit, spans, comments)
        assertNotNull("no menu for $input", menu)
        val list = menu!!.toList()
        for (candidate in expected) {
            assertTrue(
                "candidates for $input did not contain $candidate: $list",
                candidate in list,
            )
        }
        RimeNative.nativeClear(session)
    }

    private fun assertCandidatesOrdered(input: String, first: String, second: String, limit: Int = 20) {
        assertTrue(RimeNative.nativeSetInput(session, input))
        val spans = IntArray(limit + 1)
        val menu = RimeNative.nativeMenu(session, limit, spans, null)
        assertNotNull("no menu for $input", menu)
        val list = menu!!.toList()
        val firstIndex = list.indexOf(first)
        val secondIndex = list.indexOf(second)
        assertTrue("candidates for $input did not contain $first: $list", firstIndex >= 0)
        assertTrue("candidates for $input did not contain $second: $list", secondIndex >= 0)
        assertTrue(
            "expected $first (idx=$firstIndex) before $second (idx=$secondIndex) for $input: $list",
            firstIndex < secondIndex,
        )
        RimeNative.nativeClear(session)
    }

    private fun assertCandidatesAbsent(input: String, vararg unexpected: String, limit: Int = 12) {
        assertTrue(RimeNative.nativeSetInput(session, input))
        val spans = IntArray(limit + 1)
        val menu = RimeNative.nativeMenu(session, limit, spans, null)
        assertNotNull("no menu for $input", menu)
        val list = menu!!.toList()
        for (candidate in unexpected) {
            assertFalse(
                "candidates for $input unexpectedly contained $candidate: $list",
                candidate in list,
            )
        }
        RimeNative.nativeClear(session)
    }

    private fun assertNullCommentsMenu(input: String, expected: String) {
        assertTrue(RimeNative.nativeSetInput(session, input))
        val limit = 12
        val spans = IntArray(limit + 1)
        val menu = RimeNative.nativeMenu(session, limit, spans, null)
        assertNotNull("no menu (null comments) for $input", menu)
        assertTrue(
            "candidates (null comments) for $input did not contain $expected: ${menu?.toList()}",
            menu!!.contains(expected),
        )
        RimeNative.nativeClear(session)
    }
}
