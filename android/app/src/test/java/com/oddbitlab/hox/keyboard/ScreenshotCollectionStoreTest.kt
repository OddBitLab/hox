package com.oddbitlab.hox.keyboard

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Persistent screenshot-collection state: a few minutes of look-back, monotonic watermark, bounded numeric ids. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenshotCollectionStoreTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun lookBackStaysBehindTheWatermarkButNeverBeforeHistorysLifetimeFloor() {
        val prefs = context.getSharedPreferences("screenshot-store-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = ScreenshotCollectionStore(prefs)
        val now = 10_000_000_000L
        prefs.edit().putLong("collected_up_to", now / 1000).commit()

        assertEquals(now / 1000 - ScreenshotCollectionStore.LOOKBACK_MS / 1000,
            store.sinceSeconds(now, now / 1000 - 120, now / 1000 - 7 * 24 * 60 * 60))
        assertEquals(now / 1000 - 60,
            store.sinceSeconds(now, now / 1000 - 120, now / 1000 - 60))
    }

    @Test fun watermarkNeverRegressesAndHandledIdsAreBounded() {
        val prefs = context.getSharedPreferences("screenshot-store-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = ScreenshotCollectionStore(prefs)
        store.advanceWatermark(100)
        store.advanceWatermark(99)
        assertEquals(100, prefs.getLong("collected_up_to", 0))

        store.markHandled((1L..(ScreenshotCollectionStore.IDS_LIMIT + 5L)).toList())
        val handled = store.handled()
        assertEquals(ScreenshotCollectionStore.IDS_LIMIT, handled.size)
        assertFalse(1L in handled)
        assertTrue((ScreenshotCollectionStore.IDS_LIMIT + 5L) in handled)
        assertFalse(prefs.getString(ScreenshotCollectionStore.IDS, null)!!.contains('/'))
    }
}
