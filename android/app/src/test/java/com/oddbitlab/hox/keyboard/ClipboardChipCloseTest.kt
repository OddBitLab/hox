package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The close cross of the "just copied" chip must not wait for the disk. Every other offer path clears
 * with durable = false; the cross still used the default true, whose flush() waits on the IME main thread for
 * every queued write and fsync. The in-memory dismissal is synchronous either way. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardChipCloseTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var controller: ServiceController<HexKeyboard>
    private lateinit var ime: HexKeyboard

    @Before fun setUp() {
        awaitClipboardLeftovers()
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.flush()
        ClipboardOffer.clear(context)
        controller = Robolectric.buildService(HexKeyboard::class.java)
        ime = controller.create().get()
    }

    @After fun tearDown() {
        runCatching { controller.destroy() }
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.flush()
        ClipboardOffer.clear(context)
    }

    private fun view(strip: StripView, name: String): View =
        StripView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(strip) as View

    /** Opens a plain text field and returns the strip, with the seeded copy's chip showing. */
    private fun openStrip(): StripView {
        val field = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            packageName = "example.first"
            fieldId = 1
        }
        ime.onStartInput(field, false)
        ime.onStartInputView(field, false)
        ShadowLooper.idleMainLooper()
        val keyboard = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView
        val strip = KeyboardView::class.java.getDeclaredField("strip").apply { isAccessible = true }.get(keyboard) as StripView
        // Preview builds may have an unrelated update/diagnostics notice holding the strip; this test is about the copy offer.
        strip.notice(null)
        strip.update()
        ShadowLooper.idleMainLooper()
        return strip
    }

    @Test fun theCloseCrossDoesNotWaitForTheDisk() {
        ClipboardHistory.copied(context, ClipDescription("test", arrayOf("text/plain")),
            { ClipData.newPlainText("test", "chip text") }, privateField = false)
        ClipboardHistory.flush()
        val strip = openStrip()
        assertEquals("the chip shows before the cross is tapped", View.VISIBLE, view(strip, "copyRow").visibility)

        // Swap in a persistence whose worker never runs: the disk is as busy as it likes, forever.
        val field = ClipboardHistory::class.java.getDeclaredField("persistence").apply { isAccessible = true }
        val original = field.get(ClipboardHistory)
        val frozen = ClipboardPersistence<Any?>(
            executor = Executor { },
            write = { _, _ -> }, remove = { }, isOffer = { false })
        field.set(ClipboardHistory, frozen)
        val returned = CountDownLatch(1)
        val clicker = Thread {
            try {
                view(strip, "copyClose").performClick()
            } finally {
                returned.countDown()
            }
        }
        try {
            clicker.start()
            assertTrue("the close cross waited for the disk", returned.await(5, TimeUnit.SECONDS))
        } finally {
            clicker.interrupt() // flush() gives up on an interrupt, so a failing run cannot hang the suite
            clicker.join(10_000)
            field.set(ClipboardHistory, original)
        }
        assertNull("the offer is cleared in memory at once", ClipboardOffer.current(context))
        assertEquals(View.GONE, view(strip, "copyRow").visibility)
    }
}
