package com.oddbitlab.hox.update

import android.content.Context
import com.oddbitlab.hox.diagnostics.wavSamples
import com.oddbitlab.hox.speech.CustomGgufInfo
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.HttpsLinkHttp
import com.oddbitlab.hox.speech.ImportResult
import com.oddbitlab.hox.speech.LinkDownloadResult
import com.oddbitlab.hox.speech.ModelLink
import com.oddbitlab.hox.speech.ModelLinkDownload
import com.oddbitlab.hox.speech.ModelLinks
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.SpeechModel
import java.io.File
import java.net.URI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A Mox update download. Verification and the one bundled-clip trial happen before the new file can become active. */
internal object ModelUpdateJob {
    const val EXPECTED_TEXT = "And so my fellow Americans ask not what your country can do for you ask what you can do for your country"
    const val WER_LIMIT = 0.35
    const val TIME_BUDGET_MS = 45_000L

    sealed interface State {
        data object Idle : State
        data class Downloading(val done: Long, val total: Long) : State
        data object Validating : State
        data class Done(val modelId: String) : State
        data class ValidationFailed(val part: File, val info: CustomGgufInfo, val size: Long, val sha256: String, val displayName: String) : State
        data object Failed : State
        data object Cancelled : State
    }

    private val mutableState = MutableStateFlow<State>(State.Idle)
    val state = mutableState.asStateFlow()
    private var worker: Thread? = null
    @Volatile private var cancelled = false

    @Synchronized fun start(context: Context, offer: UpdateCenter.ModelOffer) {
        if (worker != null || offer.needsAppUpdate) return
        val app = context.applicationContext
        cancelled = false
        mutableState.value = State.Downloading(0, offer.variant.size)
        worker = Thread({
            runDownload(app, offer)
        }, "Hox model update download")
        worker?.start()
    }

    private fun runDownload(app: Context, offer: UpdateCenter.ModelOffer) {
        val variant = offer.variant
        val link = ModelLink(variant.url, variant.url, drive = false)
        val downloader = ModelLinkDownload(HttpsLinkHttp) { uri ->
            ModelLinks.safe(uri) && uri.host != null && allowedRedirectHost(uri.host)
        }
        when (val result = downloader.download(app, link,
            progress = { done, total -> mutableState.value = State.Downloading(done, total ?: variant.size) },
            cancelled = { cancelled })) {
            is LinkDownloadResult.Downloaded -> {
                if (result.size != variant.size || !result.sha256.equals(variant.sha256, ignoreCase = true)) {
                    result.part.delete()
                    mutableState.value = State.Failed
                    finishWorker()
                    return
                }
                mutableState.value = State.Validating
                if (trialPasses(app, result.part)) {
                    val previous = CustomModels.selected(app)?.id
                    when (val installed = CustomModels.install(app, result.part, result.info, Mox.DISPLAY_NAME,
                        result.size, result.sha256, select = true)) {
                        is ImportResult.Imported -> {
                            UpdateCenter.recordMoxInstalled(app, offer.model.version, previous)
                            mutableState.value = State.Done(installed.model.id)
                        }
                        else -> {
                            result.part.delete()
                            mutableState.value = State.Failed
                        }
                    }
                } else {
                    mutableState.value = State.ValidationFailed(result.part, result.info, result.size, result.sha256,
                        Mox.DISPLAY_NAME)
                }
            }
            is LinkDownloadResult.Problem -> mutableState.value = State.Failed
            LinkDownloadResult.Cancelled -> mutableState.value = State.Cancelled
        }
        finishWorker()
    }

    /** The validation contract, kept pure enough to test without native code. */
    internal fun trialOutcome(text: String?, wallMs: Long): Boolean =
        text != null && wallMs in 1..TIME_BUDGET_MS && wordErrorRate(EXPECTED_TEXT, text) < WER_LIMIT

    private fun trialPasses(app: Context, file: File): Boolean {
        val pcm = runCatching { app.assets.open("update-test.wav").use { wavSamples(it.readBytes()) } }.getOrNull() ?: return false
        val trial = SpeechModel.tryCustomFile(app, file, pcm)
        return trialOutcome(trial.text, trial.wallMs)
    }

    /** The person's explicit choice to keep a file that failed validation, without switching to it. */
    @Synchronized fun keepFailedFile(context: Context) {
        val failed = mutableState.value as? State.ValidationFailed ?: return
        when (CustomModels.install(context.applicationContext, failed.part, failed.info, failed.displayName,
            failed.size, failed.sha256, select = false)) {
            is ImportResult.Imported -> mutableState.value = State.Idle
            else -> mutableState.value = State.Failed
        }
    }

    @Synchronized fun discardFailedFile() {
        (mutableState.value as? State.ValidationFailed)?.part?.delete()
        mutableState.value = State.Idle
    }

    @Synchronized fun cancel() {
        if (mutableState.value is State.Downloading) cancelled = true
    }

    @Synchronized private fun finishWorker() {
        worker = null
    }

    @Synchronized fun resetForTest() {
        cancelled = false
        worker = null
        mutableState.value = State.Idle
    }
}
