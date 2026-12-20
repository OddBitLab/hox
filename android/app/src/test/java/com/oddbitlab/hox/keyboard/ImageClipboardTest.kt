package com.oddbitlab.hox.keyboard

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Images in Clipboard history: the same keep/skip/expiry rules as text, ten unpinned images, ten megabytes,
 * deduplicated bytes, MIME acceptance and thumbnail downsampling. */
class ImageClipboardTest {
    private fun image(file: String = "a".repeat(64) + ".png", mime: String = "image/png", fromScreenshot: Boolean = false) =
        CopiedImage(file, mime, fromScreenshot = fromScreenshot)
    private fun copied(image: CopiedImage, at: Long, pinned: Boolean = false) = CopiedText("", at, pinned, image)
    private fun keeps(mime: String? = "image/png", bytes: Long = 100, sensitive: Boolean = false, own: Boolean = false,
                      privateField: Boolean = false) =
        ClipboardRules.keepsImage(mime, bytes, sensitive, own, privateField)

    @Test fun aPlainImageCopyIsKept() = assertTrue(keeps())

    @Test fun imageCopiesFollowTextsSkipRules() {
        assertFalse(keeps(sensitive = true))
        assertFalse(keeps(own = true))
        assertFalse(keeps(privateField = true))
    }

    @Test fun onlyConcreteImageTypesAreKept() {
        assertTrue(keeps(mime = "image/jpeg"))
        assertTrue(keeps(mime = "IMAGE/PNG; charset=binary"))
        assertFalse(keeps(mime = null))
        assertFalse(keeps(mime = "image/*"))
        assertFalse(keeps(mime = "application/octet-stream"))
        assertFalse(keeps(mime = "text/html"))
    }

    @Test fun anImageOverTenMegabytesIsNotKept() {
        assertTrue(keeps(bytes = ClipboardRules.MAX_IMAGE_BYTES))
        assertFalse(keeps(bytes = ClipboardRules.MAX_IMAGE_BYTES + 1))
        assertFalse(keeps(bytes = 0))
    }

    @Test fun anUnpinnedImageExpiresInAnHourAndAPinnedImageNeverDoes() {
        val items = listOf(copied(image("b".repeat(64) + ".png"), 0, pinned = true), copied(image(), 0))
        assertEquals(listOf(true), ClipboardRules.current(items, 30L * 24 * ClipboardRules.LIFETIME_MS).map { it.pinned })
    }

    @Test fun tenUnpinnedImagesAreKeptBesideTwentyUnpinnedTexts() {
        var items = emptyList<CopiedText>()
        for (i in 1..12) items = ClipboardRules.addImage(items, image("%064x".format(i) + ".png"), i.toLong())
        for (i in 1..22) items = ClipboardRules.add(items, "text$i", 100L + i)
        val images = items.filter { it.isImage }
        val texts = items.filter { !it.isImage }
        assertEquals(ClipboardRules.RECENT_IMAGES, images.size)
        assertEquals(ClipboardRules.RECENT, texts.size)
        assertFalse(images.any { it.image?.file == "%064x".format(1) + ".png" })
        assertFalse(texts.any { it.text == "text1" })
    }

    @Test fun pinnedImagesAndTextsSortTogetherBeforeRecent() {
        val oldPin = CopiedText("text pin", 1, pinned = true)
        val newPin = copied(image(), 5, pinned = true)
        val recent = CopiedText("recent", 10)
        val kept = ClipboardRules.current(listOf(recent, oldPin, newPin), 20)
        assertEquals(listOf(newPin, oldPin, recent), kept)
    }

    @Test fun pinningDeletingAndRecopyingAnImageUseItsByteIdentity() {
        val first = copied(image(), 1)
        val pinned = ClipboardRules.pin(listOf(first), first.id, true)
        assertTrue(pinned.single().pinned)
        val recopied = ClipboardRules.addImage(pinned, image(), 2)
        assertEquals(listOf(copied(image(), 2, pinned = true)), recopied)
        assertEquals(emptyList<CopiedText>(), ClipboardRules.delete(recopied, first.id))
    }

    @Test fun clearLeavesPinnedImages() {
        val pin = copied(image(), 1, pinned = true)
        assertEquals(listOf(pin), ClipboardRules.clear(listOf(pin, copied(image("b".repeat(64) + ".jpg", "image/jpeg"), 2))))
    }


