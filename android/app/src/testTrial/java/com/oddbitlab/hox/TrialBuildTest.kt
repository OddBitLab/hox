package com.oddbitlab.hox

import com.oddbitlab.hox.update.UpdateNetwork
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class TrialBuildTest {
    @Test fun theTestAppNeverReadsTheUpdateFeed() {
        assertFalse(BuildConfig.UPDATES)
        assertNull(UpdateNetwork.fetchManifest())
    }
}
