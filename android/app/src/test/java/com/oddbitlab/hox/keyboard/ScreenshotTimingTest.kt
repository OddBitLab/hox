package com.oddbitlab.hox.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

/** Screenshot lookup timing with a fake clock: changes settle, bursts cannot postpone the first look forever,
 * and the follow-up series after open or a change is bounded. */
class ScreenshotTimingTest {
    @Test fun aQuietChangeSettlesAfterFourHundredMilliseconds() {
        assertEquals(400, ScreenshotTiming.firstDelay(firstChangeAt = 10_000, lastChangeAt = 10_000, now = 10_000))
        assertEquals(200, ScreenshotTiming.firstDelay(firstChangeAt = 10_000, lastChangeAt = 10_400, now = 10_600))
    }

    @Test fun aBurstCannotPostponeTheFirstLookBeyondItsCap() {
        assertEquals(0, ScreenshotTiming.firstDelay(firstChangeAt = 10_000, lastChangeAt = 11_500, now = 11_300))
        assertEquals(100, ScreenshotTiming.firstDelay(firstChangeAt = 10_000, lastChangeAt = 11_500, now = 11_100))
    }

    @Test fun followUpsAreBoundedAndNeverNegative() {
        assertEquals(listOf(1_200L, 3_200L, 8_200L), ScreenshotTiming.followUpDelays(firstChangeAt = 10_000, now = 10_000))
        assertEquals(listOf(0L, 2_000L, 7_000L), ScreenshotTiming.followUpDelays(firstChangeAt = 10_000, now = 11_200))
        assertEquals(listOf(0L, 0L, 0L), ScreenshotTiming.followUpDelays(firstChangeAt = 10_000, now = 20_000))
    }

    @Test fun aScreenshotsOwnTimeCountsOnlyNearItsRow() {
        assertEquals(99_998_250, ScreenshotTiming.takenAt(addedSeconds = 100_000, dateTaken = 99_998_250))
        // No time, or one hours off because the image carries no time zone: the end of the row's second.
        assertEquals(100_000_999, ScreenshotTiming.takenAt(addedSeconds = 100_000, dateTaken = 0))
        assertEquals(100_000_999, ScreenshotTiming.takenAt(addedSeconds = 100_000, dateTaken = 100_000_000 + 3_600_000))
        assertEquals(100_000_999, ScreenshotTiming.takenAt(addedSeconds = 100_000, dateTaken = 100_000_000 - 3_600_000))
    }
}
