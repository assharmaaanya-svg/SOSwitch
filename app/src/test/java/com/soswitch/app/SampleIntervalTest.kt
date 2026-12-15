package com.soswitch.app

import com.soswitch.app.instrumentation.SampleIntervalAccumulator
import com.soswitch.app.instrumentation.SampleIntervalStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 006 could only count callbacks, so a steady 90 Hz stream and a flushed batch looked the
// same, and the gap distribution is what separates them
class SampleIntervalTest {

    private val ms = 1_000_000L  // nanoseconds

    // starts one second after boot because a zero timestamp is treated as unmeasurable and a
    // fixture starting at zero would quietly lose its first gap
    private val t0 = 1_000 * ms

    // percentile convention

    @Test
    fun thePercentileOfAnEmptySampleIsUnmeasuredNotZero() {
        assertNull(SampleIntervalStats.percentile(longArrayOf(), 0.95))
    }

    @Test
    fun aSingleObservationIsItsOwnPercentile() {
        assertEquals(7L, SampleIntervalStats.percentile(longArrayOf(7), 0.95))
    }

    @Test
    fun thePercentileLandingExactlyOnAnIndexTakesThatValue() {
        // with n = 5 and p = 0.5, h is exactly 2
        assertEquals(30L, SampleIntervalStats.percentile(longArrayOf(10, 20, 30, 40, 50), 0.5))
    }

    @Test
    fun thePercentileBetweenTwoIndicesInterpolatesLinearly() {
        // with n = 5 and p = 0.95, h = 3.8 so the result is 40 + 0.8 * (50 - 40) = 48
        assertEquals(48L, SampleIntervalStats.percentile(longArrayOf(10, 20, 30, 40, 50), 0.95))
    }

    @Test
    fun thePercentileCanNeverExceedTheSampleMaximum() {
        val sorted = longArrayOf(1, 2, 3, 100, 1_000_000)
        for (p in listOf(0.0, 0.5, 0.9, 0.95, 0.99, 1.0)) {
            val q = SampleIntervalStats.percentile(sorted, p)!!
            assertTrue("p=$p gave $q above the maximum", q <= sorted.last())
            assertTrue("p=$p gave $q below the minimum", q >= sorted.first())
        }
    }

    // what the accumulator measures and what it refuses to invent

    @Test
    fun noEventsMeansEveryStatisticIsUnmeasured() {
        val stats = SampleIntervalAccumulator().snapshot()
        assertEquals(0, stats.count)
        assertNull(stats.minNs)
        assertNull(stats.medianNs)
        assertNull(stats.p95Ns)
        assertNull(stats.maxNs)
    }

    @Test
    fun oneEventGivesNoGapBecauseAGapNeedsTwoEvents() {
        val a = SampleIntervalAccumulator()
        a.record(1_000L)
        assertEquals(1, a.events)
        assertEquals(0, a.snapshot().count)
        assertNull(a.snapshot().maxNs)
    }

    @Test
    fun twoEventsGiveExactlyOneGap() {
        val a = SampleIntervalAccumulator()
        a.record(1_000_000L)
        a.record(21_000_000L)
        val stats = a.snapshot()
        assertEquals(2, a.events)
        assertEquals(1, stats.count)
        assertEquals(20 * ms, stats.minNs)
        assertEquals(20 * ms, stats.maxNs)
        assertEquals(20 * ms, stats.medianNs)
    }

    @Test
    fun aSteadyStreamAndABurstWithTheSameCountAreDistinguishable() {
        // a steady 50 Hz stream has every gap at 20 ms
        val steady = SampleIntervalAccumulator()
        var t = t0
        repeat(101) { steady.record(t); t += 20 * ms }

        // the same number of events arriving as one flushed batch and then a long silence,
        // measured from the last recorded event
        val burst = SampleIntervalAccumulator()
        t = t0
        var lastBurstEvent = t
        repeat(100) { burst.record(t); lastBurstEvent = t; t += 1 * ms }
        burst.record(lastBurstEvent + 1_900 * ms)

        assertEquals(steady.events, burst.events)
        assertEquals(steady.snapshot().count, burst.snapshot().count)

        // the counts match while the distributions do not
        assertEquals(20 * ms, steady.snapshot().maxNs)
        assertEquals(1_900 * ms, burst.snapshot().maxNs)
        assertEquals(20 * ms, steady.snapshot().medianNs)
        assertEquals(1 * ms, burst.snapshot().medianNs)
    }

