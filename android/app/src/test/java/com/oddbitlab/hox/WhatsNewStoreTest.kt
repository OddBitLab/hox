package com.oddbitlab.hox

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WhatsNewStoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun aFreshInstallCanBeMarkedWithoutShowingTheCard() {
        val store = WhatsNewStore(context)
        store.noteCurrent(30)
        assertFalse(store.shouldShow(30))
    }

    @Test fun anUpdateShowsOnceUntilTheVersionIsReadAgain() {
        val store = WhatsNewStore(context)
        store.noteCurrent(29)
        assertTrue(store.shouldShow(30))
        assertFalse(store.shouldShow(30))
    }

    @Test fun theNextUpdateShowsAgain() {
        val store = WhatsNewStore(context)
        store.noteCurrent(29)
        assertTrue(store.shouldShow(30))
        assertTrue(store.shouldShow(31))
    }
}
