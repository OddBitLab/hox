package com.oddbitlab.hox.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The strip's one offer owner: the singular active copy and the newest screenshot share freshness, completion,
 * feature switches and the password-field gate; the newest eligible item wins. */
class StripOfferRuleTest {
    private val now = 1_000_000L
    private fun copy(ago: Long, kind: StripOfferKind = StripOfferKind.TextCopy, done: Boolean = false) =
        StripOfferCandidate(kind, "$kind-$ago", now - ago, done)
    private fun shot(ago: Long, done: Boolean = false) =
        StripOfferCandidate(StripOfferKind.Screenshot, "shot-$ago", now - ago, done)

    private fun choose(copy: StripOfferCandidate? = null, screenshot: StripOfferCandidate? = null,
                       secure: Boolean = false, copies: Boolean = true, screenshots: Boolean = true) =
        StripOfferRule.choose(copy, screenshot, now, secure, copies, screenshots)

    @Test fun theNewestOfTheActiveCopyAndScreenshotWins() {
        val copy = copy(7_000)
        val screenshot = shot(5_000)
        assertEquals(screenshot, choose(copy = copy, screenshot = screenshot))
        assertEquals(copy, choose(copy = copy, screenshot = null))
        assertEquals(StripOfferKind.ImageCopy,
            choose(copy = copy(4_000, StripOfferKind.ImageCopy), screenshot = screenshot)?.kind)
    }

    @Test fun aCopyWinsAnExactTieBecauseMediaStoreTimesCanBeCoarse() {
        val text = copy(5_000)
        assertEquals(text, choose(copy = text, screenshot = shot(5_000)))
    }

    @Test fun aCompletedScreenshotDoesNotCompleteTheIndependentCopyOffer() {
        val text = copy(9_000)
        assertEquals(text, choose(copy = text, screenshot = shot(2_000, done = true)))
    }

    @Test fun offersExpireAtThreeMinutesAndFutureTimesAreNotOffered() {
        assertEquals(3 * 60 * 1000L, StripOfferRule.FRESH_MS)
        assertNull(choose(copy = copy(StripOfferRule.FRESH_MS)))
        assertEquals(copy(StripOfferRule.FRESH_MS - 1), choose(copy = copy(StripOfferRule.FRESH_MS - 1)))
        assertNull(choose(copy = StripOfferCandidate(StripOfferKind.TextCopy, "future", now + 1, done = false)))
    }

    @Test fun passwordFieldsNeverOfferAnything() {
        assertNull(choose(copy = copy(1_000), screenshot = shot(500), secure = true))
    }

    @Test fun passwordFieldsAllowTextCopyOfferOnlyWhenSwitchIsOn() {
        val text = copy(1_000, StripOfferKind.TextCopy)
        val image = copy(500, StripOfferKind.ImageCopy)
        val screenshot = shot(200)
        assertNull(StripOfferRule.choose(text, screenshot, now, secure = true,
            copiesEnabled = true, screenshotsEnabled = true, allowCopyInSecure = false))
        assertEquals(text, StripOfferRule.choose(text, screenshot, now, secure = true,
            copiesEnabled = true, screenshotsEnabled = true, allowCopyInSecure = true))
        assertNull(StripOfferRule.choose(image, screenshot, now, secure = true,
            copiesEnabled = true, screenshotsEnabled = true, allowCopyInSecure = true))
        assertNull(StripOfferRule.choose(null, screenshot, now, secure = true,
            copiesEnabled = true, screenshotsEnabled = true, allowCopyInSecure = true))
    }

    @Test fun featureSwitchesGateTheirOwnKindOnly() {
        val text = copy(5_000)
        val screenshot = shot(4_000)
        assertEquals(text, choose(copy = text, screenshot = screenshot, screenshots = false))
        assertEquals(screenshot, choose(copy = text, screenshot = screenshot, copies = false))
    }

    @Test fun anUndisplayableItemFallsThroughToTheOtherKind() {
        val hidden = copy(2_000).copy(displayable = false)
        val screenshot = shot(5_000)
        assertEquals(screenshot, choose(copy = hidden, screenshot = screenshot))
    }
}
