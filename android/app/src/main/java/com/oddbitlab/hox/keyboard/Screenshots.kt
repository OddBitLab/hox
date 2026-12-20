package com.oddbitlab.hox.keyboard

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.provider.MediaStore

/** Rules for Settings > Keyboard > Offer my last screenshot, independent of Android so they are unit-tested. */
@SuppressLint("InlinedApi") // Every use is gated by Build.VERSION.SDK_INT; the constants inline safely below their API.
internal object ScreenshotRules {
    enum class Access { None, Partial, Full }

    fun permissionFor(sdk: Int) = if (sdk >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    /** The permissions one grant request asks for: on Android 14 the selected-photos permission goes with the
     * images one, so the system can offer "Select photos" again instead of answering a lone images request
     * silently after a partial grant. */
    fun permissionsFor(sdk: Int): Array<String> =
        if (sdk >= 34) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        else arrayOf(permissionFor(sdk))

    /** Android 14's selected-photos grant is partial access; Android 13's media grant and the legacy storage grant are full. */
    fun access(sdk: Int, images: Boolean, visualSelected: Boolean, external: Boolean): Access = when {
        sdk >= 34 && images -> Access.Full
        sdk >= 34 && visualSelected -> Access.Partial
        sdk == 33 && images -> Access.Full
        sdk < 33 && external -> Access.Full
        else -> Access.None
    }

    fun granted(access: Access) = access != Access.None

    /** A refused grant request that Android will not ask again ([canAskAgain] is the system's rationale answer
     * per permission): the button would do nothing forever, so Hox's own settings page opens instead, as the
     * microphone's does. */
    fun refusedForGood(results: Map<String, Boolean>, canAskAgain: (String) -> Boolean): Boolean =
        results.isNotEmpty() && results.all { !it.value } && results.keys.all { !canAskAgain(it) }

    /** The first gate that prevents even querying, or null. Image support is not a gate: fields without it
     * still get the offer and its tap copies the image to the system clipboard. */
    fun gate(enabled: Boolean, secure: Boolean, access: Access): String? = when {
        !enabled -> "setting off"
        secure -> "secure field"
        !granted(access) -> "permission missing"
        else -> null
    }

    /** The first query or candidate rejection, or null when the screenshot may be offered. */
    fun resultReason(error: String?, rows: Int, hasNewest: Boolean, fresh: Boolean, alreadyOffered: Boolean,
                     pending: Boolean = false): String? = when {
        error != null -> error
        !hasNewest -> if (rows == 0) "no rows" else if (pending) "pending" else "no usable newest"
        !fresh -> "not fresh"
        alreadyOffered -> "already offered"
        else -> null
    }
}

/** One screenshot row in MediaStore. [takenAt] is milliseconds; [pending] is MediaStore's IS_PENDING state. */
internal data class Screenshot(val id: Long, val uri: Uri, val mimeType: String, val takenAt: Long,
                               val pending: Boolean = false)

/** A screenshot MediaStore query's privacy-safe outcome: its row count, newest usable row and exception class. */
internal data class ScreenshotLookup(val screenshot: Screenshot?, val rows: Int, val error: String?,
                                     val newestTakenAt: Long = 0L, val pending: List<Screenshot> = emptyList(),
                                     val pendingBlocks: Boolean = false)

/** The rows a collection scan found. [screenshots] are complete rows, oldest first; [pending] rows are metadata only
 * and are never opened until IS_PENDING clears. */
internal data class ScreenshotScan(val screenshots: List<Screenshot>, val pending: List<Screenshot>, val rows: Int,
                                   val error: String?, val newestTakenAt: Long = 0L)

/** Timing for screenshot lookups. A burst settles after [settleMs], but never waits longer than
 * [maxSettleMs] from its first change; after that bounded follow-up looks cover rows HyperOS publishes late.
 * The times are pure values so tests can drive them with a fake clock. */
internal object ScreenshotTiming {
    const val SETTLE_MS = 400L
    const val MAX_SETTLE_MS = 1_200L
    /** The longest a phone takes to publish a screenshot's row after taking it. */
    const val MAX_PUBLISH_MS = 60_000L
    val FOLLOW_UP_MS = longArrayOf(1_200L, 3_200L, 8_200L)

    fun firstDelay(firstChangeAt: Long, lastChangeAt: Long, now: Long,
                   settleMs: Long = SETTLE_MS, maxSettleMs: Long = MAX_SETTLE_MS): Long {
        val due = minOf(lastChangeAt + settleMs, firstChangeAt + maxSettleMs)
        return (due - now).coerceAtLeast(0)
    }

