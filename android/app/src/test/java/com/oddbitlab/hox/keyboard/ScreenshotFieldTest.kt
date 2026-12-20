package com.oddbitlab.hox.keyboard

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.inputmethodservice.InputMethodService
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.text.InputType
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.view.inputmethod.InputContentInfo
import android.widget.EditText
import java.io.File
import java.util.concurrent.ThreadPoolExecutor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The screenshot chip commits only into the field it was tapped in — never into another field
 * or app the person moved to while the bytes copied, and never into a password field. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenshotFieldTest {
    private lateinit var ime: HexKeyboard
    private lateinit var connA: RecordingConnection
    private lateinit var connB: RecordingConnection

    private class RecordingConnection(view: EditText) : BaseInputConnection(view, true) {
        var images = 0
        override fun commitContent(inputContent: InputContentInfo, flags: Int, opts: Bundle?): Boolean {
            images++
            return true
        }
    }

    /** Serves the chip's screenshot bytes, as ScreenshotSwitchRegressionTest's provider does. */
    class ShotProvider : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?,
                           sortOrder: String?): Cursor? = null
        override fun getType(uri: Uri) = "image/png"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = File.createTempFile("shot", ".png").apply { writeBytes(PNG) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    @Before fun setUp() {
        Robolectric.setupContentProvider(ShotProvider::class.java, AUTHORITY)
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        // The setting off keeps updateScreenshotOffer on its synchronous gate, so no async lookup can clear
        // the offer this test sets by hand between the chip tap and the copy landing.
        ime.feedback.offerScreenshot = false
        connA = RecordingConnection(EditText(ime))
        connB = RecordingConnection(EditText(ime))
        ClipboardImages.dir(ime).deleteRecursively()
        screenshotPrefs().edit().clear().commit()
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
        ClipboardImages.dir(ime).deleteRecursively()
        ClipboardHistory.deleteAll(ime)
        screenshotPrefs().edit().clear().commit()
    }

    private fun screenshotPrefs() = ime.getSharedPreferences("screenshot_history", Context.MODE_PRIVATE)

    private fun setImsField(name: String, value: Any?) {
        InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)
    }

    private fun bindField(fieldId: Int, conn: RecordingConnection, inputType: Int = InputType.TYPE_CLASS_TEXT,
                          restarting: Boolean = false) {
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            this.fieldId = fieldId
            this.inputType = inputType
            contentMimeTypes = arrayOf("image/png")
        }
        setImsField("mInputBinding", InputBinding(conn, Binder(), 0, 0))
        setImsField("mStartedInputConnection", conn)
        setImsField("mInputEditorInfo", info)
        setImsField("mInputStarted", true)
        setImsField("mDecorViewVisible", true)
        ime.onStartInput(info, restarting)
        ime.onStartInputView(info, restarting)
        ShadowLooper.idleMainLooper()
    }

    private fun offerScreenshot() {
        HexKeyboard::class.java.getDeclaredField("screenshotOffer").apply { isAccessible = true }
            .set(ime, Screenshot(1L, SHOT_URI, "image/png", System.currentTimeMillis()))
    }

    private fun mediaCopyExecutor() =
        HexKeyboard::class.java.getDeclaredField("mediaCopy").apply { isAccessible = true }.get(ime) as ThreadPoolExecutor

    /** Waits until the copy worker has finished (its commit is posted before it finishes), then runs the post. */
    private fun awaitCopy(before: Long) {
        val executor = mediaCopyExecutor()
        val until = System.currentTimeMillis() + 5000
        while (executor.completedTaskCount == before && System.currentTimeMillis() < until) {
            Thread.sleep(10)
            ShadowLooper.idleMainLooper()
        }
        ShadowLooper.idleMainLooper()
    }

    @Test fun theChipStillCommitsIntoTheFieldItWasTappedIn() {
        bindField(1, connA)
        offerScreenshot()
        val before = mediaCopyExecutor().completedTaskCount
        ime.insertScreenshot()
        awaitCopy(before)
        assertEquals("The field the chip was tapped in must get the image", 1, connA.images)
    }

    @Test fun theChipNeverCommitsIntoAnotherFieldOfTheSameApp() {
        bindField(1, connA)
        offerScreenshot()
        val before = mediaCopyExecutor().completedTaskCount
        ime.insertScreenshot()
        // The person moves to another input of the same app while the bytes copy.
        bindField(2, connB, restarting = true)
        awaitCopy(before)
        assertEquals("Another field must not receive the screenshot", 0, connB.images)
        assertEquals("The old field must not receive it either", 0, connA.images)
        assertNull("The drop is silent: nothing may reach the system clipboard either",
            ime.getSystemService(android.content.ClipboardManager::class.java).primaryClip)
    }

    @Test fun theChipNeverCommitsIntoAPasswordField() {
        bindField(1, connA)
        offerScreenshot()
        val before = mediaCopyExecutor().completedTaskCount
        ime.insertScreenshot()
        bindField(2, connB, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, restarting = true)
        awaitCopy(before)
        assertEquals("A password field must not receive the screenshot", 0, connB.images)
        assertEquals("The old field must not receive it either", 0, connA.images)
        assertNull(ime.getSystemService(android.content.ClipboardManager::class.java).primaryClip)
    }

    companion object {
        private const val AUTHORITY = "com.oddbitlab.hox.shottest"
        private val SHOT_URI: Uri = Uri.parse("content://$AUTHORITY/shot")

        /** The smallest valid PNG: a 1x1 transparent pixel. */
        private val PNG = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0, 0, 0, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0, 0x1F, 0x15, 0xC4.toByte(), 0x89.toByte(),
            0, 0, 0, 0x0A, 0x49, 0x44, 0x41, 0x54, 0x78, 0x9C.toByte(), 0x63, 0, 1, 0, 0, 0x05, 0, 1,
            0x0D, 0x0A, 0x2D, 0xB4.toByte(),
            0, 0, 0, 0, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(), 0x42, 0x60, 0x82.toByte()
        )
    }
}
