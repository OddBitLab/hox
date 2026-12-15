package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class FastCoresTest {
    private val dimensity8400Frequencies: List<Long?> = List(4) { 2_100_000L } + List(3) { 3_000_000L } + listOf(3_250_000L)
    private val dimensity8400Capacities: List<Int?> = List(4) { 650 } + List(4) { 1024 }

    @Test fun dimensity8400UsesItsFourFastestCores() {
        for (capacities in listOf(List<Int?>(8) { null }, dimensity8400Capacities)) {
            assertEquals(4, automaticThreads(capacities, dimensity8400Frequencies))
            assertEquals(0xF0L, fastCoreMask(capacities, dimensity8400Frequencies))
        }
    }

    @Test fun frequencyRuleStillAppliesWhenCapacitiesAreEqual() {
        assertEquals(4, automaticThreads(List(8) { 1024 }, dimensity8400Frequencies))
        assertEquals(0xF0L, fastCoreMask(List(8) { 1024 }, dimensity8400Frequencies))
    }

    @Test fun snapdragon8EliteUsesAllEightCores() {
        val capacities = List(2) { 1024 } + List(6) { 840 }
        val frequencies = List(2) { 4_320_000L } + List(6) { 3_530_000L }
        assertEquals(8, automaticThreads(capacities, frequencies))
        assertEquals(0L, fastCoreMask(capacities, frequencies))
    }

    @Test fun snapdragon695UsesOnlyItsTwoBigCores() {
        val capacities = List(6) { 250 } + List(2) { 1024 }
        val frequencies = List(6) { 1_800_000L } + List(2) { 2_200_000L }
        assertEquals(2, automaticThreads(capacities, frequencies))
        assertEquals(0xC0L, fastCoreMask(capacities, frequencies))
    }

    @Test fun anIncompleteMeasureLeavesTheOtherToDecide() {
        val missingOneFrequency = dimensity8400Frequencies.toMutableList().also { it[7] = null }
        assertEquals(4, automaticThreads(dimensity8400Capacities, missingOneFrequency))
        assertEquals(0xF0L, fastCoreMask(dimensity8400Capacities, missingOneFrequency))

        val missingOneCapacity = dimensity8400Capacities.toMutableList().also { it[0] = null }
        assertEquals(4, automaticThreads(missingOneCapacity, dimensity8400Frequencies))
        assertEquals(0xF0L, fastCoreMask(missingOneCapacity, dimensity8400Frequencies))
    }

    @Test fun exactlyThreeQuartersOfTheFastestCoreCountsAsFast() {
        val capacities = listOf(768, 1024)
        val frequencies = listOf(1_500_000L, 2_000_000L)
        assertEquals(2, automaticThreads(capacities, frequencies))
        assertEquals(0L, fastCoreMask(capacities, frequencies))
    }

    @Test fun unratedCoresWithoutFrequenciesAllCount() {
        val capacities = List<Int?>(8) { null }
        val frequencies = List<Long?>(8) { null }
        assertEquals(8, automaticThreads(capacities, frequencies))
        assertEquals(0L, fastCoreMask(capacities, frequencies))
    }

    @Test fun automaticThreadsStayWithinTheNativeLimit() {
        assertEquals(8, automaticThreads(List(12) { 1024 }, List(12) { 2_000_000L }))
    }
}
