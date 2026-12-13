package com.oddbitlab.hox.keyboard

/** Whether an editor accepts an image, and how image MIME types are compared. Android's content-insertion
 * contract uses MIME patterns: `image/png` exact, `image/*` for every image, and `*/*` for everything. */
internal object ImageInsertion {
    /** A lowercase MIME type without parameters (`image/png; charset=x` reads as `image/png`), or null when it
     * is blank or a wildcard rather than a type bytes can have. */
    fun normalizeMime(mime: String?): String? {
        val type = mime?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = type.split('/')
        if (parts.size != 2 || parts[0].isEmpty() || parts[1].isEmpty() || parts[1] == "*") return null
        return type
    }

    fun isImageMime(mime: String?) = normalizeMime(mime)?.startsWith("image/") == true

    /** Whether [types], the editor's accepted content MIME types, accepts [mime]. */
    fun accepts(types: Array<String>?, mime: String): Boolean {
        val actual = normalizeMime(mime) ?: return false
        return types.orEmpty().any { matches(it, actual) }
    }

    /** Whether the editor accepts images at all, before a screenshot's own type is known. */
    fun acceptsAnyImage(types: Array<String>?) = types.orEmpty().any {
        val type = it.substringBefore(';').trim().lowercase()
        type == "*/*" || type == "image/*" || type.startsWith("image/")
    }

    private fun matches(accepted: String, actual: String): Boolean {
        val pattern = accepted.substringBefore(';').trim().lowercase()
        if (pattern == "*/*" || pattern == actual) return true
        return pattern.endsWith("/*") && actual.startsWith(pattern.dropLast(1))
    }

    /** A safe extension for a copied image, so FileProvider answers its type as well as commitContent does. */
    fun extension(mime: String) = when (normalizeMime(mime)?.substringAfter('/')) {
        "png" -> "png"
        "jpeg", "jpg" -> "jpg"
        "webp" -> "webp"
        "gif" -> "gif"
        "heic" -> "heic"
        "heif" -> "heif"
        "avif" -> "avif"
        "bmp" -> "bmp"
        else -> "image"
    }
}
