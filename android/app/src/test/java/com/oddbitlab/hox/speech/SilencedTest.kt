package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilencedTest {
    private val block = 640

    /** Feeds [blocks] 40 ms blocks of [pcm]'s pattern; true once the watch fires. */
    private fun feed(watch: Silenced, blocks: Int, sample: (Int) -> Short): Boolean {
        val pcm = ShortArray(block) { sample(it) }
        var muted = false
        repeat(blocks) { if (watch.block(pcm, 0, block)) muted = true }
        return muted
    }

    @Test fun onlyZerosForASecondIsMuted() {
        val watch = Silenced()
        assertFalse(feed(watch, 24) { 0 })
        assertTrue(feed(watch, 1) { 0 })
        assertFalse(watch.live)
    }

    @Test fun aQuietRoomsNoiseIsNeverMuted() {
        // −80 dBFS noise: far under the voiced test, still not a muted microphone.
        val watch = Silenced()
        assertFalse(feed(watch, 100) { if (it % 7 == 0) 3 else -2 })
    }

    @Test fun zerosAfterLiveAudioTriggerACheck() {
        val watch = Silenced()
        assertFalse(feed(watch, 2) { if (it == 5) 1 else 0 })
        assertTrue(watch.live)
        assertTrue(feed(watch, 25) { 0 })
    }

    @Test fun checksAgainAboutEveryHalfSecondWhileZerosGoOn() {
        val watch = Silenced()
        assertFalse(feed(watch, 2) { if (it == 5) 1 else 0 })
        assertTrue(feed(watch, 25) { 0 })
        assertFalse(feed(watch, 12) { 0 })
        assertTrue(feed(watch, 1) { 0 })

        val again = Silenced()
        assertFalse(feed(again, 1) { if (it == block - 1) 1 else 0 })
        var checks = 0
        val zeros = ShortArray(block)
        repeat(125) { if (again.block(zeros, 0, block)) checks++ }
        assertEquals(8, checks)
    }

    @Test fun liveAudioRestartsTheZeroRun() {
        val watch = Silenced()
        assertFalse(feed(watch, 1) { if (it == 5) 1 else 0 })
        assertFalse(feed(watch, 1) { if (it == 0) 1 else 0 })
        assertTrue(feed(watch, 25) { 0 })
        assertFalse(feed(watch, 1) { if (it == 0) 1 else 0 })
        assertFalse(feed(watch, 24) { 0 })
        assertTrue(feed(watch, 1) { 0 })
    }

    @Test fun nonZeroSampleAfterZerosInTheSameBlockCancelsTheTrigger() {
        val watch = Silenced()
        val pcm = ShortArray(16_001)
        pcm[16_000] = 1
        assertFalse(watch.block(pcm, 0, pcm.size))
        assertTrue(watch.live)
    }
}
