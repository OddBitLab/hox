package com.oddbitlab.hox.keyboard

import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import com.oddbitlab.hox.typing.Suggestion
import com.oddbitlab.hox.typing.Suggestion.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Typing in a name box leaves only the password manager's pinned icon: the words come back beside it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class InlinePinnedWordsTest {
    private val words = listOf(Suggestion("hi", Kind.Typed), Suggestion("his", Kind.Word), Suggestion("him", Kind.Word))
    private val none = listOf<Suggestion?>(null, null, null)

    @Test fun wordsShowBesideThePinnedIconAlone() {
        val strip = strip()
        strip.suggestions(words)
        strip.inlineSuggestions(emptyList(), listOf(chip(strip)))
        lay(strip)
        val slots = view(strip, "slotRow"); val area = view(strip, "inlineArea")
        assertEquals(View.VISIBLE, slots.visibility)
        assertEquals(View.VISIBLE, area.visibility)
        assertTrue(slots.width > area.width && slots.right <= area.left)
        assertEquals(36 * density(strip), area.width.toFloat(), 1f)
    }

    @Test fun theIconKeepsItsPlaceWhenTheWordsComeAndGo() {
        val strip = strip()
        val icon = chip(strip)
        strip.inlineSuggestions(emptyList(), listOf(icon))
        strip.suggestions(none)
        lay(strip)
        assertEquals(View.GONE, view(strip, "slotRow").visibility)
        val alone = right(strip, icon)
        strip.suggestions(words)
        lay(strip)
        assertEquals(alone, right(strip, icon))
        strip.suggestions(none)
        lay(strip)
        assertEquals(alone, right(strip, icon))
    }

    @Test fun aLoginStillHasTheLineToItself() {
        val strip = strip()
        strip.suggestions(words)
        strip.inlineSuggestions(listOf(chip(strip, 150)), listOf(chip(strip)))
        lay(strip)
        assertEquals(View.GONE, view(strip, "slotRow").visibility)
        assertEquals(View.VISIBLE, view(strip, "inlineArea").visibility)
        // The icon alone, then a login again: the logins get the whole line back.
        strip.inlineSuggestions(emptyList(), listOf(chip(strip)))
        strip.inlineSuggestions(listOf(chip(strip, 150)), listOf(chip(strip)))
        lay(strip)
        assertEquals(View.GONE, view(strip, "slotRow").visibility)
        assertTrue(view(strip, "inlineArea").width > 200 * density(strip))
    }

    private fun density(strip: StripView) = strip.resources.displayMetrics.density
    private fun chip(strip: StripView, width: Int = 30) = View(strip.context).apply {
        layoutParams = ViewGroup.LayoutParams((width * density(strip)).toInt(), (30 * density(strip)).toInt())
    }
    private fun right(strip: StripView, chip: View) =
        android.graphics.Rect(0, 0, chip.width, chip.height).also { strip.offsetDescendantRectToMyCoords(chip, it) }.right
    private fun lay(strip: StripView) {
        strip.measure(View.MeasureSpec.makeMeasureSpec((412 * density(strip)).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((56 * density(strip)).toInt(), View.MeasureSpec.EXACTLY))
        strip.layout(0, 0, strip.measuredWidth, strip.measuredHeight)
    }
    private fun strip(): StripView {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.engine.startInput(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT })
        val field = KeyboardView::class.java.getDeclaredField("strip").apply { isAccessible = true }
        return field.get(KeyboardView(ime, ime)) as StripView
    }
    private fun view(strip: StripView, name: String): View =
        StripView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(strip) as View
}
