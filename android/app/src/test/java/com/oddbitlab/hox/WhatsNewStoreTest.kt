package com.oddbitlab.hox

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    @Test fun theCardFindsItsEntryForTheBuildsSuffixedVersionName() {
        // A test build's version name carries a suffix after the first "-"; the bundled entry is the plain
        // version. Exact string matching never found it, so the card could never show.
        val entry = Changelog.current(context, BuildConfig.VERSION_NAME)
        assertNotNull("no changelog entry matches ${BuildConfig.VERSION_NAME}", entry)
        assertEquals(BuildConfig.VERSION_NAME.substringBefore('-'), entry!!.version)
    }

    @Test fun aFirstInstallNeverShowsTheCard() {
        val store = WhatsNewStore(context)
        store.noteCurrent(47) // what MainActivity does on a fresh install, before any screen shows
        assertFalse(whatsNewShown(store, 47, hasEntry = true))
    }

    @Test fun anUpdateShowsTheCardOncePerVersion() {
        val store = WhatsNewStore(context)
        store.noteCurrent(46) // the previous version, noted when it was installed
        assertTrue(whatsNewShown(store, 47, hasEntry = true))
        assertFalse(whatsNewShown(store, 47, hasEntry = true))
        assertTrue(whatsNewShown(store, 48, hasEntry = true))
    }

    @Test fun aVersionWithoutAnEntryIsNotMarkedShown() {
        val store = WhatsNewStore(context)
        store.noteCurrent(46)
        assertFalse(whatsNewShown(store, 47, hasEntry = false))
        // The entry check ran first, so the version was not burned: an entry appearing later still shows.
        assertTrue(whatsNewShown(store, 47, hasEntry = true))
    }
}
