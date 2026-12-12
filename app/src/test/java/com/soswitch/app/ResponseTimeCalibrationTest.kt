
package com.soswitch.app

import com.soswitch.app.detection.ResponseTimeCalibration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResponseTimeCalibrationTest {

    private val tolerance = 0.000001

    private val exampleTimes = listOf(
        8.0, 12.0, 9.0, 15.0, 18.0,
        11.0, 22.0, 14.0, 30.0, 16.0
    )

    @Test
    fun calculates95thPercentileCorrectly() {

        val result = ResponseTimeCalibration.percentile(
            exampleTimes, 0.95
        )

        assertEquals(26.4, result, tolerance)
    }

    @Test
    fun calculatesMedianCorrectly() {

        val result = ResponseTimeCalibration.percentile(
            exampleTimes, 0.50
        )

        assertEquals(14.5, result, tolerance)
    }

    @Test
    fun zeroPercentileReturnsMinimum() {

        assertEquals(
            8.0,
            ResponseTimeCalibration.percentile(
                exampleTimes, 0.0
            ),
            tolerance
        )
    }

    @Test
    fun hundredthPercentileReturnsMaximum() {

        assertEquals(
            30.0,
            ResponseTimeCalibration.percentile(
                exampleTimes, 1.0
            ),
            tolerance
        )
    }

    @Test
    fun inputOrderDoesNotAffectPercentile() {

        assertEquals(
            ResponseTimeCalibration.percentile(
                exampleTimes, 0.95
            ),
            ResponseTimeCalibration.percentile(
                exampleTimes.reversed(), 0.95
            ),
            tolerance
        )
    }

    @Test
    fun identicalResponseTimesRemainIdentical() {

        val values = List(10) { 15.0 }

        assertEquals(
            15.0,
            ResponseTimeCalibration.percentile(
                values, 0.95
            ),
            tolerance
        )
    }

    @Test
    fun minimumCountdownIsThirtySeconds() {

        val values = List(10) { 5.0 }

        assertEquals(
            30000L,
            ResponseTimeCalibration
                .calculateCheckInDuration(values)
        )
    }

    @Test
    fun slowerUserReceivesLongerCountdown() {

        val values = List(10) { 40.0 }

        assertEquals(
            60000L,
            ResponseTimeCalibration
                .calculateCheckInDuration(values)
        )
    }

    @Test
    fun exampleProducesExpectedCountdown() {

        val result = ResponseTimeCalibration
            .calculateCheckInDuration(exampleTimes)

        assertTrue(result in 39600L..39601L)
    }

    @Test
    fun slowerResponsesCannotReduceCountdown() {

        val faster = List(10) { 25.0 }
        val slower = List(10) { 45.0 }

        assertTrue(
            ResponseTimeCalibration
                .calculateCheckInDuration(slower) >
                    ResponseTimeCalibration
                        .calculateCheckInDuration(faster)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInsufficientTrials() {

        ResponseTimeCalibration
            .calculateCheckInDuration(
                listOf(10.0, 12.0)
            )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeResponseTime() {

        ResponseTimeCalibration.percentile(
            listOf(10.0, -5.0, 20.0), 0.95
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUndefinedResponseTime() {

        ResponseTimeCalibration.percentile(
            listOf(10.0, Double.NaN), 0.95
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidPercentile() {

        ResponseTimeCalibration.percentile(
            exampleTimes, 1.5
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyDataset() {

        ResponseTimeCalibration.percentile(
            emptyList(), 0.95
        )
    }
}
