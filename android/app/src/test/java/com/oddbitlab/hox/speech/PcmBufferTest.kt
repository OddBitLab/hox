package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The recording buffer reserves a chunk at a time and keeps what it heard when memory runs out. */
class PcmBufferTest {
    private val rate = 16_000

    @Test fun aShortRecordingOnlyReservesItsFirstChunk() {
        val allocated = mutableListOf<Int>()
        val buffer = PcmBuffer(600 * rate) { allocated += it; ShortArray(it) }
        assertTrue(buffer.samples.size == 0)
        assertTrue(buffer.ensure(640))
        assertEquals(listOf(PCM_CHUNK_SECONDS * rate), allocated)
        assertTrue(buffer.samples.size < 600 * rate)
    }

    @Test fun growthKeepsTheSamplesHeardSoFar() {
        val buffer = PcmBuffer(120 * rate)
        assertTrue(buffer.ensure(640))
        buffer.samples[0] = 7
        buffer.samples[639] = -7
        val before = buffer.samples.size
        assertTrue(buffer.ensure(before + 1))
        assertTrue(buffer.samples.size > before)
        assertEquals(7, buffer.samples[0].toInt())
        assertEquals(-7, buffer.samples[639].toInt())
    }

    @Test fun anArrayThatAlreadyFitsIsNotAllocatedAgain() {
        var allocations = 0
        val buffer = PcmBuffer(600 * rate) { allocations++; ShortArray(it) }
        assertTrue(buffer.ensure(640))
        assertTrue(buffer.ensure(1_000))
        assertEquals(1, allocations)
    }

    @Test fun runningOutOfMemoryKeepsTheSamplesAndStopsGrowth() {
        var allocations = 0
        val buffer = PcmBuffer(600 * rate) {
            if (++allocations > 1) throw OutOfMemoryError("no room")
            ShortArray(it)
        }
        assertTrue(buffer.ensure(640))
        buffer.samples[0] = 11
        val kept = buffer.samples.size
        assertFalse(buffer.ensure(kept + 1))
        assertEquals(kept, buffer.limit)
        assertEquals(kept, buffer.samples.size)
        assertEquals(11, buffer.samples[0].toInt())
        assertFalse(buffer.ensure(kept + 2))
        // The first chunk and the one growth that ran out of memory; the request after that never allocates.
        assertEquals(2, allocations)
    }

    @Test fun theFirstChunkNeverExceedsTheCeiling() {
        val buffer = PcmBuffer(1_000)
        assertTrue(buffer.ensure(640))
        assertEquals(1_000, buffer.samples.size)
    }
}
