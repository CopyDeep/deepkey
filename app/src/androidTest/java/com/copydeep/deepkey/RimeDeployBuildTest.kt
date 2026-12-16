package com.copydeep.deepkey

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.copydeep.deepkey.ime.chinese.RimeNative
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regenerates a prebuilt tree from the rime-ice source zip. The app no longer
 * deploys at runtime, so this test is the supported way to produce a new
 * `build/` directory when the source or librime version changes.
 *
 * Push the source zip and schema patches to the app's external files dir, run
 * this test, then run `python tools/rime/prebuild-rime-ice.py --pull`:
 *
 *   adb push tools/rime/source/rime-ice.zip \
 *     /sdcard/Android/data/com.copydeep.deepkey/files/rime-ice.zip
 *   adb push tools/rime/rime_ice.custom.yaml \
 *     /sdcard/Android/data/com.copydeep.deepkey/files/rime_ice.custom.yaml
 *   adb push tools/rime/t9.custom.yaml \
 *     /sdcard/Android/data/com.copydeep.deepkey/files/t9.custom.yaml
 *   gradle :app:connectedDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=com.copydeep.deepkey.RimeDeployBuildTest
 *
 * The test is skipped in normal runs when the zip is not present.
 */
@RunWith(AndroidJUnit4::class)
class RimeDeployBuildTest {

