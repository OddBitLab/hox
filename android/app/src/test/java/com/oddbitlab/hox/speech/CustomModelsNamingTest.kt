package com.oddbitlab.hox.speech

import android.content.Context
import com.oddbitlab.hox.problems.HexProblems
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Custom model file naming and manifest parsing: display names are text, never paths; the manifest in
 * preferences is untrusted input; installs are named by content hash. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomModelsNamingTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("customModels", Context.MODE_PRIVATE)
    private val directory get() = File(context.noBackupFilesDir, "custom-models")

    @Before fun cleanBefore() {
        prefs.edit().clear().commit()
        directory.deleteRecursively()
        HexProblems.clearForTest(context)
    }

    @After fun cleanAfter() {
        prefs.edit().clear().commit()
        directory.deleteRecursively()
        HexProblems.clearForTest(context)
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun installModel(variant: String, name: String, bytes: ByteArray): ImportedModel {
        val part = File(directory, "part-${System.nanoTime()}.gguf").apply { parentFile.mkdirs(); writeBytes(bytes) }
        val result = CustomModels.install(context, part, CustomGgufInfo("cohere_v2", variant), name,
            bytes.size.toLong(), sha256(bytes), select = false)
        return (result as? ImportResult.Imported)?.model
            ?: throw AssertionError("install failed: $result")
    }

    @Test fun displayNamesAreTextNeverPaths() {
        assertNull(CustomModels.cleanDisplayName(null))
        assertNull(CustomModels.cleanDisplayName(""))
        assertNull(CustomModels.cleanDisplayName("   "))
        assertNull(CustomModels.cleanDisplayName("\u0000"))
        assertEquals("model.gguf", CustomModels.cleanDisplayName("model.gguf"))
        assertEquals("evil.gguf", CustomModels.cleanDisplayName("..\\..\\evil.gguf"))
        assertEquals("c.gguf", CustomModels.cleanDisplayName("a/b/c.gguf"))
        assertEquals("mo del", CustomModels.cleanDisplayName("mo\u0001del"))
        assertEquals(120, CustomModels.cleanDisplayName("x".repeat(200))!!.length)
    }

    @Test fun installNamesTheFileAfterTheContentHash() {
        val bytes = gguf("cohere_v2", "nano") + ByteArray(1024)
        val digest = sha256(bytes)
        val model = installModel("nano", "My model", bytes)
        assertEquals("custom-${digest.take(16)}", model.id)
        assertEquals("${model.id}.gguf", model.fileName)
        assertEquals("My model", model.shownName)
        assertTrue(model.file(context).isFile)
        assertEquals(bytes.size.toLong(), model.file(context).length())
        // The same bytes again are the same model, not a second copy.
        val part = File(directory, "part-again.gguf").apply { writeBytes(bytes) }
        val again = CustomModels.install(context, part, CustomGgufInfo("cohere_v2", "nano"), "Other name",
            bytes.size.toLong(), digest, select = false) as ImportResult.Imported
        assertTrue(again.alreadyHere)
        assertEquals(model.id, again.model.id)
        assertEquals(1, CustomModels.list(context).size)
    }

    @Test fun installRefusesANonCohereV2FileAndDeletesThePart() {
        val part = File(directory, "part.gguf").apply { parentFile.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        val result = CustomModels.install(context, part, CustomGgufInfo("whisper", "small"), "M",
            3L, "abc", select = false)
        assertEquals(ImportResult.Problem(ImportProblem.NotCohereV2), result)
        assertFalse(part.exists())
        assertTrue(CustomModels.list(context).isEmpty())
    }

    @Test fun matchingFindsTheSameVariantSizeAndName() {
        val bytes = gguf("cohere_v2", "nano") + ByteArray(512)
        val model = installModel("nano", "My model.gguf", bytes)
        assertEquals(model.id, CustomModels.matching(context, "nano", bytes.size.toLong(), "My model.gguf")?.id)
        assertEquals(model.id, CustomModels.matching(context, "nano", null, null)?.id) // size and name unknown
        assertEquals(model.id, CustomModels.matching(context, "nano", bytes.size.toLong(), "my MODEL.gguf")?.id)
        assertNull(CustomModels.matching(context, "other", bytes.size.toLong(), "My model.gguf"))
        assertNull(CustomModels.matching(context, "nano", bytes.size.toLong() + 1, "My model.gguf"))
        assertNull(CustomModels.matching(context, "nano", bytes.size.toLong(), "other.gguf"))
    }

    @Test fun theManifestInPreferencesIsUntrustedInput() {
        // Not JSON at all, or one bad entry: the whole list reads as empty, never a crash.
        prefs.edit().putString("models", "not json").commit()
        assertTrue(CustomModels.list(context).isEmpty())
        prefs.edit().putString("models", "[{}]").commit()
        assertTrue(CustomModels.list(context).isEmpty())
        prefs.edit().putString("models", "[]").commit()
        assertTrue(CustomModels.list(context).isEmpty())
    }

    @Test fun listDropsEntriesWhoseFilesAreMissingOrTheWrongSize() {
        val bytes = gguf("cohere_v2", "nano") + ByteArray(256)
        val model = installModel("nano", "kept.gguf", bytes)
        assertEquals(listOf(model.id), CustomModels.list(context).map { it.id })
        model.file(context).delete()
        assertTrue(CustomModels.list(context).isEmpty())
        val other = installModel("nano", "other.gguf", bytes + byteArrayOf(9))
        assertEquals(listOf(other.id), CustomModels.list(context).map { it.id })
        other.file(context).writeBytes(ByteArray(4))
        assertTrue(CustomModels.list(context).isEmpty())
    }

    @Test fun anEmptyDisplayNameInTheManifestMeansNoDisplayName() {
        val bytes = gguf("cohere_v2", "nano") + ByteArray(128)
        installModel("nano", "original.gguf", bytes)
        // Hand-edit the manifest: an empty displayName reads as absent.
        val item = JSONArray(prefs.getString("models", "[]")).getJSONObject(0).put("displayName", "")
        prefs.edit().putString("models", JSONArray().put(item).toString()).commit()
        val listed = CustomModels.list(context).single()
        assertNull(listed.displayName)
        assertEquals("original.gguf", listed.shownName)
    }
}
