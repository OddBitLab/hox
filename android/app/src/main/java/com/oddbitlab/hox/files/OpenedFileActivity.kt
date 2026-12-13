package com.oddbitlab.hox.files

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import kotlin.concurrent.thread
import com.oddbitlab.hox.HexTheme
import com.oddbitlab.hox.MainActivity
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.ImportedModel
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.words.WordsModel
import com.oddbitlab.hox.words.WordsSheet

/** The one exported file handler. It keeps the granted content address in this same activity for both file kinds:
 * forwarding a VIEW grant to another activity can lose the permission on some providers. */
class OpenedFileActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val opened = ViewModelProvider(this)[OpenedFileModel::class.java]
        val words = ViewModelProvider(this)[WordsModel::class.java]
        opened.open(applicationContext, source(intent))
        setContent {
            HexTheme {
                val job by ModelImportJob.state.collectAsState()
                val probeState = opened.state
                if (probeState is OpenedFileModel.State.Words) {
                    LaunchedEffect(Unit) { words.open(applicationContext, opened.uri) }
                    WordsSheet(words, done = ::finish)
                } else {
                    ModelOpenSheet(
                        modelPageState(probeState, job, opened.jobId, opened.chosen, opened.busy),
                        addAndUse = { opened.addAndUse(applicationContext) },
                        useExisting = { opened.useExisting(applicationContext, it) },
                        cancelCopy = ModelImportJob::cancel,
                        tryAgain = { opened.retry(applicationContext) },
                        close = ::finish,
                        openSettings = {
                            startActivity(Intent(this@OpenedFileActivity, MainActivity::class.java))
                            finish()
                        },
                    )
                }
            }
        }
    }

    private fun source(intent: Intent): Uri? {
        val uri = if (intent.action == Intent.ACTION_SEND) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
        } else intent.data
        return uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
    }
}

/** The probe and the person's choice in this activity, retained across rotation. Reading starts no import. */
internal class OpenedFileModel : ViewModel() {
    sealed interface State {
        data object Checking : State
        data object Words : State
        data class Model(val probe: OpenedFileProbe.Model) : State
        data class Problem(val why: OpenedFileProblem) : State
    }

    var state by mutableStateOf<State>(State.Checking)
        private set
    var uri by mutableStateOf<Uri?>(null)
        private set
    var jobId by mutableStateOf<Long?>(null)
        private set
    var chosen by mutableStateOf<ImportedModel?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private var opened = false
    private var generation = 0

    fun open(context: Context, source: Uri?) {
        if (opened) return
        opened = true
        uri = source
        if (source == null) state = State.Problem(OpenedFileProblem.ReadFailed) else probe(context, source)
    }

    fun retry(context: Context) {
        val source = uri ?: return
        state = State.Checking
        probe(context, source)
    }

    private fun probe(context: Context, source: Uri) {
        val mine = ++generation
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        thread(name = "hox-opened-file-probe") {
            val probe = OpenedFileReader.probe(app, source)
            main.post {
                if (mine != generation) return@post
                state = when (probe) {
                    OpenedFileProbe.Words -> State.Words
                    is OpenedFileProbe.Model -> State.Model(probe)
                    is OpenedFileProbe.Problem -> State.Problem(probe.why)
                }
            }
        }
    }

    /** The explicit tap after which copying may start. Until this method runs the file has only been inspected. */
    fun addAndUse(context: Context) {
        val review = state as? State.Model ?: return
        val source = uri ?: return
        val id = ModelImportJob.startFile(context.applicationContext, source, review.probe.details)
        if (id == null) busy = true else jobId = id
    }

    fun useExisting(context: Context, model: ImportedModel) {
        CustomModels.select(context.applicationContext, model.id)
        chosen = model
    }
}