    @Test fun aScreenshotHistoryCopyNeitherOffersNorHidesAHandCopiedImage() {
        val now = 100_000L
        val hand = copied(image(), now - 2_000)
        val shot = copied(image("b".repeat(64) + ".png", fromScreenshot = true), now - 1_000)
        assertEquals(hand, ClipboardRules.offerImage(listOf(shot, hand), now))
        assertNull(ClipboardRules.offerImage(listOf(shot), now))
    }

    @Test fun aDismissedNewestHandCopiedImageDoesNotBringBackAnOlderOne() {
        val now = 100_000L
        val older = copied(image(), now - 3_000)
        val newer = copied(image("b".repeat(64) + ".png"), now - 2_000).copy(offerDone = true)
        assertEquals(newer, ClipboardRules.offerImage(listOf(newer, older), now))
    }

    @Test fun copyingTheSameBytesByHandKeepsTheirRealCopyProvenance() {
        val hand = image()
        var items = ClipboardRules.addImage(emptyList(), hand, 1)
        items = ClipboardRules.addImage(items, hand.copy(fromScreenshot = true), 2)
        assertEquals(false, items.single().image?.fromScreenshot)
    }

    @Test fun copiedBytesAreNamedBySha256AndCopyingThemAgainDeduplicates() {
        val dir = Files.createTempDirectory("hex-image-copy").toFile()
        try {
            val bytes = byteArrayOf(1, 2, 3, 4, 5)
            val first = ClipboardImages.copyStream(ByteArrayInputStream(bytes), dir, "image/png")!!
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            assertEquals("$sha.png", first.file)
            assertEquals("image/png", first.mimeType)
            assertEquals(bytes.toList(), dir.resolve(first.file).readBytes().toList())
            val second = ClipboardImages.copyStream(ByteArrayInputStream(bytes), dir, "image/png")!!
            assertEquals(first, second)
            assertEquals(1, dir.listFiles()!!.count { it.name == first.file })
        } finally { dir.deleteRecursively() }
    }

    @Test fun copyingStopsAtTenMegabytesAndEmptyInputKeepsNothing() {
        val dir = Files.createTempDirectory("hex-image-limit").toFile()
        try {
            val endless = object : InputStream() {
                override fun read() = 1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    b.fill(1, off, off + len); return len
                }
            }
            assertNull(ClipboardImages.copyStream(endless, dir, "image/png"))
            assertNull(ClipboardImages.copyStream(ByteArrayInputStream(byteArrayOf()), dir, "image/png"))
            assertEquals(emptyList<String>(), dir.listFiles()?.map { it.name }.orEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun editorsAcceptExactWildcardAndParameterizedImageTypes() {
        assertTrue(ImageInsertion.accepts(arrayOf("image/png"), "image/png"))
        assertTrue(ImageInsertion.accepts(arrayOf("image/*"), "image/jpeg"))
        assertTrue(ImageInsertion.accepts(arrayOf("*/*"), "image/webp"))
        assertTrue(ImageInsertion.accepts(arrayOf("IMAGE/PNG; charset=binary"), "image/png"))
        assertFalse(ImageInsertion.accepts(arrayOf("image/png"), "image/jpeg"))
        assertFalse(ImageInsertion.accepts(arrayOf("text/plain"), "image/png"))
        assertFalse(ImageInsertion.accepts(null, "image/png"))
        assertTrue(ImageInsertion.acceptsAnyImage(arrayOf("image/gif")))
        assertFalse(ImageInsertion.acceptsAnyImage(arrayOf("text/plain")))
    }

    @Test fun thumbnailSamplingHalvesWhileBothDimensionsStayLargeEnough() {
        assertEquals(1, ThumbnailRules.sampleSize(100, 100, 100, 100))
        assertEquals(2, ThumbnailRules.sampleSize(200, 200, 100, 100))
        assertEquals(8, ThumbnailRules.sampleSize(800, 800, 100, 100))
        assertEquals(2, ThumbnailRules.sampleSize(800, 300, 100, 100))
    }

    @Test fun copiedImageFileNamesAreValidated() {
        assertTrue(ClipboardImages.validName("a".repeat(64) + ".png"))
        assertFalse(ClipboardImages.validName("../" + "a".repeat(64) + ".png"))
        assertFalse(ClipboardImages.validName("not-a-hash.png"))
    }
}
