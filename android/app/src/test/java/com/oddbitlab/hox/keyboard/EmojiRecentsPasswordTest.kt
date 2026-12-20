package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.Editable
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** An emoji picked in a password field is not remembered in Hox's emoji recents, like every
 * other learning path refuses password fields. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmojiRecentsPasswordTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        edit = EditText(ime)
        ime.getSharedPreferences("androidx.emoji2.emojipicker.preferences", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    private fun openField(inputType: Int): KeyPlaneView {
        edit.setText("")
        edit.setSelection(0)
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
        }
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 1
            this.inputType = inputType
        }
        InputMethodService::class.java.getDeclaredField("mInputBinding").apply { isAccessible = true }
            .set(ime, InputBinding(ic, Binder(), 0, 0))
        InputMethodService::class.java.getDeclaredField("mStartedInputConnection").apply { isAccessible = true }
            .set(ime, ic)
        InputMethodService::class.java.getDeclaredField("mInputEditorInfo").apply { isAccessible = true }
            .set(ime, info)
        InputMethodService::class.java.getDeclaredField("mInputStarted").apply { isAccessible = true }
            .set(ime, true)
        InputMethodService::class.java.getDeclaredField("mDecorViewVisible").apply { isAccessible = true }
            .set(ime, true)
        ime.onStartInput(info, false)
        ime.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()
        val view = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST)
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        return KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(view) as KeyPlaneView
    }

    private fun recentsOf(keys: KeyPlaneView): RecentEmoji {
        val delegate = KeyPlaneView::class.java.getDeclaredField("recents\$delegate").apply { isAccessible = true }.get(keys)
        return (delegate as Lazy<*>).value as RecentEmoji
    }

    @Test fun anEmojiPickedInAPasswordFieldIsNotRemembered() {
        val keys = openField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        assertTrue("The field must be secure", ime.engine.secure)
        // The old gate checked only this, which a password field leaves on (FieldTyping: learns != secure).
        assertTrue("A password field still learns typing, so the old gate let the recents through", ime.engine.learnsTyping)
        val recents = recentsOf(keys)
        recents.recordSelection("😀")
        assertEquals("A password field must not record emoji recents", emptyList<String>(), recents.recent())
    }

    @Test fun anEmojiPickedInANormalFieldIsRemembered() {
        val keys = openField(InputType.TYPE_CLASS_TEXT)
        val recents = recentsOf(keys)
        recents.recordSelection("😀")
        assertEquals(listOf("😀"), recents.recent())
    }
}
