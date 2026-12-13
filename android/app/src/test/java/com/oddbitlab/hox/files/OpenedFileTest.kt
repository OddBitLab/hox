package com.oddbitlab.hox.files

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import com.oddbitlab.hox.speech.ImportedModel
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelSourceDetails
import com.oddbitlab.hox.speech.gguf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The exported handler's manifest contract and its bytes-only content decision. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OpenedFileTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun matches(intent: Intent): Boolean {
        val resolved = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        return resolved.any { it.activityInfo.name.endsWith("files.OpenedFileActivity") }
    }

    private fun view(path: String, type: String?) = Intent(Intent.ACTION_VIEW).apply {
        if (type == null) data = Uri.parse(path) else setDataAndType(Uri.parse(path), type)
    }

    @Test fun octetStreamWithoutANameMatches() {
        assertTrue(matches(view("content://downloads/document/42", "application/octet-stream")))
        assertTrue(matches(Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, Uri.parse("content://downloads/document/42"))
        }))
    }

    @Test fun ggufPathWithAnUnknownTypeMatches() {
        assertTrue(matches(view("content://com.example.provider/cache/speech.gguf", "application/x-strange")))
        assertTrue(matches(view("content://com.example.provider/cache/speech.gguf", "*/*")))
    }

    @Test fun ordinaryTextImagesPdfsAndWebLinksDoNotMatch() {
        assertFalse(matches(view("content://com.example.provider/note.txt", "text/plain")))
        assertFalse(matches(view("content://com.example.provider/photo.jpg", "image/jpeg")))
        assertFalse(matches(view("content://com.example.provider/document.pdf", "application/pdf")))
        assertFalse(matches(view("https://example.com/model.gguf", null)))
    }

    @Test fun contentNotNameChoosesTheModelPage() {
        FileProvider.file = file(gguf("cohere_v2", "cohere-transcribe-2.0-nano"))
        val probe = OpenedFileReader.probe(context, Uri.parse("content://test.opened/anything.txt"))
        assertTrue(probe is OpenedFileProbe.Model)
        assertEquals("cohere-transcribe-2.0-nano", (probe as OpenedFileProbe.Model).info.variant)
    }

    @Test fun aWrongArchitectureIsRefusedByContent() {
        FileProvider.file = file(gguf("whisper", "small"))
        val probe = OpenedFileReader.probe(context, Uri.parse("content://test.opened/model.gguf"))
        assertEquals(OpenedFileProbe.Problem(OpenedFileProblem.WrongArchitecture), probe)
    }

    @Test fun nonGgufBytesChooseTheWordsReview() {
        FileProvider.file = file("{\"format\":\"hex.words\"}".toByteArray())
        assertEquals(OpenedFileProbe.Words,
            OpenedFileReader.probe(context, Uri.parse("content://test.opened/model.gguf")))
    }

    @Test fun anUnreadableProviderIsAReadProblem() {
        FileProvider.file = null
        assertEquals(OpenedFileProbe.Problem(OpenedFileProblem.ReadFailed),
            OpenedFileReader.probe(context, Uri.parse("content://test.opened/missing")))
    }

    @Test fun reviewIsShownBeforeAnyTapAndAnotherJobDoesNotMasquerade() {
        val details = ModelSourceDetails("speech.gguf", 300_000_000)
        val model = ImportedModel("id", "speech", "nano", 1, "sha", "model.gguf")
        val opened = OpenedFileModel.State.Model(OpenedFileProbe.Model(details,
            com.oddbitlab.hox.speech.CustomGgufInfo("cohere_v2", "nano"), null))
        assertTrue(modelPageState(opened,
            ModelImportJob.State.Copying(99, ModelImportJob.Source.File, "other", 10, 100), null, null, false)
            is ModelPageState.Review)
        assertEquals(ModelPageState.Copying("speech", 10, 100), modelPageState(opened,
            ModelImportJob.State.Copying(7, ModelImportJob.Source.File, "speech", 10, 100), 7, null, false))
        assertEquals(ModelPageState.Done(model), modelPageState(opened, ModelImportJob.State.Idle, null, model, false))
    }

    private fun file(bytes: ByteArray): File {
        val file = File.createTempFile("opened-file", ".bin")
        file.writeBytes(bytes)
        file.deleteOnExit()
        return file
    }

    class FileProvider : ContentProvider() {
        companion object { var file: File? = null }
        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/octet-stream"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = file ?: throw SecurityException("missing")
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    companion object {
        init {
            // Robolectric initializes the provider once per test classloader.
        }
    }

    @org.junit.Before fun provider() {
        Robolectric.setupContentProvider(FileProvider::class.java, "test.opened")
    }
}
