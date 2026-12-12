
package com.soswitch.app

import com.soswitch.app.detection.AlarmPatternDetector
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class AlarmPatternDetectorTest {

    @Test
    fun emptyEvidenceDoesNotDetectAlarm() {

        assertFalse(
            AlarmPatternDetector.isPatternDetected(
                emptyList(),
                10000L
            )
        )
    }

    @Test
    fun singleBeepDoesNotDetectAlarm() {

        assertFalse(
            AlarmPatternDetector.isPatternDetected(
                listOf(5000L),
                10000L
            )
        )
    }

    @Test
    fun twoBeepsAreInsufficient() {

        assertFalse(
            AlarmPatternDetector.isPatternDetected(
                listOf(2000L, 6000L),
                10000L
            )
        )
    }

    @Test
    fun threeRecentBeepsDetectAlarm() {

        assertTrue(
            AlarmPatternDetector.isPatternDetected(
                listOf(2000L, 6000L, 9000L),
                10000L
            )
        )
    }

    @Test
    fun moreThanThreeBeepsDetectAlarm() {

        assertTrue(
            AlarmPatternDetector.isPatternDetected(
                listOf(
                    1000L,
                    3000L,
                    5000L,
                    7000L
                ),
                10000L
            )
        )
    }

    @Test
    fun exactTenSecondBoundaryIsIncluded() {

        assertTrue(
            AlarmPatternDetector.isPatternDetected(
                listOf(0L, 5000L, 10000L),
                10000L
            )
        )
    }

    @Test
    fun oneMillisecondBeyondWindowIsExcluded() {

        assertFalse(
            AlarmPatternDetector.isPatternDetected(
                listOf(0L, 5000L, 10000L),
                10001L
            )
        )
    }

    @Test
    fun duplicateTimestampsAreNotSeparateBeeps() {

        assertFalse(
            AlarmPatternDetector.isPatternDetected(
                listOf(2000L, 2000L, 2000L),
                5000L
            )
        )
    }

    @Test
    fun duplicateAndDistinctBeepsAreHandled() {

        assertTrue(
            AlarmPatternDetector.isPatternDetected(
                listOf(
                    2000L,
                    2000L,
                    6000L,
                    9000L
                ),
                10000L
            )
        )
    }

    @Test
    fun widelySeparatedBeepsDoNotDetectAlarm() {

        assertFalse(
            AlarmPatternDetector.isPatternDetected(
                listOf(1000L, 15000L, 28000L),
                28000L
            )
        )
    }

    @Test
    fun inputOrderDoesNotChangeDetection() {

        val ordered = listOf(
            2000L,
            6000L,
            9000L
        )

        val unordered = listOf(
            9000L,
            2000L,
            6000L
        )

        assertTrue(
            AlarmPatternDetector.isPatternDetected(
                ordered,
                10000L
            ) ==
                    AlarmPatternDetector.isPatternDetected(
                        unordered,
                        10000L
                    )
        )
    }

    @Test
    fun earlyMonitoringWindowWorks() {

        assertTrue(
            AlarmPatternDetector.isPatternDetected(
                listOf(100L, 500L, 900L),
                1000L
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFutureBeepTimestamp() {

        AlarmPatternDetector.isPatternDetected(
            listOf(15000L),
            10000L
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeBeepTimestamp() {

        AlarmPatternDetector.isPatternDetected(
            listOf(-1000L),
            10000L
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeEvaluationTime() {

        AlarmPatternDetector.isPatternDetected(
            emptyList(),
            -1000L
        )
    }
}
