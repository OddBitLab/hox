package com.oddbitlab.hox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A cold restart mid-setup resumes setup where it was: the fresh install saves the page it opened, so the
 * notice setup itself accepted is never read as an upgrader's "prior use". Someone who finished, or an old
 * user, still lands on Home and never sees setup again. */
class SetupRestartTest {

    @Test fun aFreshInstallThatOpenedSetupSavesThatPage() {
        // Launch 1, fresh install: setup opens (page 1) and the launch persists it.
        assertTrue(shouldSaveLaunchPage(restored = false, page = 1, savedPage = 1, noSavedPage = true))
    }

    @Test fun aRecreationDoesNotWriteThePage() {
        assertFalse(shouldSaveLaunchPage(restored = true, page = 1, savedPage = 1, noSavedPage = true))
        assertFalse(shouldSaveLaunchPage(restored = true, page = 3, savedPage = 1, noSavedPage = false))
    }

    @Test fun aLaunchThatOpensHomeStillSavesIt() {
        // An upgrader with no saved page and signs of prior use: Home, saved as before.
        assertTrue(shouldSaveLaunchPage(restored = false, page = 3, savedPage = 1, noSavedPage = true))
        // A finished user opening Home over a saved setup page.
        assertTrue(shouldSaveLaunchPage(restored = false, page = 3, savedPage = 1, noSavedPage = false))
    }

    @Test fun aLaunchThatKeepsTheSavedPageWritesNothing() {
        assertFalse(shouldSaveLaunchPage(restored = false, page = 3, savedPage = 3, noSavedPage = false))
        assertFalse(shouldSaveLaunchPage(restored = false, page = 1, savedPage = 1, noSavedPage = false))
    }

    @Test fun theTwoLaunchSequenceResumesSetupInsteadOfLandingOnHome() {
        // Launch 1, fresh install: no saved page, no prior use, steps left.
        val noSavedPage1 = true
        val priorUse1 = noSavedPage1 && hasPriorUse(noticeAccepted = false, typingKeys = 0, speechKeys = 0)
        val page1 = launchPage(savedPage = 1, priorUse = priorUse1, nothingLeftToFinish = false)
        assertEquals(1, page1)
        val savedAfterLaunch1 = shouldSaveLaunchPage(restored = false, page = page1, savedPage = 1, noSavedPage = noSavedPage1)
        assertTrue("the fresh install saves the setup page it opened", savedAfterLaunch1)

        // The person accepts the notice (setup's own step 1), then the phone restarts mid-setup.
        // Launch 2, cold: the saved page exists, so the notice is not consulted as prior use.
        val noSavedPage2 = !savedAfterLaunch1
        val priorUse2 = noSavedPage2 && hasPriorUse(noticeAccepted = true, typingKeys = 0, speechKeys = 0)
        assertFalse(priorUse2)
        val page2 = launchPage(savedPage = 1, priorUse = priorUse2, nothingLeftToFinish = false)
        assertEquals("setup opens again, where it was", 1, page2)
        assertTrue(shouldLaunchSetup(page2))
    }

    @Test fun aFinishedUserNeverSeesSetupAgain() {
        // Finishing setup saved page 3; every later cold launch opens Home.
        val page = launchPage(savedPage = 3, priorUse = false, nothingLeftToFinish = false)
        assertEquals(3, page)
        assertFalse(shouldLaunchSetup(page))
    }

    @Test fun anOldUserWithNoSavedPageNeverSeesSetup() {
        // An update from a version that saved no page, with signs of prior use: Home, and it stays saved.
        val priorUse = hasPriorUse(noticeAccepted = true, typingKeys = 0, speechKeys = 0)
        val page = launchPage(savedPage = 1, priorUse = priorUse, nothingLeftToFinish = false)
        assertEquals(3, page)
        assertTrue(shouldSaveLaunchPage(restored = false, page = page, savedPage = 1, noSavedPage = true))
        assertFalse(shouldLaunchSetup(page))
    }
}
