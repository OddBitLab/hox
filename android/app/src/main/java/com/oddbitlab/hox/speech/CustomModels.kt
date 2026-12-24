package com.oddbitlab.hox.speech

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** A custom cohere_v2 GGUF copied into Hox's private storage. */
internal data class ImportedModel(val id: String, val name: String, val variant: String, val size: Long,
                                  val sha256: String, val fileName: String, val displayName: String? = null,
                                  /** The languages the model's own metadata lists, so Settings can offer only
                                   * those while it is active. Empty for a model imported before this was read. */
                                  val languages: List<String> = emptyList()) {
    /** The person's name when present, else the imported file's cleaned name. */
    val shownName get() = displayName ?: name
    fun file(context: Context): File = File(File(context.noBackupFilesDir, "custom-models"), fileName)
}

internal enum class ImportProblem { ReadFailed, NotGguf, NotCohereV2, Space, TooLarge }
internal sealed interface ImportResult {
    /** [alreadyHere] means the copy's SHA-256 named a model already installed; it is selected again, not duplicated. */
    data class Imported(val model: ImportedModel, val alreadyHere: Boolean = false) : ImportResult
    /** [neededBytes] is the free-storage target when it is known, including Hox's small safety margin. */
    data class Problem(val why: ImportProblem, val neededBytes: Long? = null) : ImportResult
    data object Cancelled : ImportResult
}

/** What the content provider says about a chosen or opened file. Sizes under zero mean unknown. */
internal data class ModelSourceDetails(val name: String?, val size: Long?)

/** Imported custom models and the one chosen for dictation. Files are content-hashed copies in noBackupFilesDir;
 * the manifest is metadata only, so a missing or changed file simply falls back to the standard model. */
internal object CustomModels {
    private const val PREFS = "customModels"
    private const val MODELS = "models"
    private const val SELECTED = "selected"
    internal const val URI_IMPORT_PREFIX = "uri-import-"
    internal const val URI_IMPORT_SUFFIX = ".part"
    private const val HEADER_LIMIT = 1024 * 1024
    private const val SPACE_MARGIN = 8_000_000L

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Imports take turns here. This lock is deliberately not the CustomModels monitor: copying can take minutes,
     * while list() and selected() must stay available to dictation throughout it. */
    private val importTurn = Any()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun dir(context: Context) = File(context.noBackupFilesDir, "custom-models")