    /** When a screenshot was taken, in ms. DATE_ADDED has whole seconds only, so something typed in that same second
     * could look newer than the shot: DATE_TAKEN is exact, but it comes from the image's own clock fields and can be
     * hours off (a missing time zone), so it counts only close to the row's own second. Without it the second's end. */
    fun takenAt(addedSeconds: Long, dateTaken: Long): Long {
        val added = addedSeconds * 1000
        return if (dateTaken in added - MAX_PUBLISH_MS..added + 999) dateTaken else added + 999
    }

    fun followUpDelays(firstChangeAt: Long, now: Long, offsets: LongArray = FOLLOW_UP_MS): List<Long> =
        offsets.map { (firstChangeAt + it - now).coerceAtLeast(0) }
}

/** MediaStore change notifications settled into bounded lookup series. Each burst queries once when settled
 * (capped), then at the bounded follow-up times. A new burst replaces only its own unfinished series;
 * unregistering cancels every look, so a hidden keyboard never queries later. */
internal class ScreenshotChangeObserver(private val handler: Handler, private val settleMs: Long,
                                        private val active: () -> Boolean, private val query: () -> Unit,
                                        private val now: () -> Long = { System.currentTimeMillis() }) :
    ContentObserver(handler) {
    private var firstChangeAt = 0L
    private var lastChangeAt = 0L
    private val first = Runnable { runFirst() }
    private val followUp = Runnable { if (active()) query() }

    override fun onChange(selfChange: Boolean) {
        val at = now()
        if (firstChangeAt == 0L) firstChangeAt = at
        lastChangeAt = at
        handler.removeCallbacks(first)
        handler.removeCallbacks(followUp)
        handler.postDelayed(first, ScreenshotTiming.firstDelay(firstChangeAt, lastChangeAt, at, settleMs,
            ScreenshotTiming.MAX_SETTLE_MS))
    }

    private fun runFirst() {
        val anchor = firstChangeAt
        firstChangeAt = 0L
        if (!active()) return
        query()
        for (delay in ScreenshotTiming.followUpDelays(anchor, now())) handler.postDelayed(followUp, delay)
    }

    fun cancel() {
        firstChangeAt = 0L
        handler.removeCallbacks(first)
        handler.removeCallbacks(followUp)
    }
}

/** A pending MediaStore row gets one fallback retry. If it is still unfinished after that, the normal MediaStore
 * finalization notification is the only further trigger; there is no polling loop. */
internal class ScreenshotRetryOnce {
    private val retried = HashSet<Long>()

    fun firstTime(ids: Collection<Long>): List<Long> {
        val fresh = ids.distinct().filter { it !in retried }
        retried += fresh
        return fresh
    }

    fun clear() = retried.clear()
}


/** The bounded, persisted screenshot-collection state. It stores only a seconds watermark and numeric MediaStore ids,
 * never paths or names; the ids make the opening look-back safe after a restart, including for rows the person deleted. */
@SuppressLint("UseKtx") // This class intentionally uses the same explicit editor style as the surrounding keyboard code.
internal class ScreenshotCollectionStore(private val prefs: android.content.SharedPreferences) {
    companion object {
        const val LOOKBACK_MS = 5 * 60 * 1000L
        const val IDS = "handled_ids"
        const val OFFERED_IDS = "offered_ids"
        const val IDS_LIMIT = 300
    }

    fun sinceSeconds(now: Long, initialSeconds: Long, lifetimeFloorSeconds: Long): Long {
        val watermark = prefs.getLong("collected_up_to", -1L)
        val base = if (watermark >= 0) watermark - LOOKBACK_MS / 1000 else initialSeconds
        return maxOf(lifetimeFloorSeconds, base)
    }

    fun handled(): Set<Long> = prefs.getString(IDS, null).orEmpty().split(',')
        .mapNotNull { it.toLongOrNull() }.toSet()

    fun markHandled(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val kept = (handled() + ids).toList().takeLast(IDS_LIMIT)
        prefs.edit().putString(IDS, kept.joinToString(",")).apply()
    }

    fun offered(): Set<Long> = prefs.getString(OFFERED_IDS, null).orEmpty().split(',')
        .mapNotNull { it.toLongOrNull() }.toSet()

    fun markOffered(id: Long) {
        val kept = (offered() + id).toList().takeLast(IDS_LIMIT)
        prefs.edit().putString(OFFERED_IDS, kept.joinToString(",")).apply()
    }

