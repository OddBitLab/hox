package com.oddbitlab.hox.keyboard

/** The one rule deciding which clipboard or screenshot offer owns the strip. It is pure: callers normalize the
 * active copied item and newest screenshot into candidates, and Android types never affect the decision. */
internal enum class StripOfferKind { TextCopy, ImageCopy, Screenshot }

internal data class StripOfferCandidate(
    val kind: StripOfferKind,
    /** A privacy-safe stable identity inside the keyboard process: copy timestamp or screenshot id. */
    val key: String,
    val createdAt: Long,
    /** Tapped, dismissed or otherwise completed. Tracked for this item alone. */
    val done: Boolean,
    val displayable: Boolean = true,
)

internal object StripOfferRule {
    const val FRESH_MS = 3 * 60 * 1000L

    fun fresh(createdAt: Long, now: Long) = now - createdAt in 0 until FRESH_MS
    fun typedAfter(createdAt: Long, lastEditAt: Long) = lastEditAt > createdAt

    /** The newest eligible item wins. The clipboard side is already the singular latest copy: copying anything newer
     * replaces it rather than letting an older text or image come back. Copies and screenshots share freshness,
     * completion, displayability and the password-field gate; only their feature switches differ. A copied item wins
     * an exact tie because its wall-clock timestamp is millisecond precision while MediaStore timestamps can be coarser. */
    fun choose(copy: StripOfferCandidate?, screenshot: StripOfferCandidate?,
               now: Long, secure: Boolean, copiesEnabled: Boolean, screenshotsEnabled: Boolean,
               allowCopyInSecure: Boolean = false):
        StripOfferCandidate? {
        if (secure && !allowCopyInSecure) return null
        val candidates = buildList {
            if (copiesEnabled) copy?.takeIf { !secure || it.kind == StripOfferKind.TextCopy }?.let(::add)
            if (screenshotsEnabled && !secure) screenshot?.let(::add)
        }
        return candidates.filter { candidate ->
            candidate.displayable && !candidate.done && fresh(candidate.createdAt, now)
        }.maxWithOrNull(compareBy<StripOfferCandidate> { it.createdAt }.thenBy {
            if (it.kind == StripOfferKind.Screenshot) 0 else 1
        })
    }
}
