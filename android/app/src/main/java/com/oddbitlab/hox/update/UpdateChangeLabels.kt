package com.oddbitlab.hox.update

import android.content.Context
import com.oddbitlab.hox.R

internal object UpdateChangeLabels {
    fun label(context: Context, wire: String): String = when (wire) {
        ChangeKind.New.wire -> context.getString(R.string.changelog_new)
        ChangeKind.Better.wire -> context.getString(R.string.changelog_better)
        ChangeKind.Fixed.wire -> context.getString(R.string.changelog_fixed)
        ChangeKind.Changed.wire -> context.getString(R.string.changelog_changed)
        ChangeKind.Worse.wire -> context.getString(R.string.changelog_worse)
        else -> wire
    }
}
