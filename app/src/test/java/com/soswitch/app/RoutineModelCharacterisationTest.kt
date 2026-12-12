package com.soswitch.app

import com.soswitch.app.detection.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TARGETED characterisation of RoutineModel (M5) before its planned redesign.
 *
 * This is deliberately NOT a full suite. Writing one now would lock in a data
 * contract that docs/decisions/0001 records as statistically inadequate:
 * RoutineObservation carries no day or session identity, so the model cannot
 * distinguish 100 independent occurrences of an hour-of-week bin from 100 readings
 * taken inside a single inactivity episode.
 *
 * The file has two halves, and the split is the point.
 *
 *   Part A -- STABLE. Arithmetic expected to survive the redesign unchanged. These
 *             tests should keep passing afterwards.
 *
 *   Part B -- INADEQUATE. Behaviour the redesign is REQUIRED to change. Each test
 *             asserts what the code does today and names what must replace it. These
 *             tests are EXPECTED TO FAIL once the revised contract lands, and that
 *             failure is the signal that the redesign actually took effect. Update
 *             them then; do not weaken them before.
 *
 * Every history below is synthetic and labelled as such. No real routine data has
 * been collected, and none of these numbers is calibrated.
 */
class RoutineModelCharacterisationTest {

    private val tolerance = 0.000001

    /**
     * Synthetic history for one bin whose P99 is exactly 95.0 minutes, matching the
     * architecture Part VI.5 Example 5 figure.
     *
     * 98 gaps spread evenly over 10..90 min, plus two of 95.0. With n = 100 and
     * p = 0.99 the estimator returns 0.99*x[98] + 0.01*x[99] = 0.99*95 + 0.01*95 = 95.
     */
    private fun exampleFiveHistory(hourOfWeek: Int): List<RoutineObservation> {
        val spread = List(98) { 10.0 + 80.0 * it / 97.0 }
        return (spread + listOf(95.0, 95.0)).map {
            RoutineObservation(hourOfWeek, it)
        }
    }

    // ================================================================
    // Part A -- STABLE BEHAVIOUR (should survive the redesign)
    // ================================================================

    @Test
    fun hourOfWeekArithmeticMatchesTheArchitectureExample() {

        // Monday = 1 .. Sunday = 7, matching java.time.DayOfWeek.value.
        // Tuesday 10:00 -> (2 - 1) * 24 + 10 = 34, the bin named in Example 5.
        assertEquals(34, RoutineModel.calculateHourOfWeek(2, 10))

        // Endpoints of the index space.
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

        // Example 5: Tuesday 10:00-11:00, personal P99 gap 95 min, current gap
        // 2 h 10 min = 130 min, phone at home, not moved and not used -> check-in.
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

        // Example 5 continued: "If the phone has left home Wi-Fi, she is probably out.
        // No check-in." The gap is identical; only the home context differs.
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

        // A very regular person whose P99 is 20 min must not be checked on at 21 min.
        // The 60-minute floor dominates.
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

        // Exactly at the threshold is NORMAL, not unusual. Equality must not alert.
        val history = List(100) { RoutineObservation(34, 95.0) }

        val exactlyAt = RoutineModel.evaluate(34, history, 95.0, 95.0, true, true)
        assertEquals(RoutineStatus.NORMAL_ACTIVITY, exactlyAt.status)

        val justAbove = RoutineModel.evaluate(34, history, 95.001, 95.001, true, true)
        assertEquals(RoutineStatus.UNUSUAL_INACTIVITY, justAbove.status)
    }

    @Test
    fun onlyObservationsFromTheRequestedBinAreUsed() {

        // 100 long gaps in bin 35 must not raise the threshold for bin 34.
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

        // The conjunction from Example 5: "has not moved AND has not been used".
        // Recent use of the phone must suppress the inactivity path even if the
        // accelerometer has seen nothing.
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

        // Bin index outside 0..167.
        for (badBin in listOf(-1, 168)) {
            try {
                RoutineModel.evaluate(badBin, history, 10.0, 10.0, true, true)
                throw AssertionError("expected rejection for bin $badBin")
            } catch (expected: IllegalArgumentException) { /* correct */ }
        }

        // Non-finite and negative gaps.
        for (badGap in listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0)) {
            try {
                RoutineModel.evaluate(34, history, badGap, 10.0, true, true)
                throw AssertionError("expected rejection for gap $badGap")
            } catch (expected: IllegalArgumentException) { /* correct */ }
        }

