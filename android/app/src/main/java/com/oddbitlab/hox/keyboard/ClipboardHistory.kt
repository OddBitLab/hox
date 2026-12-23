package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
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
import com.oddbitlab.hox.typing.TypingPreferences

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

/** Settings › Clipboard › Keep copied items: how long an unpinned copy stays in the history. The stored value is
 * [minutes]; 0 ([UntilDeleted]) means the item stays until it is deleted. */
internal enum class ClipboardKeep(val minutes: Int) {
    TenMinutes(10), OneHour(60), SixHours(360), OneDay(1440), OneWeek(10080), ThirtyDays(43200), UntilDeleted(0);

    /** The keep time in milliseconds, as a Long: 30 days does not fit an Int. 0 means until deleted. */
    val lifetimeMs: Long get() = minutes * 60_000L

    companion object {
        /** The choice a stored number of minutes means; nothing stored or an unknown number means [OneHour]. */
        fun of(minutes: Int): ClipboardKeep = entries.firstOrNull { it.minutes == minutes } ?: OneHour
    }
}

/** Clipboard history's rules, without Android: what is kept, in which order and for how long. */
internal object ClipboardRules {
    /** Unpinned texts kept, newest first; pinned ones share one limit for texts and images. */
    const val RECENT = 20
    const val PINNED = 20
    /** Unpinned images kept; pinned images never expire. */
    const val RECENT_IMAGES = 10
    /** The default keep time: an unpinned item goes an hour after it was copied unless the person chose another
     * time, as Android 13's own clipboard and Gboard's history. */
    const val LIFETIME_MS = 60 * 60 * 1000L
    /** Files in clipboard-images no item refers to are not history: they keep exactly this long, whatever the
     * chosen keep time (a screenshot insertion with history off, an interrupted copy). */
    const val ORPHAN_IMAGE_LIFETIME_MS = 60 * 60 * 1000L
    const val MAX_LENGTH = 10_000
    const val MAX_IMAGE_BYTES = 10 * 1024 * 1024L
    /** The most bytes kept clipboard images may take together; [capImageBytes] evicts oldest unpinned first. */
    const val MAX_IMAGE_TOTAL_BYTES = 50L * 1024 * 1024
    /** ClipDescription.EXTRA_IS_SENSITIVE from Android 13; password managers set the same key below it. */
    const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
    /** On Hox's own copies (Home's Copy, the Quick Settings tile, Diagnostics), so a dictation never joins the history. */
    const val OWN = "com.oddbitlab.hox.extra.OWN_COPY"
    /** How long a copy is still treated as the own of Hox's last field that asked for privacy. */
    const val PRIVATE_FIELD_WINDOW_MS = 30_000L

    /** Whether a copy is attributed to a field that asked for privacy and so never kept: made while Hox's
     * keyboard is shown in one ([shownPrivate]), or within [PRIVATE_FIELD_WINDOW_MS] after Hox's own last field
     * was one ([lastPrivateAt], 0 while the field Hox most recently started is not private). A copy made while
     * the keyboard is closed in another app cannot be attributed to any field; only the copying app's sensitive
     * mark (Android 13's EXTRA_IS_SENSITIVE, or the same key set as a literal below it) stops those. */
    fun privateFieldCopy(shownPrivate: Boolean, lastPrivateAt: Long, now: Long): Boolean =
        shownPrivate || lastPrivateAt > 0 && now - lastPrivateAt in 0 until PRIVATE_FIELD_WINDOW_MS

    /** Whether a copy is kept: text only, never one marked sensitive or Hox's own, none attributed to a field that
     * asked for privacy ([privateField]: a password field, or one that asks not to be learned from,
     * IME_FLAG_NO_PERSONALIZED_LEARNING — a browser's private tab), and nothing blank or very long. The flag asks
     * that nothing typed there be learned; Hox honors it for copies too. The text stays on the system clipboard,
     * which still offers it for pasting right away: only Hox's history does not keep it. */
    fun keeps(text: String?, isText: Boolean, sensitive: Boolean, own: Boolean, privateField: Boolean) =
        isText && !sensitive && !own && !privateField &&
            text != null && text.isNotBlank() && text.length <= MAX_LENGTH

