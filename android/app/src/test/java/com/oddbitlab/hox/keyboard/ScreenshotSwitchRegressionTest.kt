package com.oddbitlab.hox.keyboard

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Regression replays for a screenshot taken in one app and collected after switching to another. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenshotSwitchRegressionTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var ime: HexKeyboard

    @Before fun keyboard() {
        TestMediaProvider.reset()
        Robolectric.setupContentProvider(TestMediaProvider::class.java, "media")
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        shadowOf(ime).grantPermissions(android.Manifest.permission.READ_MEDIA_IMAGES)
        ime.feedback.keyboardTools = true
        ime.feedback.offerScreenshot = true
        if (!ime.feedback.clipboardHistory) ime.setClipboardHistory(true)
        KeyboardEngine::class.java.getDeclaredField("secure").apply { isAccessible = true }.setBoolean(ime.engine, false)
        screenshotPrefs().edit().clear().commit()
    }

    @After fun destroy() {
        runCatching { ime.onDestroy() }
        ClipboardHistory.deleteAll(context)
        screenshotPrefs().edit().clear().commit()
        TestMediaProvider.reset()
    }

    @Test fun anOrdinaryFinishUnregistersTheObserver() {
        val field = textField("example.first")
        ime.onStartInput(field, false)
        ime.onStartInputView(field, false)
        assertTrue(watchingScreenshots())

        ime.onFinishInputView(false)

        assertTrue("the current finish still ends collection", !watchingScreenshots())
    }

    @Test fun lateFinishFromTheFirstAppDoesNotUnregisterTheSecondAppsObserver() {
        val first = textField("example.first")
        ime.onStartInput(first, false)
        ime.onStartInputView(first, false)

        val second = textField("example.second")
        ime.onStartInput(second, false)
        ime.onStartInputView(second, false)
        // HyperOS can deliver the previous view's finish after the next view has already started.
        ime.onFinishInputView(false)
        assertTrue("the observer must survive the out-of-order finish", watchingScreenshots())

        // When the second view's own finish balances the starts, collection stops as usual.
        ime.onFinishInputView(false)
        assertTrue("the second finish ends collection", !watchingScreenshots())
    }

    @Test fun anOrderedSwitchAlsoEndsCollectionAtTheSecondFinish() {
        val first = textField("example.first")
        ime.onStartInput(first, false)
        ime.onStartInputView(first, false)
        ime.onFinishInputView(false)
        assertTrue("first finish ends collection", !watchingScreenshots())

        val second = textField("example.second")
        ime.onStartInput(second, false)
        ime.onStartInputView(second, false)
        assertTrue(watchingScreenshots())
        ime.onFinishInputView(false)
        assertTrue("second finish ends collection", !watchingScreenshots())
    }

    @Test fun lateFinishInputFromTheFirstAppDoesNotEndTheSecondAppsInput() {
        val first = textField("example.first")
        ime.onStartInput(first, false)
        ime.onStartInputView(first, false)

        val second = textField("example.second")
        ime.onStartInput(second, false)
        ime.onStartInputView(second, false)
        ime.onFinishInput()
        assertTrue("the current input must survive the out-of-order finish", inInput())
        assertTrue(watchingScreenshots())

        ime.onFinishInput()
        assertTrue("the balanced finish ends input", !inInput())
    }

    @Test fun aScreenshotVisibleWhenTheKeyboardOpensIsCollected() {
        val nowSeconds = System.currentTimeMillis() / 1000
        TestMediaProvider.rows = listOf(mediaRow(31, nowSeconds))
        val field = textField("example.second")
        ime.onStartInput(field, false)
        ime.onStartInputView(field, false)
        waitForHistoryImages(1)
    }

    @Test fun aRowOlderThanTheWatermarkStillJoinsHistory() {
        val nowSeconds = System.currentTimeMillis() / 1000
        screenshotPrefs().edit().putLong("collected_up_to", nowSeconds - 10).commit()
        TestMediaProvider.rows = listOf(mediaRow(41, nowSeconds - 8))
        collectScreenshots()
        waitForHistoryImages(1)
        assertEquals(nowSeconds - 8, screenshotPrefs().getLong("collected_up_to", 0))

        // HyperOS published this row only after the newer one had already moved the watermark forward.
        TestMediaProvider.rows = listOf(mediaRow(41, nowSeconds - 8), mediaRow(42, nowSeconds - 9))
        collectScreenshots()
        waitForHistoryImages(2)
    }

    @Test fun aScreenshotVisibleOneSecondLateWithoutAnotherNotificationIsCollected() =
        lateRowWithoutNotificationIsCollected(1_000)

    @Test fun aScreenshotVisibleThreeSecondsLateWithoutAnotherNotificationIsCollected() =
        lateRowWithoutNotificationIsCollected(3_000)

    @Test fun aScreenshotVisibleEightSecondsLateWithoutAnotherNotificationIsCollected() =
        lateRowWithoutNotificationIsCollected(8_000)

    private fun lateRowWithoutNotificationIsCollected(delayMs: Long) {
        val field = textField("example.second")
        ime.onStartInput(field, false)
        ime.onStartInputView(field, false)
        ShadowLooper.idleMainLooper()
        val id = 70 + delayMs
        val nowSeconds = System.currentTimeMillis() / 1000
        ShadowLooper.idleMainLooper(delayMs, TimeUnit.MILLISECONDS)
        TestMediaProvider.rows = listOf(mediaRow(id, nowSeconds))
        // No notifyChange: this is the HyperOS failure shape. Only bounded opening retries can find it.
        ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)
        waitForHistoryImages(1, timeoutMs = 4_000)
    }

    @Test fun aDeletedScreenshotDoesNotReturnThroughTheOpeningLookBackAfterAProcessRestart() {
        val nowSeconds = System.currentTimeMillis() / 1000
        TestMediaProvider.rows = listOf(mediaRow(91, nowSeconds))
        collectScreenshots()
        waitForHistoryImages(1)
        val item = ClipboardHistory.items(context).single { it.isImage }
        ClipboardHistory.delete(context, item.id)
        assertEquals(0, ClipboardHistory.items(context).size)

        // The next process starts with no in-memory collected id, exactly as after a real restart.
        collectedIds().clear()
        collectScreenshots()
        Thread.sleep(350)
        ShadowLooper.idleMainLooper()
        assertEquals("a deleted screenshot must never come back", 0, ClipboardHistory.items(context).size)
    }

    private fun textField(packageName: String) = EditorInfo().apply {
        inputType = InputType.TYPE_CLASS_TEXT
        this.packageName = packageName
    }

    private fun inInput(): Boolean =
        HexKeyboard::class.java.getDeclaredField("inField").apply { isAccessible = true }.getBoolean(ime)

    private fun collectScreenshots() {
        HexKeyboard::class.java.getDeclaredMethod("collectScreenshots").apply { isAccessible = true }.invoke(ime)
    }

    private fun watchingScreenshots(): Boolean =
        HexKeyboard::class.java.getDeclaredField("watchingScreenshots").apply { isAccessible = true }.getBoolean(ime)

    @Suppress("UNCHECKED_CAST")
    private fun collectedIds(): MutableSet<Long> =
        (HexKeyboard::class.java.getDeclaredField("collectedScreenshots").apply { isAccessible = true }.get(ime) as MutableSet<Long>)

    private fun screenshotPrefs() = ime.getSharedPreferences("screenshot_history", Context.MODE_PRIVATE)

    private fun waitForHistoryImages(count: Int, timeoutMs: Long = 3_000) {
        val until = System.currentTimeMillis() + timeoutMs
        while (ClipboardHistory.items(context).count { it.isImage } < count && System.currentTimeMillis() < until) {
            Thread.sleep(20)
            ShadowLooper.idleMainLooper()
        }
        assertEquals("history images", count, ClipboardHistory.items(context).count { it.isImage })
    }

    private fun mediaRow(id: Long, dateAddedSeconds: Long, pending: Int = 0) =
        TestMediaProvider.Row(id, dateAddedSeconds, pending)

    class TestMediaProvider : ContentProvider() {
        data class Row(val id: Long, val dateAddedSeconds: Long, val pending: Int)

        companion object {
            var rows: List<Row> = emptyList()
            var queries = 0
            fun reset() { rows = emptyList(); queries = 0; File(RuntimeEnvironment.getApplication().cacheDir, "media-test").deleteRecursively() }
        }

        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
            queries++
            val since = args?.getOrNull(1)?.toLongOrNull() ?: Long.MIN_VALUE
            val columns = projection?.map { it.toString() } ?: listOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.IS_PENDING)
            val cursor = MatrixCursor(columns.toTypedArray())
            rows.filter { it.dateAddedSeconds >= since }.sortedByDescending { it.dateAddedSeconds }.forEach { row ->
                val values = columns.map {
                    when (it) {
                        MediaStore.Images.Media._ID -> row.id
                        MediaStore.Images.Media.DATE_ADDED -> row.dateAddedSeconds
                        MediaStore.Images.Media.MIME_TYPE -> "image/png"
                        MediaStore.Images.Media.RELATIVE_PATH -> "Pictures/Screenshots/"
                        MediaStore.Images.Media.IS_PENDING -> row.pending
                        else -> null
                    }
                }
                cursor.addRow(values)
            }
            return cursor
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val id = uri.lastPathSegment!!.toLong()
            val folder = File(RuntimeEnvironment.getApplication().cacheDir, "media-test").apply { mkdirs() }
            val file = File(folder, "$id.png")
            if (!file.isFile) file.writeBytes(byteArrayOf(1, 2, 3, (id % 250).toByte()))
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun getType(uri: Uri) = "image/png"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }
}
