package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The keys built again at a new height keep watching the clipboard, so the Paste tool goes on following it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyboardHeightClipboardTest {
    private val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()

    @After fun tearDown() { runCatching { ime.onDestroy() } }

    private fun field(name: String) = HexKeyboard::class.java.getDeclaredField(name).apply { isAccessible = true }
    private val view get() = field("view").get(ime) as KeyboardView
    private val watching get() = field("watchingClipboard").get(ime) as Boolean

    private fun show() {
        ime.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false)
        // The keyboard's input frame on a screen, so that setInputView detaches the old keys as on a phone.
        val frame = InputMethodService::class.java.getDeclaredField("mInputFrame").apply { isAccessible = true }.get(ime) as ViewGroup
        (frame.parent as? ViewGroup)?.removeView(frame)
        frame.visibility = View.VISIBLE
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(frame)
        ShadowLooper.idleMainLooper()
        assertTrue(view.isAttachedToWindow)
    }

    private fun taller(shown: Boolean) {
        for (name in listOf("mIsInputViewShown", "mDecorViewVisible"))
            InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, shown)
        val old: View = view
        ime.feedback.height = KeyboardHeight.entries.last()
        ShadowLooper.idleMainLooper()
        assertNotSame(old, view)
    }

    @Test fun aShownKeyboardStillWatchesAfterAHeightChange() {
        show()
        assertTrue(watching)
        taller(shown = true)
        assertTrue(watching)
    }

    @Test fun aHiddenKeyboardDoesNotStartWatching() {
        show()
        taller(shown = false)
        assertFalse(watching)
    }
}
