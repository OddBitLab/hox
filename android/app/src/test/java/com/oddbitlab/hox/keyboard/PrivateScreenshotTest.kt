package com.oddbitlab.hox.keyboard

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** A screenshot of a private tab is offered in the strip only; it never enters clipboard history. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrivateScreenshotTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var controller: ServiceController<HexKeyboard>
    private lateinit var ime: HexKeyboard

    @Before fun setUp() {
        ScreenshotSwitchRegressionTest.TestMediaProvider.reset()
        Robolectric.setupContentProvider(ScreenshotSwitchRegressionTest.TestMediaProvider::class.java, "media")
        ClipboardHistory.deleteAll(context)
        screenshotPrefs().edit().clear().commit()
        controller = Robolectric.buildService(HexKeyboard::class.java)
        ime = controller.create().get()
        if (!ime.feedback.clipboardHistory) ime.setClipboardHistory(true)
        shadowOf(ime).grantPermissions(android.Manifest.permission.READ_MEDIA_IMAGES)
        ime.feedback.offerScreenshot = true
    }

    @After fun tearDown() {
        runCatching { controller.destroy() }
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.flush()
        screenshotPrefs().edit().clear().commit()
        ScreenshotSwitchRegressionTest.TestMediaProvider.reset()
    }

    private fun screenshotPrefs() = context.getSharedPreferences("screenshot_history", Context.MODE_PRIVATE)

    // A few seconds back: the app's test clock may trail this one, and a shot from the future is not fresh.
    private fun shot(secondsAgo: Long = 5) {
        ScreenshotSwitchRegressionTest.TestMediaProvider.rows = listOf(
            ScreenshotSwitchRegressionTest.TestMediaProvider.Row(31, System.currentTimeMillis() / 1000 - secondsAgo, 0))
    }

    private fun open(private: Boolean) {
        val info = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            packageName = "example.browser"
            fieldId = 1
            if (private) imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        ime.onStartInput(info, false)
        ime.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()
    }

    private fun images() = ClipboardHistory.items(context).count { it.isImage }

    /** Waits for [until], or with none for long enough that the media workers have run. */
    private fun settle(until: (() -> Boolean)? = null) {
        val end = System.currentTimeMillis() + if (until == null) 1_500 else 15_000
        do {
            Thread.sleep(100)
            ShadowLooper.idleMainLooper()
        } while (until?.invoke() != true && System.currentTimeMillis() < end)
    }

    @Test fun aPrivateFieldOffersTheShotButKeepsItOutOfHistory() {
        shot()
        open(private = true)
        settle { ime.screenshotOffer != null }
        assertNotNull(ime.screenshotOffer)
        settle()
        assertEquals(0, images())
        ime.onFinishInputView(true)
        open(private = false)
        settle()
        assertEquals(0, images())
    }

    @Test fun aNormalFieldCollectsIt() {
        shot()
        open(private = false)
        settle { images() == 1 }
        assertEquals(1, images())
    }

    @Test fun anOlderShotStillJoinsHistoryFromAPrivateField() {
        // As after an earlier look, so the shot from before the private tab is still due.
        ScreenshotCollectionStore(screenshotPrefs()).advanceWatermark(System.currentTimeMillis() / 1000 - 20 * 60)
        shot(secondsAgo = 10 * 60)
        open(private = true)
        settle { images() == 1 }
        assertEquals(1, images())
    }
}
