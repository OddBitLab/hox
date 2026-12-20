package com.oddbitlab.hox.speech

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel
import com.oddbitlab.hox.update.ModelUpdateJob
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelStorageTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun onlyKnownDownloadedFilesAndImportedGgufsAreDeletable() {
        val root = context.noBackupFilesDir
        assertTrue(ModelStorage.allowedModelFile(root, File(root, ModelStore.small.fileName)))
        assertTrue(ModelStorage.allowedModelFile(root, File(root, ModelStore.english.fileName)))
        assertTrue(ModelStorage.allowedModelFile(root, File(File(root, "custom-models"), "abc.gguf")))
        assertFalse(ModelStorage.allowedModelFile(root, File(root, "settings.json")))
        assertFalse(ModelStorage.allowedModelFile(root, File(root, "abc.gguf")))
        assertFalse(ModelStorage.allowedModelFile(root, File(File(root, "custom-models"), "../abc.gguf")))
        assertFalse(ModelStorage.allowedModelFile(root, File(File(root, "custom-models"), "abc.bin")))
    }

    @Test fun theActiveModelIsNeverOfferedForDeletion() {
        val root = context.noBackupFilesDir
        val file = File(root, ModelStore.small.fileName)
        val active = StoredSpeechModel("whisper-small", "Whisper Small", file, 10, active = true, custom = false)
        val inactive = StoredSpeechModel("parakeet", "Parakeet English", File(root, ModelStore.english.fileName), 20,
            active = false, custom = false)
        assertEquals(listOf(inactive), ModelStorage.inactive(listOf(active, inactive)))
        assertFalse(ModelStorage.delete(context, active))
    }

    @Test fun aReplacementOfferNeedsASuccessfulLoadAndHasInactiveFiles() {
        val root = context.noBackupFilesDir
        val active = StoredSpeechModel("mox", "Mox", File(File(root, "custom-models"), "mox.gguf"), 30, active = true, custom = true)
        val old = StoredSpeechModel("whisper-small", "Whisper Small", File(root, ModelStore.small.fileName), 10,
            active = false, custom = false)
        val models = listOf(active, old)
        val choice = ActiveSpeechModel(SpeechModelKind.Custom, "mox")
        assertEquals(emptyList<StoredSpeechModel>(), ModelStorage.replacementOffer(choice, models, loadedOnce = false, alreadyOffered = false))
        assertEquals(listOf(old), ModelStorage.replacementOffer(choice, models, loadedOnce = true, alreadyOffered = false))
        assertEquals(emptyList<StoredSpeechModel>(), ModelStorage.replacementOffer(choice, models, loadedOnce = true, alreadyOffered = true))
    }

    @Test fun cleanLeftoversRemovesObsoleteAndAbandonedFilesWithoutTouchingUserDataOrActiveModels() {
        val noBackup = File(context.cacheDir, "test-nobackup-${System.nanoTime()}").apply { mkdirs() }
        val cache = File(context.cacheDir, "test-cache-${System.nanoTime()}").apply { mkdirs() }
        try {
            val now = 20_000_000_000L
            val hour = 3_600_000L
            val day = 24L * hour
            fun put(file: File, ageMs: Long): File {
                file.parentFile?.mkdirs()
                file.writeText("x")
                file.setLastModified(now - ageMs)
                return file
            }

            // Directly under noBackupFilesDir
            val currentSmall = put(File(noBackup, ModelStore.small.fileName), 30 * day)
            val currentParakeet = put(File(noBackup, ModelStore.english.fileName), 30 * day)
            val oldSmall = put(File(noBackup, "whisper-small-${"a".repeat(64)}.bin"), 1 * hour)
            val oldParakeetPart = put(File(noBackup, "parakeet-tdt_ctc-110m-${"b".repeat(64)}.part"), 1 * hour)
            val userFile = put(File(noBackup, "clipboard-history.json"), 30 * day)

            // Under custom-models/
            val customDir = File(noBackup, ModelStorage.CUSTOM_DIR)
            val keptModel = put(File(customDir, "custom-${"1".repeat(16)}.gguf"), 30 * day)
            val orphanOld = put(File(customDir, "custom-${"2".repeat(16)}.gguf"), 2 * day)
            val orphanFresh = put(File(customDir, "custom-${"3".repeat(16)}.gguf"), 1 * hour)
            val staleUriPart = put(File(customDir, "${CustomModels.URI_IMPORT_PREFIX}123${CustomModels.URI_IMPORT_SUFFIX}"), 2 * hour)
            val moxLeftoverPart = put(File(customDir, ModelLinkDownload.partFileName(Mox.URL)), 1 * hour)
            val moxLeftoverLen = put(File(customDir, ModelLinkDownload.sizeFileName(Mox.URL)), 1 * hour)
                .also { it.writeText(Mox.SIZE_BYTES.toString()); it.setLastModified(now - hour) }
            val recentLinkPart = put(File(customDir, "${ModelLinkDownload.PART_PREFIX}recent${ModelLinkDownload.PART_SUFFIX}"), 2 * day)
            val recentLinkLen = put(File(customDir, "${ModelLinkDownload.PART_PREFIX}recent${ModelLinkDownload.SIZE_SUFFIX}"), 2 * day)
            val abandonedLinkPart = put(File(customDir, "${ModelLinkDownload.PART_PREFIX}old${ModelLinkDownload.PART_SUFFIX}"), 15 * day)
            val abandonedLinkLen = put(File(customDir, "${ModelLinkDownload.PART_PREFIX}old${ModelLinkDownload.SIZE_SUFFIX}"), 15 * day)
            val orphanLen = put(File(customDir, "${ModelLinkDownload.PART_PREFIX}orphan${ModelLinkDownload.SIZE_SUFFIX}"), 1 * hour)

            // Unpacked typing packs
            val deDir = File(noBackup, "typing/de").apply { mkdirs() }
            put(File(deDir, "de.hextm"), 1 * hour)
            val esDir = File(noBackup, "typing/es").apply { mkdirs() }
            put(File(esDir, "es.hextm"), 1 * hour)

            // Cache directories
            val oldWordsIn = put(File(cache, "words-in/words1.tmp"), 2 * day)
            val freshWordsIn = put(File(cache, "words-in/words2.tmp"), 1 * hour)
            val oldWordsOutPart = put(File(cache, "words-out/hox-words.json.part"), 2 * day)
            val oldWordsOut = put(File(cache, "words-out/hox-words.json"), 8 * day)
            val freshWordsOut = put(File(cache, "words-out/recent.json"), 2 * day)
            val oldReport = put(File(cache, "problem-reports/hox-problems.txt"), 8 * day)

            ModelStorage.cleanLeftoversIn(
                noBackupFilesDir = noBackup,
                cacheDir = cache,
                knownCustomFiles = setOf(keptModel.name),
                moxInstalledSize = Mox.SIZE_BYTES,
                transferActive = { false },
                keepTypingLanguages = setOf("de"),
                clockSane = true,
                now = now,
            )

            assertTrue(currentSmall.exists())
            assertTrue(currentParakeet.exists())
            assertFalse(oldSmall.exists())
            assertFalse(oldParakeetPart.exists())
            assertTrue(userFile.exists())

            assertTrue(keptModel.exists())
            assertFalse(orphanOld.exists())
            assertTrue(orphanFresh.exists())
            assertFalse(staleUriPart.exists())
            assertFalse(moxLeftoverPart.exists())
            assertFalse(moxLeftoverLen.exists())
            assertTrue(recentLinkPart.exists())
            assertTrue(recentLinkLen.exists())
            assertFalse(abandonedLinkPart.exists())
            assertFalse(abandonedLinkLen.exists())
            assertFalse(orphanLen.exists())

            assertTrue(deDir.exists())
            assertFalse(esDir.exists())

            assertFalse(oldWordsIn.exists())
            assertTrue(freshWordsIn.exists())
            assertFalse(oldWordsOutPart.exists())
            assertFalse(oldWordsOut.exists())
            assertTrue(freshWordsOut.exists())
            assertFalse(oldReport.exists())
        } finally {
            noBackup.deleteRecursively()
            cache.deleteRecursively()
        }
    }

    @Test fun cleanLeftoversSkipsCustomCleanupDuringTransferAndWhenManifestUnreadable() {
        val noBackup = File(context.cacheDir, "test-nobackup-guard-${System.nanoTime()}").apply { mkdirs() }
        val cache = File(context.cacheDir, "test-cache-guard-${System.nanoTime()}").apply { mkdirs() }
        try {
            val now = 20_000_000_000L
            val day = 24L * 3_600_000L
            val customDir = File(noBackup, ModelStorage.CUSTOM_DIR).apply { mkdirs() }
            val model = File(customDir, "custom-${"4".repeat(16)}.gguf").apply { writeText("x"); setLastModified(now - 5 * day) }
            val part = File(customDir, "${CustomModels.URI_IMPORT_PREFIX}1${CustomModels.URI_IMPORT_SUFFIX}")
                .apply { writeText("x"); setLastModified(now - 5 * day) }

            ModelStorage.cleanLeftoversIn(noBackup, cache, emptySet(), moxInstalledSize = Mox.SIZE_BYTES,
                transferActive = { true }, keepTypingLanguages = emptySet(), now = now)
            assertTrue(model.exists())
            assertTrue(part.exists())

            ModelStorage.cleanLeftoversIn(noBackup, cache, null, moxInstalledSize = Mox.SIZE_BYTES,
                transferActive = { false }, keepTypingLanguages = emptySet(), now = now)
            assertTrue(model.exists())
            assertFalse(part.exists())
        } finally {
            noBackup.deleteRecursively()
            cache.deleteRecursively()
        }
    }

    @Test fun runCleanupSafelyRecordsMetadataOnlyAndNeverThrows() {
        HexProblems.clear(context)
        ModelStorage.runCleanupSafely(context) {
            throw IllegalStateException("private path /secret/model.gguf")
        }
        val recorded = HexProblems.entries(context).firstOrNull { it.message == "storage_cleanup_failed" }
        assertNotNull(recorded)
        assertEquals(ProblemArea.Storage, recorded!!.area)
        assertEquals(ProblemLevel.Error, recorded.level)
        assertEquals("storage_cleanup_failed", recorded.message)
        assertEquals(IllegalStateException::class.java.name, recorded.exception)
        assertFalse(recorded.message.contains("secret"))
        HexProblems.clear(context)
    }

    @Test fun absentCustomModelsPreferenceReturnsNullAndNeverDeletesModels() {
        val prefs = context.getSharedPreferences("customModels", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val customDir = ModelStorage.customDirectory(context.noBackupFilesDir).apply { mkdirs() }
        val model = File(customDir, "custom-${"5".repeat(16)}.gguf").apply {
            writeText("mox-bytes")
            setLastModified(System.currentTimeMillis() - 5L * 24L * 3_600_000L)
        }
        try {
            assertNull(CustomModels.rawFileNames(context))
            ModelStorage.cleanLeftovers(context)
            assertTrue(model.exists())

            // An explicit empty manifest ("[]") means the user removed all models; an orphan older than 24 h can go.
            prefs.edit().putString("models", "[]").commit()
            assertEquals(emptySet<String>(), CustomModels.rawFileNames(context))
            ModelStorage.cleanLeftovers(context)
            assertFalse(model.exists())
        } finally {
            model.delete()
            prefs.edit().clear().commit()
        }
    }

    @Test fun cleanLeftoversRemovesTheImportedWordsFileNoScreenCanReach() {
        // The word-list import went away with the new settings layout: the saved list stays on the phone
        // with no screen able to read or delete it, so the cleanup removes the leftover file.
        val leftover = File(context.filesDir, "imported-words.txt").apply { writeText("zorbex\nhello\n") }
        val temp = File(context.filesDir, "imported-words.tmp").apply { writeText("zorbex") }
        val other = File(context.filesDir, "other-file.txt").apply { writeText("keep me") }
        try {
            ModelStorage.cleanLeftovers(context)
            assertFalse("the orphaned imported-words list is removed", leftover.exists())
            assertFalse("the temp file a stopped save could leave is removed", temp.exists())
            assertTrue("no other file in filesDir is touched", other.exists())
        } finally {
            leftover.delete(); temp.delete(); other.delete()
        }
    }

    @Test fun realDownloaderPartFilesStaySafeUnlessProvablyObsoleteOrAbandoned() {
        val noBackup = File(context.cacheDir, "test-nobackup-dl-${System.nanoTime()}").apply { mkdirs() }
        val cache = File(context.cacheDir, "test-cache-dl-${System.nanoTime()}").apply { mkdirs() }
        val oldFiles = ModelStorage.customDirectory(context.noBackupFilesDir)
        val link = ModelLink(Mox.URL, Mox.URL, drive = false)
        val partialBytes = gguf("cohere_v2", "cohere-transcribe-2.0-nano") + ByteArray(512)
        val fakeTotal = partialBytes.size.toLong() + 10_000L
        val http = object : LinkHttp {
            override fun open(url: String, rangeStart: Long) = object : LinkHttpResponse {
                override val code = 200
                override val location: String? = null
                override val contentType = "application/octet-stream"
                override val contentLength = fakeTotal
                override val contentRange: String? = null
                override val contentDisposition: String? = null
                override val body: InputStream = ByteArrayInputStream(partialBytes)
                override fun close() = Unit
            }
        }
        val realPart = ModelLinkDownload(http).partFile(context, link)
        val realLen = ModelLinkDownload.sizeFile(context.noBackupFilesDir, link.url)
        try {
            realPart.delete()
            realLen.delete()
            val result = ModelLinkDownload(http).download(context, link)
            assertEquals(LinkDownloadResult.Problem(LinkProblem.Connection), result)
            assertTrue(realPart.isFile)
            val now = 20_000_000_000L
            val day = 24L * 3_600_000L

            // Copy the real downloader's file into our isolated dir with a different .len (simulating a Mox update).
            val targetPart = ModelLinkDownload.partFile(noBackup, Mox.URL).apply { parentFile?.mkdirs() }
            val targetLen = ModelLinkDownload.sizeFile(noBackup, Mox.URL)
            realPart.copyTo(targetPart, overwrite = true)
            targetPart.setLastModified(now - day)
            targetLen.writeText((Mox.SIZE_BYTES + 1234L).toString())
            targetLen.setLastModified(now - day)

            ModelStorage.cleanLeftoversIn(noBackup, cache, emptySet(), moxInstalledSize = Mox.SIZE_BYTES,
                transferActive = { false }, keepTypingLanguages = emptySet(), now = now)
            assertTrue(targetPart.exists())
            assertTrue(targetLen.exists())

            // When .len matches the installed Mox size, the partial download is provably obsolete and deleted.
            targetLen.writeText(Mox.SIZE_BYTES.toString())
            targetLen.setLastModified(now - day)
            ModelStorage.cleanLeftoversIn(noBackup, cache, emptySet(), moxInstalledSize = Mox.SIZE_BYTES,
                transferActive = { false }, keepTypingLanguages = emptySet(), now = now)
            assertFalse(targetPart.exists())
            assertFalse(targetLen.exists())

            // An abandoned partial with a different .len is deleted after 14 days.
            realPart.copyTo(targetPart, overwrite = true)
            targetPart.setLastModified(now - 15 * day)
            targetLen.writeText((Mox.SIZE_BYTES + 1234L).toString())
            targetLen.setLastModified(now - 15 * day)
            ModelStorage.cleanLeftoversIn(noBackup, cache, emptySet(), moxInstalledSize = Mox.SIZE_BYTES,
                transferActive = { false }, keepTypingLanguages = emptySet(), now = now)
            assertFalse(targetPart.exists())
            assertFalse(targetLen.exists())
        } finally {
            realPart.delete()
            realLen.delete()
            if (oldFiles.listFiles().isNullOrEmpty()) oldFiles.delete()
            noBackup.deleteRecursively()
            cache.deleteRecursively()
        }
    }

    @Test fun validationFailedCountsAsAnActiveTransfer() {
        ModelUpdateJob.resetForTest()
        assertFalse(ModelUpdateJob.isActive)
        val field = ModelUpdateJob::class.java.getDeclaredField("mutableState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(ModelUpdateJob) as kotlinx.coroutines.flow.MutableStateFlow<ModelUpdateJob.State>
        val dummy = File(context.cacheDir, "dummy.part")
        try {
            flow.value = ModelUpdateJob.State.ValidationFailed(dummy, CustomGgufInfo("cohere_v2", "mox"), 1L, "0".repeat(64), "Mox")
            assertTrue(ModelUpdateJob.isActive)
        } finally {
            ModelUpdateJob.resetForTest()
        }
        assertFalse(ModelUpdateJob.isActive)
    }

    @Test fun zeroTimestampAndClockJumpsSkipAgeBasedDeletions() {
        val noBackup = File(context.cacheDir, "test-nobackup-clock-${System.nanoTime()}").apply { mkdirs() }
        val cache = File(context.cacheDir, "test-cache-clock-${System.nanoTime()}").apply { mkdirs() }
        try {
            val now = 20_000_000_000L
            val day = 24L * 3_600_000L
            val customDir = File(noBackup, ModelStorage.CUSTOM_DIR).apply { mkdirs() }

            // Clock sanity guards backward and forward jumps.
            assertTrue(ModelStorage.isClockSane(now, installTime = now - day, lastGoodTime = now - day))
            assertFalse(ModelStorage.isClockSane(now - 2 * day, installTime = now - day, lastGoodTime = 0L))
            assertFalse(ModelStorage.isClockSane(now - 2 * day, installTime = 0L, lastGoodTime = now - day))
            assertFalse(ModelStorage.isClockSane(now + 20 * day, installTime = now - day, lastGoodTime = now))
            // A forward jump moves the reference (skipped once, sane next launch); a backward clock never does.
            assertTrue(ModelStorage.nextLastGoodTime(now + 20 * day, installTime = now - day, lastGoodTime = now))
            assertTrue(ModelStorage.isClockSane(now + 20 * day + day, installTime = now - day, lastGoodTime = now + 20 * day))
            assertFalse(ModelStorage.nextLastGoodTime(now - 2 * day, installTime = 0L, lastGoodTime = now - day))
            assertFalse(ModelStorage.nextLastGoodTime(now - 2 * day, installTime = now - day, lastGoodTime = 0L))

            // lastModified() == 0 skips deletion even when clockSane is true.
            val zeroUri = File(customDir, "${CustomModels.URI_IMPORT_PREFIX}0${CustomModels.URI_IMPORT_SUFFIX}")
                .apply { writeText("x"); setLastModified(0L) }
            val zeroGguf = File(customDir, "custom-${"6".repeat(16)}.gguf")
                .apply { writeText("x"); setLastModified(0L) }
            val zeroCache = File(cache, "words-in/zero.tmp")
                .apply { parentFile?.mkdirs(); writeText("x"); setLastModified(0L) }
            assertNotNull(zeroUri)
            if (zeroUri.lastModified() == 0L) {
                ModelStorage.cleanLeftoversIn(noBackup, cache, emptySet(), moxInstalledSize = null,
                    transferActive = { false }, keepTypingLanguages = emptySet(), clockSane = true, now = now)
                assertTrue(zeroUri.exists())
                assertTrue(zeroGguf.exists())
                assertTrue(zeroCache.exists())
            }
            assertFalse(ModelStorage.isOlderThan(zeroUri, now, 1L))

            // Forward/backward clock jump (clockSane = false) skips all age-based deletions.
            val oldUri = File(customDir, "${CustomModels.URI_IMPORT_PREFIX}9${CustomModels.URI_IMPORT_SUFFIX}")
                .apply { writeText("x"); setLastModified(now - 20 * day) }
            val oldPart = ModelLinkDownload.partFile(noBackup, "https://example.org/a.gguf")
                .apply { writeText("x"); setLastModified(now - 20 * day) }
            val oldGguf = File(customDir, "custom-${"7".repeat(16)}.gguf")
                .apply { writeText("x"); setLastModified(now - 20 * day) }
            val oldCache = File(cache, "problem-reports/old.txt")
                .apply { parentFile?.mkdirs(); writeText("x"); setLastModified(now - 20 * day) }
            ModelStorage.cleanLeftoversIn(noBackup, cache, emptySet(), moxInstalledSize = null,
                transferActive = { false }, keepTypingLanguages = emptySet(), clockSane = false, now = now)
            assertTrue(oldUri.exists())
            assertTrue(oldPart.exists())
            assertTrue(oldGguf.exists())
            assertTrue(oldCache.exists())
        } finally {
            noBackup.deleteRecursively()
            cache.deleteRecursively()
        }
    }

    @Test fun transferStartingMidCleanupStopsCustomDeletions() {
        val noBackup = File(context.cacheDir, "test-nobackup-mid-${System.nanoTime()}").apply { mkdirs() }
        val cache = File(context.cacheDir, "test-cache-mid-${System.nanoTime()}").apply { mkdirs() }
        try {
            val now = 20_000_000_000L
            val day = 24L * 3_600_000L
            val customDir = File(noBackup, ModelStorage.CUSTOM_DIR).apply { mkdirs() }
            val first = File(customDir, "${CustomModels.URI_IMPORT_PREFIX}1${CustomModels.URI_IMPORT_SUFFIX}")
                .apply { writeText("x"); setLastModified(now - 2 * day) }
            val orphanLen = File(customDir, "${ModelLinkDownload.PART_PREFIX}abc${ModelLinkDownload.SIZE_SUFFIX}")
                .apply { writeText("100"); setLastModified(now - 2 * day) }
            var checks = 0
            ModelStorage.cleanLeftoversIn(
                noBackup, cache, emptySet(), moxInstalledSize = null,
                transferActive = { ++checks > 1 },
                keepTypingLanguages = emptySet(), clockSane = true, now = now,
            )
            assertTrue(first.exists())
            assertTrue(orphanLen.exists())
        } finally {
            noBackup.deleteRecursively()
            cache.deleteRecursively()
        }
    }
}
