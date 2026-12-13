package com.oddbitlab.hox.speech

import android.content.Context
import java.io.File
import java.security.MessageDigest

internal object Mox {
    const val SIZE_BYTES = 253_146_688L
    const val SHA256 = "0042a32c01a5417403dbee36b3add33e62791a5a31479537a8356e6de1c25dc5"
    const val URL = "https://huggingface.co/OddBitLab/mox/resolve/main/mox-v2-phone-q4_0.gguf"
    const val DISPLAY_NAME = "Mox"

    val megabytes get() = ((SIZE_BYTES + 500_000) / 1_000_000).toInt()
    val link get() = ModelLink(URL, URL, drive = false)
    val pinned get() = PinnedModel(SHA256, SIZE_BYTES, DISPLAY_NAME)

    fun isMox(model: ImportedModel) = model.sha256.equals(SHA256, ignoreCase = true)
    @Volatile private var checkedFile: File? = null
    fun fileMatches(file: File): Boolean {
        if (checkedFile?.absolutePath == file.absolutePath && file.isFile && file.length() == SIZE_BYTES) return true
        if (!file.isFile || file.length() != SIZE_BYTES) return false
        val digest = MessageDigest.getInstance("SHA-256")
        val matches = runCatching {
            file.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        }.isSuccess && digest.digest().joinToString("") { "%02x".format(it) }.equals(SHA256, ignoreCase = true)
        if (matches) checkedFile = file
        return matches
    }
    fun installed(context: Context) = CustomModels.list(context).firstOrNull { isMox(it) && fileMatches(it.file(context)) }
    fun partFile(context: Context): File = ModelLinkDownload().partFile(context, link)
    fun partialBytes(context: Context) = partFile(context).takeIf { it.isFile }?.length() ?: 0L

    fun download(context: Context): Long? {
        val existing = installed(context)
        if (existing != null) {
            CustomModels.select(context, existing.id)
            return null
        }
        return ModelImportJob.startLink(context, link, pinned = pinned)
    }

    fun percent(copiedBytes: Long) = (copiedBytes.coerceIn(0L, SIZE_BYTES) * 100L / SIZE_BYTES).toInt().coerceIn(0, 100)
}
