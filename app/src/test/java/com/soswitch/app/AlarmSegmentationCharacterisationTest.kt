package com.soswitch.app

import com.soswitch.app.detection.AlarmPatternDetector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// these tests describe a known gap rather than a specification
//
// part IV.2 asks for at least three recognised alarm beeps within 10 s and warns that a
// single beep from the tv should not count. the detector counts distinct millisecond
// timestamps and has no idea of a physical beep, so these tests pin both ways that differs
// from the architecture until a segmentation design replaces it with parameters checked
// against real alarm recordings. all timestamps are synthetic
class AlarmSegmentationCharacterisationTest {

    // one physical beep can satisfy the repetition rule

    @Test
    fun threeClassifierFramesFromOneOnsetCurrentlySatisfyTheRepetitionRule() {

        // a 0.96 s yamnet patch moving in 10 ms hops gives many positive frames for one beep,
        // and three of them 10 ms apart are enough today
        val framesFromOneBeep = listOf(1000L, 1010L, 1020L)

        assertTrue(
            "one physical beep currently counts as three",
            AlarmPatternDetector.isPatternDetected(framesFromOneBeep, 1100L)
        )
    }

    @Test
    fun aRealSmokeAlarmBeepsAboutOncePerSecondSoGenuineBeepsAreFarApart() {

        // a smoke alarm's T3 pattern is three half second beeps about half a second apart,
        // so real beeps are hundreds of milliseconds apart, yet the rule treats both cases alike
        val genuineBeeps = listOf(1000L, 2000L, 3000L)
        val framesFromOneBeep = listOf(1000L, 1010L, 1020L)

        assertTrue(AlarmPatternDetector.isPatternDetected(genuineBeeps, 3100L))
        assertTrue(AlarmPatternDetector.isPatternDetected(framesFromOneBeep, 3100L))
    }

    // removing exact duplicate timestamps can reject genuine beeps

    @Test
    fun beepObservationsSharingAMillisecondCollapseToOne() {

        // two of three observations share a millisecond so only two remain and nothing fires
        val threeObservationsTwoTimestamps = listOf(1000L, 1000L, 5000L)

        assertFalse(
            "exact-ms dedup is not event dedup",
            AlarmPatternDetector.isPatternDetected(threeObservationsTwoTimestamps, 5100L)
        )
    }

    // window boundary

    @Test
    fun windowIsInclusiveAtBothEndsSoItSpansTenThousandAndOneMilliseconds() {

        // the inclusive check keeps t >= now - 10000, so the window is really 10001 ms wide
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

        // both values are illustrative in part IV.2 and unvalidated until E6, so changing
        // either should be a reviewed decision
        org.junit.Assert.assertEquals(3, AlarmPatternDetector.MINIMUM_BEEPS)
        org.junit.Assert.assertEquals(10000L, AlarmPatternDetector.WINDOW_MS)
    }
}