    /** The image skip rules that are known before its bytes are read: an image candidate is treated exactly like text
     * for sensitive extras, Hox's own copies and private fields. */
    fun keepsImageCandidate(isImage: Boolean, sensitive: Boolean, own: Boolean, privateField: Boolean) =
        isImage && !sensitive && !own && !privateField

    /** Whether copied bytes may be an image item: a concrete image type and at most [MAX_IMAGE_BYTES]. */
    fun keepsImage(mimeType: String?, bytes: Long, sensitive: Boolean = false, own: Boolean = false,
                   privateField: Boolean = false) =
        keepsImageCandidate(true, sensitive, own, privateField) && ImageInsertion.isImageMime(mimeType) &&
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

    /** Whether [item] is still kept at [now] under the chosen [lifetimeMs]: pinned items always; an unpinned one while
     * it is within its lifetime and not dated after [now] (a clock set back) — dated after now, only the
     * until-deleted choice ([lifetimeMs] 0) keeps it. The one place that answers "is this item still kept". */
    fun kept(item: CopiedText, now: Long, lifetimeMs: Long): Boolean =
        item.pinned || lifetimeMs == 0L || now - item.copiedAt in 0 until lifetimeMs

    /** What is still kept at [now]: pinned first, then the newest. An unpinned item past its [lifetimeMs] goes, and
     * so does one dated after [now] by a clock set back, rather than staying for longer than its lifetime;
     * [lifetimeMs] 0 (until deleted) keeps every item whatever its date. */
    fun current(items: List<CopiedText>, now: Long, lifetimeMs: Long = LIFETIME_MS): List<CopiedText> =
        ordered(items.filter { kept(it, now, lifetimeMs) })

    /** When the next unpinned item kept at [now] expires, or null when none will (nothing kept, every item pinned,
     * or the choice is until deleted): the keyboard sets its timer for that moment, and none at all when this is
     * null. */
    fun nextExpiry(items: List<CopiedText>, now: Long, lifetimeMs: Long = LIFETIME_MS): Long? =
        if (lifetimeMs == 0L) null
        else current(items, now, lifetimeMs).filter { !it.pinned }.minOfOrNull { it.copiedAt + lifetimeMs }

    /** How far back the screenshot look-back reaches: one hour, but never longer than the chosen keep time, so a
     * screenshot that would expire at once is not copied; until deleted ([lifetimeMs] 0) keeps the full hour. */
    fun screenshotLookBackMs(lifetimeMs: Long): Long =
        if (lifetimeMs == 0L) LIFETIME_MS else minOf(LIFETIME_MS, lifetimeMs)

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

    /** Whether [id] may be pinned: a new pin above [PINNED] would make [current] drop a pinned item. */
    fun canPin(items: List<CopiedText>, id: String): Boolean {
        val item = items.firstOrNull { it.id == id } ?: return true
        return item.pinned || items.count { it.pinned } < PINNED
    }