        // Corrupt history entries.
        val badHistory = history + RoutineObservation(34, Double.NaN)
        try {
            RoutineModel.evaluate(34, badHistory, 10.0, 10.0, true, true)
            throw AssertionError("expected rejection for NaN in history")
        } catch (expected: IllegalArgumentException) { /* correct */ }
    }

    @Test
    fun insufficientHistoryReportsNoThresholdAtAll() {

        // With too little history the model must not invent a baseline. Both the
        // percentile and the effective threshold stay null.
        val result = RoutineModel.evaluate(
            34, List(99) { RoutineObservation(34, 50.0) }, 5000.0, 5000.0, true, true
        )

        assertEquals(RoutineStatus.INSUFFICIENT_HISTORY, result.status)
        assertEquals(99, result.sampleCount)
        assertNull(result.historicalPercentile)
        assertNull(result.effectiveThreshold)

        // One more observation crosses the boundary.
        val justEnough = RoutineModel.evaluate(
            34, List(100) { RoutineObservation(34, 50.0) }, 5000.0, 5000.0, true, true
        )
        assertEquals(RoutineStatus.UNUSUAL_INACTIVITY, justEnough.status)
        assertNotNull(justEnough.effectiveThreshold)
    }

    // ================================================================
    // Part B -- INADEQUATE BEHAVIOUR (the redesign must change this)
    // Each test is EXPECTED TO FAIL after the revised contract lands.
    // ================================================================

    @Test
    fun inadequate_oneInactivityEpisodeCanSupplyTheEntireHistory() {

        // MUST CHANGE. A single uninterrupted inactivity episode, sampled once a
        // minute, produces a run of near-identical growing gaps. Below, 100 readings
        // taken during ONE long episode are accepted as a full history, and the
        // resulting "personal 99th percentile" describes that one episode rather than
        // the distribution of this person's Tuesday mornings.
        //
        // After the redesign this must report insufficient INDEPENDENT history,
        // because it represents one behavioural observation, not one hundred.
        val oneEpisode = List(100) { RoutineObservation(34, 120.0 + it) }

        val result = RoutineModel.evaluate(
            34, oneEpisode, 260.0, 260.0, true, true
        )

        assertEquals(
            "today the model cannot see that these 100 readings are one episode",
            100, result.sampleCount
        )
        assertEquals(RoutineStatus.UNUSUAL_INACTIVITY, result.status)

        // The threshold is set by the top two readings of that single episode:
        // 0.99 * x[98] + 0.01 * x[99] = 0.99 * 218 + 0.01 * 219.
        assertEquals(218.01, result.historicalPercentile!!, tolerance)
    }

    @Test
    fun inadequate_sampleCountIsReadingsNotDistinctObservationDays() {

        // MUST CHANGE. RoutineResult.sampleCount counts readings. At a one-per-minute
        // cadence an hour-of-week bin receives 60 readings per week, so
        // minimumSamples = 100 is reached after about 1.67 weeks -- roughly two
        // Tuesdays -- while reporting a sample count of 100.
        //
        // After the redesign the gate must count DISTINCT OBSERVATION DAYS.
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

        // MUST CHANGE. minutesSinceMotion and minutesSincePhoneUse are non-null
        // Double with require(>= 0.0), so "never observed" has no representation. A
        // caller lacking a motion anchor must pass 0.0, and min() then makes the gap
        // 0.0 forever: the inactivity safety net silently never fires.
        //
        // After the redesign a missing anchor must be explicit and must make the
        // routine pathway UNAVAILABLE, never NORMAL.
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

        // MUST CHANGE. Three materially different conditions return the same value:
        //   away from home            -- benign; Example 5 says no check-in
        //   home context unknown      -- genuinely unknown; must not imply safety
        //   monitoring coverage lost  -- an F7 condition; the circle should be told
        //                                "protection offline"
        // The caller cannot tell them apart, so it cannot act correctly on any of them.
        val history = exampleFiveHistory(34)

        val away = RoutineModel.evaluate(34, history, 130.0, 130.0, false, true)
        val unknown = RoutineModel.evaluate(34, history, 130.0, 130.0, null, true)
        val noCoverage = RoutineModel.evaluate(34, history, 130.0, 130.0, true, false)

        assertEquals(RoutineStatus.CONTEXT_UNAVAILABLE, away.status)
        assertEquals(RoutineStatus.CONTEXT_UNAVAILABLE, unknown.status)
        assertEquals(RoutineStatus.CONTEXT_UNAVAILABLE, noCoverage.status)

        // Safe direction at least: none of them reports NORMAL_ACTIVITY, so unavailable
        // data is not read as evidence the person is fine. That property must be kept.
        for (r in listOf(away, unknown, noCoverage)) {
            assertTrue(
                "unavailable context must never imply safety",
                r.status != RoutineStatus.NORMAL_ACTIVITY
            )
        }
    }

    @Test
    fun inadequate_insufficientHistoryMasksAnUnavailableContext() {

        // MUST CHANGE. The history gate is checked first, so a person who is away
        // from home AND has no history reports INSUFFICIENT_HISTORY. The coverage and
        // context facts are lost. After the redesign the two concerns must be reported
        // independently rather than by precedence.
        val result = RoutineModel.evaluate(
            34, emptyList(), 130.0, 130.0, isAtHome = false,
            monitoringCoverageAvailable = false
        )

        assertEquals(RoutineStatus.INSUFFICIENT_HISTORY, result.status)
        assertEquals(0, result.sampleCount)
    }

    @Test
    fun inadequate_configAcceptsDegenerateSafetyParameters() {

        // MUST CHANGE. percentileProbability = 0.0 makes the threshold the MINIMUM
        // observed gap, and minimumSamples = 1 removes the history gate entirely.
        // Both are accepted today. A safety parameter should not permit this.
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
