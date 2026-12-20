package com.oddbitlab.hox.problems

import android.content.Context

/** Hox's feedback route: the user-controlled problem-report share sheet, the same one Problems &
 * diagnostics offers. No code that posts a report to a server exists. */
internal object HoxFeedback {
    const val POSTS_UPSTREAM = false

    fun open(context: Context): Boolean = ProblemReport.share(context)
}