    @Synchronized fun list(context: Context): List<ImportedModel> {
        val text = prefs(context).getString(MODELS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(text)
            (0 until array.length()).map { i ->
                val item = array.getJSONObject(i)
                ImportedModel(item.getString("id"), item.getString("name"), item.getString("variant"),
                    item.getLong("size"), item.getString("sha256"), item.getString("fileName"),
                    item.optString("displayName").takeIf { it.isNotEmpty() },
                    item.optJSONArray("languages")?.let { array ->
                        (0 until array.length()).mapNotNull { i -> array.optString(i).takeIf { it.isNotEmpty() } }
                    }.orEmpty())
            }.filter { it.file(context).isFile && it.file(context).length() == it.size }
        }.onFailure {
            HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Error, "custom_model_manifest_read_failed", it)
        }.getOrDefault(emptyList())
    }

    /** File names recorded in the manifest regardless of on-disk size, or null if the manifest is absent or cannot be parsed. */
    @Synchronized internal fun rawFileNames(context: Context): Set<String>? {
        val text = prefs(context).getString(MODELS, null) ?: return null
        return runCatching {
            val array = JSONArray(text)
            (0 until array.length()).mapTo(HashSet()) { i -> array.getJSONObject(i).getString("fileName") }
        }.getOrNull()
    }

    /** The model dictation uses: the chosen one, except Mox while it is switched off ([moxOn], a dictation's own answer
     * or the setting's). */
    fun selected(context: Context, moxOn: Boolean? = null): ImportedModel? {
        val model = chosen(context) ?: return null
        return model.takeUnless { Mox.isFamily(it) && !(moxOn ?: SpeechPreferences(context).mox) }
    }

    /** The stored choice, whether Mox's switch lets it run or not. */
    fun chosen(context: Context): ImportedModel? {
        val id = prefs(context).getString(SELECTED, null) ?: return null
        return list(context).firstOrNull { it.id == id }
    }

    @Synchronized fun select(context: Context, id: String?) {
        prefs(context).edit().putString(SELECTED, id).apply()
        SpeechModel.releaseSoon()
    }

    /** Renames only the manifest's display name. The content-hash id, file name, bytes and hash never change. */
    @Synchronized fun rename(context: Context, id: String, name: String): Boolean {
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > 60) return false
        val models = list(context)
        val model = models.firstOrNull { it.id == id } ?: return false
        write(context, models.map { if (it.id == id) model.copy(displayName = clean) else it })
        return true
    }

    @Synchronized fun delete(context: Context, id: String) {
        val kept = list(context).filterNot { it.id == id }
        val file = list(context).firstOrNull { it.id == id }?.file(context)
        write(context, kept)
        if (prefs(context).getString(SELECTED, null) == id) prefs(context).edit().remove(SELECTED).apply()
        // The native loader may still be opening or mmapping this exact file. releaseSoon waits behind the speech-model
        // lock on its own thread; only after that release has run is unlinking safe. Manifest removal above is immediate,
        // so dictation already falls back while the old session drains.
        SpeechModel.releaseSoon {
            // A same-bytes reimport can finish before this delayed unlink. Check and delete under this store's
            // lock so the install/check pair cannot interleave and remove the newly installed file.
            synchronized(this) {
                if (list(context).none { it.id == id }) file?.delete()
            }
        }
    }

    private fun write(context: Context, models: List<ImportedModel>) {
        val array = JSONArray()
        models.forEach { model ->
            array.put(JSONObject().put("id", model.id).put("name", model.name).put("variant", model.variant)
                .put("size", model.size).put("sha256", model.sha256).put("fileName", model.fileName).apply {
                    model.displayName?.let { put("displayName", it) }
                    if (model.languages.isNotEmpty()) put("languages", JSONArray(model.languages))
                })
        }
        prefs(context).edit().putString(MODELS, array.toString()).apply()
    }

    /** The display name and size a provider exposes, sanitized for display. Neither is ever written to the problem log. */
    fun details(context: Context, uri: Uri): ModelSourceDetails {
        var name: String? = null
        var size: Long? = null
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameColumn >= 0) name = cursor.getString(nameColumn)
                    if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn).takeIf { it >= 0 }
                }
            }
        }
        if (name == null) name = uri.lastPathSegment
        if (size == null) size = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.takeIf { length -> length >= 0 } }
        }.getOrNull()
        return ModelSourceDetails(cleanDisplayName(name), size)
    }

    /** A provider's display name is text, never a path. Keeps the readable end of an overlong or odd name. */
    fun cleanDisplayName(raw: String?): String? = raw
        ?.replace('\\', '/')
        ?.substringAfterLast('/')
        ?.replace(Regex("[\\p{C}]"), " ")
        ?.trim()
        ?.take(120)
        ?.ifBlank { null }

    /** The model already installed which this file appears to be: same variant, exact byte size and display name when
     * both providers named them. Content addresses expose no hash without rereading the whole file; the import itself
     * still checks the SHA-256 exactly before installing. */
    fun matching(context: Context, variant: String, size: Long?, name: String?) = list(context).firstOrNull { model ->
        model.variant == variant && (size == null || model.size == size) &&
            (name == null || model.name.equals(name, ignoreCase = true))
    }

    /** Copies [uri] while hashing it, accepts only a cohere_v2 GGUF, then atomically installs it under its hash.
     * The metadata header is proved from at most the first MiB before the copy starts, so the wrong file is refused
     * without pulling hundreds of megabytes through a cloud provider. */
    fun import(context: Context, uri: Uri, progress: (copied: Long, total: Long?) -> Unit = { _, _ -> },
               cancelled: () -> Boolean = { false }): ImportResult = synchronized(importTurn) {
        val details = details(context, uri)
        importStream(context, details, progress, cancelled) {
            context.contentResolver.openInputStream(uri)
        }
    }

    /** The file-copying half of an import, separated from the content resolver so tests can meter exactly what is read.
     * [open] is called once, off the main thread by callers, and its stream is always closed here. [limit] is the same
     * ceiling the link downloads refuse: a file over it can never load, and a provider that reports no size meets it
     * in the copy loop instead of filling the disk. */
    internal fun importStream(context: Context, details: ModelSourceDetails,
                              progress: (copied: Long, total: Long?) -> Unit = { _, _ -> },
                              cancelled: () -> Boolean = { false },
                              limit: Long = ModelLinkDownload.LIMIT,
                              open: () -> InputStream?): ImportResult {
        val directory = dir(context)
        directory.mkdirs()
        cleanImportParts(directory)
        if (details.size != null && details.size > limit) {
            HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "custom_model_import_too_large")
            return ImportResult.Problem(ImportProblem.TooLarge)
        }
        if (details.size != null && details.size > 0 && directory.usableSpace <= details.size + SPACE_MARGIN) {
            HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Warn,
                "custom_model_import_space_precheck needed_mb=${(details.size + SPACE_MARGIN) / 1_000_000}")
            return ImportResult.Problem(ImportProblem.Space, details.size + SPACE_MARGIN)
        }
        val part = File(directory, "$URI_IMPORT_PREFIX${System.nanoTime()}$URI_IMPORT_SUFFIX")
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        var info: CustomGgufInfo
        try {
            if (cancelled()) return ImportResult.Cancelled
            val input = open() ?: run {
                HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "custom_model_import_null_stream")
                return ImportResult.Problem(ImportProblem.ReadFailed)
            }
            input.use { source ->
                val header = ByteArrayOutputStream()
                val readBuffer = ByteArray(16 * 1024)
                var probe: GgufProbe = GgufProbe.Incomplete
                while (probe == GgufProbe.Incomplete && header.size() < HEADER_LIMIT) {
                    if (cancelled()) throw Cancelled()
                    val count = source.read(readBuffer, 0, minOf(readBuffer.size, HEADER_LIMIT - header.size()))
                    if (count < 0) break
                    if (count == 0) continue
                    header.write(readBuffer, 0, count)
                    probe = CustomGguf.inspect(header.toByteArray())
                }
                info = when (val found = probe) {
                    is GgufProbe.Found -> found.info
                    else -> {
                        HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "custom_model_import_not_gguf")
                        return ImportResult.Problem(ImportProblem.NotGguf)
                    }
                }
                if (info.architecture != "cohere_v2") {
                    HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn,
                        "custom_model_import_wrong_architecture architecture=${info.architecture}")
                    return ImportResult.Problem(ImportProblem.NotCohereV2)
                }
                part.outputStream().use { output ->
                    val first = header.toByteArray()
                    output.write(first)
                    digest.update(first)
                    size += first.size
                    if (size > limit) throw TooLarge()
                    progress(size, details.size)
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        if (cancelled()) throw Cancelled()
                        val count = source.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        if (size + count > limit) throw TooLarge()
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        size += count
                        progress(size, details.size)
                    }
                    output.fd.sync()
                }
            }
        } catch (_: TooLarge) {
            part.delete()
            return ImportResult.Problem(ImportProblem.TooLarge)
        } catch (_: Cancelled) {
            part.delete()
            return ImportResult.Cancelled
        } catch (e: Exception) {
            part.delete()
            val problem = if (directory.usableSpace < 16_000_000) ImportProblem.Space else ImportProblem.ReadFailed
            HexProblems.record(context, if (problem == ImportProblem.Space) ProblemArea.Storage else ProblemArea.SpeechModel,
                if (problem == ImportProblem.Space) ProblemLevel.Error else ProblemLevel.Warn,
                "custom_model_import_read_failed problem=${problem.name}", e)
            return ImportResult.Problem(problem)
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        return install(context, part, info, details.name ?: info.variant, size, sha256)
    }

    private class Cancelled : Exception()
    private class TooLarge : Exception()

    /** Removes partial copies of earlier file imports. Link downloads use their own keyed names because those parts are
     * resume data, not leftovers. */
    private fun cleanImportParts(directory: File) {
        directory.listFiles()?.forEach {
            if (it.isFile && it.name.startsWith(URI_IMPORT_PREFIX) && it.name.endsWith(URI_IMPORT_SUFFIX)) it.delete()
        }
    }

    /** An installed file as it was when hashed: [matches] holds only while its size and time stay these. */
    private data class Checked(val size: Long, val modified: Long, val matches: Boolean)

    /** Installs a complete, hashed copy. Only the last step holds the store lock: the atomic rename and the
     * manifest update together decide what dictation sees. A model already installed under this hash is hashed
     * before that step, so neither that nor the long copy above ever blocks readers. */
    internal fun install(context: Context, part: File, info: CustomGgufInfo, displayName: String,
                         size: Long, sha256: String, select: Boolean = true,
                         hash: (File) -> String = ::sha256): ImportResult {
        while (true) {
            val checked = list(context).firstOrNull { it.id == modelId(sha256) }?.let { model ->
                val file = model.file(context)
                val length = file.length()
                val modified = file.lastModified()
                try {
                    Checked(length, modified, hash(file).equals(model.sha256, ignoreCase = true))
                } catch (e: IOException) {
                    // Deleted meanwhile: the locked step no longer finds it.
                    if (file.exists()) throw e
                    null
                }
            }
            installChecked(context, part, info, displayName, size, sha256, select, checked)?.let { return it }
        }
    }

    private fun modelId(sha256: String) = "custom-${sha256.take(16)}"

    /** The locked step of [install]; null when the installed file is not the one that was [checked]. */
    @Synchronized private fun installChecked(context: Context, part: File, info: CustomGgufInfo, displayName: String,
                                             size: Long, sha256: String, select: Boolean,
                                             checked: Checked?): ImportResult? {
        if (info.architecture != "cohere_v2") {
            part.delete()
            return ImportResult.Problem(ImportProblem.NotCohereV2)
        }
        val directory = dir(context)
        val id = modelId(sha256)
        val fileName = "$id.gguf"
        val destination = File(directory, fileName)
        val existing = list(context).firstOrNull { it.id == id && it.file(context).length() == it.size }
        if (existing != null && (checked == null || existing.file(context).length() != checked.size ||
                existing.file(context).lastModified() != checked.modified)) return null
        if (existing != null && checked?.matches == true) {
            part.delete()
            if (select) {
                prefs(context).edit().putString(SELECTED, existing.id).apply()
                SpeechModel.releaseSoon()
            }
            return ImportResult.Imported(existing, alreadyHere = true)
        }
        if (existing != null) destination.delete()
        try {
            java.nio.file.Files.move(part.toPath(), destination.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            if (!part.renameTo(destination)) {
                HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Error, "custom_model_install_failed", e)
                part.delete()
                return ImportResult.Problem(ImportProblem.Space)
            }
        }
        val name = cleanDisplayName(displayName) ?: info.variant
        val model = ImportedModel(id, name, info.variant, size, sha256, fileName, languages = info.languages)
        val models = list(context).filterNot { it.id == id } + model
        write(context, models)
        if (select) {
            prefs(context).edit().putString(SELECTED, id).apply()
            SpeechModel.releaseSoon()
        }
        return ImportResult.Imported(model)
    }
}
