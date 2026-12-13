package com.oddbitlab.hox.keyboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.fakes.RoboCursor
import org.robolectric.shadows.ShadowLooper

/** MediaStore screenshot scans: IS_PENDING rows are metadata only, a newer pending row waits for finalization,
 * and observer bursts settle into one query. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenshotsQueryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun historyScansSkipPendingRowsButReportTheirIds() {
        rows(
            row(3, 200, pending = 0),
            row(2, 199, pending = 1),
            row(1, 198, pending = 0),
        )
        val scan = Screenshots.since(context, 0)
        assertEquals(listOf(1L, 3L), scan.screenshots.map { it.id })
        assertEquals(listOf(2L), scan.pending.map { it.id })
        assertFalse(scan.screenshots.any { it.pending })
        assertEquals(3, scan.rows)
        assertEquals(null, scan.error)
    }

    @Test fun aNewerPendingRowDoesNotOfferThePreviousScreenshot() {
        rows(
            row(2, 200, pending = 1),
            row(1, 199, pending = 0),
        )
        val lookup = Screenshots.inspect(context, 300_000)
        assertNull(lookup.screenshot)
        assertTrue(lookup.pendingBlocks)
        assertEquals(listOf(2L), lookup.pending.map { it.id })
        assertEquals(200_999L, lookup.newestTakenAt)
    }

    @Test fun aCompletedNewerRowIsOfferedWhileAnOlderPendingRowWaits() {
        rows(
            row(2, 200, pending = 0),
            row(1, 199, pending = 1),
        )
        val lookup = Screenshots.inspect(context, 300_000)
        assertEquals(2L, lookup.screenshot?.id)
        assertFalse(lookup.pendingBlocks)
        assertEquals(listOf(1L), lookup.pending.map { it.id })
    }


    @Test fun aPendingRowJoinsTheScanAfterItFinishes() {
        rows(row(7, 200, pending = 1))
        val first = Screenshots.since(context, 0)
        assertEquals(emptyList<Screenshot>(), first.screenshots)
        assertEquals(listOf(7L), first.pending.map { it.id })

        rows(row(7, 200, pending = 0))
        val finished = Screenshots.since(context, 0)
        assertEquals(listOf(7L), finished.screenshots.map { it.id })
        assertEquals(emptyList<Screenshot>(), finished.pending)
    }

    @Test fun pendingFallbackRetriesEachRowOnlyOnce() {
        val retries = ScreenshotRetryOnce()
        assertEquals(listOf(1L, 2L), retries.firstTime(listOf(1L, 2L, 2L)))
        assertEquals(emptyList<Long>(), retries.firstTime(listOf(1L, 2L)))
        assertEquals(listOf(3L), retries.firstTime(listOf(2L, 3L)))
        retries.clear()
        assertEquals(listOf(1L), retries.firstTime(listOf(1L)))
    }

    @Test fun mediaStoreNotificationsSettleIntoOneQueryAndCancelStopsThem() {
        var active = true
        var queries = 0
        val observer = ScreenshotChangeObserver(Handler(Looper.getMainLooper()), 400,
            active = { active }, query = { queries++ })

        observer.onChange(false)
        observer.onChange(false)
        observer.onChange(false)
        ShadowLooper.idleMainLooper(399, TimeUnit.MILLISECONDS)
        assertEquals(0, queries)
        ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS)
        assertEquals(1, queries)

        observer.onChange(false)
        observer.cancel()
        ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)
        assertEquals(1, queries)

        active = false
        observer.onChange(false)
        ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)
        assertEquals(1, queries)
    }

    private fun rows(vararg values: Array<Any?>) {
        val cursor = RoboCursor()
        cursor.setColumnNames(listOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.IS_PENDING))
        cursor.setResults(values)
        shadowOf(context.contentResolver).setCursor(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cursor)
    }

    private fun row(id: Long, dateAddedSeconds: Long, pending: Int): Array<Any?> = arrayOf(
        id, dateAddedSeconds, "image/png", "Pictures/Screenshots/", pending)
}
