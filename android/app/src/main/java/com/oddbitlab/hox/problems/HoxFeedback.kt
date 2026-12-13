package com.oddbitlab.hox.problems

import android.content.Context

/** Hox's feedback route. Upstream Hox's posting form remains in the codebase for provenance, but Hox never
 * sends the person's report there: the only reachable action is the user-controlled problem-report share sheet. */
internal object HoxFeedback {
    const val POSTS_UPSTREAM = false

    fun open(context: Context): Boolean = ProblemReport.share(context)
}
