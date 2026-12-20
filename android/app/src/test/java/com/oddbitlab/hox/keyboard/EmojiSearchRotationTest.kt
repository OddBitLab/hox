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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Rotating (or any configuration change) with emoji search open must not leave the engine's
 * query behind: the fresh view has no search UI, so the query is cleared and the keys type into the
 * field again instead of into an invisible search. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmojiSearchRotationTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.feedback.autoCapitalize = false
        edit = EditText(ime)
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
        }
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 1
            inputType = InputType.TYPE_CLASS_TEXT
            initialSelStart = 0
            initialSelEnd = 0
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
        ShadowLooper.idleMainLooper()
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    @Test fun aNewInputViewClearsAQueryTheDiscardedViewLeftBehind() {
        // The search the old view had open: its query lives in the engine.
        ime.engine.searchEmoji(EmojiQuery(changed = {}, done = {}).apply { type("laugh") })
        assertNotNull(ime.engine.emojiQuery)

        // Rotation: the framework discards the view and builds a new one, without closing the search.
        ime.onCreateInputView()
        ShadowLooper.idleMainLooper()

        assertNull("A fresh view must not inherit an invisible search", ime.engine.emojiQuery)
    }

    @Test fun keysTypeIntoTheFieldAgainAfterTheViewIsRebuilt() {
        ime.engine.searchEmoji(EmojiQuery(changed = {}, done = {}).apply { type("laugh") })
        ime.onCreateInputView()
        ShadowLooper.idleMainLooper()

        ime.engine.type("x")
        ShadowLooper.idleMainLooper()
        assertEquals("x", edit.text.toString())
        assertNull(ime.engine.emojiQuery)
    }
}
