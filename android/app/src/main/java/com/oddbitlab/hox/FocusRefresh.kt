package com.oddbitlab.hox

/** A focus gain this soon after the onResume refresh belongs to the same cold open, not to a return from another screen. */
internal const val FOCUS_REFRESH_SKIP_MS = 500L

/** Whether a focus gain at [focusAt] should skip its refresh because an onResume refresh already ran at
 * [resumeRefreshAt] less than [FOCUS_REFRESH_SKIP_MS] earlier. A missing or later resume timestamp, or an active
 * [enabling] flow returning from Android's keyboard list, always refreshes. */
internal fun skipFocusRefresh(resumeRefreshAt: Long?, focusAt: Long, enabling: Boolean = false): Boolean =
    !enabling && resumeRefreshAt != null && focusAt >= resumeRefreshAt && focusAt - resumeRefreshAt < FOCUS_REFRESH_SKIP_MS

/** Tracks when onResume last refreshed so a cold open refreshes only once. Losing focus or pausing clears the mark
 * so a quick return from a dialog (like the input-method picker) or Settings always refreshes. */
internal class FocusRefreshGate {
    private var resumeRefreshedAt: Long? = null

    fun onResume(now: Long) {
        resumeRefreshedAt = now
    }

    fun onPause() {
        resumeRefreshedAt = null
    }

    fun onFocusLost() {
        resumeRefreshedAt = null
    }

    /** Consumes the pending resume mark and returns true when this focus gain should refresh. */
    fun shouldRefreshOnFocus(now: Long, enabling: Boolean = false): Boolean {
        val resumeAt = resumeRefreshedAt
        resumeRefreshedAt = null
        return !skipFocusRefresh(resumeAt, now, enabling)
    }
}
