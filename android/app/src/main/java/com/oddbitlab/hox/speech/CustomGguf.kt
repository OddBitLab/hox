package com.oddbitlab.hox.speech

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/** The GGUF metadata Android needs before it keeps a custom speech model. [languages] is the model's own
 * `general.languages` list, the languages it writes, so Settings can offer only those while it is active. */
internal data class CustomGgufInfo(val architecture: String, val variant: String, val languages: List<String> = emptyList())

/** What a bounded prefix of a GGUF file already proves. [Incomplete] means only that more bytes are needed. */
internal sealed interface GgufProbe {
    data class Found(val info: CustomGgufInfo) : GgufProbe
    data object Invalid : GgufProbe
    data object Incomplete : GgufProbe
}

/** A bounded GGUF metadata reader. It never reads tensor weights and never trusts a count or string length from the file. */
internal object CustomGguf {
    private const val MAX_KEYS = 4_096L
    private const val MAX_STRING = 1L shl 20
    private const val MAX_ARRAY = 1L shl 24
    private val magic = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())

    fun read(file: File): CustomGgufInfo? = runCatching {
        file.inputStream().buffered().use { input -> parse(Reader(input)) }
    }.getOrNull()

    /** Reads the metadata in [bytes], distinguishing malformed input from a prefix that simply ends too early. */
    fun inspect(bytes: ByteArray, length: Int = bytes.size): GgufProbe {
        if (length < magic.size) return GgufProbe.Incomplete
        return try {
            val info = parse(Reader(ByteArrayInputStream(bytes, 0, length)))
            if (info == null) GgufProbe.Invalid else GgufProbe.Found(info)
        } catch (_: EndOfInput) {
            GgufProbe.Incomplete
        } catch (_: Exception) {
            GgufProbe.Invalid
        }
    }

    private fun parse(reader: Reader): CustomGgufInfo? {
        if (!reader.bytes(4).contentEquals(magic)) return null
        val version = reader.u32()
        if (version !in 2L..3L) return null
        val tensors = reader.u64()
        val keys = reader.u64()
        if (tensors < 1 || keys < 1 || keys > MAX_KEYS) return null
        var architecture: String? = null
        var variant: String? = null
        var languages = emptyList<String>()
        for (i in 0 until keys) {
            val key = reader.string() ?: return null
            val type = reader.u32()
            // GGUF's own key, written before the model's own ones. Optional: the reading stops at the two facts an import
            // needs, so a link is judged from its first bytes.
            if (key == "general.languages" && type == 9L) {
                languages = reader.stringArray() ?: return null
                continue
            }
            val value = reader.value(type) ?: return null
            if (key == "general.architecture") architecture = value
            if (key == "stt.variant") variant = value
            if (architecture != null && variant != null) break
        }
        return if (architecture.isNullOrBlank() || variant.isNullOrBlank()) null
        else CustomGgufInfo(architecture, variant, languages)
    }

    private class EndOfInput : Exception()

    private class Reader(val input: InputStream) {
        fun bytes(count: Int): ByteArray {
            val out = ByteArray(count)
            var at = 0
            while (at < count) {
                val read = input.read(out, at, count - at)
                if (read < 0) throw EndOfInput()
                at += read
            }
            return out
        }
        private fun unsigned(size: Int): Long {
            var value = 0L
            for (shift in 0 until size * 8 step 8) value = value or ((bytes(1)[0].toLong() and 0xff) shl shift)
            return value
        }
        fun u32() = unsigned(4)
        fun u64() = unsigned(8)
        fun string(): String? {
            val length = u64()
            if (length > MAX_STRING) return null
            return bytes(length.toInt()).decodeToString()
        }
        private fun skip(count: Long): Boolean {
            var left = count
            while (left > 0) {
                val skipped = input.skip(left)
                if (skipped <= 0) {
                    if (input.read() < 0) throw EndOfInput()
                    left--
                } else left -= skipped
            }
            return true
        }
        private fun scalarSize(type: Long) = when (type) {
            0L, 1L, 7L -> 1L      // uint8, int8, bool
            2L, 3L -> 2L          // uint16, int16
            4L, 5L, 6L -> 4L      // uint32, int32, float32
            10L, 11L, 12L -> 8L   // uint64, int64, float64
            else -> -1L
        }
        private fun scalar(type: Long): Boolean {
            if (type == 8L) return string() != null
            val size = scalarSize(type)
            return size > 0 && skip(size)
        }
        /** Reads a string array metadata value, bounding both the count and every string; null is malformed. */
        fun stringArray(): List<String>? {
            val itemType = u32()
            if (itemType != 8L) return null
            val count = u64()
            if (count > MAX_ARRAY) return null
            val out = ArrayList<String>()
            for (i in 0 until count) {
                val length = u64()
                if (length > MAX_STRING) return null
                out += bytes(length.toInt()).decodeToString()
            }
            return out
        }
        /** Reads a metadata value, returning its text for a string and "" for a skipped non-string; null is malformed. */
        fun value(type: Long): String? {
            if (type == 8L) return string()
            if (type != 9L) return if (scalar(type)) "" else null
            val itemType = u32()
            val count = u64()
            if (count > MAX_ARRAY) return null
            for (i in 0 until count) {
                if (itemType == 8L) {
                    val length = u64()
                    if (length > MAX_STRING || !skip(length)) return null
                } else {
                    val size = scalarSize(itemType)
                    if (size < 0 || !skip(size)) return null
                }
            }
            return ""
        }
    }
}
