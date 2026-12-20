package com.copydeep.deepkey.ime.chinese

import com.copydeep.deepkey.core.model.ChineseSchema

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards against rule drift between Rime YAML algebra rules
 * (`tools/rime/rime_ice.custom.yaml` + compiled `build/rime_ice.schema.yaml`)
 * and Kotlin's [PinyinCorrectionPlanner].
 */
class RimeRuleSyncTest {

    private val customPatch = findFile(
        "../tools/rime/rime_ice.custom.yaml",
        "tools/rime/rime_ice.custom.yaml",
    )
    private val prebuiltZip = findFile(
        "src/main/assets/rime/rime-ice-prebuilt.zip",
        "../app/src/main/assets/rime/rime-ice-prebuilt.zip",
        "app/src/main/assets/rime/rime-ice-prebuilt.zip",
    )

    @Test
    fun customPatchFuzzyRulesMatchKotlinPlannerExpectations() {
        val patchFuzzRules = customPatch.readLines()
            .map { it.trim() }
            .filter { it.startsWith("- fuzz/") }
            .map { it.removePrefix("- ").substringBefore('#').trim() }
            .toSet()

        val expectedFuzzRules = setOf(
            "fuzz/^([zcs])h/\$1/",
            "fuzz/^([zcs])([^h])/\$1h\$2/",
            "fuzz/en\$/eng/",
            "fuzz/eng\$/en/",
            "fuzz/in\$/ing/",
            "fuzz/ing\$/in/",
        )
        assertEquals(
            "rime_ice.custom.yaml fuzz rules changed; update PinyinCorrectionPlanner.FUZZY_STANDARD_SYLLABLES in lockstep",
            expectedFuzzRules,
            patchFuzzRules,
        )

        // Verify representative spellings from every fuzzy pair pass without interference.
        val fuzzySamples = listOf(
            "zongguo",   // zh -> z
            "zhege",     // baseline
            "shuan",     // sh
            "suang",     // sh -> s
            "shenme",    // en
            "shengme",   // en -> eng
            "lenfeng",   // eng -> en (leng -> len)
            "jingtian",  // in -> ing
            "dintian",   // ing -> in (ding -> din)
        )
        for (sample in fuzzySamples) {
            assertNull(
                "fuzzy sample '$sample' must not be hijacked when fuzzyPinyin=true",
                PinyinCorrectionPlanner.plan(sample, fuzzyPinyin = true),
            )
        }
    }

    @Test
    fun compiledSchemaTranspositionDeriveRulesMatchKotlinPlanner() {
        val schemaText = ZipFile(prebuiltZip).use { zip ->
            val entry = zip.getEntry("build/rime_ice.schema.yaml")
            requireNotNull(entry) { "missing build/rime_ice.schema.yaml in prebuilt zip" }
            zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
        }

        // Every tracked transposition/shorthand derive rule present in compiled rime_ice
        // must have a matching sample accepted with zero interference by PinyinCorrectionPlanner.
        val ruleSamples = listOf(
            "derive/([zcs])h([aeiu])\$/\$1\$2h/" to "zih",
            "derive/([rtypsdghklzcbnm])ao\$/\$1oa/" to "nihoa",
            "derive/([rtysdghklzcn])ong\$/\$1ogn/" to "zhognguo",
            "derive/(.+)ong\$/\$1on/" to "zhonwen",
            "derive/^([wghk])ai\$/\$1ia/" to "wiamian",
            "derive/([wfghkz])ei\$/\$1ie/" to "mieyou",
            "derive/([jqx])ie\$/\$1ei/" to "xeixei",
            "derive/([ypfm])ou\$/\$1uo/" to "meiyuo",
            "derive/([wrtypsdfghklzcbnm])ang\$/\$1agn/" to "fagnfa",
            "derive/([wrtpsdfghklzcbnm])eng\$/\$1egn/" to "pegn",
            "derive/([qtypdjlxbnm])ing\$/\$1ign/" to "qignkuang",
            "derive/([qtpdjlxbnm])iao\$/\$1ioa/" to "xioa",
            "derive/([rtsghkzc])ui\$/\$1iu/" to "diu",
            "derive/([qjlxnm])iu\$/\$1ui/" to "lui",
            "derive/([qjlxn])iang\$/\$1aing/" to "xaingfa",
            "derive/([g|k|h|zh|sh])ua\$/\$1au/" to "huan",
            "derive/([g|h|k|zh|ch|sh])uai\$/\$1aui/" to "kuai",
            "derive/([qrtysdghjklzxcn])uan\$/\$1aun/" to "xaunze",
            "derive/([nlyjqx])ue\$/\$1eu/" to "xeuxi",
            "derive/([g|h|k|zh|ch|sh])uang\$/\$1uagn/" to "zhuagn",
            "derive/([jqx])iong\$/\$1oing/" to "xoingdi",
        )
        for ((rule, sample) in ruleSamples) {
            assertTrue("compiled rime_ice.schema.yaml missing expected rule: $rule", schemaText.contains(rule))
            assertNull(
                "planner drifted from compiled rule '$rule' on sample '$sample'",
                PinyinCorrectionPlanner.plan(sample, fuzzyPinyin = false),
            )
        }
    }

    @Test
    fun prebuiltZipContainsAllRequiredRuntimeAndSixSchemaFiles() {
        val entries = ZipFile(prebuiltZip).use { zip ->
            zip.entries().asSequence().map { it.name }.toSet()
        }
        val expectedSchemaIds = buildSet {
            for (schema in ChineseSchema.entries) {
                for (fuzzy in listOf(true, false)) {
                    for (correction in listOf(true, false)) {
                        add(schema.resolveSchemaId(fuzzy, correction))
                    }
                }
            }
        }
        assertEquals(6, expectedSchemaIds.size)
        for (id in expectedSchemaIds) {
            assertTrue("missing build/$id.prism.bin", "build/$id.prism.bin" in entries)
            assertTrue("missing build/$id.schema.yaml", "build/$id.schema.yaml" in entries)
        }
        assertTrue("missing build/rime_ice.reverse.bin", "build/rime_ice.reverse.bin" in entries)
        assertTrue("missing opencc/emoji.txt", "opencc/emoji.txt" in entries)
    }

    private fun findFile(vararg candidates: String): File {
        for (path in candidates) {
            val file = File(path)
            if (file.isFile) return file
        }
        error("could not locate required file; tried: ${candidates.joinToString()}")
    }
}
