package com.soswitch.app

import com.soswitch.app.instrumentation.SampleIntervalAccumulator
import com.soswitch.app.instrumentation.SampleIntervalStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sensor interval statistics.
 *
 * These exist because Experiment 006 could only count callbacks, so a steady ~90 Hz
 * stream and a burst of batched events flushed at once were indistinguishable: both give
 * the same count over the same minute. The gap distribution separates them.
 */
class SampleIntervalTest {

    private val ms = 1_000_000L  // one millisecond in nanoseconds

    /**
     * A realistic starting event timestamp: one second since boot. NOT zero -- the
     * accumulator treats a zero timestamp as unmeasurable, because some devices report
     * one, so a fixture starting at zero silently loses its first gap.
     */
    private val t0 = 1_000 * ms

    // ---- percentile convention -------------------------------------------------------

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
        // n = 5, p = 0.5 -> h = 2.0 exactly
        assertEquals(30L, SampleIntervalStats.percentile(longArrayOf(10, 20, 30, 40, 50), 0.5))
    }

    @Test
    fun thePercentileBetweenTwoIndicesInterpolatesLinearly() {
        // n = 5, p = 0.95 -> h = 3.8 -> 40 + 0.8 * (50 - 40) = 48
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

    // ---- accumulator: what it measures and what it refuses to invent -------------------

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
        // 50 Hz steady: every gap 20 ms.
        val steady = SampleIntervalAccumulator()
        var t = t0
        repeat(101) { steady.record(t); t += 20 * ms }

        // Same number of events, but delivered as one flushed batch then a long silence.
        // t has already advanced past the last recorded event, so the silence is measured
        // from that event, not from t.
        val burst = SampleIntervalAccumulator()
        t = t0
        var lastBurstEvent = t
        repeat(100) { burst.record(t); lastBurstEvent = t; t += 1 * ms }
        burst.record(lastBurstEvent + 1_900 * ms)

        assertEquals(steady.events, burst.events)
        assertEquals(steady.snapshot().count, burst.snapshot().count)

        // The counts match; the distributions do not. This is the whole point.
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
        // 20 gaps of 1 ms, then one of 5 s, into a buffer that holds 4.
        repeat(21) { a.record(t); lastEvent = t; t += 1 * ms }
        a.record(lastEvent + 5_000 * ms)

        val stats = a.snapshot()
        assertTrue("buffer should have truncated", stats.truncated)
        assertEquals(4, stats.retained)
        // 22 events -> 21 gaps: 20 of 1 ms plus the 5 s one.
        assertEquals(21, stats.count)
        // Exact, despite truncation: this is the figure a coverage gap shows up in.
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
        // ~92 Hz for 60 s is ~5520 gaps; the default must hold them without truncating.
        val a = SampleIntervalAccumulator()
        var t = t0
        repeat(5_520) { a.record(t); t += 10_869_565L }
        assertFalse("default capacity must cover 92 Hz for 60 s", a.snapshot().truncated)
    }

    // ---- refusing to fabricate --------------------------------------------------------

    @Test
    fun aZeroTimestampIsCountedAsAnEventButContributesNoGap() {
        // Some devices report a zero event timestamp; a gap computed from it is fiction.
        val a = SampleIntervalAccumulator()
        a.record(0L)
        a.record(t0 + 20 * ms)
        assertEquals(2, a.events)
        assertEquals(0, a.snapshot().count)
    }

    @Test
    fun aFixtureStartingAtTimestampZeroLosesItsFirstGapByDesign() {
        // Pinned explicitly because it caught three of this suite's own fixtures: a run of
        // n events starting at timestamp 0 yields n-2 gaps, not n-1.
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
        a.record(50 * ms)      // earlier than the previous event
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
        // A delivery interruption straddling a heartbeat is exactly where a Doze gap
        // appears, so resetting must not discard the last timestamp.
        val a = SampleIntervalAccumulator()
        a.record(t0)
        a.record(t0 + 20 * ms)
        a.resetForNextInterval()
        a.record(t0 + 620 * ms)  // 600 ms after the last event of the previous interval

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
        // The 10-second span is an outage, not a measured sensor gap, so it is not claimed.
        assertEquals(0, a.snapshot().count)
        assertNull(a.snapshot().maxNs)
    }
}
