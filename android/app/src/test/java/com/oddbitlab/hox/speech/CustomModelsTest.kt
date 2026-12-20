package com.oddbitlab.hox.speech

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomModelsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After fun clean() {
        CustomModels.list(context).forEach { CustomModels.delete(context, it.id) }
    }

    @Test fun importsACohereV2FileWithTheStrippedModelsTensorCount() {
        val bytes = gguf("cohere_v2", "cohere-transcribe-2.0-nano", tensors = 882)
        val source = File.createTempFile("cohere-stripped", ".gguf").apply {
            writeBytes(bytes)
            deleteOnExit()
        }
        val result = CustomModels.import(context, Uri.fromFile(source))
        if (result !is ImportResult.Imported) {
            fail("stripped cohere_v2 import refused: $result")
            return
        }
        val imported = result.model
        assertEquals("cohere-transcribe-2.0-nano", imported.variant)
        assertEquals(bytes.size.toLong(), imported.size)
        val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(sha256, imported.sha256)
        assertTrue(imported.file(context).isFile)
        assertEquals(bytes.size.toLong(), imported.file(context).length())
        assertEquals(imported, CustomModels.selected(context))
    }


    @Test fun refusesAWrongArchitectureAfterOnlyItsHeader() {
        val bytes = gguf("whisper", "small") + ByteArray(2 * 1024 * 1024)
        val source = ByteArrayInputStream(bytes)
        var furthest = 0
        val counted = object : InputStream() {
            override fun read(): Int = source.read().also { if (it >= 0) furthest = maxOf(furthest, source.available().let { bytes.size - it }) }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                source.read(buffer, offset, length).also { if (it > 0) furthest = maxOf(furthest, bytes.size - source.available()) }
        }
        val result = CustomModels.importStream(context, ModelSourceDetails("wrong.gguf", bytes.size.toLong())) { counted }
        assertEquals(ImportResult.Problem(ImportProblem.NotCohereV2), result)
        assertTrue("read $furthest bytes before refusing", furthest <= 32 * 1024)
    }

    @Test fun aKnownSizeIsCheckedBeforeTheStreamOpens() {
        var opened = false
        // The limit lifted, so this size meets the free-space precheck rather than the 4 GB ceiling.
        val result = CustomModels.importStream(context, ModelSourceDetails("huge.gguf", 5_000_000_000_000L),
            limit = Long.MAX_VALUE) {
            opened = true
            ByteArrayInputStream(gguf("cohere_v2", "nano"))
        }
        assertEquals(ImportProblem.Space, (result as ImportResult.Problem).why)
        assertTrue((result as ImportResult.Problem).neededBytes!! > 5_000_000_000_000L)
        assertFalse(opened)
    }

    @Test fun aKnownSizeOverTheDownloadLimitIsRefusedBeforeTheStreamOpens() {
        var opened = false
        val result = CustomModels.importStream(context, ModelSourceDetails("huge.gguf", ModelLinkDownload.LIMIT + 1)) {
            opened = true
            ByteArrayInputStream(gguf("cohere_v2", "nano"))
        }
        assertEquals(ImportResult.Problem(ImportProblem.TooLarge), result)
        assertFalse("a file over the link downloads' 4 GB limit must be refused before its stream opens", opened)
    }

    @Test fun aStreamWithoutAKnownSizeStopsAtTheLimitAndDeletesItsPart() {
        val limit = 64 * 1024L
        val header = gguf("cohere_v2", "nano")
        var read = 0L
        val endless = object : InputStream() {
            private var served = 0
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val fromHeader = minOf(length, header.size - served)
                if (fromHeader > 0) {
                    System.arraycopy(header, served, buffer, offset, fromHeader)
                    served += fromHeader
                    read += fromHeader
                    return fromHeader
                }
                java.util.Arrays.fill(buffer, offset, offset + length, 0x5A.toByte())
                read += length
                return length
            }
        }
        val result = CustomModels.importStream(context, ModelSourceDetails("endless.gguf", null), limit = limit) { endless }
        assertEquals(ImportResult.Problem(ImportProblem.TooLarge), result)
        assertTrue("read $read bytes before stopping at the $limit limit", read < 2 * 1024 * 1024)
        val parts = File(context.noBackupFilesDir, "custom-models").listFiles().orEmpty()
            .filter { it.name.startsWith("uri-import-") && it.name.endsWith(".part") }
        assertEquals(emptyList<File>(), parts)
    }

    @Test fun cancellingACopyDeletesItsPartFile() {
        val bytes = gguf("cohere_v2", "nano") + ByteArray(600 * 1024)
        var progressCalls = 0
        val result = CustomModels.importStream(context, ModelSourceDetails("cancel.gguf", bytes.size.toLong()),
            progress = { _, _ -> progressCalls++ }, cancelled = { progressCalls > 1 }) {
            ByteArrayInputStream(bytes)
        }
        assertEquals(ImportResult.Cancelled, result)
        val parts = File(context.noBackupFilesDir, "custom-models").listFiles().orEmpty()
            .filter { it.name.startsWith("uri-import-") && it.name.endsWith(".part") }
        assertEquals(emptyList<File>(), parts)
    }

    @Test fun listAndSelectedStayAvailableWhileACopyWaitsForBytes() {
        val output = PipedOutputStream()
        val input = PipedInputStream(output, 64 * 1024)
        val firstProgress = CountDownLatch(1)
        val bytes = gguf("cohere_v2", "nano") + ByteArray(32 * 1024)
        var result: ImportResult? = null
        val worker = Thread({
            result = CustomModels.importStream(context, ModelSourceDetails("slow.gguf", bytes.size.toLong()),
                progress = { _, _ -> firstProgress.countDown() }) { input }
        }, "test slow custom model import")
        worker.start()
        output.write(bytes, 0, minOf(bytes.size, 16 * 1024))
        output.flush()
        assertTrue(firstProgress.await(2, TimeUnit.SECONDS))
        val started = System.nanoTime()
        CustomModels.list(context)
        CustomModels.selected(context)
        val elapsed = (System.nanoTime() - started) / 1_000_000
        assertTrue("model readers blocked for ${elapsed} ms", elapsed < 500)
        output.close()
        worker.join(2_000)
        assertFalse(worker.isAlive)
        assertTrue(result is ImportResult.Imported)
    }


    @Test fun renameStoresOnlyADisplayNameAndReimportKeepsIt() {
        val bytes = gguf("cohere_v2", "nano") + ByteArray(20 * 1024)
        val first = CustomModels.importStream(context, ModelSourceDetails("original-file.gguf", bytes.size.toLong())) {
            ByteArrayInputStream(bytes)
        } as ImportResult.Imported
        val model = first.model
        assertTrue(CustomModels.rename(context, model.id, "  My phone model  "))
        val renamed = CustomModels.list(context).single { it.id == model.id }
        assertEquals("My phone model", renamed.shownName)
        assertEquals("original-file.gguf", renamed.name)
        assertEquals(model.sha256, renamed.sha256)
        assertEquals(model.fileName, renamed.fileName)
        assertEquals(model.file(context).absolutePath, renamed.file(context).absolutePath)
        assertFalse(CustomModels.rename(context, model.id, "   "))
        assertFalse(CustomModels.rename(context, model.id, "x".repeat(61)))
        assertEquals("My phone model", CustomModels.list(context).single { it.id == model.id }.shownName)

        val again = CustomModels.importStream(context, ModelSourceDetails("different-name.gguf", bytes.size.toLong())) {
            ByteArrayInputStream(bytes)
        } as ImportResult.Imported
        assertTrue(again.alreadyHere)
        assertEquals("My phone model", again.model.shownName)
    }

    @Test fun modelsWrittenBeforeDisplayNamesStillLoad() {
        val bytes = gguf("cohere_v2", "nano") + ByteArray(20 * 1024)
        val imported = (CustomModels.importStream(context, ModelSourceDetails("old-name.gguf", bytes.size.toLong())) {
            ByteArrayInputStream(bytes)
        } as ImportResult.Imported).model
        assertNull(imported.displayName)
        assertEquals("old-name.gguf", CustomModels.list(context).single { it.id == imported.id }.shownName)
    }

    @Test fun importingTheSameBytesAgainSelectsTheCopyAlreadyHere() {
        val bytes = gguf("cohere_v2", "nano") + ByteArray(20 * 1024)
        val first = CustomModels.importStream(context, ModelSourceDetails("one.gguf", bytes.size.toLong())) {
            ByteArrayInputStream(bytes)
        }
        val second = CustomModels.importStream(context, ModelSourceDetails("two.gguf", bytes.size.toLong())) {
            ByteArrayInputStream(bytes)
        }
        assertTrue(first is ImportResult.Imported)
        val again = second as? ImportResult.Imported ?: run { fail("second import failed: $second"); return }
        assertTrue(again.alreadyHere)
        assertEquals((first as ImportResult.Imported).model.id, again.model.id)
        assertEquals(1, CustomModels.list(context).count { it.id == again.model.id })
        assertNull(File(context.noBackupFilesDir, "custom-models").listFiles().orEmpty()
            .firstOrNull { it.name.endsWith(".part") })
    }

}
