package com.oddbitlab.hox.keyboard

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings > Keyboard > Offer my last screenshot: permission forms by Android version, freshness and offer gates. */
class ScreenshotRulesTest {
    @Test fun theRightPermissionIsAskedForThisAndroid() {
        assertEquals(Manifest.permission.READ_MEDIA_IMAGES, ScreenshotRules.permissionFor(36))
        assertEquals(Manifest.permission.READ_MEDIA_IMAGES, ScreenshotRules.permissionFor(33))
        assertEquals(Manifest.permission.READ_EXTERNAL_STORAGE, ScreenshotRules.permissionFor(32))
    }

    @Test fun accessMeansFullMediaOrAndroid14SelectedPhotos() {
        assertEquals(ScreenshotRules.Access.Full, ScreenshotRules.access(36, images = true, visualSelected = false, external = false))
        assertEquals(ScreenshotRules.Access.Partial, ScreenshotRules.access(34, images = false, visualSelected = true, external = false))
        assertEquals(ScreenshotRules.Access.Full, ScreenshotRules.access(33, images = true, visualSelected = false, external = false))
        assertEquals(ScreenshotRules.Access.Full, ScreenshotRules.access(32, images = false, visualSelected = false, external = true))
        assertEquals(ScreenshotRules.Access.None, ScreenshotRules.access(34, images = false, visualSelected = false, external = false))
    }

    @Test fun onlyScreenshotsLessThanTwoMinutesOldAreFresh() {
        val now = 10 * StripOfferRule.FRESH_MS
        assertTrue(StripOfferRule.fresh(now - 1, now))
        assertTrue(StripOfferRule.fresh(now - StripOfferRule.FRESH_MS + 1, now))
        assertFalse(StripOfferRule.fresh(now - StripOfferRule.FRESH_MS, now))
        assertFalse(StripOfferRule.fresh(now + 1, now))
    }


    @Test fun everyDiagnosticGateReasonIsExact() {
        fun gate(enabled: Boolean = true, secure: Boolean = false,
                 access: ScreenshotRules.Access = ScreenshotRules.Access.Full) =
            ScreenshotRules.gate(enabled, secure, access)
        assertEquals(null, gate())
        assertEquals("setting off", gate(enabled = false))
        assertEquals("secure field", gate(secure = true))
        assertEquals("permission missing", gate(access = ScreenshotRules.Access.None))
        assertEquals(null, gate(access = ScreenshotRules.Access.Partial))
    }

    @Test fun everyDiagnosticQueryReasonIsExact() {
        fun reason(error: String? = null, rows: Int = 1, hasNewest: Boolean = true, fresh: Boolean = true,
                   alreadyOffered: Boolean = false, pending: Boolean = false) =
            ScreenshotRules.resultReason(error, rows, hasNewest, fresh, alreadyOffered, pending)
        assertEquals(null, reason())
        assertEquals("SecurityException", reason(error = "SecurityException"))
        assertEquals("null cursor", reason(error = "null cursor", rows = 0, hasNewest = false))
        assertEquals("no rows", reason(rows = 0, hasNewest = false))
        assertEquals("no usable newest", reason(rows = 2, hasNewest = false))
        assertEquals("pending", reason(rows = 2, hasNewest = false, pending = true))
        assertEquals("not fresh", reason(fresh = false))
        assertEquals("already offered", reason(alreadyOffered = true))
    }


}
