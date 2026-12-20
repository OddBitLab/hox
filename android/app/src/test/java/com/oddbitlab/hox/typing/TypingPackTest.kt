package com.oddbitlab.hox.typing

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TypingPackTest {
    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(bytes) }
    }.toByteArray()

    @Test fun unpacksGzipPackVerifiesChecksumAndSkipsRepeatUnpack() {
        val root = Files.createTempDirectory("hox-typing-pack").toFile()
        try {
            val packDir = File(root, "typing/de")
            val modelBytes = "fake-model-content\n".toByteArray()
            val validBytes = "haus\nbaum\n".toByteArray()
            val digests = mapOf("de.hextm" to sha256(modelBytes), "de.valid" to sha256(validBytes))
            var opens = 0
            val sources = mapOf(
                "de.hextm" to { opens++; GZIPInputStream(ByteArrayInputStream(gzip(modelBytes))) },
                "de.valid" to { opens++; GZIPInputStream(ByteArrayInputStream(gzip(validBytes))) },
            )

            val installed = TypingModel.unpackPack(packDir, "de", sources, digests)
            assertEquals(File(packDir, "de.hextm"), installed)
            assertArrayEquals(modelBytes, installed.readBytes())
            assertArrayEquals(validBytes, File(packDir, "de.valid").readBytes())
            assertEquals(2, opens)

            // Same stamp reuses existing files without decompressing again.
            TypingModel.unpackPack(packDir, "de", sources, digests)
            assertEquals(2, opens)

            // Updated digest triggers a clean re-unpack and removes stale files.
            File(packDir, "de.old").writeText("stale")
            val updatedBytes = "updated-model-content\n".toByteArray()
            val updatedSources = mapOf(
                "de.hextm" to { opens++; GZIPInputStream(ByteArrayInputStream(gzip(updatedBytes))) },
            )
            val updatedDigests = mapOf("de.hextm" to sha256(updatedBytes))
            TypingModel.unpackPack(packDir, "de", updatedSources, updatedDigests)
            assertArrayEquals(updatedBytes, installed.readBytes())
            assertFalse(File(packDir, "de.valid").exists())
            assertFalse(File(packDir, "de.old").exists())
            assertEquals(3, opens)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun rejectsBadChecksumAndLeavesNoTempFiles() {
        val root = Files.createTempDirectory("hox-typing-bad").toFile()
        try {
            val packDir = File(root, "typing/es")
            val bytes = "model-data\n".toByteArray()
            val sources = mapOf("es.hextm" to { GZIPInputStream(ByteArrayInputStream(gzip(bytes))) })
            val wrongDigests = mapOf("es.hextm" to "0".repeat(64))
            try {
                TypingModel.unpackPack(packDir, "es", sources, wrongDigests)
                fail("Expected IOException for checksum mismatch")
            } catch (_: IOException) {
            }
            assertFalse(File(packDir, "es.hextm").exists())
            assertFalse(File(packDir, "es.hextm.tmp").exists())
            assertFalse(File(packDir, ".stamp").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun keepExtractedDeletesOnlyUnusedLanguageDirectories() {
        val root = Files.createTempDirectory("hox-typing-keep").toFile()
        try {
            val typingRoot = File(root, "typing").apply { mkdirs() }
            val deDir = File(typingRoot, "de").apply { mkdirs(); File(this, "de.hextm").writeText("de") }
            val frDir = File(typingRoot, "fr").apply { mkdirs(); File(this, "fr.hextm").writeText("fr") }
            val otherDir = File(typingRoot, "custom-notes").apply { mkdirs(); File(this, "keep.txt").writeText("keep") }
            val userFile = File(root, "imported-words.txt").apply { writeText("mine") }

            TypingModel.keepExtracted(root, setOf("fr"))

            assertFalse(deDir.exists())
            assertTrue(frDir.exists())
            assertTrue(otherDir.exists())
            assertTrue(userFile.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun keepExtractedRechecksLambdaBeforeDeleting() {
        val root = Files.createTempDirectory("hox-typing-keep-fn").toFile()
        try {
            val typingRoot = File(root, "typing").apply { mkdirs() }
            val deDir = File(typingRoot, "de").apply { mkdirs(); File(this, "de.hextm").writeText("de") }
            var calls = 0
            TypingModel.keepExtracted(root) { if (++calls == 1) emptySet() else setOf("de") }
            assertTrue(deDir.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun failedExtractionIsCachedForTheProcess() {
        TypingModel.resetExtractionFailuresForTest()
        var attempts = 0
        try {
            try {
                TypingModel.extractOrRememberFailure("de") {
                    attempts++
                    throw IOException("disk full")
                }
                fail("Expected IOException")
            } catch (_: IOException) {
            }
            assertTrue(TypingModel.hasFailedExtraction("de"))
            try {
                TypingModel.extractOrRememberFailure("de") {
                    attempts++
                    File("never")
                }
                fail("Expected cached IOException")
            } catch (_: IOException) {
            }
            assertEquals(1, attempts)
        } finally {
            TypingModel.resetExtractionFailuresForTest()
        }
    }

    @Test fun parsesRealSha256SumsAndBinaryModeEntries() {
        val realText = File("src/main/assets/typing/SHA256SUMS").readText()
        val de = TypingModel.parseSha256Sums(realText, "de")
        assertEquals(setOf("de.hextm", "de.valid", "de.capitals"), de.keys)
        assertTrue(de.values.all { Regex("[0-9a-f]{64}").matches(it) })

        val sample = "${"A".repeat(64)} *de.hextm\n${"b".repeat(64)}  de.valid\nbadline\nshort  de.capitals\n"
        val parsed = TypingModel.parseSha256Sums(sample, "de")
        assertEquals(mapOf("de.hextm" to "a".repeat(64), "de.valid" to "b".repeat(64)), parsed)
    }
}
