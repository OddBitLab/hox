package com.oddbitlab.hox

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The launch page with the real manifest and preferences: a fresh install saves the setup page it
 * opened, a cold restart mid-setup resumes setup instead of landing on Home, and someone who finished
 * never sees setup again. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SetupLaunchActivityTest {

    private fun app(): Context = RuntimeEnvironment.getApplication()
    private fun setupPrefs() = app().getSharedPreferences("setup", Context.MODE_PRIVATE)

    private fun launch(): org.robolectric.android.controller.ActivityController<MainActivity> =
        Robolectric.buildActivity(MainActivity::class.java).setup()

    @Test fun aFreshInstallSavesTheSetupPageItOpened() {
        launch()
        assertEquals(1, setupPrefs().getInt("page", -1))
    }

    @Test fun aColdRestartMidSetupResumesSetup() {
        launch().destroy()
        // The person accepted the notice (setup's own step 1 writes this), then the phone restarted.
        setupPrefs().edit().putLong("noticeAcceptedVersionCode", 1L)
            .putString("noticeAcceptedVersionName", "1.0").commit()
        launch()
        assertEquals("setup is still in progress, not mistaken for an upgrader's Home",
            1, setupPrefs().getInt("page", -1))
        assertTrue(shouldLaunchSetup(setupPrefs().getInt("page", -1)))
    }

    @Test fun aFinishedUserNeverSeesSetupAgain() {
        launch().destroy()
        setupPrefs().edit().putInt("page", 3).commit()
        launch()
        assertEquals(3, setupPrefs().getInt("page", -1))
        assertFalse(shouldLaunchSetup(setupPrefs().getInt("page", -1)))
    }
}
