package com.oddbitlab.hox.speech

import com.oddbitlab.hox.diagnostics.fasterEnglishBuildLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParakeetBuildTest {
    @Test fun cpuinfoReportsI8mmOnlyAsAFeaturesToken() {
        assertTrue(cpuinfoHasI8mm("Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm i8mm\n"))
        assertTrue(cpuinfoHasI8mm("processor\t: 0\nFeatures : fp asimd i8mm bf16\n"))
        assertFalse(cpuinfoHasI8mm("Features\t: fp asimd svei8mm sme_i8mm\n"))
        assertFalse(cpuinfoHasI8mm("CPU implementer\t: 0x41\n"))
        assertFalse(cpuinfoHasI8mm(""))
    }

    @Test fun diagnosticsNameTheLoadedBuildAndRepacking() {
        assertEquals("Faster English build: not loaded; weight repacking not known", fasterEnglishBuildLine(null, null))
        assertEquals("Faster English build: base; weight repacking on", fasterEnglishBuildLine("base", true))
        assertEquals("Faster English build: i8mm; weight repacking off", fasterEnglishBuildLine("i8mm", false))
    }
}
