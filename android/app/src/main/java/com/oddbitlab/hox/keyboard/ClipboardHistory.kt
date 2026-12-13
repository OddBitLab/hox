package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentResolver
import android.content.Context
import android.os.PersistableBundle
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** An image copied into Clipboard history: its SHA-256-named file inside noBackupFilesDir/clipboard-images and its type. */
internal data class CopiedImage(val file: String, val mimeType: String, val previewable: Boolean = true,
                                val fromScreenshot: Boolean = false)

/** A clipboard-history item. [image] null is a text item; otherwise [text] is empty and the image's file identifies it. */
internal data class CopiedText(val text: String, val copiedAt: Long, val pinned: Boolean = false, val image: CopiedImage? = null,
                               val offerDone: Boolean = false) {
    /** Identity for deduplicating, pinning and deleting: the text itself, or the image bytes' hash-named file. */
    val id get() = image?.file ?: text
    val isImage get() = image != null
}

/** Clipboard history's counters for Diagnostics, without any item content. */
internal data class ClipboardHistoryState(val seen: Long, val offered: Long, val items: Int)

/** Clipboard history's rules, without Android: what is kept, in which order and for how long. */
internal object ClipboardRules {
    /** Unpinned texts kept, newest first; pinned ones share one limit for texts and images. */
    const val RECENT = 20
    const val PINNED = 20
    /** Unpinned images kept; pinned images never expire. */
    const val RECENT_IMAGES = 10
    /** An unpinned item goes an hour after it was copied, as Android 13's own clipboard and Gboard's history. */
    const val LIFETIME_MS = 60 * 60 * 1000L
    const val MAX_LENGTH = 10_000
    const val MAX_IMAGE_BYTES = 10 * 1024 * 1024L
    /** ClipDescription.EXTRA_IS_SENSITIVE from Android 13; password managers set the same key below it. */
    const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
    /** On Hox's own copies (Home's Copy, the Quick Settings tile, Diagnostics), so a dictation never joins the history. */
    const val OWN = "com.oddbitlab.hox.extra.OWN_COPY"

    /** Whether a copy is kept: text only, never one marked sensitive or Hox's own, none copied while a password
     * field is open, and nothing blank or very long. IME_FLAG_NO_PERSONALIZED_LEARNING does not exclude ordinary
     * clipboard history: Android's flag limits learning from typing in that field, not use of the system clipboard. */
    fun keeps(text: String?, isText: Boolean, sensitive: Boolean, own: Boolean, secureField: Boolean) =
        isText && !sensitive && !own && !secureField &&
            text != null && text.isNotBlank() && text.length <= MAX_LENGTH

    /** The image skip rules that are known before its bytes are read: an image candidate is treated exactly like text
     * for sensitive extras, Hox's own copies and password fields. */
    fun keepsImageCandidate(isImage: Boolean, sensitive: Boolean, own: Boolean, secureField: Boolean) =
        isImage && !sensitive && !own && !secureField

    /** Whether copied bytes may be an image item: a concrete image type and at most [MAX_IMAGE_BYTES]. */
    fun keepsImage(mimeType: String?, bytes: Long, sensitive: Boolean = false, own: Boolean = false,
                   secureField: Boolean = false) =
        keepsImageCandidate(true, sensitive, own, secureField) && ImageInsertion.isImageMime(mimeType) &&
            bytes in 1..MAX_IMAGE_BYTES

    /** A clip's description marks it sensitive: the Android 13 constant and the literal key password managers set below
     * it are the same key. [extra] reads one boolean of the description's extras. */
    fun sensitive(extra: (String) -> Boolean) = extra(SENSITIVE)
    /** A clip is one of Hox's own copies ([hexClip]). */
    fun own(extra: (String) -> Boolean) = extra(OWN)

    /** [text] copied at [at]: a text kept already moves to the top and keeps its pin. */
    fun add(items: List<CopiedText>, text: String, at: Long): List<CopiedText> = add(items, CopiedText(text, at))

    /** [image] copied at [at]: the same image bytes kept already move to the top and keep their pin. */
    fun addImage(items: List<CopiedText>, image: CopiedImage, at: Long): List<CopiedText> {
        // The same bytes can be copied by hand and later arrive as a screenshot's history copy. A real copy
        // keeps its real-copy provenance; only an item that has never been a hand copy is screenshot-owned.
        val realCopyAlready = items.any { it.id == image.file && it.image?.fromScreenshot != true }
        val provenanced = image.copy(fromScreenshot = image.fromScreenshot && !realCopyAlready)
        return add(items, CopiedText("", at, image = provenanced))
    }

