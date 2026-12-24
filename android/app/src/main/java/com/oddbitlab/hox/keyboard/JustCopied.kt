package com.oddbitlab.hox.keyboard

/** Display helpers for a kept clipboard item's one-time chip. Freshness, ordering, completion, typing and field
 * gates are decided by [StripOfferRule], the single owner for copied text, copied images and screenshots. */
internal object JustCopied {
    /** The chip's words: the text's first line that isn't blank, trimmed, with an "…" when more lines follow it. */
    fun label(text: String): String {
        val lines = ClipboardRules.preview(text)
        val first = lines.substringBefore('\n')
        return if (first.length < lines.length) "$first…" else first
    }

    /** Whether [label] is a phone number or another number: cut short, it says nothing, so its chip may be wider. */
    fun number(label: String) = label.any(Char::isDigit) &&
        label.all { it.isDigit() || it.isWhitespace() || it in "+-()./*#" }

    /** Whether the chip can show something. A text never hides suggestions behind an empty label; an image never
     * hides them when its bytes cannot decode or its private file is missing. */
    fun displayable(item: CopiedText, imageExists: (CopiedImage) -> Boolean): Boolean {
        val image = item.image ?: return label(item.text).isNotEmpty()
        return image.previewable && imageExists(image)
    }
}