    @Test
    fun theLongestGapIsExactEvenWhenTheBufferTruncates() {
        val a = SampleIntervalAccumulator(capacity = 4)
        var t = t0
        var lastEvent = t
        // twenty 1 ms gaps and one 5 s gap into a buffer that holds four
        repeat(21) { a.record(t); lastEvent = t; t += 1 * ms }
        a.record(lastEvent + 5_000 * ms)

        val stats = a.snapshot()
        assertTrue("buffer should have truncated", stats.truncated)
        assertEquals(4, stats.retained)
        // 22 events give 21 gaps
        assertEquals(21, stats.count)
        // the maximum stays exact despite truncation, and it is where a coverage gap shows
        assertEquals(5_000 * ms, stats.maxNs)
        assertEquals(1 * ms, stats.minNs)
    }

    @Test
    fun truncationIsReportedSoPercentilesAreNotMistakenForTheWholeInterval() {
        val small = SampleIntervalAccumulator(capacity = 2)
        var t = t0
        repeat(10) { small.record(t); t += 1 * ms }
        assertTrue(small.snapshot().truncated)

        val ample = SampleIntervalAccumulator(capacity = 1024)
        t = t0
        repeat(10) { ample.record(t); t += 1 * ms }
        assertFalse(ample.snapshot().truncated)
    }

    @Test
    fun theDefaultCapacityCoversAFullMinuteAtTheRateSeenInExperiment006() {
        // about 92 Hz for a minute is about 5520 gaps, which the default must hold
        val a = SampleIntervalAccumulator()
        var t = t0
        repeat(5_520) { a.record(t); t += 10_869_565L }
        assertFalse("default capacity must cover 92 Hz for 60 s", a.snapshot().truncated)
    }

    // refusing to invent values

    @Test
    fun aZeroTimestampIsCountedAsAnEventButContributesNoGap() {
        // a gap measured from a zero timestamp would be invented
        val a = SampleIntervalAccumulator()
        a.record(0L)
        a.record(t0 + 20 * ms)
        assertEquals(2, a.events)
        assertEquals(0, a.snapshot().count)
    }

    @Test
    fun aFixtureStartingAtTimestampZeroLosesItsFirstGapByDesign() {
        // this caught three of the suite's own fixtures, because n events starting at zero
        // give n - 2 gaps rather than n - 1
        val a = SampleIntervalAccumulator()
        var t = 0L
        repeat(4) { a.record(t); t += 1 * ms }
        assertEquals(4, a.events)
        assertEquals(2, a.snapshot().count)
    }

    @Test
    fun outOfOrderDeliveryIsCountedSeparatelyNotFoldedIntoTheGaps() {
        val a = SampleIntervalAccumulator()
        a.record(100 * ms)
        a.record(50 * ms)      // earlier than the previous one
        a.record(50 * ms)      // duplicate timestamp
        assertEquals(3, a.events)
        assertEquals(0, a.snapshot().count)
        assertEquals(2, a.outOfOrder)
    }

    @Test
    fun aNegativeGapNeverReachesTheStatistics() {
        val a = SampleIntervalAccumulator()
        a.record(100 * ms)
        a.record(50 * ms)
        a.record(70 * ms)
        val stats = a.snapshot()
        assertEquals(1, stats.count)
        assertEquals(20 * ms, stats.minNs)
        assertTrue("no statistic may be negative", (stats.minNs ?: 0) > 0)
    }

    // ---- interval boundaries ------------------------------------------------------------

    @Test
    fun theGapSpanningAHeartbeatBoundaryIsStillMeasured() {
        // a doze gap often straddles a heartbeat, so a reset keeps the last timestamp
        val a = SampleIntervalAccumulator()
        a.record(t0)
        a.record(t0 + 20 * ms)
        a.resetForNextInterval()
        a.record(t0 + 620 * ms)  // 600 ms after the previous interval's last event

        val stats = a.snapshot()
        assertEquals(1, stats.count)
        assertEquals(600 * ms, stats.maxNs)
    }

    @Test
    fun resettingClearsTheCountersButNotContinuity() {
        val a = SampleIntervalAccumulator()
        a.record(t0)
        a.record(t0 + 20 * ms)
        assertEquals(1, a.snapshot().count)
        a.resetForNextInterval()
        assertEquals(0, a.snapshot().count)
        assertEquals(0, a.events)
        assertEquals(0, a.outOfOrder)
    }

    @Test
    fun unregisteringTheListenerBreaksContinuitySoNoGapSpansTheOutage() {
        val a = SampleIntervalAccumulator()
        a.record(t0)
        a.invalidateContinuity()
        a.record(t0 + 10_000 * ms)
        // the 10 s span was an outage rather than a measured gap so it is not reported
        assertEquals(0, a.snapshot().count)
        assertNull(a.snapshot().maxNs)
    }
}
