package com.soswitch.app

import com.soswitch.app.detection.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// targeted tests that pin down how the current routine model behaves before its redesign.
// a full suite would lock in a data contract that decision 0001 found inadequate, because
// an observation carries no day identity and 100 readings from one episode look like 100
// separate days
//
// part A covers arithmetic the redesign should keep, so those tests should still pass
// afterwards. part B pins behaviour the redesign must change, and decision 0009 says those
// tests are replaced by v2 regression tests when v2 lands rather than left failing
//
// every history here is synthetic and none of the numbers is calibrated
class RoutineModelCharacterisationTest {

    private val tolerance = 0.000001

    // 98 gaps spread over 10 to 90 minutes plus two of 95 give a p99 of exactly 95, since
    // with n = 100 the estimate is 0.99 x[98] + 0.01 x[99], which matches example 5 in part VI.5
    private fun exampleFiveHistory(hourOfWeek: Int): List<RoutineObservation> {
        val spread = List(98) { 10.0 + 80.0 * it / 97.0 }
        return (spread + listOf(95.0, 95.0)).map {
            RoutineObservation(hourOfWeek, it)
        }
    }

    // part A, behaviour the redesign should keep

    @Test
    fun hourOfWeekArithmeticMatchesTheArchitectureExample() {

        // monday is 1 as in java.time, so tuesday at 10 is (2 - 1) * 24 + 10 = 34 as in example 5
        assertEquals(34, RoutineModel.calculateHourOfWeek(2, 10))

        assertEquals(0, RoutineModel.calculateHourOfWeek(1, 0))
        assertEquals(167, RoutineModel.calculateHourOfWeek(7, 23))
        assertEquals(168, RoutineModel.HOURS_PER_WEEK)
    }

    @Test
    fun hourOfWeekRejectsOutOfRangeDayAndHour() {
        for (bad in listOf(0 to 0, 8 to 0, -1 to 0)) {
            try {
                RoutineModel.calculateHourOfWeek(bad.first, bad.second)
                throw AssertionError("expected rejection for day ${bad.first}")
            } catch (expected: IllegalArgumentException) { /* correct */ }
        }
        for (badHour in listOf(-1, 24)) {
            try {
                RoutineModel.calculateHourOfWeek(1, badHour)
                throw AssertionError("expected rejection for hour $badHour")
            } catch (expected: IllegalArgumentException) { /* correct */ }
        }
    }

    @Test
    fun architectureExampleFiveAtHomeTriggersUnusualInactivity() {

        // example 5 has a personal p99 of 95 minutes and a current gap of 130 minutes with the
        // phone at home and untouched, which should start a check in
        val result = RoutineModel.evaluate(
            hourOfWeek = 34,
            history = exampleFiveHistory(34),
            minutesSinceMotion = 130.0,
            minutesSincePhoneUse = 130.0,
            isAtHome = true,
            monitoringCoverageAvailable = true
        )

        assertEquals(34, result.hourOfWeek)
        assertEquals(100, result.sampleCount)
        assertEquals(95.0, result.historicalPercentile!!, tolerance)
        assertEquals(95.0, result.effectiveThreshold!!, tolerance)
        assertEquals(130.0, result.currentGapMinutes, tolerance)
        assertEquals(RoutineStatus.UNUSUAL_INACTIVITY, result.status)
    }

    @Test
    fun architectureExampleFiveAwayFromHomeDoesNotTriggerInactivity() {

        // the same gap away from home should not start a check in because she is probably out
        val result = RoutineModel.evaluate(
            hourOfWeek = 34,
            history = exampleFiveHistory(34),
            minutesSinceMotion = 130.0,
            minutesSincePhoneUse = 130.0,
            isAtHome = false,
            monitoringCoverageAvailable = true
        )

        assertTrue(
            "away from home must never report UNUSUAL_INACTIVITY",
            result.status != RoutineStatus.UNUSUAL_INACTIVITY
        )
    }

    @Test
    fun thresholdIsTheGreaterOfPersonalPercentileAndAbsoluteFloor() {

        // a very regular person with a p99 of 20 minutes is protected from a check in at 21
        // minutes by the 60 minute floor
        val quietHistory = List(100) { RoutineObservation(34, 20.0) }

        val belowFloor = RoutineModel.evaluate(
            34, quietHistory, 45.0, 45.0, true, true
        )
        assertEquals(20.0, belowFloor.historicalPercentile!!, tolerance)
        assertEquals(60.0, belowFloor.effectiveThreshold!!, tolerance)
        assertEquals(RoutineStatus.NORMAL_ACTIVITY, belowFloor.status)

        val aboveFloor = RoutineModel.evaluate(
            34, quietHistory, 61.0, 61.0, true, true
        )
        assertEquals(RoutineStatus.UNUSUAL_INACTIVITY, aboveFloor.status)
    }