    fun advanceWatermark(seconds: Long) {
        if (seconds > prefs.getLong("collected_up_to", -1L)) prefs.edit().putLong("collected_up_to", seconds).apply()
    }
}

/** MediaStore access for the screenshot offer. Querying is always callers' worker-thread choice, never the IME main thread. */
@SuppressLint("InlinedApi") // Permission constants are read only behind Build.VERSION.SDK_INT gates.
internal object Screenshots {
    fun access(context: Context): ScreenshotRules.Access {
        val sdk = Build.VERSION.SDK_INT
        fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        return ScreenshotRules.access(sdk,
            images = sdk >= 33 && has(Manifest.permission.READ_MEDIA_IMAGES),
            visualSelected = sdk >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
            external = sdk < 33 && has(Manifest.permission.READ_EXTERNAL_STORAGE))
    }

    /** The newest complete screenshot under a Screenshots relative path taken since `now - FRESH_MS`, or null. */
    fun newest(context: Context, now: Long): Screenshot? = inspect(context, now).screenshot

    /** Every complete screenshot added at or after [sinceSeconds], oldest first, at most [limit]. Pending rows are
     * returned separately as metadata: their bytes must not be opened until MediaStore marks them complete. */
    fun since(context: Context, sinceSeconds: Long, limit: Int = ClipboardRules.RECENT_IMAGES): ScreenshotScan =
        scan(context, sinceSeconds, limit)

    /** [newest], plus the row count and failure class Diagnostics needs. No path or URI enters the result's error.
     * A pending row newer than the newest complete row suppresses that older row for the strip: the person just took
     * a screenshot, so offering the previous one for a moment would paste the wrong image. */
    fun inspect(context: Context, now: Long): ScreenshotLookup {
        val scan = scan(context, (now - StripOfferRule.FRESH_MS) / 1000, ClipboardRules.RECENT_IMAGES)
        val complete = scan.screenshots.lastOrNull()
        val newerPending = scan.pending.isNotEmpty() &&
            (complete == null || scan.pending.any { it.takenAt >= complete.takenAt })
        return ScreenshotLookup(if (newerPending) null else complete, scan.rows, scan.error, scan.newestTakenAt,
            scan.pending, pendingBlocks = newerPending)
    }

    private fun scan(context: Context, sinceSeconds: Long, limit: Int): ScreenshotScan {
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.IS_PENDING, MediaStore.Images.Media.DATE_TAKEN)
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.DATE_ADDED} >= ?"
        val args = arrayOf("%Screenshots%", sinceSeconds.toString())
        val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"
        var rows = 0
        var newestTakenAt = 0L
        return try {
            val cursor = context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection, args, sort)
                ?: return ScreenshotScan(emptyList(), emptyList(), 0, "null cursor")
            cursor.use {
                rows = it.count
                val idColumn = it.getColumnIndex(MediaStore.Images.Media._ID)
                val dateColumn = it.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val mimeColumn = it.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                val pathColumn = it.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                val pendingColumn = it.getColumnIndex(MediaStore.Images.Media.IS_PENDING)
                val takenColumn = it.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                if (idColumn < 0 || dateColumn < 0 || mimeColumn < 0 || pathColumn < 0) {
                    ScreenshotScan(emptyList(), emptyList(), rows, "missing columns")
                } else {
                    val found = ArrayList<Screenshot>()
                    val pendingRows = ArrayList<Screenshot>()
                    var firstRow = true
                    while (it.moveToNext()) {
                        val taken = ScreenshotTiming.takenAt(it.getLong(dateColumn),
                            if (takenColumn >= 0 && !it.isNull(takenColumn)) it.getLong(takenColumn) else 0L)
                            .coerceAtMost(System.currentTimeMillis())
                        if (firstRow) { newestTakenAt = taken; firstRow = false }
                        val mime = ImageInsertion.normalizeMime(it.getString(mimeColumn)) ?: "image/jpeg"
                        val path = it.getString(pathColumn).orEmpty()
                        if (!path.contains("Screenshots") || !ImageInsertion.isImageMime(mime)) continue
                        val id = it.getLong(idColumn)
                        val pending = pendingColumn >= 0 && !it.isNull(pendingColumn) && it.getInt(pendingColumn) == 1
                        val shot = Screenshot(id, ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
                            mime, taken, pending)
                        if (pending) pendingRows += shot
                        else if (found.size < limit) found += shot
                    }
                    ScreenshotScan(found.reversed(), pendingRows, rows, null, newestTakenAt)
                }
            }
        } catch (e: Exception) {
            ScreenshotScan(emptyList(), emptyList(), rows, e.javaClass.simpleName, newestTakenAt)
        }
    }
}
