package com.oddbitlab.hox.keyboard

import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Hox menu's pick-one pages announce the current choice as selected: the row carries the selected
 * state and its description no longer reads the ✓ character. Nothing visible changes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpeechMenuSelectedTest {
    private fun rowsOf(menu: SpeechMenu): List<View> {
        val body = SpeechMenu::class.java.getDeclaredField("body").apply { isAccessible = true }
            .get(menu) as ViewGroup
        return (0 until body.childCount).map { body.getChildAt(it) }
    }

    @Test fun theLanguagePageMarksOnlyTheCurrentChoiceSelected() {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        try {
            val menu = SpeechMenu(ime, ime, title = {}, close = {})
            menu.language()
            val rows = rowsOf(menu)
            assertTrue("the language page lists its choices", rows.size > 1)
            // Nothing chosen yet: Automatic is the current choice, and only it is selected.
            val selected = rows.filter { it.isSelected }
            assertEquals("exactly one row is selected", 1, selected.size)
            assertFalse("the ✓ character is not read out any more",
                selected[0].contentDescription?.contains("✓") == true)
            rows.filter { it != selected[0] }.forEach { row ->
                assertFalse("no other row is selected", row.isSelected)
            }
        } finally {
            runCatching { ime.onDestroy() }
        }
    }

    @Test fun theStylePageMarksOnlyTheCurrentChoiceSelected() {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        try {
            val menu = SpeechMenu(ime, ime, title = {}, close = {})
            menu.home()
            val styleRow = rowsOf(menu).first { it.contentDescription?.startsWith("Style") == true }
            styleRow.performClick()
            val rows = rowsOf(menu)
            assertEquals("one row per style", 4, rows.size)
            // The default style is Polished, and only its row is selected.
            val selected = rows.filter { it.isSelected }
            assertEquals("exactly one row is selected", 1, selected.size)
            assertEquals("Polished", selected[0].contentDescription)
        } finally {
            runCatching { ime.onDestroy() }
        }
    }
}
