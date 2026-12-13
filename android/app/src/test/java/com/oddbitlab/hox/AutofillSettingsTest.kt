package com.oddbitlab.hox

import android.app.Activity
import android.net.Uri
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AutofillSettingsTest {
    /** Android's chooser has no screen for this action without a package, and the line then opened general Settings. */
    @Test
    fun theChooserIsAskedForWithThisAppsPackage() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

        assertTrue(AutofillSettings.openChooser(activity))

        val started = shadowOf(activity).nextStartedActivity
        assertEquals(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, started.action)
        assertEquals(Uri.parse("package:${activity.packageName}"), started.data)
    }
}
