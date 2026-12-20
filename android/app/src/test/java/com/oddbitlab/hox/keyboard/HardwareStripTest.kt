package com.oddbitlab.hox.keyboard

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Labs › Keyboard › Hardware keyboard: the strip check skips the system setting while the lab is off, and reads
 * the same result as [HardwareKeyboard.strip] while it is on. */
class HardwareStripTest {
    @Test fun labOffNeverReadsTheSystemSettingAndMatchesTheOldResult() {
        var reads = 0
        assertFalse(hardwareStripFor(false, Configuration.KEYBOARD_QWERTY,
            Configuration.HARDKEYBOARDHIDDEN_NO) { reads++; true })
        assertEquals("the setting is not read while the lab is off", 0, reads)
        for (show in listOf(false, true)) {
            assertEquals(HardwareKeyboard.strip(false, Configuration.KEYBOARD_QWERTY,
                Configuration.HARDKEYBOARDHIDDEN_NO, show),
                hardwareStripFor(false, Configuration.KEYBOARD_QWERTY,
                    Configuration.HARDKEYBOARDHIDDEN_NO) { show })
        }
    }

    @Test fun labOnUsesTheSameRulesAndPicksUpASettingChange() {
        for (show in listOf(false, true)) {
            var reads = 0
            val expected = HardwareKeyboard.strip(true, Configuration.KEYBOARD_QWERTY,
                Configuration.HARDKEYBOARDHIDDEN_NO, show)
            assertEquals(expected, hardwareStripFor(true, Configuration.KEYBOARD_QWERTY,
                Configuration.HARDKEYBOARDHIDDEN_NO) { reads++; show })
            assertEquals(1, reads)
        }
        assertTrue(hardwareStripFor(true, Configuration.KEYBOARD_QWERTY,
            Configuration.HARDKEYBOARDHIDDEN_NO) { false })
        assertFalse("a changed setting is read again", hardwareStripFor(true, Configuration.KEYBOARD_QWERTY,
            Configuration.HARDKEYBOARDHIDDEN_NO) { true })
        assertFalse("a folded keyboard stays off", hardwareStripFor(true, Configuration.KEYBOARD_QWERTY,
            Configuration.HARDKEYBOARDHIDDEN_YES) { false })
    }
}
