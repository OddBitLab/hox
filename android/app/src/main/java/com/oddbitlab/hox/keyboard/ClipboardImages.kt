package com.oddbitlab.hox.keyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.io.InputStream
import java.lang.ref.WeakReference
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** Downsample arithmetic for clipboard thumbnails, kept apart from BitmapFactory so JVM tests cover it. */
internal object ThumbnailRules {
    /** The largest power-of-two sample that still decodes at least [targetWidth] × [targetHeight]. */
    fun sampleSize(width: Int, height: Int, targetWidth: Int, targetHeight: Int): Int {
        var sample = 1
        while (sample < 1 shl 20 && width / (sample * 2) >= targetWidth && height / (sample * 2) >= targetHeight) sample *= 2
        return sample
    }
}

/** Where a thumbnail comes from: a copied image in Hox's private folder, or a screenshot's MediaStore URI. */
internal data class ThumbnailSource(val key: String, val file: File? = null, val uri: Uri? = null)

/** A clipboard image byte copy's outcome. [failure] is a short reason or an exception class, never the URI. */
internal data class ImageCopyResult(val image: CopiedImage?, val failure: String?)

/** Image bytes copied out of the clipboard into noBackupFilesDir/clipboard-images. The clipboard URI is never
 * streamed on the IME main thread; [copy] is blocking by design and is only called on this object's worker. */
internal object ClipboardImages {
    const val DIRECTORY = "clipboard-images"
    private val name = Regex("[0-9a-f]{64}\\.[a-z0-9]+")
    private val io = Executors.newSingleThreadExecutor { Thread(it, "Hox clipboard images").apply { isDaemon = true } }
    private val thumbs = Executors.newFixedThreadPool(2) { Thread(it, "Hox clipboard thumbnails").apply { isDaemon = true } }
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val cache = object : LruCache<String, Bitmap>(8192) {
        override fun sizeOf(key: String, value: Bitmap) = maxOf(1, value.byteCount / 1024)
    }
    // Thumbnails a view may still hold after [trimMemory]: a redraw takes them back without a blank frame.
    // Weak, so this keeps nothing alive. Main thread only.
    private val shown = HashMap<String, WeakReference<Bitmap>>()

    /** Memory is short: the cached thumbnails go. */
    fun trimMemory() = cache.evictAll()

    fun dir(context: Context) = File(context.applicationContext.noBackupFilesDir, DIRECTORY)
    fun validName(file: String) = name.matches(file)
    fun file(context: Context, image: CopiedImage): File? =
        File(dir(context), image.file).takeIf { validName(image.file) && it.isFile }

    /** Copies [uri] on the image worker and answers there; [ClipboardHistory] alone decides whether the answer joins history. */
    fun capture(context: Context, uri: Uri, mimeHint: String?, done: (CopiedImage?, String?) -> Unit) {
        val app = context.applicationContext
        io.execute {
            val result = copyDetailed(app, uri, mimeHint)
            done(result.image, result.failure)
        }
    }

    /** Blocking copy of at most ClipboardRules.MAX_IMAGE_BYTES, used only on a worker. The target name is the
     * bytes' SHA-256, so copying the same image again does not duplicate it. */
    fun copy(context: Context, uri: Uri, mimeHint: String?): CopiedImage? = copyDetailed(context, uri, mimeHint).image