    @Test
    fun thresholdComparisonIsStrictlyGreaterThan() {

        // a gap exactly at the threshold counts as normal
        val history = List(100) { RoutineObservation(34, 95.0) }

        val exactlyAt = RoutineModel.evaluate(34, history, 95.0, 95.0, true, true)
        assertEquals(RoutineStatus.NORMAL_ACTIVITY, exactlyAt.status)

        val justAbove = RoutineModel.evaluate(34, history, 95.001, 95.001, true, true)
        assertEquals(RoutineStatus.UNUSUAL_INACTIVITY, justAbove.status)
    }

    @Test
    fun onlyObservationsFromTheRequestedBinAreUsed() {

        // long gaps in bin 35 must not raise the threshold for bin 34
        val otherBin = List(100) { RoutineObservation(35, 600.0) }
        val thisBin = exampleFiveHistory(34)

        val result = RoutineModel.evaluate(
            34, thisBin + otherBin, 130.0, 130.0, true, true
        )

        assertEquals(100, result.sampleCount)
        assertEquals(95.0, result.effectiveThreshold!!, tolerance)
        assertEquals(RoutineStatus.UNUSUAL_INACTIVITY, result.status)
    }

    @Test
    fun currentGapIsTheMinimumOfTheTwoAnchorsSoEitherOneResetsIt() {

        // example 5 needs both no movement and no use, so recent phone use suppresses the
        // pathway even when the accelerometer saw nothing
        val history = exampleFiveHistory(34)

        val usedRecently = RoutineModel.evaluate(
            34, history,
            minutesSinceMotion = 600.0,
            minutesSincePhoneUse = 5.0,
            isAtHome = true, monitoringCoverageAvailable = true
        )
        assertEquals(5.0, usedRecently.currentGapMinutes, tolerance)
        assertEquals(RoutineStatus.NORMAL_ACTIVITY, usedRecently.status)

        val movedRecently = RoutineModel.evaluate(
            34, history,
            minutesSinceMotion = 5.0,
            minutesSincePhoneUse = 600.0,
            isAtHome = true, monitoringCoverageAvailable = true
        )
        assertEquals(5.0, movedRecently.currentGapMinutes, tolerance)
        assertEquals(RoutineStatus.NORMAL_ACTIVITY, movedRecently.status)
    }

    @Test
    fun invalidInputsAreRejectedRatherThanSilentlyAccepted() {

        val history = exampleFiveHistory(34)

        for (badBin in listOf(-1, 168)) {
            try {
                RoutineModel.evaluate(badBin, history, 10.0, 10.0, true, true)
                throw AssertionError("expected rejection for bin $badBin")
            } catch (expected: IllegalArgumentException) { /* correct */ }
        }

        for (badGap in listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0)) {
            try {
                RoutineModel.evaluate(34, history, badGap, 10.0, true, true)
                throw AssertionError("expected rejection for gap $badGap")
            } catch (expected: IllegalArgumentException) { /* correct */ }
        }