    private fun add(items: List<CopiedText>, item: CopiedText): List<CopiedText> {
        val pinned = items.any { it.id == item.id && it.pinned }
        return ordered(listOf(item.copy(pinned = pinned)) + items.filter { it.id != item.id })
    }

    /** What is still kept at [now]: pinned first, then the newest. An unpinned item an hour old goes, and so does one
     * dated after [now] by a clock set back, rather than staying for longer than an hour. */
    fun current(items: List<CopiedText>, now: Long): List<CopiedText> =
        ordered(items.filter { it.pinned || now - it.copiedAt in 0 until LIFETIME_MS })

    /** When the next unpinned item kept at [now] expires, or null when none will (nothing kept, or every item pinned):
     * the keyboard sets its timer for that moment, and none at all when this is null. */
    fun nextExpiry(items: List<CopiedText>, now: Long): Long? =
        current(items, now).filter { !it.pinned }.minOfOrNull { it.copiedAt + LIFETIME_MS }

    private fun ordered(items: List<CopiedText>): List<CopiedText> {
        val (pinned, recent) = items.partition { it.pinned }
        val keptPinned = pinned.sortedByDescending { it.copiedAt }.take(PINNED)
        val keptRecent = ArrayList<CopiedText>()
        var texts = 0
        var images = 0
        for (item in recent.sortedByDescending { it.copiedAt }) {
            if (item.isImage && images < RECENT_IMAGES) { images++; keptRecent += item }
            else if (!item.isImage && texts < RECENT) { texts++; keptRecent += item }
        }
        return keptPinned + keptRecent
    }

    fun pin(items: List<CopiedText>, id: String, on: Boolean) =
        ordered(items.map { if (it.id == id) it.copy(pinned = on) else it })
    fun delete(items: List<CopiedText>, id: String) = items.filter { it.id != id }
    /** Clear: every unpinned item goes, pinned ones stay. */
    fun clear(items: List<CopiedText>) = items.filter { it.pinned }

    /** The newest image a hand copy may offer. A screenshot's automatic history copy belongs to the screenshot
     * chip, so it neither becomes nor hides a copied-image offer. Only the newest hand-copied image is returned:
     * once that one is dismissed, an older image of the same kind must not come back. */
    fun offerImage(items: List<CopiedText>, now: Long): CopiedText? =
        items.filter { it.isImage && it.copiedAt <= now && it.image?.fromScreenshot != true }.maxByOrNull { it.copiedAt }

    /** How a kept text reads in the panel: its own lines, each trimmed, without the blank ones. */
    fun preview(text: String) = text.lines().map(String::trim).filter(String::isNotEmpty).joinToString("\n")
}

/** The last clip looked at, so polling the clipboard as the keyboard opens never imports the same clip twice or
 * brings back one the person deleted. A fingerprint is a SHA-256 of its MIME types and first-item identity, never
 * the text itself; timestamped clips still use their timestamp first. */
internal object ClipboardSeen {
    /** The newest copy looked at, as it counts for a copy made at [at]. A mark dated after [now] was left by a clock that
     * has been set back since: it would silence every new copy until the clock caught up, so a copy of now ignores it. */
    fun mark(seen: Long, at: Long, now: Long): Long = if (seen > now && at <= now) at - 1 else seen

    fun shouldRead(seen: Long, print: String?, at: Long, timestamped: Boolean, fingerprint: String, announced: Boolean): Boolean {
        if (timestamped && at <= seen) return false
        if (announced) return true
        // A timestamped copy at a newer moment is a new copy even when its text or image identity is unchanged.
        if (timestamped) return true
        if (fingerprint == print) return false
        // Android before 13 often gives no timestamp. The default-on install gets one bootstrap read; after an
        // explicit begin (settings turned history on) an undated clip may be old, so only listener announcements count.
        return seen == 0L && print == null
    }