    /** [items] within [MAX_IMAGE_TOTAL_BYTES] of kept image bytes: the oldest unpinned images go first, then the
     * oldest pinned ones, until the rest fits. Text items are never touched. [bytes] measures one image's file. */
    fun capImageBytes(items: List<CopiedText>, bytes: (CopiedImage) -> Long): List<CopiedText> {
        val images = items.filter { it.image != null }
        var total = images.sumOf { bytes(it.image!!) }
        if (total <= MAX_IMAGE_TOTAL_BYTES) return items
        val dropped = HashSet<String>()
        // Unpinned before pinned, oldest first in each: a pinned image outlives an unpinned one.
        for (item in images.sortedWith(compareBy<CopiedText> { it.pinned }.thenBy { it.copiedAt })) {
            if (total <= MAX_IMAGE_TOTAL_BYTES) break
            dropped += item.id
            total -= bytes(item.image!!)
        }
        return items.filter { it.id !in dropped }
    }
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
    /** Test seam: invoked with the length of the text [fingerprint] is about to hash, so a test can prove a very
     * long text is refused before any hash of it. Null in production. */
    @Volatile internal var fingerprintHookForTest: ((Int) -> Unit)? = null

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
        fingerprintHookForTest?.invoke(text?.length ?: -1)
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

/** Whether Hox listens for copies at all: only while the setting is on. Off, the listener is never added and no
 * copy is read into history; turning it off removes the listener and deletes every item. (The orphan purge looks
 * at the current clip only when Hox itself put an image on it, to spare that file for the advertised paste.) */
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

/** Coalesces clipboard-history and clipboard-offer durable writes onto one background thread so
 * `AtomicFile.finishWrite` (`fsync`) never blocks the IME main thread, keeps queued actions in submission
 * order across files (the history row before its offer reference), and coalesces bursts per target file so
 * `deleteAll` always orders after or supersedes any queued write. */
internal class ClipboardPersistence<T>(
    private val executor: Executor,
    private val write: (File, T) -> Unit,
    private val remove: (File) -> Unit = { AtomicFile(it).delete() },
    private val onError: (Throwable) -> Unit = {},
    /** Offer-reference files depend on the history snapshot queued before them; see [drain]. */
    private val isOffer: (File) -> Boolean = { it.name == ClipboardOffer.FILE },
) {
    private sealed interface Action<out T> {
        val file: File
        data class Write<T>(override val file: File, val snapshot: T) : Action<T>
        data class Delete(override val file: File) : Action<Nothing>
    }

    private val lock = Any()
    private val pending = ArrayList<Action<T>>()
    private var running = false
    /** Set by a failed history write and cleared by a successful history write or a history delete. */
    private var historyFailed = false

    fun save(file: File, snapshot: T) = enqueue(Action.Write(file, snapshot))
    fun delete(file: File) = enqueue(Action.Delete(file))

    /** Returns after every snapshot and delete queued before this call has reached its backing file. Used by tests,
     * shutdown and privacy or destructive paths, never on the ordinary copy or open path; serialization stays on [executor]. */
    fun flush() {
        synchronized(lock) {
            while (pending.isNotEmpty() || running) {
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
            // Coalesce bursts per file and put the newest action last: a pending offer delete must not end up ahead
            // of a newer history snapshot, and a delete still supersedes an earlier queued write of the same file.
            pending.removeAll { it.file == action.file }
            pending.add(action)
            start = !running
            if (start) running = true
        }
        if (start) executor.execute(::drain)
    }

    private fun drain() {
        try {
            while (true) {
                val next: Action<T>? = synchronized(lock) {
                    if (pending.isEmpty()) {
                        running = false
                        (lock as java.lang.Object).notifyAll()
                        null
                    } else pending.removeAt(0)
                }
                if (next == null) break
                // A failed history write means the offer reference it was queued with has nothing valid to point at:
                // delete the offer instead of writing it, so an old or pasted-offer file cannot be resurrected.
                val offer = isOffer(next.file)
                val skipOffer = synchronized(lock) { historyFailed && next is Action.Write && offer }
                var historyWriteFailed = false
                var historyWriteSucceeded = false
                var historyDeleted = false
                runCatching {
                    when (next) {
                        is Action.Write -> if (skipOffer) {
                            remove(next.file)
                        } else {
                            try {
                                write(next.file, next.snapshot)
                                if (!offer) historyWriteSucceeded = true
                            } catch (t: Throwable) {
                                if (!offer) historyWriteFailed = true
                                throw t
                            }
                        }
                        is Action.Delete -> {
                            remove(next.file)
                            if (!offer) historyDeleted = true
                        }
                    }
                }.onFailure(onError)
                if (historyWriteFailed || historyWriteSucceeded || historyDeleted) {
                    synchronized(lock) { historyFailed = historyWriteFailed }
                }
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
    private sealed interface DiskWrite {
        data class History(val snapshot: Snapshot) : DiskWrite
        data class Offer(val context: Context, val reference: ClipboardOfferReference) : DiskWrite
    }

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

    /** A var only so a test can swap in a stalled disk and prove the copy path never waits for it. */
    private var persistence = ClipboardPersistence<DiskWrite>(
        executor = Executors.newSingleThreadExecutor { Thread(it, "Hox clipboard history").apply { isDaemon = true } },
        write = ::writeDurable,
        onError = { HexProblems.record(ProblemArea.Storage, ProblemLevel.Error, "clipboard_history_write_failed", it) },
        isOffer = { it.name == ClipboardOffer.FILE },
    )

    /** Told after each change, so the keyboard sets its timer for the next expiry again. */
    @Volatile var changed: (() -> Unit)? = null

    /** Test seam: called on the thread that reads the history file, just before the read, so a test can prove the
     * process-start read happens off the calling thread. Null in production. */
    @Volatile internal var readHookForTest: (() -> Unit)? = null

    /** Waits for every queued clipboard history and offer write. Normal copies and keyboard opens never wait on this;
     * privacy and destructive paths, tests and shutdown do. */
    fun flush() = persistence.flush()

    /** Queues the offer reference on the history worker, after any queued history snapshot it depends on. */
    fun saveOffer(context: Context, reference: ClipboardOfferReference) {
        val app = context.applicationContext
        persistence.save(ClipboardOffer.targetFile(app), DiskWrite.Offer(app, reference))
    }

    /** Queues removal of the offer reference on the same history worker. */
    fun deleteOffer(context: Context) {
        persistence.delete(ClipboardOffer.targetFile(context))
    }

    private fun targetFile(context: Context) = File(context.applicationContext.noBackupFilesDir, FILE)
    private fun file(context: Context) = AtomicFile(targetFile(context))

    /** The chosen keep time in milliseconds, read in this one place, not in each caller; 0 means until deleted. */
    private fun lifetimeMs(context: Context): Long =
        TypingPreferences(context.applicationContext).clipboardKeep.lifetimeMs

    /** Expired items leave the file now, not when someone next looks; returns when the next one expires, if any.
     * Orphan image files are not history, so they are purged whatever the setting (a screenshot inserted with
     * history off leaves one); the items and their expiry are history's own and stay untouched while it is off. */
    @Synchronized fun purge(context: Context, now: Long = System.currentTimeMillis()): Long? {
        val historyOn = TypingPreferences(context.applicationContext).clipboardHistory
        if (!historyOn) {
            purgeImageOrphans(context, emptyList(), now)
            return null
        }
        val kept = items(context, now)
        purgeImageOrphans(context, kept, now)
        return ClipboardRules.nextExpiry(kept, now, lifetimeMs(context))
    }

    @Synchronized fun items(context: Context, now: Long = System.currentTimeMillis()): List<CopiedText> {
        val lifetime = lifetimeMs(context)
        val existing = loaded
        if (existing != null && existing.all { ClipboardRules.kept(it, now, lifetime) }) return existing
        val all = existing ?: read(context)
        val current = capImages(context, ClipboardRules.current(all, now, lifetime))
        val changed = existing == null && current != all || existing != null && current != existing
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

    /** The keep-time choice was just written (Settings › Clipboard): what is now too old goes at once, from memory,
     * from the file on disk and with the image files of dropped items; what is still kept stays. [changed] runs
     * either way, so the keyboard sets its expiry timer again. */
    @Synchronized fun keepChanged(context: Context, now: Long = System.currentTimeMillis()) {
        items(context, now)
        flush()
        changed?.invoke()
    }

    /** The primary clip changed ([announced] true), or the keyboard opened on one it may have missed (false).
     * [privateField] says the copy is attributed to a field that asked for privacy — a password field, or one that
     * asks not to be learned from — so it is never kept. The clip itself is asked for only once its description
     * allows keeping it; image bytes are copied by ClipboardImages on a worker, never on the IME main thread. */
    @Synchronized fun copied(context: Context, description: ClipDescription?, clip: () -> ClipData?,
                             privateField: Boolean, announced: Boolean = true) {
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
            privateField -> "privateField"
            else -> null
        }
        if (skipped != null) {
            copyGeneration++
            outcome(skipped, meta, at)
            ClipboardOffer.clear(context, durable = false)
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
        val uri = item.uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
        val declaredImage = mimes.firstOrNull { it.lowercase().startsWith("image/") }
        // A URI-only clip can still prove image/* through ContentResolver. When text and a non-image URI coexist,
        // the text remains the item; an explicitly declared image wins (Chrome's Copy image often carries both).
        val inspectImage = uri != null && (declaredImage != null || item.text == null)
        // The first item's own text only: coerceToText would open a content: address.
        // An image's over-long caption is left out altogether: the image is kept without hashing it.
        val text = item.text?.takeUnless { inspectImage && it.length > ClipboardRules.MAX_LENGTH }?.toString()
        // A very long text is refused before the fingerprint below hashes it: the hash covers the whole text and
        // a clip can arrive near the binder's cap. An image clip keeps its own path — its bytes, not its text,
        // identify it.
        if (!inspectImage && text != null && text.length > ClipboardRules.MAX_LENGTH) {
            outcome("too long", "$meta length=${text.length}", at)
            ClipboardOffer.clear(context, durable = false)
            withdrawOffers(context)
            return
        }
        val fingerprint = ClipboardSeen.fingerprint(mimes, text, item.uri?.toString())
        if (!ClipboardSeen.shouldRead(wasSeen, print, at, timestamped, fingerprint, announced)) {
            outcome("shouldRead=false", "$meta seen=$wasSeen", at)
            write(context)
            return
        }
        val generation = ++copyGeneration
        if (inspectImage) {
            if (!ClipboardRules.keepsImageCandidate(true, sensitive, own, privateField)) {
                outcome("image candidate skipped", meta, at)
                ClipboardOffer.clear(context, durable = false)
                write(context)
                return
            }
            print = fingerprint
            val token = ++nextImageToken
            pendingImages[token] = generation
            ClipboardOffer.clear(context, durable = false)
            outcome("image capture started", meta, at)
            write(context)
            ClipboardImages.capture(context, uri!!, declaredImage) { image, failure ->
                imageCopied(context, token, at, image, failure)
            }
            return
        }
        // The length was refused above, before any hash of it; [ClipboardRules.keeps] checks it once more.
        val textSkip = when {
            !isText -> "not text"
            text == null -> "no text"
            text?.isBlank() == true -> "blank text"
            else -> null
        }
        if (textSkip != null || !ClipboardRules.keeps(text, isText, sensitive, own, privateField)) {
            outcome(textSkip ?: "not kept", "$meta length=${text?.length ?: 0}", at)
            ClipboardOffer.clear(context, durable = false)
            withdrawOffers(context)
            return
        }
        print = fingerprint
        val keptText = text!!
        outcome("kept text", "$meta length=${keptText.length}", at)
        val copiedItem = CopiedText(keptText, at)
        update(context, ClipboardRules.add(items(context), keptText, at))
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
     * offering the older copy as the one just made. The older copies stay in history. The withdrawal is written on the
     * history worker like every ordinary copy: the skipped text itself is never queued anywhere, so waiting for the
     * disk here would only freeze the IME main thread (a password copy arrives on it). */
    private fun withdrawOffers(context: Context) {
        val before = items(context)
        val next = before.map { if (it.offerDone) it else it.copy(offerDone = true) }
        if (next != before) update(context, next) else write(context)
    }

    /** Counters Diagnostics may show: timestamps and the number of kept items, never their contents. */
    @Synchronized fun diagnosticState(context: Context): ClipboardHistoryState =
        ClipboardHistoryState(seen, items(context).count { it.offerDone }.toLong(), items(context).size)

    /** False when a new pin is refused, see [ClipboardRules.canPin]; nothing changes then. */
    @Synchronized fun pin(context: Context, id: String, on: Boolean): Boolean {
        val items = items(context)
        if (on && !ClipboardRules.canPin(items, id)) return false
        update(context, ClipboardRules.pin(items, id, on))
        return true
    }
    @Synchronized fun delete(context: Context, id: String) {
        items(context).firstOrNull { it.id == id }?.let {
            ClipboardOffer.clearIf(context, it.copiedAt, it.isImage, durable = false)
        }
        update(context, ClipboardRules.delete(items(context), id))
        flush()
    }
    @Synchronized fun clearUnpinned(context: Context) {
        pendingImages.clear()
        ClipboardOffer.clear(context, durable = false)
        update(context, ClipboardRules.clear(items(context)))
        flush()
    }
    /** The setting turned off: every item and copied image goes, from memory and from the phone. */
    @Synchronized fun deleteAll(context: Context) {
        loaded = emptyList(); seen = 0L; print = null
        pendingImages.clear()
        ClipboardOffer.clear(context, durable = false)
        ClipboardImages.deleteAll(context)
        persistence.delete(targetFile(context))
        flush()
        changed?.invoke()
    }

    private fun update(context: Context, next: List<CopiedText>) {
        val before = loaded.orEmpty()
        val current = capImages(context,
            ClipboardRules.current(next, System.currentTimeMillis(), lifetimeMs(context)))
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

    /** [items] within the total image-byte cap, measured on the copied files; evicted images' files go with them. */
    private fun capImages(context: Context, items: List<CopiedText>): List<CopiedText> =
        ClipboardRules.capImageBytes(items) { image -> ClipboardImages.file(context, image)?.length() ?: 0L }

    /** Screenshot insertions with history off and interrupted copies are unreferenced files, not history: they keep
     * exactly [ClipboardRules.ORPHAN_IMAGE_LIFETIME_MS], whatever the chosen keep time. An image a kept item refers
     * to is never touched here, and neither is one the system clipboard's current clip still points at: the
     * advertised long-press paste reads that file through ClipboardImageProvider, so purging it would break the
     * paste silently. */
    private fun purgeImageOrphans(context: Context, kept: List<CopiedText>, now: Long) {
        ClipboardImages.purgeOrphans(context, referencedImageFiles(context, kept),
            now - ClipboardRules.ORPHAN_IMAGE_LIFETIME_MS)
    }

    /** The image files the orphan purge must spare: those a kept item refers to, and those the system clipboard's
     * current clip points at through ClipboardImageProvider (a paste fallback's file). The clipboard is looked at
     * only when Hox itself put an image on it ([ClipboardImages.systemClipboardLoan]) — the only writer of such
     * URIs — so with history off, where no copy is ever read, the clipboard stays untouched unless one of its own
     * files may still be pasted. A read that is denied spares nothing extra and clears no loan; the age guard
     * still bounds the file. */
    private fun referencedImageFiles(context: Context, kept: List<CopiedText>): Set<String> {
        val referenced = kept.mapNotNullTo(HashSet()) { it.image?.file }
        val loan = ClipboardImages.systemClipboardLoan(context)
        if (loan == null) return referenced
        var read = false
        var found = false
        runCatching {
            val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return@runCatching
            read = true
            val authority = ClipboardImageProvider.authority(context)
            for (i in 0 until clip.itemCount) {
                val uri = clip.getItemAt(i).uri ?: continue
                if (uri.scheme == ContentResolver.SCHEME_CONTENT && uri.authority == authority) {
                    uri.lastPathSegment?.takeIf { ClipboardImages.validName(it) }?.let {
                        referenced += it
                        if (it == loan) found = true
                    }
                }
            }
        }
        // The clip moved on to something else: the loan is over and the file ages out as an orphan.
        if (read && !found) ClipboardImages.clearSystemClipboardLoan(context)
        return referenced
    }

    private fun read(context: Context): List<CopiedText> = runCatching {
        // A missing file is the normal first-run state, never an error.
        if (!file(context).baseFile.exists()) return emptyList()
        readHookForTest?.invoke()
        val json = JSONObject(String(file(context).readFully()))
        seen = json.optLong("seen")
        print = json.optString("print").takeIf { it.isNotEmpty() }
        val list = json.getJSONArray("items")
        var skipped = 0
        val items = List(list.length()) { i ->
            // A malformed row (a missing "at", a non-object entry) skips only itself: failing the whole read here
            // read every item as empty, and the next write saved that empty list over the file, erasing all clips.
            runCatching {
                list.getJSONObject(i).let {
                    val imageFile = it.optString("imageFile").takeIf { name -> ClipboardImages.validName(name) }
                    val imageMime = ImageInsertion.normalizeMime(it.optString("imageMime"))
                    val image = if (imageFile != null && ImageInsertion.isImageMime(imageMime))
                        CopiedImage(imageFile, imageMime!!, it.optBoolean("imagePreviewable", true), it.optBoolean("imageFromScreenshot")) else null
                    val item = CopiedText(it.optString("text"), it.getLong("at"), it.optBoolean("pinned"), image, it.optBoolean("offerDone"))
                    item.takeIf { item.isImage || item.text.isNotEmpty() }
                }
            }.onFailure { skipped++ }.getOrNull()
        }.mapNotNull { it }
        // Rows dropped for no usable identity stay silent as before; one line records the malformed ones, no clip text.
        if (skipped > 0) HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Warn,
            "clipboard_history_items_skipped count=$skipped")
        items
    }.onFailure {
        HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Error, "clipboard_history_read_failed", it)
    }.getOrDefault(emptyList())

    private fun write(context: Context) {
        persistence.save(targetFile(context), DiskWrite.History(Snapshot(seen, print, loaded.orEmpty().toList())))
    }

    private fun writeDurable(target: File, payload: DiskWrite) {
        when (payload) {
            is DiskWrite.History -> writeSnapshot(target, payload.snapshot)
            is DiskWrite.Offer -> ClipboardOffer.writeReference(target, payload.reference, payload.context)
        }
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
