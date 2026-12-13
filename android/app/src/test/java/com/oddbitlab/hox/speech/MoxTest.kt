package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoxTest {
    @Test fun thePublishedShapeIsPinnedExactly() {
        assertEquals("https://huggingface.co/OddBitLab/mox/resolve/main/mox-v2-phone-q4_0.gguf", Mox.URL)
        assertEquals(253_146_688L, Mox.SIZE_BYTES)
        assertEquals("0042a32c01a5417403dbee36b3add33e62791a5a31479537a8356e6de1c25dc5", Mox.SHA256)
        assertEquals(253, Mox.megabytes)
    }

    @Test fun thePinAcceptsOnlyThePublishedSizeAndHash() {
        assertTrue(Mox.pinned.matches(Mox.SIZE_BYTES, Mox.SHA256))
        assertTrue(Mox.pinned.matches(Mox.SIZE_BYTES, Mox.SHA256.uppercase()))
        assertFalse(Mox.pinned.matches(Mox.SIZE_BYTES - 1, Mox.SHA256))
        assertFalse(Mox.pinned.matches(Mox.SIZE_BYTES, "0".repeat(64)))
    }

    @Test fun progressUsesThePinnedSize() {
        assertEquals(0, Mox.percent(0))
        assertEquals(50, Mox.percent(Mox.SIZE_BYTES / 2))
        assertEquals(100, Mox.percent(Mox.SIZE_BYTES))
        assertEquals(100, Mox.percent(Mox.SIZE_BYTES * 2))
    }
    @Test fun aPinnedFileMustHaveTheRightBytesAndHash() {
        val file = java.io.File.createTempFile("mox-test", ".gguf")
        file.writeBytes(ByteArray(16))
        assertFalse(Mox.fileMatches(file))
        file.delete()
    }
}
