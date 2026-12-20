package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A small but complete GGUF v3 file with [tensors] one-float F32 tensors. The stripped Cohere files keep the same
 * metadata and drop only tensor entries, so [tensors] is the part this reader must not require to stay at 915. */
internal fun gguf(architecture: String, variant: String, tensors: Int = 1, languages: List<String> = emptyList()): ByteArray {
    val out = mutableListOf<Byte>()
    fun add(bytes: ByteArray) { bytes.forEach(out::add) }
    fun long(value: Long) { add(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()) }
    fun int(value: Int) { add(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()) }
    fun text(value: String) { long(value.length.toLong()); add(value.toByteArray()) }
    add(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
    int(3); long(tensors.toLong()); long(if (languages.isEmpty()) 2 else 3)
    text("general.architecture"); int(8); text(architecture)
    if (languages.isNotEmpty()) {
        text("general.languages"); int(9); int(8); long(languages.size.toLong()); languages.forEach(::text)
    }
    text("stt.variant"); int(8); text(variant)
    for (tensor in 0 until tensors) {
        text("tensor.$tensor")
        int(1)      // one dimension
        long(1)     // one element
        int(0)      // F32
        long(tensor * 32L)
    }
    while (out.size % 32 != 0) out.add(0)
    repeat(tensors * 32) { out.add(0) }
    return out.toByteArray()
}

class CustomGgufTest {
    private fun file(bytes: ByteArray): File {
        val file = File.createTempFile("custom-gguf", ".gguf")
        file.writeBytes(bytes)
        file.deleteOnExit()
        return file
    }

    @Test
    fun readsTheArchitectureAndVariant() {
        val info = CustomGguf.read(file(gguf("cohere_v2", "cohere-transcribe-2.0-nano")))
        assertEquals(CustomGgufInfo("cohere_v2", "cohere-transcribe-2.0-nano"), info)
    }

    /** Mox's own header: the standard key, before the variant. */
    @Test
    fun readsTheLanguagesTheModelLists() {
        val listed = listOf("en", "fr", "de")
        assertEquals(listed, CustomGguf.read(file(gguf("cohere_v2", "mox", languages = listed)))?.languages)
        assertEquals(emptyList<String>(), CustomGguf.read(file(gguf("cohere_v2", "mox")))?.languages)
    }

    /** A model behind a link is judged from its first bytes: nothing after the variant may be needed. */
    @Test
    fun aPrefixThatEndsAfterTheVariantIsEnough() {
        val whole = gguf("cohere_v2", "mox", tensors = 400, languages = listOf("en", "fr"))
        assertEquals(CustomGguf.inspect(whole), CustomGguf.inspect(whole.copyOf(400)))
    }

    @Test
    fun readsAFileWithTheStrippedModelsTensorCount() {
        val info = CustomGguf.read(file(gguf("cohere_v2", "cohere-transcribe-2.0-nano", tensors = 882)))
        assertEquals(CustomGgufInfo("cohere_v2", "cohere-transcribe-2.0-nano"), info)
    }

    @Test
    fun rejectsOtherArchitecturesToTheCallerAsPlainMetadata() {
        assertEquals("whisper", CustomGguf.read(file(gguf("whisper", "small")))?.architecture)
    }

    /** The real phone models this APK must accept: the plain-JVM reader must get cohere_v2 + variant off their
     * headers (the arch equality CustomModels.import checks is then a plain string compare on this result).
     * Skipped, not failed, when a model file is not on this machine. */
    private fun realModel(path: String) {
        val model = File(path)
        assumeTrue("real model $path not present on this machine; skipping header check for it", model.isFile)
        assertEquals(CustomGgufInfo("cohere_v2", "cohere-transcribe-2.0-nano"), CustomGguf.read(model))
    }

    @Test
    fun readsTheRealE4Header() = realModel("/work/models/e4-HOX_Q3S.gguf")

    @Test
    fun readsTheRealE5Header() = realModel("/work/models/e5-smoll-v4.gguf")

    @Test
    fun rejectsNonGgufAndTruncatedFiles() {
        assertNull(CustomGguf.read(file(byteArrayOf(1, 2, 3))))
        assertNull(CustomGguf.read(file(gguf("cohere_v2", "nano").copyOf(20))))
    }
}
