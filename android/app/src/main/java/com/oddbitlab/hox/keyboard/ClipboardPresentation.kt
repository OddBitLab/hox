package com.oddbitlab.hox.keyboard

/** The Clipboard page's display filters. They only choose among items already in history; nothing is stored. */
internal enum class ClipboardFilter { All, Text, Images, Pinned }

/** A clipboard item's age in the small units the panel shows. */
internal sealed interface ClipboardAge {
    data object Now : ClipboardAge
    data class Minutes(val count: Int) : ClipboardAge
    data class Hours(val count: Int) : ClipboardAge
    data object Yesterday : ClipboardAge
    data class Days(val count: Int) : ClipboardAge
}

/** Pure presentation rules for the Clipboard page, kept separate so Robolectric and JVM tests need no views. */
internal object ClipboardPresentation {
    /** Items matching [filter]. */
    fun filter(items: List<CopiedText>, filter: ClipboardFilter): List<CopiedText> = items.filter { item ->
        when (filter) {
            ClipboardFilter.All -> true
            ClipboardFilter.Text -> !item.isImage
            ClipboardFilter.Images -> item.isImage
            ClipboardFilter.Pinned -> item.pinned
        }
    }

    /** [copiedAt] relative to [now]. Null for no usable timestamp; future or very recent copies read as now. */
    fun age(copiedAt: Long, now: Long): ClipboardAge? {
        if (copiedAt <= 0L || now <= 0L) return null
        val elapsed = now - copiedAt
        if (elapsed < 60_000L) return ClipboardAge.Now
        val minutes = elapsed / 60_000L
        if (minutes < 60) return ClipboardAge.Minutes(minutes.toInt())
        val hours = elapsed / (60 * 60_000L)
        if (hours < 24) return ClipboardAge.Hours(hours.toInt())
        if (hours < 48) return ClipboardAge.Yesterday
        return ClipboardAge.Days((elapsed / (24 * 60 * 60_000L)).toInt().coerceAtLeast(2))
    }
}
