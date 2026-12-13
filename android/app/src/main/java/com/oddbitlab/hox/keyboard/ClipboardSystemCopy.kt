package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

/** Copies a kept history item back to Android's clipboard. Hox marks its own clip so the history listener
 * does not treat the paste fallback as a fresh copy and add it again. */
internal object ClipboardSystemCopy {
    fun copy(context: Context, item: CopiedText): Boolean {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
        val clip = item.image?.let { image ->
            val file = ClipboardImages.file(context, image) ?: return false
            val uri = ClipboardImageProvider.uri(context, file)
            val description = ClipDescription("Hox clipboard image", arrayOf(image.mimeType)).apply {
                extras = PersistableBundle().apply { putBoolean(ClipboardRules.OWN, true) }
            }
            ClipData(description, ClipData.Item(uri))
        } ?: hexClip("Hox clipboard", item.text)
        return runCatching { clipboard.setPrimaryClip(clip); true }.getOrDefault(false)
    }
}
