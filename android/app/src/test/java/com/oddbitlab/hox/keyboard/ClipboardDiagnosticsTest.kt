package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.os.SystemClock
import android.provider.Settings
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.oddbitlab.hox.diagnostics.Diagnostics
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.diagnostics.clipboardReport
import com.oddbitlab.hox.typing.TypingPreferences

/** ClipboardDiagnostics' ring, persistence and every ClipboardHistory decision it records. The tests use a secret
 * string once only to prove that neither events nor the report can contain clipboard content. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ClipboardDiagnosticsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun reset() {
        stamp = System.currentTimeMillis() - 60_000
        ClipboardHistory.deleteAll(context)
        ClipboardDiagnostics.clearForTest(context)
    }

    @After fun clean() {
        ClipboardHistory.deleteAll(context)
        ClipboardDiagnostics.clearForTest(context)
    }

    @Test fun theRingKeepsTheNewestThirtyNewestFirst() {
        val ring = ClipboardEventRing()
        for (i in 1..35) ring.add(ClipboardEvent(i.toLong(), "copy", "event $i"))
        val events = ring.snapshot()
        assertEquals(30, events.size)
        assertEquals("event 35", events.first().detail)
        assertEquals("event 6", events.last().detail)
    }

    @Test fun recordedEventsPersistAndLoadAgain() {
        ClipboardDiagnostics.record(context, "copy", "one", at = 1_000)
        ClipboardDiagnostics.record(context, "copy", "two", at = 2_000)
        val file = File(context.noBackupFilesDir, "clipboard-diagnostics.json")
        val until = System.currentTimeMillis() + 3_000
        while ((!file.isFile || !file.readText().contains("two")) && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue(file.isFile)
        val field = ClipboardDiagnostics::class.java.getDeclaredField("loadedRing")
        field.isAccessible = true
        field.set(ClipboardDiagnostics, null)
        assertEquals(listOf("two", "one"), ClipboardDiagnostics.events(context).map { it.detail })
    }

    @Test fun concurrentFirstLoadParsesOnceAndKeepsARecordMadeDuringIt() {
        val loadedRing = ClipboardDiagnostics::class.java.getDeclaredField("loadedRing")
        loadedRing.isAccessible = true
        loadedRing.set(ClipboardDiagnostics, null)
        val parses = AtomicInteger(0)
        val inParse = CountDownLatch(1)
        val release = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val recordStarted = CountDownLatch(1)
        val failures = AtomicReference<Throwable?>(null)
        ClipboardDiagnostics.readHookForTest = {
            parses.incrementAndGet()
            inParse.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val loader1 = Thread {
            try { ClipboardDiagnostics.events(context) } catch (t: Throwable) { failures.compareAndSet(null, t) }
        }
        val loader2 = Thread {
            secondStarted.countDown()
            try { ClipboardDiagnostics.events(context) } catch (t: Throwable) { failures.compareAndSet(null, t) }
        }
        val recorder = Thread {
            recordStarted.countDown()
            try {
                ClipboardDiagnostics.record(context, "copy", "recorded_during_load", at = 1_000, mirrorProblem = false)
            } catch (t: Throwable) { failures.compareAndSet(null, t) }
        }
        try {
            loader1.start()
            assertTrue("first load should reach the parse hook", inParse.await(5, TimeUnit.SECONDS))
            loader2.start()
            recorder.start()
            assertTrue(secondStarted.await(5, TimeUnit.SECONDS))
            assertTrue(recordStarted.await(5, TimeUnit.SECONDS))
            // Let both waiting threads reach the holder's lock while the load is still paused.
            Thread.sleep(50)
            release.countDown()
            loader1.join(5_000)
            loader2.join(5_000)
            recorder.join(5_000)
        } finally {
            release.countDown()
            ClipboardDiagnostics.readHookForTest = null
            loader1.join(5_000)
            loader2.join(5_000)
            recorder.join(5_000)
        }
        assertTrue("worker failed: ${failures.get()}", failures.get() == null)
        assertEquals(1, parses.get())
        val events = ClipboardDiagnostics.events(context)
        assertTrue("recorded event kept: $events",
            events.any { it.detail == "recorded_during_load" && it.at == 1_000L })
    }

    @Test fun noDescriptionIsLogged() {
        ClipboardHistory.copied(context, null, { null }, privateField = false)
        assertLatest("no description")
    }

    @Test fun aTimestampAlreadySeenIsLoggedWithBothValues() {
        val at = 1_000L
        ClipboardHistory.copied(context, description(at), { ClipData.newPlainText("x", "first") }, false)
        ClipboardHistory.copied(context, description(at), { ClipData.newPlainText("x", "second") }, false)
        assertLatest("timestamp<=seen", "timestamp=1000", "seen=1000")
    }

    @Test fun sensitiveOwnAndPrivateFieldSkipsAreLogged() {
        sensitive().let {
            ClipboardHistory.copied(context, it, { ClipData.newPlainText("x", "secret") }, false)
            assertLatest("sensitive")
        }
        own().let {
            ClipboardHistory.copied(context, it, { ClipData.newPlainText("x", "secret") }, false)
            assertLatest("own")
        }
        ClipboardHistory.copied(context, description(), { ClipData.newPlainText("x", "secret") }, privateField = true)
        assertLatest("privateField")
    }

    @Test fun aNewerSkippedCopyEndsTheOlderCopysOffer() {
        ClipboardHistory.copied(context, description(), { ClipData.newPlainText("x", "older") }, false)
        assertFalse(ClipboardHistory.freshCopies(context).first!!.offerDone)
        ClipboardHistory.copied(context, sensitive(), { ClipData.newPlainText("x", "secret") }, false)
        assertEquals("older", ClipboardHistory.freshCopies(context).first!!.text)
        assertTrue(ClipboardHistory.freshCopies(context).first!!.offerDone)
    }

    @Test fun aMissingClipItemIsLogged() {
        ClipboardHistory.copied(context, description(), { null }, false)
        assertLatest("no item", "clipNull=true")
    }

    @Test fun anUnchangedUndatedClipIsLoggedAsShouldReadFalse() {
        ClipboardHistory.copied(context, description(at = 0), { ClipData.newPlainText("x", "same") }, false, announced = false)
        ClipboardHistory.copied(context, description(at = 0), { ClipData.newPlainText("x", "same") }, false, announced = false)
        assertLatest("shouldRead=false")
    }

    @Test fun keptTextIsLoggedByLengthAndMimeNeverContent() {
        val secret = "this exact sentence must never appear"
        ClipboardHistory.copied(context, description(), { ClipData.newPlainText("x", secret) }, false)
        assertLatest("kept text", "length=${secret.length}", "mimes=text/plain", "event=onPrimaryClipChanged",
            "own=false", "sensitive=false", "labelLen=4", "timestamped=true")
        val all = ClipboardDiagnostics.events(context).joinToString("\n") { it.detail }
        assertFalse(all.contains(secret))
    }


    @Test fun repeatedStatesMirrorOnceWhileChangesAndErrorsAlwaysMirror() {
        HexProblems.clearForTest(context)
        fun mirrored() = HexProblems.entries(context).filter { it.area == com.oddbitlab.hox.problems.ProblemArea.Clipboard }
        ClipboardDiagnostics.record(context, "copy", "keeper listen on defaultIme=yes count=1", at = 1)
        ClipboardDiagnostics.record(context, "copy", "keeper listen on defaultIme=yes count=2", at = 2)
        ClipboardDiagnostics.record(context, "copy", "keeper listen on defaultIme=yes count=3", at = 3)
        assertEquals(1, mirrored().size)
        ClipboardDiagnostics.record(context, "copy", "keeper listen off defaultIme=yes count=4", at = 4)
        assertEquals(2, mirrored().size)
        ClipboardDiagnostics.record(context, "copy", "no item clipNull=true", at = 5)
        ClipboardDiagnostics.record(context, "copy", "no item clipNull=true", at = 6)
        assertEquals("a repeated warning mirrors once", 3, mirrored().size)
        ClipboardDiagnostics.record(context, "copy", "read failed error=IllegalStateException", at = 7)
        ClipboardDiagnostics.record(context, "copy", "read failed error=IllegalStateException", at = 8)
        assertEquals("errors mirror every time", 5, mirrored().size)
        assertEquals("the diagnostics ring keeps every event", 8, ClipboardDiagnostics.events(context).size)
    }

    @Test fun openingTheKeyboardAgainAndAgainDoesNotFillTheProblemLog() {
        HexProblems.clearForTest(context)
        val start = 1_000_000L
        for (i in 0 until 100) {
            val at = start + i * 10_000L
            ClipboardDiagnostics.record(context, "clipboard", "watchClipboard on defaultIme=yes", at = at)
            ClipboardDiagnostics.record(context, "screenshot", "not offered reason=no rows rows=0 pending=0 ageMs=-$i access=Full", at = at + 1)
            ClipboardDiagnostics.record(context, "screenshot", "history added=0 pending=0", at = at + 2)
            ClipboardDiagnostics.record(context, "clipboard", "watchClipboard off defaultIme=yes", at = at + 3)
        }
        assertEquals(4, HexProblems.entries(context).size)
        assertTrue("no new screenshot is not a warning",
            HexProblems.entries(context).none { it.level == com.oddbitlab.hox.problems.ProblemLevel.Warn })
        ClipboardDiagnostics.record(context, "screenshot", "not offered reason=permission missing access=None query=no", at = start)
        assertEquals(1, HexProblems.entries(context).count { it.level == com.oddbitlab.hox.problems.ProblemLevel.Warn })
        ClipboardDiagnostics.record(context, "clipboard", "watchClipboard on defaultIme=yes", at = start + 3 * 3_600_000L)
        assertEquals("an hour later the state is noted again", 6, HexProblems.entries(context).size)
    }

    @Test fun aMissingDiagnosticsFileOnFirstRunIsNotAnError() {
        HexProblems.clearForTest(context)
        File(context.noBackupFilesDir, "clipboard-diagnostics.json").delete()
        val field = ClipboardDiagnostics::class.java.getDeclaredField("loadedRing")
        field.isAccessible = true
        field.set(ClipboardDiagnostics, null)

        assertEquals(emptyList<ClipboardEvent>(), ClipboardDiagnostics.events(context))
        assertTrue(HexProblems.entries(context).none {
            it.message == "clipboard_diagnostics_read_failed" || it.exception?.contains("FileNotFoundException") == true
        })
    }


    @Test fun aMissingHistoryFileOnFirstRunIsNotAnError() {
        HexProblems.clearForTest(context)
        File(context.noBackupFilesDir, "clipboard-history.json").delete()
        val field = ClipboardHistory::class.java.getDeclaredField("loaded")
        field.isAccessible = true
        field.set(ClipboardHistory, null)
        assertEquals(emptyList<CopiedText>(), ClipboardHistory.items(context))
        assertTrue(HexProblems.entries(context).none { it.message == "clipboard_history_read_failed" })
    }

    @Test fun blankOverlongAndNonTextCopiesSayWhyTheyAreNotKept() {
        ClipboardHistory.copied(context, description(), { ClipData.newPlainText("x", "  \n") }, false)
        assertLatest("blank text")
        ClipboardHistory.copied(context, description(), { ClipData.newPlainText("x", "x".repeat(ClipboardRules.MAX_LENGTH + 1)) }, false)
        assertLatest("too long")
        val htmlOnly = description(mime = "text/html")
        ClipboardHistory.copied(context, htmlOnly, { ClipData(htmlOnly, ClipData.Item(Uri.parse("file:///not-content"))) }, false)
        assertLatest("no text")
    }

    @Test fun imageCaptureStartAndSuccessAreLogged() {
        val png = File(context.cacheDir, "diagnostic-copy.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        PhotoProvider.file = png
        Robolectric.setupContentProvider(PhotoProvider::class.java, "test.diagnostics.photo")
        copyImage(Uri.parse("content://test.diagnostics.photo/photo/1"))
        waitFor("image capture ok")
        val details = ClipboardDiagnostics.events(context).map { it.detail }
        assertTrue(details.any { it.startsWith("image capture started") })
        assertTrue(details.any { it.startsWith("image capture ok") })
        assertEquals(false, ClipboardHistory.items(context).firstOrNull()?.image?.previewable)
    }

    @Test fun imageCaptureFailureLogsTheExceptionClass() {
        Robolectric.setupContentProvider(DenyingProvider::class.java, "test.diagnostics.denied")
        copyImage(Uri.parse("content://test.diagnostics.denied/photo/1"))
        waitFor("image capture failed")
        assertTrue(ClipboardDiagnostics.events(context).any {
            it.detail.startsWith("image capture failed") && it.detail.contains("error=SecurityException")
        })
    }


    @Test fun clipboardReportShowsSwitchesCountersDefaultImeAndEventsNewestFirst() {
        ClipboardDiagnostics.record(context, "copy", "first", at = 1_000)
        ClipboardDiagnostics.record(context, "screenshot", "second", at = 2_000)
        val report = clipboardReport(context)
        assertTrue(report.contains("clipboardHistory=true"))
        assertTrue(report.contains("clipboardKeep=OneHour"))
        assertTrue(report.contains("offerCopied=true"))
        assertTrue(report.contains("offerScreenshot=true"))
        assertTrue(report.contains("keyboardTools=true"))
        assertTrue(report.contains("kept items=0"))
        assertTrue(report.contains("default IME="))
        assertTrue(report.indexOf(": second") < report.indexOf(": first"))
        assertTrue(report.contains(ClipboardDiagnostics.localTime(2_000)))
    }

    private fun expireDefaultImeCache() {
        val field = ClipboardDiagnostics::class.java.getDeclaredField("defaultImeAt")
        field.isAccessible = true
        field.setLong(ClipboardDiagnostics, SystemClock.elapsedRealtime() - 2_001L)
    }

    @Test fun defaultImeIsCachedForABurstAndPicksUpAChangeAfterTheWindow() {
        val resolver = context.contentResolver
        val key = Settings.Secure.DEFAULT_INPUT_METHOD
        val original = Settings.Secure.getString(resolver, key)
        try {
            Settings.Secure.putString(resolver, key, "${context.packageName}/.keyboard.HexKeyboard")
            assertTrue(ClipboardDiagnostics.defaultIme(context))
            Settings.Secure.putString(resolver, key, "com.example.other/.OtherKeyboard")
            assertTrue("the burst keeps the first answer", ClipboardDiagnostics.defaultIme(context))
            expireDefaultImeCache()
            assertFalse("a change is picked up after the window", ClipboardDiagnostics.defaultIme(context))
            Settings.Secure.putString(resolver, key, "${context.packageName}/com.oddbitlab.hox.keyboard.HexKeyboard")
            expireDefaultImeCache()
            assertTrue(ClipboardDiagnostics.defaultIme(context))
        } finally {
            Settings.Secure.putString(resolver, key, original)
            ClipboardDiagnostics.clearForTest(context)
        }
    }

    @Test fun freshDefaultImeBypassesTheBurstCacheForReports() {
        val resolver = context.contentResolver
        val key = Settings.Secure.DEFAULT_INPUT_METHOD
        val original = Settings.Secure.getString(resolver, key)
        try {
            Settings.Secure.putString(resolver, key, "${context.packageName}/.keyboard.HexKeyboard")
            assertTrue(ClipboardDiagnostics.defaultIme(context))
            Settings.Secure.putString(resolver, key, "com.example.other/.OtherKeyboard")
            assertTrue("the burst keeps the first answer", ClipboardDiagnostics.defaultIme(context))
            assertFalse("fresh bypasses the burst cache", ClipboardDiagnostics.defaultIme(context, fresh = true))
            assertFalse("the fresh answer also replaces the cached one", ClipboardDiagnostics.defaultIme(context))
        } finally {
            Settings.Secure.putString(resolver, key, original)
            ClipboardDiagnostics.clearForTest(context)
        }
    }

    @Test fun theCopiedDiagnosticsReportIncludesTheClipboardSection() {
        val clipboard = clipboardReport(context)
        val report = com.oddbitlab.hox.diagnostics.report(null, Diagnostics.Speed.Idle, Diagnostics.Speed.Idle, clipboard = clipboard)
        assertTrue(report.contains("Hox diagnostics"))
        assertTrue(report.contains("Clipboard\n"))
        assertTrue(report.contains("events (newest first, local times):"))
    }


    @Test fun nullClipboardReadsAreLoggedNotFatal() {
        val controller = Robolectric.buildService(HexKeyboard::class.java).create()
        val ime = controller.get()
        ClipboardDiagnostics.clearForTest(ime)
        HexKeyboard::class.java.getDeclaredMethod("primaryClipDescriptionLogged").apply { isAccessible = true }.invoke(ime)
        HexKeyboard::class.java.getDeclaredMethod("primaryClipLogged").apply { isAccessible = true }.invoke(ime)
        val details = ClipboardDiagnostics.events(ime).map { it.detail }
        assertTrue(details.any { it.startsWith("primaryClipDescription null") })
        assertTrue(details.any { it.startsWith("primaryClip null") })
        controller.destroy()
    }

    @Test fun screenshotGateReasonsAreLogged() {
        val controller = Robolectric.buildService(HexKeyboard::class.java).create()
        val ime = controller.get()
        val method = HexKeyboard::class.java.getDeclaredMethod("updateScreenshotOffer")
        method.isAccessible = true

        TypingPreferences(ime).offerScreenshot = false
        ClipboardDiagnostics.clearForTest(ime)
        method.invoke(ime)
        assertTrue(ClipboardDiagnostics.events(ime).any { it.kind == "screenshot" && it.detail.contains("reason=setting off") })

        controller.destroy()

        val secondController = Robolectric.buildService(HexKeyboard::class.java).create()
        val secondIme = secondController.get()
        TypingPreferences(secondIme).offerScreenshot = true
        KeyboardEngine::class.java.getDeclaredField("secure").apply { isAccessible = true }.setBoolean(secondIme.engine, false)
        ClipboardDiagnostics.clearForTest(secondIme)
        method.invoke(secondIme)
        assertTrue(ClipboardDiagnostics.events(secondIme).any { it.kind == "screenshot" && it.detail.contains("reason=permission missing") })
        secondController.destroy()
    }

    private fun copyImage(uri: Uri) {
        val description = description(mime = "image/png")
        val clip = ClipData(description, ClipData.Item(uri))
        ClipboardHistory.copied(context, description, { clip }, false)
    }

    private fun waitFor(prefix: String) {
        val until = System.currentTimeMillis() + 3_000
        while (ClipboardDiagnostics.events(context).none { it.detail.startsWith(prefix) } && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue("missing $prefix in " + ClipboardDiagnostics.events(context).joinToString("\n") { it.detail },
            ClipboardDiagnostics.events(context).any { it.detail.startsWith(prefix) })
    }

    private fun assertLatest(reason: String, vararg parts: String) {
        val latest = ClipboardDiagnostics.events(context).firstOrNull()?.detail
        assertNotNull(latest)
        assertTrue("latest was $latest", latest!!.startsWith(reason))
        parts.forEach { assertTrue("missing $it in $latest", latest.contains(it)) }
    }

    private var stamp = 0L
    private fun nextStamp() = ++stamp

    private fun description(at: Long = nextStamp(), mime: String = "text/plain"): ClipDescription {
        val description = ClipDescription("test", arrayOf(mime))
        if (at > 0) {
            val method = ClipDescription::class.java.getDeclaredMethod("setTimestamp", Long::class.javaPrimitiveType)
            method.isAccessible = true
            method.invoke(description, at)
        }
        return description
    }

    private fun sensitive() = description().apply {
        extras = PersistableBundle().apply { putBoolean(ClipboardRules.SENSITIVE, true) }
    }

    private fun own() = description().apply {
        extras = PersistableBundle().apply { putBoolean(ClipboardRules.OWN, true) }
    }

    class PhotoProvider : ContentProvider() {
        companion object { var file: File? = null }
        override fun onCreate() = true
        override fun getType(uri: Uri) = "image/png"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(file!!, ParcelFileDescriptor.MODE_READ_ONLY)
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    class DenyingProvider : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri) = "image/png"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = throw SecurityException("denied")
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }
}