        val badHistory = history + RoutineObservation(34, Double.NaN)
        try {
            RoutineModel.evaluate(34, badHistory, 10.0, 10.0, true, true)
            throw AssertionError("expected rejection for NaN in history")
        } catch (expected: IllegalArgumentException) { /* correct */ }
    }

    @Test
    fun insufficientHistoryReportsNoThresholdAtAll() {

        // with too little history the model must not invent a baseline
        val result = RoutineModel.evaluate(
            34, List(99) { RoutineObservation(34, 50.0) }, 5000.0, 5000.0, true, true
        )

        assertEquals(RoutineStatus.INSUFFICIENT_HISTORY, result.status)
        assertEquals(99, result.sampleCount)
        assertNull(result.historicalPercentile)
        assertNull(result.effectiveThreshold)

        val justEnough = RoutineModel.evaluate(
            34, List(100) { RoutineObservation(34, 50.0) }, 5000.0, 5000.0, true, true
        )
        assertEquals(RoutineStatus.UNUSUAL_INACTIVITY, justEnough.status)
        assertNotNull(justEnough.effectiveThreshold)
    }

    // part B, behaviour the redesign must change. under decision 0009 these tests are
    // replaced by v2 regression tests when v2 lands

    @Test
    fun inadequate_oneInactivityEpisodeCanSupplyTheEntireHistory() {

        // one long episode sampled every minute gives 100 readings that are accepted as a
        // full history, so the personal p99 describes that single episode rather than her
        // tuesday mornings. v2 must report this as one observation and not enough history
        val oneEpisode = List(100) { RoutineObservation(34, 120.0 + it) }

        val result = RoutineModel.evaluate(
            34, oneEpisode, 260.0, 260.0, true, true
        )

        assertEquals(
            "today the model cannot see that these 100 readings are one episode",
            100, result.sampleCount
        )
        assertEquals(RoutineStatus.UNUSUAL_INACTIVITY, result.status)

        // the threshold comes from the top two readings of that one episode, 0.99 * 218 + 0.01 * 219
        assertEquals(218.01, result.historicalPercentile!!, tolerance)
    }

    @Test
    fun inadequate_sampleCountIsReadingsNotDistinctObservationDays() {

        // sampleCount counts readings, so at one a minute a bin reaches 100 after about two
        // tuesdays. v2 must count distinct observation days instead
        val twoTuesdaysOfMinuteReadings =
            List(60) { RoutineObservation(34, 10.0 + it) } +   // Tuesday one
            List(40) { RoutineObservation(34, 10.0 + it) }     // Tuesday two

        val result = RoutineModel.evaluate(
            34, twoTuesdaysOfMinuteReadings, 200.0, 200.0, true, true
        )

        assertEquals(100, result.sampleCount)
        assertTrue(
            "two days of data currently pass a gate meant to require many",
            result.status == RoutineStatus.UNUSUAL_INACTIVITY
        )
    }

    @Test
    fun inadequate_aMissingAnchorMustBeEncodedAsZeroWhichSuppressesDetection() {

        // a missing anchor cannot be expressed, so a caller has to pass 0.0 and the gap then
        // stays at zero forever and the safety net never fires. in v2 a missing anchor must
        // make the pathway unavailable and never normal
        val result = RoutineModel.evaluate(
            34, exampleFiveHistory(34),
            minutesSinceMotion = 0.0,        // stands in for "unknown"
            minutesSincePhoneUse = 10_000.0, // a week without touching the phone
            isAtHome = true, monitoringCoverageAvailable = true
        )

        assertEquals(0.0, result.currentGapMinutes, tolerance)
        assertEquals(
            "a missing anchor currently reads as proof of recent activity",
            RoutineStatus.NORMAL_ACTIVITY, result.status
        )
    }

    @Test
    fun inadequate_awayUnknownAndNoCoverageAllCollapseToOneStatus() {

        // being away, an unknown home context and lost coverage all return the same status,
        // although being away is harmless, unknown must not imply safety, and lost coverage
        // should tell the circle protection is offline. the caller cannot tell them apart
        val history = exampleFiveHistory(34)

        val away = RoutineModel.evaluate(34, history, 130.0, 130.0, false, true)
        val unknown = RoutineModel.evaluate(34, history, 130.0, 130.0, null, true)
        val noCoverage = RoutineModel.evaluate(34, history, 130.0, 130.0, true, false)

        assertEquals(RoutineStatus.CONTEXT_UNAVAILABLE, away.status)
        assertEquals(RoutineStatus.CONTEXT_UNAVAILABLE, unknown.status)
        assertEquals(RoutineStatus.CONTEXT_UNAVAILABLE, noCoverage.status)

        // at least none of them reports normal activity, and v2 has to keep that property
        for (r in listOf(away, unknown, noCoverage)) {
            assertTrue(
                "unavailable context must never imply safety",
                r.status != RoutineStatus.NORMAL_ACTIVITY
            )
        }
    }

    @Test
    fun inadequate_insufficientHistoryMasksAnUnavailableContext() {

        // history is checked first, so someone who is away and has no history only reports
        // insufficient history and the context is lost. v2 must report both separately
        val result = RoutineModel.evaluate(
            34, emptyList(), 130.0, 130.0, isAtHome = false,
            monitoringCoverageAvailable = false
        )

        assertEquals(RoutineStatus.INSUFFICIENT_HISTORY, result.status)
        assertEquals(0, result.sampleCount)
    }

    @Test
    fun inadequate_configAcceptsDegenerateSafetyParameters() {

        // a percentile of 0 makes the threshold the shortest gap and a minimum of 1 removes the
        // history gate, and today both are accepted although a safety setting should refuse them
        val degenerate = RoutineConfig(
            minimumSamples = 1,
            absoluteFloorMinutes = 0.001,
            percentileProbability = 0.0
        )

        val result = RoutineModel.evaluate(
            34, listOf(RoutineObservation(34, 1.0)), 2.0, 2.0, true, true, degenerate
        )

        assertEquals(1.0, result.historicalPercentile!!, tolerance)
        assertEquals(
            "a single observation can currently arm the inactivity pathway",
            RoutineStatus.UNUSUAL_INACTIVITY, result.status
        )
    }
}
