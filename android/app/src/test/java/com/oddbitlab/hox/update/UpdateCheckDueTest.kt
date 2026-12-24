package com.oddbitlab.hox.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckDueTest {
    private val now = 1_800_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    @Test fun aCheckStampedInTheFutureDoesNotHoldChecksBack() {
        assertTrue(UpdateCenter.checkDue(now, now + 1))
        assertTrue(UpdateCenter.checkDue(now, now + 400 * day))
    }

    @Test fun atMostOnceADayOtherwise() {
        assertFalse(UpdateCenter.checkDue(now, now))
        assertFalse(UpdateCenter.checkDue(now, now - day + 1))
        assertTrue(UpdateCenter.checkDue(now, now - day))
        assertTrue(UpdateCenter.checkDue(now, 0))
    }
}
