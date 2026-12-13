package com.oddbitlab.hox.speech

import android.content.Context
import java.io.File

internal data class StoredSpeechModel(val id: String, val name: String, val file: File, val sizeBytes: Long,
                                      val active: Boolean, val custom: Boolean)

internal object ModelStorage {
    const val CUSTOM_DIR = "custom-models"

    fun customDirectory(noBackupFilesDir: File) = File(noBackupFilesDir, CUSTOM_DIR)

    /** True only for Hox's own downloaded model files: the two pinned downloads directly under noBackupFilesDir,
     * or an imported model file directly inside custom-models. Never a parent, a sibling directory or a deeper path. */
    fun allowedModelFile(noBackupFilesDir: File, file: File): Boolean {
        val root = noBackupFilesDir.canonicalFile
        val candidate = file.canonicalFile
        val pinned = setOf(ModelStore.small.fileName, ModelStore.english.fileName)
        return (candidate.parentFile == root && candidate.name in pinned) ||
            (candidate.parentFile == customDirectory(root).canonicalFile && candidate.name.endsWith(".gguf"))
    }

    fun list(context: Context, active: ActiveSpeechModel): List<StoredSpeechModel> {
        val models = mutableListOf<StoredSpeechModel>()
        CustomModels.list(context).forEach { model ->
            val file = model.file(context)
            if (allowedModelFile(context.noBackupFilesDir, file)) models += StoredSpeechModel(model.id,
                model.shownName, file, model.size, active.kind == SpeechModelKind.Custom && active.customId == model.id, custom = true)
        }
        ModelStore.small.installed(context)?.let { file ->
            if (allowedModelFile(context.noBackupFilesDir, file)) models += StoredSpeechModel("whisper-small",
                "Whisper Small", file, file.length(), active.kind == SpeechModelKind.WhisperSmall, custom = false)
        }
        ModelStore.english.installed(context)?.let { file ->
            if (allowedModelFile(context.noBackupFilesDir, file)) models += StoredSpeechModel("parakeet",
                "Parakeet English", file, file.length(), active.kind == SpeechModelKind.Parakeet, custom = false)
        }
        return models.sortedWith(compareByDescending<StoredSpeechModel> { it.active }.thenByDescending { it.sizeBytes })
    }

    fun totalBytes(models: List<StoredSpeechModel>) = models.sumOf { it.sizeBytes }
    fun inactive(models: List<StoredSpeechModel>) = models.filter { !it.active }

    fun delete(context: Context, model: StoredSpeechModel): Boolean {
        if (model.active || !allowedModelFile(context.noBackupFilesDir, model.file)) return false
        if (model.custom) {
            CustomModels.delete(context, model.id)
            return true
        }
        when (model.id) {
            "whisper-small" -> ModelStore.small.delete(context)
            "parakeet" -> ModelStore.english.delete(context)
            else -> return false
        }
        return true
    }

    fun replacementOffer(active: ActiveSpeechModel, models: List<StoredSpeechModel>, loadedOnce: Boolean,
                         alreadyOffered: Boolean): List<StoredSpeechModel> =
        if (!loadedOnce || alreadyOffered) emptyList() else when (active.kind) {
            SpeechModelKind.Custom, SpeechModelKind.Parakeet, SpeechModelKind.WhisperSmall -> inactive(models)
            SpeechModelKind.WhisperTiny -> emptyList()
        }
}

internal class ModelCleanupStore(context: Context) {
    private val prefs = context.getSharedPreferences("modelCleanup", Context.MODE_PRIVATE)
    fun markLoaded(id: String) = prefs.edit().putBoolean("loaded.$id", true).apply()
    fun loaded(id: String) = prefs.getBoolean("loaded.$id", false)
    fun markOffered(id: String) = prefs.edit().putBoolean("offered.$id", true).apply()
    fun offered(id: String) = prefs.getBoolean("offered.$id", false)
}
