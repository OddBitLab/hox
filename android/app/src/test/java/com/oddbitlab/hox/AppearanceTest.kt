package com.oddbitlab.hox

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.oddbitlab.hox.keyboard.HexKeyboard
import com.oddbitlab.hox.keyboard.KeyboardView

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppearanceTest {
    private val context = RuntimeEnvironment.getApplication()

    @After fun reset() {
        context.getSharedPreferences(Theme.FILE, Context.MODE_PRIVATE).edit().remove(Theme.KEY).commit()
    }

    private fun choose(theme: Theme) {
        context.getSharedPreferences(Theme.FILE, Context.MODE_PRIVATE).edit().putString(Theme.KEY, theme.name).commit()
    }

    @Test fun themedContextReadsAChangedChoiceImmediately() {
        val themed = ThemedContext(context)
        themed.setTheme(R.style.HoxIme)
        val light = themed.getColor(R.color.key)
        choose(Theme.Dark)
        val dark = themed.getColor(R.color.key)
        assertNotEquals(light, dark)
        choose(Theme.Light)
        assertNotEquals(dark, themed.getColor(R.color.key))
    }

    @Test fun aReusedKeyboardViewIsRebuiltWhenItsThemeIsStale() {
        choose(Theme.Light)
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        val first = ime.onCreateInputView() as KeyboardView
        choose(Theme.Dark)
        val viewField = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }
        val rebuilt = viewField.get(ime) as KeyboardView
        assertNotSame(first, rebuilt)
        assertNotEquals(first.paints.key, rebuilt.paints.key)
        // If Android ever misses that write while the input view is hidden, the showing-time version check still
        // sees the old view as stale and replaces it before it is drawn.
        HexKeyboard::class.java.getDeclaredField("inputTheme").apply { isAccessible = true }.set(ime, Theme.Light)
        val stale = HexKeyboard::class.java.getDeclaredMethod("themeStale").apply { isAccessible = true }.invoke(ime) as Boolean
        assertTrue(stale)
        HexKeyboard::class.java.getDeclaredMethod("rebuildView").apply { isAccessible = true }.invoke(ime)
        val now = viewField.get(ime) as KeyboardView
        assertNotSame(rebuilt, now)
        assertNotEquals(first.paints.key, now.paints.key)
    }

    @Test fun aChangedPhoneLanguageRebuildsTheKeyboardAndNothingElseDoes() {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.onCreateInputView()
        val stale = HexKeyboard::class.java.getDeclaredMethod("themeStale").apply { isAccessible = true }
        fun shown() = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView
        val first = shown()
        ime.onConfigurationChanged(ime.resources.configuration)
        assertSame(first, shown())

        RuntimeEnvironment.setQualifiers("+fr")
        assertTrue(stale.invoke(ime) as Boolean)
        ime.onConfigurationChanged(ime.resources.configuration)
        val french = shown()
        assertNotSame(first, french)
        assertEquals("fr", french.resources.configuration.locales[0].language)
        assertFalse(stale.invoke(ime) as Boolean)
    }
}
