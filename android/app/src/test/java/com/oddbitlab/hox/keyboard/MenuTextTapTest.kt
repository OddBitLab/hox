package com.oddbitlab.hox.keyboard

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A tap in the app's text while the menu is open brings the keys back; the Clipboard page stays, to paste there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MenuTextTapTest {
    private val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()

    private fun part(name: String) = KeyboardView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(view) as View
    private val view get() = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView
    private fun shown(menu: Boolean) {
        assertEquals(if (menu) View.VISIBLE else View.GONE, part("menu").visibility)
        assertEquals(if (menu) View.GONE else View.VISIBLE, part("keys").visibility)
    }

    @Before fun show() = ime.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false)
    @After fun tearDown() { runCatching { ime.onDestroy() } }

    @Test fun theMenuAndItsPagesClose() {
        for (open in listOf<() -> Unit>(view::openMenu, view::openLanguageMenu)) {
            open(); shown(menu = true)
            ime.onShowInputRequested(0, false)
            shown(menu = false)
        }
    }

    @Test fun theClipboardPageStays() {
        view.openClipboard()
        ime.onShowInputRequested(0, false)
        shown(menu = true)
    }

    @Test fun aRotationKeepsTheMenu() {
        view.openMenu()
        ime.onShowInputRequested(0, true)
        shown(menu = true)
    }

    @Test fun plainKeysStay() {
        ime.onShowInputRequested(0, false)
        shown(menu = false)
    }
}