    fun fingerprint(mimes: List<String>, text: String?, uri: String?): String {
        val material = buildString {
            mimes.forEach { append(it.length).append(':').append(it).append(';') }
            append('|')
            listOf(text, uri).forEach {
                if (it == null) append('-') else append(it.length).append(':').append(it)
                append(';')
            }
        }
        return MessageDigest.getInstance("SHA-256").digest(material.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** Whether Hox listens for copies at all: only while the setting is on. Off, the listener is never added and the
 * clipboard is never read; turning it off removes the listener and deletes every item. */
internal class ClipboardKeeper(private val enabled: () -> Boolean, private val listen: (Boolean) -> Unit,
                               private val read: (Boolean) -> Unit, private val forget: () -> Unit) {
    var listening = false
        private set
    /** The setting, as Hox starts or as it changes. */
    fun sync() {
        val on = enabled()
        if (on == listening) return
        listening = on
        listen(on)
        if (!on) forget()
    }
    /** Android announced a copy. */
    fun copied() { if (listening && enabled()) read(true) }
    /** The keyboard opened on a copy Android may have missed. */
    fun opened() { if (listening && enabled()) read(false) }
    /** The keyboard is going away: the listener goes, what was kept stays. */
    fun stop() { if (listening) { listening = false; listen(false) } }
}

/** A copy Hox makes itself (a dictation, a diagnostics report), marked so Clipboard history never keeps it. */
internal fun hexClip(label: CharSequence, text: CharSequence): ClipData = ClipData.newPlainText(label, text).apply {
    description.extras = PersistableBundle().apply { putBoolean(ClipboardRules.OWN, true) }
}

/** Coalesces clipboard-history snapshots and full-wipe deletes onto one background thread so
 * `AtomicFile.finishWrite` (`fsync`) never blocks the IME main thread, and `deleteAll` always
 * orders after or supersedes any queued write. */
internal class ClipboardPersistence<T>(
    private val executor: Executor,
    private val write: (File, T) -> Unit,
    private val remove: (File) -> Unit = { AtomicFile(it).delete() },
    private val onError: (Throwable) -> Unit = {},
) {
    private sealed interface Action<out T> {
        val file: File
        data class Write<T>(override val file: File, val snapshot: T) : Action<T>
        data class Delete(override val file: File) : Action<Nothing>
    }

    private val lock = Any()
    private var pending: Action<T>? = null
    private var running = false

    fun save(file: File, snapshot: T) = enqueue(Action.Write(file, snapshot))
    fun delete(file: File) = enqueue(Action.Delete(file))

    /** Returns after every snapshot queued before this call has reached the backing file (or a queued delete has
     * run). Used at clipboard-offer durability points, never per keystroke; serialization itself stays on [executor]. */
    fun flush() {
        synchronized(lock) {
            while (pending != null || running) {
                try {
                    (lock as java.lang.Object).wait()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
    }

    private fun enqueue(action: Action<T>) {
        val start: Boolean
        synchronized(lock) {
            pending = action
            start = !running
            if (start) running = true
        }
        if (start) executor.execute(::drain)
    }

    private fun drain() {
        try {
            while (true) {
                val next: Action<T>? = synchronized(lock) {
                    val a = pending
                    if (a == null) {
                        running = false
                        (lock as java.lang.Object).notifyAll()
                    } else pending = null
                    a
                }
                if (next == null) break
                runCatching {
                    when (next) {
                        is Action.Write -> write(next.file, next.snapshot)
                        is Action.Delete -> remove(next.file)
                    }
                }.onFailure(onError)
            }
        } catch (t: Throwable) {
            synchronized(lock) {
                running = false
                (lock as java.lang.Object).notifyAll()
            }
            throw t
        }
    }
}

/** The kept texts and images on this phone: one small file in noBackupFilesDir, which no backup and no transfer to a
 * new phone copies, read once per process and written asynchronously on each change. Image bytes live beside it in
 * clipboard-images. Nothing leaves the phone. */
internal object ClipboardHistory {
    private const val FILE = "clipboard-history.json"
    private data class Snapshot(val seen: Long, val print: String?, val items: List<CopiedText>)

    private var loaded: List<CopiedText>? = null
    /** The newest copy already looked at: reopening the keyboard never brings back a deleted item, and turning the
     * setting on by hand keeps only what is copied after. */
    private var seen = 0L
    /** Hash of the newest copy already looked at, for the many clips without a usable timestamp. */
    private var print: String? = null
    /** Image byte copies still streaming on the worker, with the clipboard-change generation they belong to;
     * turning history off or clearing it cancels their entry. The generation keeps a slow image copy from replacing
     * a newer copy's offer after it finishes. */
    private val pendingImages = HashMap<Long, Long>()
    private var nextImageToken = 0L
    private var copyGeneration = 0L

    private val persistence = ClipboardPersistence<Snapshot>(
        executor = Executors.newSingleThreadExecutor { Thread(it, "Hox clipboard history").apply { isDaemon = true } },
        write = ::writeSnapshot,
        onError = { HexProblems.record(ProblemArea.Storage, ProblemLevel.Error, "clipboard_history_write_failed", it) },
    )

    /** Told after each change, so the keyboard sets its timer for the next expiry again. */
    @Volatile var changed: (() -> Unit)? = null

    /** Waits for the queued history snapshot. Clipboard-offer installation uses this so the small durable reference
     * never points at a row that exists only in this process's memory. */
    fun flush() = persistence.flush()

    private fun targetFile(context: Context) = File(context.applicationContext.noBackupFilesDir, FILE)
    private fun file(context: Context) = AtomicFile(targetFile(context))

    /** Expired items leave the file now, not when someone next looks; returns when the next one expires, if any. */
    @Synchronized fun purge(context: Context, now: Long = System.currentTimeMillis()): Long? {
        val kept = items(context, now)
        purgeImageOrphans(context, kept, now)
        return ClipboardRules.nextExpiry(kept, now)
    }

    @Synchronized fun items(context: Context, now: Long = System.currentTimeMillis()): List<CopiedText> {
        val all = loaded ?: read(context)
        val current = ClipboardRules.current(all, now)
        val changed = loaded == null && current != all || loaded != null && current != loaded
        if (changed) deleteDroppedImages(context, all, current)
        loaded = current
        if (changed) write(context)
        return current
    }

    /** The setting turned on by hand: only copies made from now on are kept. */
    @Synchronized fun begin(context: Context) {
        items(context)
        seen = maxOf(seen, System.currentTimeMillis())
        write(context)
        changed?.invoke()
    }

    /** The primary clip changed ([announced] true), or the keyboard opened on one it may have missed (false).
     * The clip itself is asked for only once its description allows keeping it; image bytes are copied by
     * ClipboardImages on a worker, never on the IME main thread. */
    @Synchronized fun copied(context: Context, description: ClipDescription?, clip: () -> ClipData?,
                             secureField: Boolean, announced: Boolean = true) {
        val source = if (announced) "listener" else "open"
        val event = if (announced) "onPrimaryClipChanged" else "keyboardOpen"
        fun outcome(reason: String, extra: String = "", at: Long = System.currentTimeMillis()) =
            ClipboardDiagnostics.record(context, "copy", reason + (if (extra.isEmpty()) "" else " ") + extra +
                " source=" + source + " event=" + event, at)
        if (description == null) { outcome("no description"); return }
        val stamp = description.timestamp
        val timestamped = stamp > 0
        val at = stamp.takeIf { timestamped } ?: System.currentTimeMillis()
        val extras = description.extras
        val isText = description.hasMimeType("text/*")
        val sensitive = ClipboardRules.sensitive { extras?.getBoolean(it) == true }
        val own = ClipboardRules.own { extras?.getBoolean(it) == true }
        val mimes = List(description.mimeTypeCount) { description.getMimeType(it) }
        val mimeSummary = ClipboardDiagnostics.mimeTypes(mimes)
        // The label can be chosen by the copying app, so only its length is diagnostic. own=false with
        // event=onPrimaryClipChanged is the privacy-safe proof that another app's copy reached the listener.
        val meta = "timestamp=$at timestamped=$timestamped labelLen=${description.label?.length ?: 0} " +
            "mimes=$mimeSummary own=$own sensitive=$sensitive"
        items(context)
        seen = ClipboardSeen.mark(seen, at, System.currentTimeMillis())
        val wasSeen = seen
        if (timestamped && at <= seen) {
            outcome("timestamp<=seen", "$meta seen=$seen", at)
            return
        }
        seen = maxOf(seen, at)
        val skipped = when {
            sensitive -> "sensitive"
            own -> "own"
            secureField -> "secureField"
            else -> null
        }
        if (skipped != null) {
            copyGeneration++
            outcome(skipped, meta, at)
            ClipboardOffer.clear(context)
            withdrawOffers(context)
            return
        }
        val data = clip()
        val item = data?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        if (item == null) {
            outcome("no item", "$meta clipNull=${data == null} itemCount=${data?.itemCount ?: 0}", at)
            write(context)
            return
        }
        val fingerprint = ClipboardSeen.fingerprint(mimes, item.text?.toString(), item.uri?.toString())
        if (!ClipboardSeen.shouldRead(wasSeen, print, at, timestamped, fingerprint, announced)) {
            outcome("shouldRead=false", "$meta seen=$wasSeen", at)
            write(context)
            return
        }
        val generation = ++copyGeneration
        val uri = item.uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
        val declaredImage = mimes.firstOrNull { it.lowercase().startsWith("image/") }
        // A URI-only clip can still prove image/* through ContentResolver. When text and a non-image URI coexist,
        // the text remains the item; an explicitly declared image wins (Chrome's Copy image often carries both).
        val inspectImage = uri != null && (declaredImage != null || item.text == null)
        if (inspectImage) {
            if (!ClipboardRules.keepsImageCandidate(true, sensitive, own, secureField)) {
                outcome("image candidate skipped", meta, at)
                ClipboardOffer.clear(context)
                write(context)
                return
            }
            print = fingerprint
            val token = ++nextImageToken
            pendingImages[token] = generation
            ClipboardOffer.clear(context)
            outcome("image capture started", meta, at)
            write(context)
            ClipboardImages.capture(context, uri!!, declaredImage) { image, failure ->
                imageCopied(context, token, at, image, failure)
            }
            return
        }
        // The first item's own text only: coerceToText would open a content: address.
        val text = item.text?.toString()
        val textSkip = when {
            !isText -> "not text"
            text == null -> "no text"
            text?.isBlank() == true -> "blank text"
            (text?.length ?: 0) > ClipboardRules.MAX_LENGTH -> "too long"
            else -> null
        }
        if (textSkip != null || !ClipboardRules.keeps(text, isText, sensitive, own, secureField)) {
            outcome(textSkip ?: "not kept", "$meta length=${text?.length ?: 0}", at)
            ClipboardOffer.clear(context)
            withdrawOffers(context)
            return
        }
        print = fingerprint
        val keptText = text!!
        outcome("kept text", "$meta length=${keptText.length}", at)
        val copiedItem = CopiedText(keptText, at)
        update(context, ClipboardRules.add(items(context), keptText, at))
        flush()
        ClipboardOffer.replace(context, copiedItem)
    }

    /** An image byte copy finished on the worker. Its token gone means history was cleared or turned off meanwhile;
     * a different generation means a newer clipboard copy arrived while its bytes streamed and owns the offer. */
    @Synchronized private fun imageCopied(context: Context, token: Long, at: Long, image: CopiedImage?, failure: String?) {
        val generation = pendingImages.remove(token)
        if (generation == null) {
            ClipboardDiagnostics.record(context, "copy", "image capture cancelled timestamp=$at", at)
            return
        }
        if (image != null) {
            ClipboardDiagnostics.record(context, "copy", "image capture ok timestamp=$at mime=${image.mimeType}", at)
            update(context, ClipboardRules.addImage(items(context), image, at))
            if (generation == copyGeneration) {
                flush()
                ClipboardOffer.replace(context, CopiedText("", at, image = image))
            }
        } else ClipboardDiagnostics.record(context, "copy",
            "image capture failed timestamp=$at error=${failure ?: "unknown"}", at)
    }

    /** Inserted screenshot bytes already copied into clipboard-images join history only when it is on (the caller checks). */
    @Synchronized fun addImage(context: Context, image: CopiedImage, at: Long, fromScreenshot: Boolean = false) =
        update(context, ClipboardRules.addImage(items(context), image.copy(fromScreenshot = fromScreenshot), at))

    /** The newest kept text copy and image copy, whether or not their one offer has already been used. The pure
     * strip rule decides freshness and completion so a consumed item never hides another kind by watermark. */
    @Synchronized fun freshCopies(context: Context, now: Long = System.currentTimeMillis()): Pair<CopiedText?, CopiedText?> {
        // A pinned item can be dated after now by a clock set back; it must not stand in front of a real new copy.
        val kept = items(context, now).filter { it.copiedAt <= now }
        return kept.filter { !it.isImage }.maxByOrNull { it.copiedAt } to ClipboardRules.offerImage(kept, now)
    }

    /** The copy made at [copiedAt] was tapped, dismissed or typed past: it is never offered again. This completion
     * is stored with the item, so it also survives a keyboard process restart while the item itself is kept. */
    @Synchronized fun markOffered(context: Context, copiedAt: Long) {
        val before = items(context)
        val next = before.map { if (it.copiedAt == copiedAt) it.copy(offerDone = true) else it }
        if (next != before) update(context, next)
    }

    /** A newer copy that history skips (a password, a very long text) replaced the clipboard: the chip must not go on
     * offering the older copy as the one just made. The older copies stay in history. */
    private fun withdrawOffers(context: Context) {
        val before = items(context)
        val next = before.map { if (it.offerDone) it else it.copy(offerDone = true) }
        if (next != before) update(context, next) else write(context)
    }

    /** Counters Diagnostics may show: timestamps and the number of kept items, never their contents. */
    @Synchronized fun diagnosticState(context: Context): ClipboardHistoryState =
        ClipboardHistoryState(seen, items(context).count { it.offerDone }.toLong(), items(context).size)

    @Synchronized fun pin(context: Context, id: String, on: Boolean) =
        update(context, ClipboardRules.pin(items(context), id, on))
    @Synchronized fun delete(context: Context, id: String) {
        items(context).firstOrNull { it.id == id }?.let { ClipboardOffer.clearIf(context, it.copiedAt, it.isImage) }
        update(context, ClipboardRules.delete(items(context), id))
    }
    @Synchronized fun clearUnpinned(context: Context) {
        pendingImages.clear()
        ClipboardOffer.clear(context)
        update(context, ClipboardRules.clear(items(context)))
    }
    /** The setting turned off: every item and copied image goes, from memory and from the phone. */
    @Synchronized fun deleteAll(context: Context) {
        loaded = emptyList(); seen = 0L; print = null
        pendingImages.clear()
        ClipboardOffer.clear(context)
        ClipboardImages.deleteAll(context)
        persistence.delete(targetFile(context))
        changed?.invoke()
    }

    private fun update(context: Context, next: List<CopiedText>) {
        val before = loaded.orEmpty()
        val current = ClipboardRules.current(next, System.currentTimeMillis())
        deleteDroppedImages(context, before, current)
        loaded = current
        write(context)
        changed?.invoke()
    }

    private fun deleteDroppedImages(context: Context, before: List<CopiedText>, after: List<CopiedText>) {
        val kept = after.mapNotNull { it.image?.file }.toSet()
        val dropped = before.mapNotNull { it.image?.file }.filter { it !in kept }
        ClipboardImages.delete(context, dropped)
    }

    /** Screenshot insertions with history off and interrupted copies are unreferenced files: they get the same hour. */
    private fun purgeImageOrphans(context: Context, kept: List<CopiedText>, now: Long) {
        ClipboardImages.purgeOrphans(context, kept.mapNotNull { it.image?.file }.toSet(), now - ClipboardRules.LIFETIME_MS)
    }

    private fun read(context: Context): List<CopiedText> = runCatching {
        // A missing file is the normal first-run state, never an error.
        if (!file(context).baseFile.exists()) return emptyList()
        val json = JSONObject(String(file(context).readFully()))
        seen = json.optLong("seen")
        print = json.optString("print").takeIf { it.isNotEmpty() }
        val list = json.getJSONArray("items")
        List(list.length()) { i ->
            list.getJSONObject(i).let {
                val imageFile = it.optString("imageFile").takeIf { name -> ClipboardImages.validName(name) }
                val imageMime = ImageInsertion.normalizeMime(it.optString("imageMime"))
                val image = if (imageFile != null && ImageInsertion.isImageMime(imageMime))
                    CopiedImage(imageFile, imageMime!!, it.optBoolean("imagePreviewable", true), it.optBoolean("imageFromScreenshot")) else null
                val item = CopiedText(it.optString("text"), it.getLong("at"), it.optBoolean("pinned"), image, it.optBoolean("offerDone"))
                item.takeIf { item.isImage || item.text.isNotEmpty() }
            }
        }.mapNotNull { it }
    }.onFailure {
        HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Error, "clipboard_history_read_failed", it)
    }.getOrDefault(emptyList())

    private fun write(context: Context) {
        persistence.save(targetFile(context), Snapshot(seen, print, loaded.orEmpty().toList()))
    }

    private fun writeSnapshot(target: File, snapshot: Snapshot) {
        val json = JSONObject().put("seen", snapshot.seen).put("items", JSONArray().apply {
            snapshot.items.forEach {
                put(JSONObject().put("text", it.text).put("at", it.copiedAt).put("pinned", it.pinned).put("offerDone", it.offerDone).apply {
                    it.image?.let { image ->
                        put("imageFile", image.file).put("imageMime", image.mimeType).put("imagePreviewable", image.previewable).put("imageFromScreenshot", image.fromScreenshot)
                    }
                })
            }
        })
        snapshot.print?.let { json.put("print", it) }
        val bytes = json.toString().toByteArray()
        val f = AtomicFile(target)
        runCatching {
            val out = f.startWrite()
            try {
                out.write(bytes)
                f.finishWrite(out)
            } catch (t: Throwable) {
                f.failWrite(out)
                throw t
            }
        }
    }
}
