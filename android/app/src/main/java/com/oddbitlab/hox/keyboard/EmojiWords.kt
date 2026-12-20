package com.oddbitlab.hox.keyboard

import android.content.res.AssetManager
import android.graphics.Paint
import java.io.IOException
import java.util.concurrent.Executor
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.EmojiKeywords

/** The bundled emoji words, read once and lazily, off the typing path: the English list and the French
 * one, each answering only its own typing language. The keyboard holds one; it opens the assets only
 * after Labs › Keyboard › Emoji suggestions is on, and a failed read behaves as no matches forever
 * instead of retrying on every key. */
internal class EmojiWords(private val assets: AssetManager, private val background: Executor) {
    @Volatile private var english: EmojiKeywords? = null
    @Volatile private var french: EmojiKeywords? = null
    /** Whether a read was started; a failed read stays requested and is never retried. */
    @Volatile var requested = false
        private set

    /** [word]'s emoji for a typing model in [language] when the list is in memory, else null. */
    fun match(word: String, language: String): String? =
        when (language) {
            Spoken.English.layoutCode -> english
            Spoken.French.layoutCode -> french
            else -> null
        }?.match(word, language)

    /** Reads both assets on [background], then calls [ready] there. Only the first call reads them,
     * whether that read succeeds or fails. */
    fun load(ready: () -> Unit) {
        synchronized(this) {
            if (requested) return
            requested = true
        }
        background.execute {
            // Only what this platform can draw: minSdk 31 stops at Emoji 13.1, so a newer
            // asset entry would otherwise be offered as tofu in the plain TextView strip.
            val paint = Paint()
            english = read(EmojiKeywords.ASSET, paint, Spoken.English.layoutCode)
            french = read(EmojiKeywords.ASSET_FR, paint, Spoken.French.layoutCode)
            ready()
        }
    }

    private fun read(asset: String, paint: Paint, language: String): EmojiKeywords? = try {
        assets.open(asset).bufferedReader(Charsets.UTF_8).use {
            EmojiKeywords.parse(it.lineSequence(), language) { emoji -> paint.hasGlyph(emoji) }
        }
    } catch (_: IOException) {
        null
    }
}
