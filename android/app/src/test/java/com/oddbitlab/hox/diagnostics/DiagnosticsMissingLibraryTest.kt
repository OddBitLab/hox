package com.oddbitlab.hox.diagnostics

import android.app.Application
import java.util.Collections
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.oddbitlab.hox.speech.SpeechModel

/** Labs › Diagnostics collects its facts on the "Hox speed test" worker with no catch around the whole task.
 * On a phone where the faster-English native library failed to load once, the Parakeet class is erroneous and
 * every later touch of it throws NoClassDefFoundError — a LinkageError, which reaches the thread's uncaught
 * exception handler and, on Android, kills the process. The facts read of Parakeet.loadedBuild must therefore
 * be guarded like its Whisper.library() neighbour, and the worker must never die. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DiagnosticsMissingLibraryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val errors = Collections.synchronizedList(mutableListOf<Throwable>())
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    @Before fun installHandler() {
        Diagnostics.facts.value = null
        SpeechModel.englishUsed = false
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> errors += error }
    }

    @After fun restoreHandler() {
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        SpeechModel.englishUsed = false
        Diagnostics.facts.value = null
    }

    @Test fun aMissingFasterEnglishLibraryNeverKillsTheFactsWorker() {
        // A dictation already tried the faster model once: englishUsed is set before the guarded native touch,
        // so the class is erroneous now and every later read of it throws LinkageError. In this JVM the native
        // library cannot load at all, which is exactly that state.
        SpeechModel.englishUsed = true
        Diagnostics.check(app)
        val deadline = System.nanoTime() + 15_000_000_000L
        while (Diagnostics.facts.value == null && errors.isEmpty() && System.nanoTime() < deadline) Thread.sleep(10)
        assertTrue("the facts worker died instead of answering: $errors", errors.isEmpty())
        val facts = Diagnostics.facts.value
        assertNotNull("the facts list never filled in", facts)
        assertTrue("the faster-English build line is in the report",
            facts!!.any { it.startsWith("Faster English build:") })
    }

    @Test fun aMissingSpeechLibraryMakesTheSpeedTestFailInsteadOfKillingTheApp() {
        // No speech library loads in this JVM: the first thing the speed test asks of it throws LinkageError.
        Diagnostics.app.value = Diagnostics.Speed.Idle
        try {
            Diagnostics.runInApp(app)
            val deadline = System.nanoTime() + 15_000_000_000L
            while (Diagnostics.app.value is Diagnostics.Speed.Running && errors.isEmpty() && System.nanoTime() < deadline) Thread.sleep(10)
            assertTrue("the speed test's thread died instead of answering: $errors", errors.isEmpty())
            assertTrue("the page says the test failed", Diagnostics.app.value == Diagnostics.Speed.Failed)
        } finally {
            Diagnostics.app.value = Diagnostics.Speed.Idle
        }
    }
}
