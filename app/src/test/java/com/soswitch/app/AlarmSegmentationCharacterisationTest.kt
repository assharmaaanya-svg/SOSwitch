package com.soswitch.app

import com.soswitch.app.detection.AlarmPatternDetector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Characterisation tests for a KNOWN GAP, not a specification.
 *
 * Architecture Part IV.2 requires "at least N repetitions within a 10 s window
 * (illustrative: N = 3)" of a RECOGNISED ALARM BEEP, and warns explicitly that
 * "a single beep from the TV should not count".
 *
 * AlarmPatternDetector currently counts DISTINCT EXACT MILLISECOND TIMESTAMPS. It has
 * no notion of a physical beep event: no minimum temporal separation, no onset or
 * offset, no merging of consecutive positive classifier frames. The tests below pin
 * that behaviour and show both directions in which it diverges from the architecture.
 *
 * Nothing here asserts that the current behaviour is correct. The behaviour is
 * recorded so that an event-segmentation design can replace it deliberately, and so
 * that any segmentation parameter arrives explicitly provisional and validated against
 * representative alarm recordings rather than guessed.
 *
 * All timestamps are synthetic. No real alarm recording has been processed yet.
 */
class AlarmSegmentationCharacterisationTest {

    // ---- Direction 1: one physical beep can satisfy the repetition rule ----

    @Test
    fun threeClassifierFramesFromOneOnsetCurrentlySatisfyTheRepetitionRule() {

        // A 0.96 s YAMNet patch advanced by a 10 ms hop yields many consecutive
        // positive frames for ONE beep. Three of them, 10 ms apart, are enough today.
        val framesFromOneBeep = listOf(1000L, 1010L, 1020L)

        assertTrue(
            "one physical beep currently counts as three",
            AlarmPatternDetector.isPatternDetected(framesFromOneBeep, 1100L)
        )
    }

    @Test
    fun aRealSmokeAlarmBeepsAboutOncePerSecondSoGenuineBeepsAreFarApart() {

        // The T3 temporal pattern of a residential smoke alarm is three ~0.5 s beeps
        // about 0.5 s apart, then a pause. Genuine beeps are therefore separated by
        // hundreds of milliseconds, not tens. The current rule cannot tell the two
        // cases apart: both return true.
        val genuineBeeps = listOf(1000L, 2000L, 3000L)
        val framesFromOneBeep = listOf(1000L, 1010L, 1020L)

        assertTrue(AlarmPatternDetector.isPatternDetected(genuineBeeps, 3100L))
        assertTrue(AlarmPatternDetector.isPatternDetected(framesFromOneBeep, 3100L))
    }

    // ---- Direction 2: exact-millisecond dedup can reject genuine beeps ----

    @Test
    fun beepObservationsSharingAMillisecondCollapseToOne() {

        // Three positive observations, but two land on the same millisecond, so
        // distinct() leaves two and the rule does not fire.
        val threeObservationsTwoTimestamps = listOf(1000L, 1000L, 5000L)

        assertFalse(
            "exact-ms dedup is not event dedup",
            AlarmPatternDetector.isPatternDetected(threeObservationsTwoTimestamps, 5100L)
        )
    }

    // ---- Window boundary ----

    @Test
    fun windowIsInclusiveAtBothEndsSoItSpansTenThousandAndOneMilliseconds() {

        // Part IV.2 says "within a 10 s window". The implementation keeps
        // t >= now - 10000 inclusive, which is 10001 ms wide.
        val atLowerEdge = listOf(10000L, 15000L, 20000L)
        assertTrue(AlarmPatternDetector.isPatternDetected(atLowerEdge, 20000L))

        val oneMillisecondOutside = listOf(9999L, 15000L, 20000L)
        assertFalse(
            "a beep 1 ms before the edge is dropped, leaving only two",
            AlarmPatternDetector.isPatternDetected(oneMillisecondOutside, 20000L)
        )
    }

    @Test
    fun constantsAreTheIllustrativeArchitectureValuesAndRemainUncalibrated() {

        // Pinned so that a change to either is a deliberate, reviewed act.
        // Part IV.2 marks N = 3 as illustrative; the 10 s window is from the same
        // sentence. Neither has been validated against alarm recordings (E6).
        org.junit.Assert.assertEquals(3, AlarmPatternDetector.MINIMUM_BEEPS)
        org.junit.Assert.assertEquals(10000L, AlarmPatternDetector.WINDOW_MS)
    }
}
