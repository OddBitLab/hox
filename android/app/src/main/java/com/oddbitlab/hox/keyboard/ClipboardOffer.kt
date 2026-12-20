package com.oddbitlab.hox.keyboard

import android.content.Context
import android.util.AtomicFile
import java.io.File
import org.json.JSONObject
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** The durable identity of the one clipboard item the strip may offer. It deliberately contains no clipboard
 * content: the content stays only in Clipboard history's existing row, and this reference makes the latest-copy
 * lifecycle survive input-view and IME-service recreation. */
internal data class ClipboardOfferReference(val copiedAt: Long, val image: Boolean)

/** The active copied-item offer on this phone: one tiny JSON file in noBackupFilesDir, kept authoritative in memory
 * and written asynchronously on ClipboardHistory's single worker thread after the history row it references. The file
 * stores only [ClipboardOfferReference]; text never duplicates the history row and image bytes stay in clipboard-images. */
internal object ClipboardOffer {
    internal const val FILE = "clipboard-offer.json"
    private val lock = Any()
    private var loaded: ClipboardOfferReference? = null
    private var read = false

    internal fun targetFile(context: Context) = File(context.applicationContext.noBackupFilesDir, FILE)
    private fun file(context: Context) = AtomicFile(targetFile(context))

    /** The referenced history item while it is still fresh and present. Expired or manually deleted offers end here;
     * the strip decides displayability, secure fields and feature switches. This method never holds [lock] while
     * asking ClipboardHistory, so a copy being recorded cannot deadlock against a strip redraw. */
    fun current(context: Context, now: Long = System.currentTimeMillis()): CopiedText? {
        val reference = reference(context) ?: return null
        if (!StripOfferRule.fresh(reference.copiedAt, now)) {
            clear(context, durable = false)
            return null
        }
        val item = ClipboardHistory.items(context, now).firstOrNull {
            it.copiedAt == reference.copiedAt && it.isImage == reference.image
        }
        if (item == null) clear(context, durable = false)
        return item
    }

    /** The stored reference, or null. Diagnostic callers may use the timestamp without ever seeing item content. */
    fun reference(context: Context): ClipboardOfferReference? = synchronized(lock) {
        if (!read) {
            loaded = readReference(context)
            read = true
        }
        loaded
    }

    /** [item] is the newest copy. The reference replaces any older one: an older copy never comes back after this
     * one is pasted or dismissed. */
    fun replace(context: Context, item: CopiedText) {
        val reference = ClipboardOfferReference(item.copiedAt, item.isImage)
        synchronized(lock) {
            loaded = reference
            read = true
            ClipboardHistory.saveOffer(context, reference)
        }
    }

    /** Paste, dismiss or any newer clipboard change that cannot itself be offered. */
    fun clear(context: Context, durable: Boolean = true) {
        synchronized(lock) {
            loaded = null
            read = true
            ClipboardHistory.deleteOffer(context)
        }
        if (durable) ClipboardHistory.flush()
    }

    /** A history row was deleted by hand: only a reference to that exact copy ends with it. */
    fun clearIf(context: Context, copiedAt: Long, image: Boolean, durable: Boolean = true) {
        val current = reference(context) ?: return
        if (current.copiedAt == copiedAt && current.image == image) clear(context, durable)
    }

    private fun readReference(context: Context): ClipboardOfferReference? = runCatching {
        if (!file(context).baseFile.exists()) return null
        val json = JSONObject(String(file(context).readFully()))
        val at = json.getLong("at")
        if (at <= 0) null else ClipboardOfferReference(at, json.optBoolean("image"))
    }.onFailure {
        HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Error, "clipboard_offer_read_failed", it)
    }.getOrNull()

    /** Writes [reference] atomically on ClipboardHistory's worker; the in-memory value was already updated. */
    internal fun writeReference(target: File, reference: ClipboardOfferReference, context: Context) {
        val bytes = JSONObject().put("at", reference.copiedAt).put("image", reference.image).toString().toByteArray()
        val file = AtomicFile(target)
        runCatching {
            val out = file.startWrite()
            try {
                out.write(bytes)
                file.finishWrite(out)
            } catch (t: Throwable) {
                file.failWrite(out)
                throw t
            }
        }.onFailure {
            HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Error, "clipboard_offer_write_failed", it)
        }
    }
}
