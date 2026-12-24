package com.oddbitlab.hox.problems

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import com.oddbitlab.hox.BuildConfig
import com.oddbitlab.hox.R
import com.oddbitlab.hox.keyboard.ClipboardDiagnostics
import com.oddbitlab.hox.keyboard.hexClip
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechModelKind
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.activeSpeechModel
import com.oddbitlab.hox.typing.TypingPreferences

/** The shareable report. Its fixed English metadata is safe to send: versions, switch states, lengths,
 * reasons, MIME types and exception classes; no typed/dictated/clipboard text or exception messages. */
internal object ProblemReport {
    fun build(context: Context, entries: List<HexProblem> = HexProblems.entries(context)): String = buildString {
        appendLine("Hox problem report")
        appendLine("generated=${HexProblems.localTime(System.currentTimeMillis())}")
        summary(context).forEach { appendLine(it) }
        appendLine()
        appendLine("problems newestFirst=true count=${entries.size}")
        if (entries.isEmpty()) appendLine("(none)")
        entries.forEach { entry ->
            appendLine()
            appendLine("#${entry.id} ${HexProblems.localTime(entry.at)} level=${entry.level.wire} area=${entry.area.wire}")
            appendLine(entry.message)
            entry.exception?.let { appendLine("exception=$it") }
            entry.frames.forEach { appendLine("  at $it") }
        }
    }

    /** The same facts shown at the top of the page and included in the report. */
    fun summary(context: Context): List<String> {
        val typing = TypingPreferences(context)
        val speech = SpeechPreferences(context)
        val hyper = systemProperty("ro.mi.os.version.name") ?: systemProperty("ro.miui.ui.version.name")
        return listOf(
            "app=Hox ${BuildConfig.VERSION_NAME} build=${BuildConfig.VERSION_CODE} type=${BuildConfig.BUILD_TYPE}",
            "device=${Build.MANUFACTURER} ${Build.MODEL}",
            "android=${Build.VERSION.RELEASE} api=${Build.VERSION.SDK_INT} patch=${Build.VERSION.SECURITY_PATCH}" +
                (hyper?.let { " hyperOS=$it" } ?: ""),
            "defaultKeyboard=${if (ClipboardDiagnostics.defaultIme(context, fresh = true)) "yes" else "no"}",
            "speechModel=${modelInUse(context)}",
            "freeMb=${context.noBackupFilesDir.usableSpace / 1_000_000}",
            "switches clipboardHistory=${typing.clipboardHistory} clipboardKeep=${typing.clipboardKeep} offerCopied=${typing.offerCopied} " +
                "offerScreenshot=${typing.offerScreenshot} keyboardTools=${typing.keyboardTools} autocorrect=${typing.autocorrect} " +
                "swipe=${typing.swipe} fastEnglish=${speech.fastEnglish}",
        )
    }

    fun modelInUse(context: Context): String {
        val speech = SpeechPreferences(context)
        val custom = CustomModels.selected(context)
        val tiny = runCatching { context.assets.open("whisper-tiny.bin").close(); true }.getOrDefault(false)
        val active = activeSpeechModel(custom?.id, speech.fastEnglish, ModelStore.english.installed(context) != null,
            ModelStore.small.installed(context) != null, tiny)
        return when (active.kind) {
            SpeechModelKind.Custom -> "custom:${custom?.variant ?: "unknown"}"
            SpeechModelKind.Parakeet -> "parakeet"
            SpeechModelKind.WhisperSmall -> if (ModelStore.small.installed(context) != null) "whisper-small" else "whisper-small-not-downloaded"
            SpeechModelKind.WhisperTiny -> "whisper-tiny"
        }
    }

    private fun systemProperty(name: String): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, name) as? String
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** The most a clipboard or a share's text can carry safely: Android's binder limit is about 1 MB, and
     * 500 entries with their stack frames can pass it. The shared file always holds the whole report. */
    const val TEXT_LIMIT = 60_000

    /** [text] cut at a line end to [TEXT_LIMIT] characters, newest entries first, with a note when cut. */
    fun capped(text: String): String {
        if (text.length <= TEXT_LIMIT) return text
        val cut = text.lastIndexOf('\n', TEXT_LIMIT).takeIf { it > 0 } ?: TEXT_LIMIT
        return text.substring(0, cut) + "\n\n(older entries left out: share the report to send all of them)\n"
    }

    /** Facts for the page, as plain label and value pairs a person can read. The report keeps the raw lines. */
    fun readableSummary(context: Context): List<Pair<String, String>> {
        val hyper = systemProperty("ro.mi.os.version.name") ?: systemProperty("ro.miui.ui.version.name")
        return listOf(
            context.getString(R.string.problem_summary_app) to "Hox ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
            context.getString(R.string.problem_summary_phone) to "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
            context.getString(R.string.problem_summary_android) to (Build.VERSION.RELEASE + (hyper?.let { ", HyperOS $it" } ?: "")),
            context.getString(R.string.problem_summary_default_keyboard) to
                if (ClipboardDiagnostics.defaultIme(context, fresh = true)) "Hox" else context.getString(R.string.problem_summary_other_keyboard),
            context.getString(R.string.problem_summary_speech_model) to when (val used = modelInUse(context)) {
                "parakeet" -> context.getString(R.string.problem_model_faster_english)
                "whisper-small" -> context.getString(R.string.problem_model_whisper_small)
                "whisper-small-not-downloaded" -> context.getString(R.string.problem_model_whisper_small_not_downloaded)
                "whisper-tiny" -> context.getString(R.string.problem_model_whisper_tiny_builtin)
                else -> CustomModels.selected(context)?.shownName ?: used
            },
        )
    }

    /** Writes the whole report into Hox's cache and opens Android's share sheet with it as a text file and,
     * for apps that only take text, as the message itself. The person chooses where it goes. */
    fun share(context: Context, text: String = build(context)): Boolean {
        return try {
            val dir = File(context.cacheDir, "problem-reports").apply { mkdirs() }
            val file = File(dir, "hox-problems.txt")
            file.writeText(text)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.problems", file)
            val subject = context.getString(R.string.problem_report_subject)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_TEXT, capped(text))
                .putExtra(Intent.EXTRA_SUBJECT, subject)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // The grant travels with the clip, so every app picked in the share sheet can open the file.
            send.clipData = ClipData.newUri(context.contentResolver, subject, uri)
            val chooser = Intent.createChooser(send, context.getString(R.string.problem_report_share))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(chooser)
            true
        } catch (t: Throwable) {
            HexProblems.record(context, ProblemArea.Settings, ProblemLevel.Error, "problem_report_share_failed", t)
            false
        }
    }

    fun copy(context: Context, text: String = build(context)): Boolean = try {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (clipboard == null) false else {
            clipboard.setPrimaryClip(hexClip(context.getString(R.string.problem_report_subject), capped(text)))
            true
        }
    } catch (t: Throwable) {
        HexProblems.record(context, ProblemArea.Settings, ProblemLevel.Error, "problem_report_copy_failed", t)
        false
    }
}
