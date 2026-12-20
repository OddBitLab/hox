package com.oddbitlab.hox

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Looper
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** MainActivity handles rotation, dark mode and font size itself (the manifest list), so the activity —
 * and a dictation in progress in it — survives them; a language change still recreates the activity so
 * the page redraws in the new language. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ConfigurationChangeTest {

    private fun app(): Context = RuntimeEnvironment.getApplication()

    private fun launch(): org.robolectric.android.controller.ActivityController<MainActivity> =
        Robolectric.buildActivity(MainActivity::class.java).setup()

    @Test fun manifestHandlesRotationDarkModeAndFontSize() {
        val info = app().packageManager.getActivityInfo(ComponentName(app(), MainActivity::class.java), 0)
        val required = ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE or
            ActivityInfo.CONFIG_SCREEN_LAYOUT or ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or
            ActivityInfo.CONFIG_KEYBOARD or ActivityInfo.CONFIG_KEYBOARD_HIDDEN or
            ActivityInfo.CONFIG_UI_MODE or ActivityInfo.CONFIG_DENSITY or ActivityInfo.CONFIG_FONT_SCALE
        assertEquals("MainActivity must handle these itself so a dictation survives them",
            required, info.configChanges and required)
    }

    @Test fun rotationDoesNotRecreateTheActivity() {
        val controller = launch()
        val first = controller.get()
        val config = Configuration(first.resources.configuration)
        config.orientation = Configuration.ORIENTATION_LANDSCAPE
        config.screenLayout = (config.screenLayout and Configuration.SCREENLAYOUT_LONG_MASK.inv()) or
            Configuration.SCREENLAYOUT_LONG_YES
        controller.configurationChange(config)
        shadowOf(Looper.getMainLooper()).idle()
        assertSame("a handled configuration change keeps the activity — and its dictation — alive",
            first, controller.get())
    }

    @Test fun darkModeAndFontSizeDoNotRecreateTheActivity() {
        val controller = launch()
        val first = controller.get()
        val config = Configuration(first.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        config.fontScale = 1.3f
        controller.configurationChange(config)
        shadowOf(Looper.getMainLooper()).idle()
        assertSame(first, controller.get())
    }

    @Test fun aLanguageChangeStillRecreatesSoThePageRedraws() {
        val controller = launch()
        val first = controller.get()
        val config = Configuration(first.resources.configuration)
        config.setLocale(Locale.FRANCE)
        controller.configurationChange(config)
        shadowOf(Looper.getMainLooper()).idle()
        assertNotSame("a language change is not in the handled list: the activity recreates and redraws",
            first, controller.get())
    }
}
