package com.oddbitlab.hox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The launch page and the setup re-run: re-running setup must never lose the finished mark, Back on a re-run
 * leaves to Home, and an update from a version that saved no page must not throw a working user into setup. */
class SetupLaunchPageTest {
    @Test fun rerunningSetupNeverOverwritesTheFinishedMark() {
        // Entering setup (1) over a saved finished mark (3) keeps the mark: the re-run is transient.
        assertEquals(3, pageToSave(savedPage = 3, next = 1))
        // Finishing setup writes 3, and a first run's own pages save as before.
        assertEquals(3, pageToSave(savedPage = 1, next = 3))
        assertEquals(3, pageToSave(savedPage = 3, next = 3))
        assertEquals(1, pageToSave(savedPage = 1, next = 1))
    }

    @Test fun backOnTheFirstStepOfARerunLeavesToHome() {
        assertTrue(backOnFirstSetupStepLeavesToHome(savedPage = 3))
        assertFalse("a first run still exits on Back, as the notice asks", backOnFirstSetupStepLeavesToHome(savedPage = 1))
    }

    @Test fun anInstallWithSignsOfPriorUseIsNotAFreshInstall() {
        assertFalse(hasPriorUse(noticeAccepted = false, typingKeys = 0, speechKeys = 0))
        assertTrue(hasPriorUse(noticeAccepted = true, typingKeys = 0, speechKeys = 0))
        assertTrue(hasPriorUse(noticeAccepted = false, typingKeys = 1, speechKeys = 0))
        assertTrue(hasPriorUse(noticeAccepted = false, typingKeys = 0, speechKeys = 1))
    }

    @Test fun aColdLaunchOpensHomeOnceSetupIsFinishedOrNotOwed() {
        assertEquals(3, launchPage(savedPage = 3, priorUse = false, nothingLeftToFinish = false))
        // An update from a version that saved no page, with signs of prior use.
        assertEquals(3, launchPage(savedPage = 1, priorUse = true, nothingLeftToFinish = false))
        // Nothing left to finish: every step done or skipped.
        assertEquals(3, launchPage(savedPage = 1, priorUse = false, nothingLeftToFinish = true))
        // A fresh install with steps left still opens setup.
        assertEquals(1, launchPage(savedPage = 1, priorUse = false, nothingLeftToFinish = false))
    }
}