    /** [copy] with a privacy-safe failure for diagnostics: an exception class or a fixed reason, never the URI. */
    fun copyDetailed(context: Context, uri: Uri, mimeHint: String?): ImageCopyResult {
        val resolver = context.applicationContext.contentResolver
        val mimeResult = runCatching { resolver.getType(uri) }
        mimeResult.exceptionOrNull()?.let {
            HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Warn, "clipboard_image_mime_read_failed", it)
        }
        val mime = ImageInsertion.normalizeMime(mimeResult.getOrNull() ?: mimeHint)
            ?: return ImageCopyResult(null, "unknown mime")
        if (!ImageInsertion.isImageMime(mime)) return ImageCopyResult(null, "not image")
        return try {
            val input = resolver.openInputStream(uri) ?: return ImageCopyResult(null, "null stream")
            val copied = input.use { copyStream(it, dir(context), mime) }
            if (copied != null) ImageCopyResult(copied.copy(previewable = previewable(dir(context), copied)), null)
            else ImageCopyResult(null, "empty or too large")
        } catch (e: Exception) {
            HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Error, "clipboard_image_copy_failed mime=$mime", e)
            ImageCopyResult(null, e.javaClass.simpleName)
        }
    }

    /** Whether the copied bytes can make a thumbnail at all. This runs only on the image-copy worker. */
    private fun previewable(directory: File, image: CopiedImage): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(File(directory, image.file).absolutePath, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    /** The byte-copying rule, independent of ContentResolver so unit tests use ordinary streams and folders. */
    internal fun copyStream(input: InputStream, directory: File, mime: String): CopiedImage? {
        directory.mkdirs()
        val part = File.createTempFile("copy", ".part", directory)
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        var tooLarge = false
        try {
            part.outputStream().use { out ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > ClipboardRules.MAX_IMAGE_BYTES) { tooLarge = true; break }
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                }
            }
        } catch (e: Exception) {
            HexProblems.record(ProblemArea.Storage, ProblemLevel.Error, "clipboard_image_stream_copy_failed", e)
            part.delete()
            return null
        }
        if (tooLarge || total == 0L) { part.delete(); return null }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        val image = CopiedImage("$hex.${ImageInsertion.extension(mime)}", mime)
        val target = File(directory, image.file)
        if (target.isFile) { part.delete(); return image }
        if (!part.renameTo(target)) {
            part.delete()
            return null
        }
        return image
    }

    /** Deletes copied-image files on the worker. Names come from history, which validates them when read. */
    fun delete(context: Context, files: Collection<String>) {
        if (files.isEmpty()) return
        val folder = dir(context)
        io.execute { files.filter(::validName).forEach { File(folder, it).delete() } }
    }

    /** The name of the image file Hox last put on the system clipboard (a paste fallback's), or null. It lives
     * beside the images — a name no image or part file can take, so the orphan purge never deletes it — and goes
     * with them when history is turned off. The purge reads it to spare that file while the clipboard may still
     * point at it, and looks at the clipboard only then. Written synchronously: the spare must be in place before
     * any purge that follows the copy. */
    private const val SYSTEM_CLIPBOARD_LOAN = "on-system-clipboard"

    fun systemClipboardLoan(context: Context): String? =
        runCatching { File(dir(context), SYSTEM_CLIPBOARD_LOAN).readText().trim() }
            .getOrNull()?.takeIf { validName(it) }

    /** Records [image] as the file the system clipboard now points at; replaces any earlier loan. */
    fun recordSystemClipboardLoan(context: Context, image: CopiedImage) {
        runCatching { File(dir(context), SYSTEM_CLIPBOARD_LOAN).writeText(image.file) }
    }

    fun clearSystemClipboardLoan(context: Context) {
        runCatching { File(dir(context), SYSTEM_CLIPBOARD_LOAN).delete() }
    }

    /** Clipboard history turned off: every copied image goes, pinned or not. */
    fun deleteAll(context: Context) {
        val folder = dir(context)
        io.execute { folder.deleteRecursively() }
    }

    /** Files no item references (a screenshot insertion with history off, a crash leftover) are not history: they live
     * exactly [ClipboardRules.ORPHAN_IMAGE_LIFETIME_MS], whatever the chosen keep time. */
    fun purgeOrphans(context: Context, referenced: Set<String>, olderThan: Long) {
        val folder = dir(context)
        io.execute {
            folder.listFiles().orEmpty().forEach {
                val staleImage = validName(it.name) && it.name !in referenced && it.lastModified() < olderThan
                val stalePart = it.name.startsWith("copy") && it.name.endsWith(".part") && it.lastModified() < olderThan
                if (it.isFile && (staleImage || stalePart)) it.delete()
            }
        }
    }

    /** Decodes a downsampled thumbnail off the main thread. [view]'s tag drops a late answer after a redraw. */
    fun thumbnail(context: Context, source: ThumbnailSource, view: ImageView, width: Int, height: Int) {
        val app = context.applicationContext
        val key = "${source.key}:${width}x$height"
        val token = key + "#" + System.identityHashCode(view)
        view.tag = token
        (cache.get(key) ?: shown[key]?.get()?.also { cache.put(key, it) })?.let {
            shown[key] = WeakReference(it)
            if (view.tag == token) view.setImageBitmap(it)
            return
        }
        // Never the picture shown here before, while the new one is decoded.
        view.setImageDrawable(null)
        val topOnly = (view as? RoundedThumbnailView)?.cropTop == true
        thumbs.execute {
            val bitmap = cache.get(key) ?: decode(app, source, width, height, topOnly)?.also { cache.put(key, it) }
            main.post {
                if (view.tag == token && bitmap != null) {
                    shown.values.removeAll { it.get() == null }
                    shown[key] = WeakReference(bitmap)
                    view.setImageBitmap(bitmap)
                }
            }
        }
    }

    /** Power-of-two sampling can leave nearly twice the size per side: scale down until it just covers the target.
     * A top-cropped view never shows the rows below the target's shape, so those go too. */
    private fun fit(bitmap: Bitmap, width: Int, height: Int, topOnly: Boolean): Bitmap {
        val scale = maxOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val scaled = if (scale >= 1f) bitmap else Bitmap.createScaledBitmap(bitmap,
            maxOf(1, (bitmap.width * scale).roundToInt()), maxOf(1, (bitmap.height * scale).roundToInt()), true)
        val rows = (scaled.width * height + width - 1) / width
        return if (topOnly && rows < scaled.height) Bitmap.createBitmap(scaled, 0, 0, scaled.width, rows) else scaled
    }

    private fun decode(context: Context, source: ThumbnailSource, width: Int, height: Int, topOnly: Boolean): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (source.file != null) BitmapFactory.decodeFile(source.file.absolutePath, bounds)
        else if (source.uri != null) runCatching {
            context.contentResolver.openInputStream(source.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = ThumbnailRules.sampleSize(bounds.outWidth, bounds.outHeight, width, height)
        }
        return runCatching {
            val sampled = if (source.file != null) BitmapFactory.decodeFile(source.file.absolutePath, options)
            else source.uri?.let { uri ->
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            }
            sampled?.let { fit(it, width, height, topOnly) }
        }.onFailure {
            HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Warn, "clipboard_thumbnail_decode_failed", it)
        }.getOrNull()
    }
}
