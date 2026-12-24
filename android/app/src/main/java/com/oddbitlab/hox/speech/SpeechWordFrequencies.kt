package com.oddbitlab.hox.speech

import android.content.Context
import android.content.res.AssetManager
import com.oddbitlab.hox.typing.TypingModel
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** English and French word frequencies for sound-alike vocabulary matching. The typing models are memory-mapped
 * only on this object's daemon thread. A lookup during dictation therefore either finds a model already warm or
 * returns null for the conservative fallback; it never extracts, opens or waits for one itself. */
internal object SpeechWordFrequencies {
    private val languages = setOf("en", "fr")
    private val installed = AtomicBoolean(false)
    private val frequencies = ConcurrentHashMap<String, WordFrequency>()
    private val queued = ConcurrentHashMap.newKeySet<String>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    // Normal priority: it holds a typing model's lock while opening it, and the keyboard may be waiting for it.
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Hox speech frequencies").apply { isDaemon = true }
    }

    private class Source(val assets: AssetManager, val extractRoot: File)
    @Volatile private var source: Source? = null

    /** Installs the process-wide provider once and starts warming both supported languages. Safe to call again
     * from another keyboard or dictation entry point; the application context is the only thing retained. */
    fun install(context: Context) {
        val app = context.applicationContext
        source = Source(app.assets, app.noBackupFilesDir)
        if (installed.compareAndSet(false, true)) VocabularySoundMatch.frequencyProvider = ::frequency
        warm("en")
        warm("fr")
    }

    /** Registers a typing model another part of the app has already loaded, so no second open is ever needed. */
    fun loaded(language: String, model: TypingModel) {
        val normalized = normalize(language) ?: return
        frequencies.putIfAbsent(normalized, TypingModelWordFrequency(model))
    }

    /** The frequency lookup wired into [VocabularySoundMatch]. It is deliberately cheap: a cold language is only
     * queued for the background warm-up and this dictation keeps the null-provider fallback. */
    internal fun frequency(language: String): WordFrequency? {
        val normalized = normalize(language) ?: return null
        frequencies[normalized]?.let { return it }
        warm(normalized)
        return null
    }

    private fun normalize(language: String) =
        language.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT).takeIf { it in languages }

    private fun warm(language: String) {
        if (frequencies.containsKey(language) || failed.contains(language) || !queued.add(language)) return
        try {
            worker.execute {
                try {
                    val source = source ?: return@execute
                    if (!TypingModel.hasPack(source.assets, language) || TypingModel.hasFailedExtraction(language)) {
                        failed += language
                        return@execute
                    }
                    frequencies[language] = TypingModelWordFrequency(
                        TypingModel.sharedAsset(source.assets, language, source.extractRoot))
                } catch (_: Exception) {
                    failed += language
                } finally {
                    queued.remove(language)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            queued.remove(language)
            failed += language
        }
    }

    internal fun resetForTest() {
        frequencies.clear()
        queued.clear()
        failed.clear()
        source = null
        VocabularySoundMatch.frequencyProvider = null
        installed.set(false)
    }
}
