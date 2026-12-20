package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.os.SystemClock
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The whole path, on the real keyboard service: a text or a photo copied in another app while the keyboard is closed
 * reaches Clipboard history through the system's copy announcement, and the strip offers it when a field opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CopyFromAnotherAppTest {
    private lateinit var ime: HexKeyboard
    private val clipboard get() = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)

    @Before fun keyboard() {
        ClipboardHistory.deleteAll(RuntimeEnvironment.getApplication())
        ClipboardHistory.flush()
        ClipboardOffer.clear(RuntimeEnvironment.getApplication())
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.feedback.keyboardTools = true
        ime.feedback.offerCopied = true
        ime.setClipboardHistory(false)
        ime.setClipboardHistory(true)
        // The setting was just turned on: only copies made after this moment count.
        Thread.sleep(5)
    }

    @After fun reset() {
        runCatching { ime.onDestroy() }
        ClipboardHistory.deleteAll(RuntimeEnvironment.getApplication())
        ClipboardHistory.flush()
        ClipboardOffer.clear(RuntimeEnvironment.getApplication())
    }

    @Test fun aTextCopiedInAnotherAppIsKeptAndOfferedWhenAFieldOpens() {
        copy(ClipData.newPlainText("Chrome", "Rendez-vous lundi 14 h"))
        ShadowLooper.idleMainLooper()

        assertEquals("Rendez-vous lundi 14 h", ClipboardHistory.items(ime).firstOrNull()?.text)
        val strip = strip()
        strip.suggestions(listOf(null, null, null))
        strip.update()
        assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
    }

    @Test fun aPhotoCopiedInAnotherAppIsKeptAndOfferedWhenAFieldOpens() {
        val png = File(RuntimeEnvironment.getApplication().cacheDir, "copied.png").apply {
            // A valid 1×1 PNG: capture now records whether bytes can make a thumbnail.
            writeBytes("89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c4890000000d4944415478da63fccfc0500f000485018084a98c210000000049454e44ae426082".chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        }
        PhotoProvider.file = png
        Robolectric.setupContentProvider(PhotoProvider::class.java, "test.gallery")
        val uri = Uri.parse("content://test.gallery/photo/1")
        copy(ClipData(ClipDescription("Gallery", arrayOf("image/png")), ClipData.Item(uri)))
        ShadowLooper.idleMainLooper()

        // The bytes are copied on a worker thread.
        val until = System.currentTimeMillis() + 5_000
        while (ClipboardHistory.items(ime).none { it.isImage } && System.currentTimeMillis() < until) Thread.sleep(20)
        val kept = ClipboardHistory.items(ime).firstOrNull()
        assertTrue("photo kept: $kept", kept?.isImage == true)
        ShadowLooper.idleMainLooper()
        val strip = strip()
        strip.suggestions(listOf(null, null, null))
        strip.update()
        assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
        assertEquals(View.VISIBLE, view(strip, "copyImage").visibility)
    }

    @Test fun aCopyAndroidDidNotAnnounceIsPickedUpWhenTheKeyboardOpens() {
        // The listener missed it (the keyboard's process was not running): opening the keyboard reads the clipboard.
        ime.onDestroy()
        copy(ClipData.newPlainText("Notes", "copied while Hox was stopped"))
        ShadowLooper.idleMainLooper()
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        val field = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        ime.onStartInput(field, false)
        ime.onStartInputView(field, false)
        ShadowLooper.idleMainLooper()
        assertEquals("copied while Hox was stopped", ClipboardHistory.items(ime).firstOrNull()?.text)
    }

    @Test fun aTextCopyStaysOfferedWhenTheKeyboardAndInputViewReopenInAnotherApp() {
        copy(ClipData.newPlainText("Notes", "keep offering this text"))
        ShadowLooper.idleMainLooper()
        val first = openField("example.first")
        assertEquals(View.VISIBLE, view(first, "copyRow").visibility)
        val firstKeyboard = serviceKeyboard()
        closeKeyboard()

        val second = openField("example.second", recreateInputView = true)

        assertNotSame(firstKeyboard, serviceKeyboard())
        assertEquals(View.VISIBLE, view(second, "copyRow").visibility)
        assertEquals("keep offering this text", textOf(second, "copyChip"))
    }

    @Test fun aTextCopyStaysOfferedWhenTheImeServiceRestarts() {
        copy(ClipData.newPlainText("Notes", "offer after service restart"))
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, view(openField("example.first"), "copyRow").visibility)
        closeKeyboard()
        ime.onDestroy()
        simulateProcessRestart()

        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        val strip = openField("example.second")

        assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
        assertEquals("offer after service restart", textOf(strip, "copyChip"))
    }

    @Test fun anImageCopyStaysOfferedWhenTheImeServiceRestarts() {
        copyPhoto()
        waitForImage()
        assertEquals(View.VISIBLE, view(openField("example.first"), "copyRow").visibility)
        closeKeyboard()
        ime.onDestroy()
        simulateProcessRestart()

        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        val strip = openField("example.second")

        assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
        assertEquals(View.VISIBLE, view(strip, "copyImage").visibility)
    }

    @Test fun pastingTheOfferClearsItWhenTheKeyboardReopens() {
        copy(ClipData.newPlainText("Notes", "paste clears the offer"))
        ShadowLooper.idleMainLooper()
        val strip = openField("example.first")
        view(strip, "copyChip").performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.GONE, view(strip, "copyRow").visibility)
        assertNull(ClipboardOffer.current(ime))
        closeKeyboard()

        val reopened = openField("example.second", recreateInputView = true)

        assertEquals(View.GONE, view(reopened, "copyRow").visibility)
        assertNull(ClipboardOffer.current(ime))
    }

    @Test fun dismissingTheOfferClearsItWhenTheKeyboardReopens() {
        copy(ClipData.newPlainText("Notes", "dismiss clears the offer"))
        ShadowLooper.idleMainLooper()
        val strip = openField("example.first")
        view(strip, "copyClose").performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.GONE, view(strip, "copyRow").visibility)
        assertNull(ClipboardOffer.current(ime))
        closeKeyboard()

        val reopened = openField("example.second", recreateInputView = true)

        assertEquals(View.GONE, view(reopened, "copyRow").visibility)
        assertNull(ClipboardOffer.current(ime))
    }

    @Test fun aNewerCopyReplacesTheOlderOneAndTheOlderOneNeverReturns() {
        copy(ClipData.newPlainText("Notes", "older copied text"))
        ShadowLooper.idleMainLooper()
        assertEquals("older copied text", textOf(openField("example.first"), "copyChip"))
        closeKeyboard()
        copy(ClipData.newPlainText("Notes", "newer copied text"))
        ShadowLooper.idleMainLooper()

        val newer = openField("example.second", recreateInputView = true)
        assertEquals(View.VISIBLE, view(newer, "copyRow").visibility)
        assertEquals("newer copied text", textOf(newer, "copyChip"))

        view(newer, "copyClose").performClick()
        closeKeyboard()
        val reopened = openField("example.third", recreateInputView = true)
        assertEquals(View.GONE, view(reopened, "copyRow").visibility)
        assertNull(ClipboardOffer.current(ime))
    }

    @Test fun aSensitiveClipIsNotPersistedOrShownAsAPreview() {
        copy(ClipData.newPlainText("Notes", "ordinary text"))
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, view(openField("example.first"), "copyRow").visibility)
        val secret = "sensitive clip test secret"
        val clip = ClipData.newPlainText("password", secret).apply {
            description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        copy(clip)
        ShadowLooper.idleMainLooper()
        ClipboardHistory.flush()

        assertTrue(ClipboardHistory.items(ime).none { it.text == secret })
        assertNull(ClipboardOffer.current(ime))
        val history = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "clipboard-history.json")
        if (history.isFile) assertFalse(history.readText().contains(secret))
        assertFalse(File(RuntimeEnvironment.getApplication().noBackupFilesDir, "clipboard-offer.json").exists())
        assertEquals(View.GONE, view(openField("example.second", recreateInputView = true), "copyRow").visibility)
    }

    @Test fun anOfferWhoseHistoryRowIsMissingOnDiskIsDroppedOnReload() {
        copy(ClipData.newPlainText("Notes", "row that disappears"))
        ShadowLooper.idleMainLooper()
        ClipboardHistory.flush()
        val context = RuntimeEnvironment.getApplication()
        val history = File(context.noBackupFilesDir, "clipboard-history.json")
        val offer = File(context.noBackupFilesDir, "clipboard-offer.json")
        assertTrue("history written", history.isFile)
        assertTrue("offer written after history", offer.isFile)
        assertTrue(history.delete())
        simulateProcessRestart()

        assertNull(ClipboardOffer.current(ime))
        ClipboardHistory.flush()
        assertFalse("a dangling offer reference is removed", offer.exists())
    }

    /** Android dates a copy with the wall clock; under Robolectric the framework reads a fake clock that starts at
     * 1970, so it is set to the real time first, as on a phone. */
    private fun copy(clip: ClipData) {
        Thread.sleep(5)
        SystemClock.setCurrentTimeMillis(System.currentTimeMillis())
        clipboard.setPrimaryClip(clip)
    }

    private fun serviceKeyboard(): KeyboardView =
        HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView

    private fun openField(packageName: String, recreateInputView: Boolean = false): StripView {
        val field = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            this.packageName = packageName
            fieldId = packageName.hashCode()
        }
        ime.onStartInput(field, false)
        if (recreateInputView) ime.onCreateInputView()
        ime.onStartInputView(field, false)
        ShadowLooper.idleMainLooper()
        val strip = KeyboardView::class.java.getDeclaredField("strip").apply { isAccessible = true }.get(serviceKeyboard()) as StripView
        // Preview builds may have an unrelated update/diagnostics notice holding the strip; these tests are about the copy offer.
        strip.notice(null)
        strip.update()
        ShadowLooper.idleMainLooper()
        return strip
    }

    private fun closeKeyboard() {
        ime.onFinishInputView(false)
        ime.onWindowHidden()
        ShadowLooper.idleMainLooper()
    }

    private fun simulateProcessRestart() {
        ClipboardHistory.flush()
        ClipboardHistory::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(ClipboardHistory, null)
        ClipboardHistory::class.java.getDeclaredField("seen").apply { isAccessible = true }.setLong(ClipboardHistory, 0L)
        ClipboardHistory::class.java.getDeclaredField("print").apply { isAccessible = true }.set(ClipboardHistory, null)
        ClipboardHistory::class.java.getDeclaredField("nextImageToken").apply { isAccessible = true }.setLong(ClipboardHistory, 0L)
        ClipboardHistory::class.java.getDeclaredField("copyGeneration").apply { isAccessible = true }.setLong(ClipboardHistory, 0L)
        @Suppress("UNCHECKED_CAST")
        (ClipboardHistory::class.java.getDeclaredField("pendingImages").apply { isAccessible = true }.get(ClipboardHistory) as MutableMap<Long, Long>).clear()
        ClipboardOffer::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(ClipboardOffer, null)
        ClipboardOffer::class.java.getDeclaredField("read").apply { isAccessible = true }.setBoolean(ClipboardOffer, false)
    }

    private fun copyPhoto() {
        val png = File(RuntimeEnvironment.getApplication().cacheDir, "copied.png").apply {
            writeBytes("89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c4890000000d4944415478da63fccfc0500f000485018084a98c210000000049454e44ae426082".chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        }
        PhotoProvider.file = png
        Robolectric.setupContentProvider(PhotoProvider::class.java, "test.gallery")
        copy(ClipData(ClipDescription("Gallery", arrayOf("image/png")), ClipData.Item(Uri.parse("content://test.gallery/photo/1"))))
        ShadowLooper.idleMainLooper()
    }

    private fun waitForImage() {
        val until = System.currentTimeMillis() + 5_000
        while (ClipboardHistory.items(ime).none { it.isImage } && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue("photo kept", ClipboardHistory.items(ime).any { it.isImage })
        ShadowLooper.idleMainLooper()
    }

    private fun textOf(strip: StripView, name: String) =
        (view(strip, name) as android.widget.TextView).text.toString()

    private fun strip(): StripView {
        ime.engine.startInput(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT })
        val keyboard = KeyboardView(ime, ime)
        return KeyboardView::class.java.getDeclaredField("strip").apply { isAccessible = true }.get(keyboard) as StripView
    }

    private fun view(strip: StripView, name: String): View =
        StripView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(strip) as View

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
}
