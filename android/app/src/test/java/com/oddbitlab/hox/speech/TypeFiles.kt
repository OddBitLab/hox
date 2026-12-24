package com.oddbitlab.hox.speech

import android.content.Context
import java.io.File
import java.security.MessageDigest

/** Small files standing in for Type's two graphs; [TypeModel.resetForTest] puts the pinned ones back. */
internal object TypeFiles {
    private val encoder = ByteArray(3_000) { it.toByte() }
    private val head = ByteArray(1_000) { (it * 7).toByte() }

    private fun store(name: String, bytes: ByteArray) = ModelStore(name, bytes.size.toLong(), sha256(bytes),
        "https://huggingface.co/test/$name.onnx", "onnx", wifiFirst = true).apply { resumesByItself = false }

    fun standIn(): List<ModelStore> =
        listOf(store("type-encoder", encoder), store("type-head", head)).also { TypeModel.files = it }

    fun bytes(index: Int) = if (index == 0) encoder else head

    fun put(context: Context, index: Int, content: ByteArray = bytes(index)) =
        File(context.noBackupFilesDir, TypeModel.files[index].fileName).writeBytes(content)

    /** Both files on the phone, as after a finished download. */
    fun install(context: Context) {
        standIn()
        put(context, 0); put(context, 1)
        TypeModel.refresh(context)
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