    private lateinit var context: Context
    private lateinit var root: File

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(context.cacheDir, "rime-deploy").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        RimeNative.nativeStop()
    }

    @Test
    fun deploySourceForPrebuild() {
        val external = context.getExternalFilesDir(null) ?: context.filesDir
        val source = File(external, "rime-ice.zip")
        if (!source.isFile) {
            // Regular test runs do not have the source zip; this test is only
            // used when regenerating the prebuilt tree.
            println("rime-ice.zip not pushed to ${source.path}; skipping prebuild deploy")
            return
        }

        val shared = File(root, "shared").apply { mkdirs() }
        val user = File(root, "user").apply { mkdirs() }
        extract(source, shared)

        val patch = File(external, "rime_ice.custom.yaml")
        assertTrue(
            "rime_ice.custom.yaml must be pushed alongside rime-ice.zip (${patch.path})",
            patch.isFile,
        )
        patch.copyTo(File(user, "rime_ice.custom.yaml"), overwrite = true)

        val t9Patch = File(external, "t9.custom.yaml")
        assertTrue(
            "t9.custom.yaml must be pushed alongside rime-ice.zip (${t9Patch.path})",
            t9Patch.isFile,
        )
        t9Patch.copyTo(File(user, "t9.custom.yaml"), overwrite = true)

        // Strip upstream partial-fuzzy `derive/([tl])eng$/$1en/` from the base
        // QWERTY schema so turning off Fuzzy Pinyin never leaks ten/len -> teng/leng
        // (while Fuzzy ON already handles eng->en via `fuzz/eng$/en/`).
        val baseQwertySchema = File(shared, "rime_ice.schema.yaml")
        stripAlgebraRule(baseQwertySchema, LEAKED_FUZZY_DERIVE_RULE)

        // Derive the 2x2 QWERTY schema matrix (fuzzy x correction) plus exact T9
        // from the raw upstream schemas (never via __include of deployed schemas).
        // All 6 prisms share `rime_ice.table.bin` and `rime_ice.userdb`.
        writeDerivedSchemaFromUpstream(
            source = baseQwertySchema,
            target = File(shared, "rime_ice_exact.schema.yaml"),
            oldSchemaId = "rime_ice",
            newSchemaId = "rime_ice_exact",
        )
        writeDerivedSchemaFromUpstream(
            source = baseQwertySchema,
            target = File(shared, "rime_ice_no_corr.schema.yaml"),
            oldSchemaId = "rime_ice",
            newSchemaId = "rime_ice_no_corr",
        )
        writeDerivedSchemaFromUpstream(
            source = baseQwertySchema,
            target = File(shared, "rime_ice_exact_no_corr.schema.yaml"),
            oldSchemaId = "rime_ice",
            newSchemaId = "rime_ice_exact_no_corr",
        )
        writeDerivedSchemaFromUpstream(
            source = File(shared, "t9.schema.yaml"),
            target = File(shared, "t9_exact.schema.yaml"),
            oldSchemaId = "t9",
            newSchemaId = "t9_exact",
            includeReplacement = "rime_ice.schema.yaml:/" to "rime_ice_exact.schema.yaml:/",
        )
        val patchText = patch.readText()
        val exactPatch = File(user, "rime_ice_exact.custom.yaml").apply {
            writeText(deriveSchemaPatch(patchText, prismId = "rime_ice_exact", includeFuzz = false, stripCorrectionAlgebra = false))
        }
        val noCorrPatch = File(user, "rime_ice_no_corr.custom.yaml").apply {
            writeText(deriveSchemaPatch(patchText, prismId = "rime_ice_no_corr", includeFuzz = true, stripCorrectionAlgebra = true))
        }
        val exactNoCorrPatch = File(user, "rime_ice_exact_no_corr.custom.yaml").apply {
            writeText(deriveSchemaPatch(patchText, prismId = "rime_ice_exact_no_corr", includeFuzz = false, stripCorrectionAlgebra = true))
        }
        val t9ExactPatch = File(user, "t9_exact.custom.yaml").apply {
            writeText(deriveSchemaPatch(t9Patch.readText(), prismId = "t9_exact", includeFuzz = false, stripCorrectionAlgebra = false))
        }

        RimeNative.nativeBeginDeploy(shared.path, user.path, "prebuild")
        assertTrue(
            "default.yaml deploy failed",
            RimeNative.nativeDeployConfig("default.yaml", "config_version"),
        )
        for (name in listOf(
            "rime_ice.schema.yaml",
            "rime_ice_exact.schema.yaml",
            "rime_ice_no_corr.schema.yaml",
            "rime_ice_exact_no_corr.schema.yaml",
            "t9.schema.yaml",
            "t9_exact.schema.yaml",
        )) {
            val schema = File(shared, name)
            assertTrue("missing $name in deploy shared dir", schema.isFile)
            assertTrue(
                "$name deploy failed",
                RimeNative.nativeDeploySchema(schema.path),
            )
        }
        for (artifact in listOf(
            "build/rime_ice.table.bin",
            "build/rime_ice.prism.bin",
            "build/rime_ice_exact.prism.bin",
            "build/rime_ice_no_corr.prism.bin",
            "build/rime_ice_exact_no_corr.prism.bin",
            "build/t9.prism.bin",
            "build/t9_exact.prism.bin",
        )) {
            assertTrue("deploy did not produce $artifact", File(user, artifact).isFile)
        }
        val compiledRimeIce = assertPatchApplied(patch, File(user, "build/rime_ice.schema.yaml"))
        val compiledRimeIceExact = assertPatchApplied(exactPatch, File(user, "build/rime_ice_exact.schema.yaml"))
        val compiledRimeIceNoCorr = assertPatchApplied(noCorrPatch, File(user, "build/rime_ice_no_corr.schema.yaml"))
        val compiledRimeIceExactNoCorr = assertPatchApplied(exactNoCorrPatch, File(user, "build/rime_ice_exact_no_corr.schema.yaml"))
        val compiledT9 = assertPatchApplied(t9Patch, File(user, "build/t9.schema.yaml"))
        val compiledT9Exact = assertPatchApplied(t9ExactPatch, File(user, "build/t9_exact.schema.yaml"))

        for ((label, text) in listOf(
            "rime_ice.schema.yaml" to compiledRimeIce,
            "rime_ice_exact.schema.yaml" to compiledRimeIceExact,
            "rime_ice_no_corr.schema.yaml" to compiledRimeIceNoCorr,
            "rime_ice_exact_no_corr.schema.yaml" to compiledRimeIceExactNoCorr,
        )) {
            assertFalse(
                "deployed $label must not contain leaked fuzzy rule $LEAKED_FUZZY_DERIVE_RULE",
                text.contains(LEAKED_FUZZY_DERIVE_RULE),
            )
        }
        for ((label, text) in listOf(
            "rime_ice_exact.schema.yaml" to compiledRimeIceExact,
            "rime_ice_exact_no_corr.schema.yaml" to compiledRimeIceExactNoCorr,
            "t9_exact.schema.yaml" to compiledT9Exact,
        )) {
            assertFalse("deployed $label must not contain fuzz rules", text.contains("fuzz/"))
        }
        for ((label, text) in listOf(
            "rime_ice.schema.yaml" to compiledRimeIce,
            "rime_ice_no_corr.schema.yaml" to compiledRimeIceNoCorr,
            "t9.schema.yaml" to compiledT9,
        )) {
            assertTrue("deployed $label must contain fuzz rules", text.contains("fuzz/"))
        }
        for (rule in CORRECTION_ALGEBRA_MARKERS) {
            assertTrue("deployed rime_ice.schema.yaml missing correction rule $rule", compiledRimeIce.contains(rule))
            assertTrue("deployed rime_ice_exact.schema.yaml missing correction rule $rule", compiledRimeIceExact.contains(rule))
            assertFalse("deployed rime_ice_no_corr.schema.yaml must not contain correction rule $rule", compiledRimeIceNoCorr.contains(rule))
            assertFalse("deployed rime_ice_exact_no_corr.schema.yaml must not contain correction rule $rule", compiledRimeIceExactNoCorr.contains(rule))
        }
        assertFalse(
            "deployed t9.schema.yaml still references unavailable t9_processor",
            compiledT9.contains("t9_processor"),
        )
        assertFalse(
            "deployed t9_exact.schema.yaml still references unavailable t9_processor",
            compiledT9Exact.contains("t9_processor"),
        )
        for (token in listOf("melt_eng", "radical_pinyin", "radical_lookup")) {
            for ((label, text) in listOf(
                "rime_ice.schema.yaml" to compiledRimeIce,
                "rime_ice_exact.schema.yaml" to compiledRimeIceExact,
                "rime_ice_no_corr.schema.yaml" to compiledRimeIceNoCorr,
                "rime_ice_exact_no_corr.schema.yaml" to compiledRimeIceExactNoCorr,
                "t9.schema.yaml" to compiledT9,
                "t9_exact.schema.yaml" to compiledT9Exact,
            )) {
                assertFalse(
                    "deployed $label still references pruned $token",
                    text.contains(token),
                )
            }
        }
        assertFalse(
            "deploy should not produce melt_eng artifacts",
            File(user, "build/melt_eng.table.bin").exists(),
        )
        assertFalse(
            "deploy should not produce radical_pinyin artifacts",
            File(user, "build/radical_pinyin.table.bin").exists(),
        )
        // cache/rime-deploy/user/build is pulled by prebuild-rime-ice.py.
    }

    private fun stripAlgebraRule(schemaFile: File, rule: String) {
        val originalLines = schemaFile.readLines()
        val filtered = originalLines.filterNot { it.trim().startsWith("- $rule") }
        assertTrue(
            "expected to strip $rule from ${schemaFile.name}",
            filtered.size < originalLines.size,
        )
        schemaFile.writeText(filtered.joinToString("\n") + "\n")
    }

    private fun writeDerivedSchemaFromUpstream(
        source: File,
        target: File,
        oldSchemaId: String,
        newSchemaId: String,
        includeReplacement: Pair<String, String>? = null,
    ) {
        var text = source.readText()
        val replacedId = text.replaceFirst("schema_id: $oldSchemaId", "schema_id: $newSchemaId")
        assertFalse(
            "failed to rewrite schema_id in ${source.name}",
            replacedId == text,
        )
        text = replacedId
        if (includeReplacement != null) {
            text = text.replace(includeReplacement.first, includeReplacement.second)
        }
        target.writeText(text)
    }

    private fun deriveSchemaPatch(
        sourcePatch: String,
        prismId: String,
        includeFuzz: Boolean,
        stripCorrectionAlgebra: Boolean,
    ): String {
        val fuzzRules = ArrayList<String>()
        val out = ArrayList<String>()
        var insertedPrism = false
        for (line in sourcePatch.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("speller/algebra/0+:")) {
                if (includeFuzz && !stripCorrectionAlgebra) out += line
                continue
            }
            if (trimmed.startsWith("- fuzz/")) {
                fuzzRules += trimmed
                if (includeFuzz && !stripCorrectionAlgebra) out += line
                continue
            }
            out += line
            if (!insertedPrism && trimmed == "patch:") {
                out += "  translator/prism: $prismId"
                insertedPrism = true
            }
        }
        assertTrue("patch header not found while deriving $prismId", insertedPrism)
        if (stripCorrectionAlgebra) {
            out += "  speller/algebra:"
            if (includeFuzz) {
                for (rule in fuzzRules) out += "    $rule"
            }
            for (rule in CORE_QWERTY_ALGEBRA_RULES) {
                out += "    - $rule"
            }
        }
        return out.joinToString("\n") + "\n"
    }

    private companion object {
        const val LEAKED_FUZZY_DERIVE_RULE = "derive/([tl])eng$/$1en/"
        val CORE_QWERTY_ALGEBRA_RULES = listOf(
            "erase/^hm$/",
            "erase/^m$/",
            "erase/^n$/",
            "erase/^ng$/",
            "abbrev/^([a-z]).+$/$1/",
            "abbrev/^([zcs]h).+$/$1/",
            "derive/^([nl])ve$/$1ue/",
            "derive/^([jqxy])u/$1v/",
            "derive/^([nl])ue$/$1ve/",
            "derive/^([jqxy])v/$1u/",
        )
        val CORRECTION_ALGEBRA_MARKERS = listOf(
            "derive/([zcs])h([aeiu])$/$1$2h/",
            "derive/([rtypsdghklzcbnm])ao$/$1oa/",
            "derive/([rtysdghklzcn])ong$/$1ogn/",
            "derive/(.+)ong$/$1on/",
        )
    }

    private fun assertPatchApplied(patch: File, compiledSchemaFile: File): String {
        val patchRules = patch.readLines()
            .map { it.trim() }
            .filter { it.startsWith("- ") }
            .map { it.removePrefix("- ").substringBefore('#').trim() }
            .filter { it.isNotEmpty() }
        assertTrue("expected patch rules in ${patch.path}", patchRules.isNotEmpty())
        val compiledSchema = compiledSchemaFile.readText()
        for (rule in patchRules) {
            assertTrue(
                "deployed ${compiledSchemaFile.name} is missing patched rule: $rule",
                compiledSchema.contains(rule),
            )
        }
        return compiledSchema
    }

    private fun extract(source: File, target: File) {
        val canonicalRoot = target.canonicalPath + File.separator
        ZipInputStream(source.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val output = File(target, entry.name)
                if (!output.canonicalPath.startsWith(canonicalRoot)) {
                    zip.closeEntry()
                    continue
                }
                if (entry.isDirectory) {
                    output.mkdirs()
                } else {
                    output.parentFile?.mkdirs()
                    FileOutputStream(output).use { stream -> zip.copyTo(stream) }
                }
                zip.closeEntry()
            }
        }
    }
}
