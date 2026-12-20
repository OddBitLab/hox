package com.oddbitlab.hox

import android.view.ContextThemeWrapper
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A phone that force-darkens every app (HyperOS, One UI) must not invert Hox's own colours on top of
 * values-night: each root theme refuses force dark, so the app keeps the colours it draws. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForceDarkTest {
    @Test fun theThreeRootThemesRefuseForceDark() {
        val context = RuntimeEnvironment.getApplication()
        for (theme in listOf(R.style.HoxApp, R.style.HoxSheet, R.style.HoxIme)) {
            val themed = ContextThemeWrapper(context, theme)
            val attributes = themed.obtainStyledAttributes(intArrayOf(android.R.attr.forceDarkAllowed))
            try {
                assertFalse("theme $theme must set android:forceDarkAllowed=false",
                    attributes.getBoolean(0, true))
            } finally {
                attributes.recycle()
            }
        }
    }
}
