package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.core.view.descendants
import androidx.emoji2.emojipicker.EmojiPickerView
import com.oddbitlab.hox.speech.Spoken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The emoji panel made ahead while the keys are idle opens with the columns this screen needs. Made with the picker's
 * own nine it crashed the keyboard on its first opening with the phone turned (22 columns). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w873dp-h393dp-land-xxhdpi")
class EmojiPanelWarmTest {
    private val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
    private val keyboard: KeyboardView
    private val keys: KeyPlaneView

    init {
        ime.engine.startInput(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT })
        keyboard = KeyboardView(ime, ime)
        ime.engine.surface = keyboard
        keyboard.showPage(KeyboardPage(Spoken.French, symbols = false, more = false, shifted = false, locked = false, enter = EnterKey.from(null)))
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(FrameLayout(activity).apply {
            addView(keyboard, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        })
        keys = KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(keyboard) as KeyPlaneView
        settle()
    }

    @Test fun aPanelMadeAheadOpensTurned() {
        assertNotNull("made ahead", picker())
        keyboard.openEmoji(); settle()
        assertColumns()
    }

    @Test fun aPanelMadeAheadForAnotherSizeIsMadeAnew() {
        val ahead = picker()
        assertNotNull("made ahead", ahead)
        ime.feedback.emojiSearch = !ime.feedback.emojiSearch // the search bar takes part of the panel
        keyboard.openEmoji(); settle()
        assertTrue(picker() !== ahead)
        assertColumns()
    }

    private fun picker() = KeyPlaneView::class.java.getDeclaredField("picker").apply { isAccessible = true }.get(keys) as EmojiPickerView?

    private fun assertColumns() {
        // RecyclerView comes only with the picker, so its grid is read by name.
        val columns = (picker() as ViewGroup).descendants.filter { it.javaClass.simpleName == "RecyclerView" }
            .mapNotNull { it.javaClass.getMethod("getLayoutManager").invoke(it) }.filter { it.javaClass.simpleName == "GridLayoutManager" || it.javaClass.superclass?.simpleName == "GridLayoutManager" }
            .map { it.javaClass.getMethod("getSpanCount").invoke(it) as Int }.first()
        assertTrue("more than portrait's nine: $columns", columns > 9)
        assertEquals(picker()!!.emojiGridColumns, columns)
        assertEquals(View.VISIBLE, picker()!!.visibility)
    }

    /** The main thread's work, the picker's emoji loading on its own thread included. */
    private fun settle() = repeat(40) { ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS); Thread.sleep(25) }
}
