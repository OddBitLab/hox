package com.oddbitlab.hox.files

import android.content.Context
import android.net.Uri
import com.oddbitlab.hox.speech.CustomGguf
import com.oddbitlab.hox.speech.CustomGgufInfo
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.GgufProbe
import com.oddbitlab.hox.speech.ImportedModel
import com.oddbitlab.hox.speech.ModelSourceDetails
import com.oddbitlab.hox.speech.parakeetSupported

internal enum class OpenedFileProblem { ReadFailed, NotReadable, WrongArchitecture, OldProcessor }

internal sealed interface OpenedFileProbe {
    data object Words : OpenedFileProbe
    data class Model(val details: ModelSourceDetails, val info: CustomGgufInfo, val already: ImportedModel?) : OpenedFileProbe
    data class Problem(val why: OpenedFileProblem) : OpenedFileProbe
}

/** Content sniffing for the exported handler. The first four bytes alone choose model or words; names and MIME types
 * are display metadata only. A GGUF's two metadata fields are proved in the same bounded prefix the importer uses. */
internal object OpenedFileReader {
    private const val HEADER_LIMIT = 1024 * 1024
    private val gguf = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())

    fun probe(context: Context, uri: Uri): OpenedFileProbe {
        val details = CustomModels.details(context, uri)
        val input = try {
            context.contentResolver.openInputStream(uri)
        } catch (_: Exception) {
            null
        } ?: return OpenedFileProbe.Problem(OpenedFileProblem.ReadFailed)
        return try {
            input.use { source ->
                val first = ByteArray(4)
                val count = readSome(source, first, 0, first.size)
                if (count < first.size || !first.contentEquals(gguf)) return@use OpenedFileProbe.Words
                val header = java.io.ByteArrayOutputStream()
                header.write(first)
                val buffer = ByteArray(16 * 1024)
                var probe: GgufProbe = CustomGguf.inspect(first)
                while (probe == GgufProbe.Incomplete && header.size() < HEADER_LIMIT) {
                    val read = source.read(buffer, 0, minOf(buffer.size, HEADER_LIMIT - header.size()))
                    if (read < 0) break
                    if (read == 0) continue
                    header.write(buffer, 0, read)
                    probe = CustomGguf.inspect(header.toByteArray())
                }
                when (val found = probe) {
                    is GgufProbe.Found -> {
                        if (found.info.architecture != "cohere_v2") OpenedFileProbe.Problem(OpenedFileProblem.WrongArchitecture)
                        else if (!parakeetSupported()) OpenedFileProbe.Problem(OpenedFileProblem.OldProcessor)
                        else OpenedFileProbe.Model(details, found.info,
                            CustomModels.matching(context, found.info.variant, details.size, details.name))
                    }
                    else -> OpenedFileProbe.Problem(OpenedFileProblem.NotReadable)
                }
            }
        } catch (_: Exception) {
            OpenedFileProbe.Problem(OpenedFileProblem.ReadFailed)
        }
    }

    /** Reads until [count] bytes or end of stream, returning how many arrived. */
    private fun readSome(input: java.io.InputStream, buffer: ByteArray, offset: Int, count: Int): Int {
        var at = offset
        while (at < offset + count) {
            val read = input.read(buffer, at, offset + count - at)
            if (read < 0) break
            if (read == 0) continue
            at += read
        }
        return at - offset
    }
}
