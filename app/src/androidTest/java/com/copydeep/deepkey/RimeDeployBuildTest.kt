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

        RimeNative.nativeBeginDeploy(shared.path, user.path, "prebuild")
        assertTrue(
            "default.yaml deploy failed",
            RimeNative.nativeDeployConfig("default.yaml", "config_version"),
        )
        for (name in listOf(
            "rime_ice.schema.yaml",
            "t9.schema.yaml",
        )) {
            val schema = File(shared, name)
            assertTrue("missing $name in source zip", schema.isFile)
            assertTrue(
                "$name deploy failed",
                RimeNative.nativeDeploySchema(schema.path),
            )
        }
        assertTrue(
            "deploy did not produce rime_ice.table.bin",
            File(user, "build/rime_ice.table.bin").isFile,
        )
        assertTrue(
            "deploy did not produce t9.prism.bin",
            File(user, "build/t9.prism.bin").isFile,
        )
        val compiledRimeIce = assertPatchApplied(patch, File(user, "build/rime_ice.schema.yaml"))
        val compiledT9 = assertPatchApplied(t9Patch, File(user, "build/t9.schema.yaml"))
        assertFalse(
            "deployed t9.schema.yaml still references unavailable t9_processor",
            compiledT9.contains("t9_processor"),
        )
        for (token in listOf("melt_eng", "radical_pinyin", "radical_lookup")) {
            assertFalse(
                "deployed rime_ice.schema.yaml still references pruned $token",
                compiledRimeIce.contains(token),
            )
            assertFalse(
                "deployed t9.schema.yaml still references pruned $token",
                compiledT9.contains(token),
            )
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
