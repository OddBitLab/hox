package com.oddbitlab.hox.keyboard

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The photos grant request: Android 14 asks for the selected-photos permission together with the images one,
 * and a refusal Android will not ask again opens Hox's settings page instead of leaving Grant dead. */
class ScreenshotPermissionsTest {
    @Test fun android14AsksForSelectedPhotosTogetherWithImages() {
        assertEquals(
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
            ScreenshotRules.permissionsFor(34).toList())
        assertEquals(listOf(Manifest.permission.READ_MEDIA_IMAGES), ScreenshotRules.permissionsFor(33).toList())
        assertEquals(listOf(Manifest.permission.READ_EXTERNAL_STORAGE), ScreenshotRules.permissionsFor(32).toList())
    }

    @Test fun aRefusalAndroidWillNotAskAgainIsDetected() {
        assertTrue(ScreenshotRules.refusedForGood(mapOf("images" to false)) { false })
        assertFalse("a refusal that can be asked again keeps the Grant button alive",
            ScreenshotRules.refusedForGood(mapOf("images" to false)) { true })
        assertFalse(ScreenshotRules.refusedForGood(mapOf("images" to true)) { false })
        assertFalse(ScreenshotRules.refusedForGood(emptyMap()) { false })
    }
}
