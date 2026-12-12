
package com.soswitch.app

import com.soswitch.app.detection.Decision
import com.soswitch.app.detection.DecisionConfig
import com.soswitch.app.detection.DecisionEngine
import org.junit.Assert.assertEquals
import org.junit.Test

class DecisionEngineTest {

    @Test
    fun negativeScoreContinuesMonitoring() {
        assertEquals(
            Decision.CONTINUE_MONITORING,
            DecisionEngine.evaluate(-3.0)
        )
    }

    @Test
    fun zeroScoreContinuesMonitoring() {
        assertEquals(
            Decision.CONTINUE_MONITORING,
            DecisionEngine.evaluate(0.0)
        )
    }

    @Test
    fun justBelowObservationThreshold() {
        assertEquals(
            Decision.CONTINUE_MONITORING,
            DecisionEngine.evaluate(1.999999)
        )
    }

    @Test
    fun exactObservationThreshold() {
        assertEquals(
            Decision.OBSERVE_MORE_CLOSELY,
            DecisionEngine.evaluate(2.0)
        )
    }

    @Test
    fun justAboveObservationThreshold() {
        assertEquals(
            Decision.OBSERVE_MORE_CLOSELY,
            DecisionEngine.evaluate(2.000001)
        )
    }

    @Test
    fun justBelowCheckInThreshold() {
        assertEquals(
            Decision.OBSERVE_MORE_CLOSELY,
            DecisionEngine.evaluate(4.999999)
        )
    }

    @Test
    fun exactCheckInThreshold() {
        assertEquals(
            Decision.INITIATE_CHECK_IN,
            DecisionEngine.evaluate(5.0)
        )
    }

    @Test
    fun justAboveCheckInThreshold() {
        assertEquals(
            Decision.INITIATE_CHECK_IN,
            DecisionEngine.evaluate(5.000001)
        )
    }

    @Test
    fun customThresholdsAreRespected() {

        val config = DecisionConfig(
            observationThreshold = 3.0,
            checkInThreshold = 7.0
        )

        assertEquals(
            Decision.OBSERVE_MORE_CLOSELY,
            DecisionEngine.evaluate(5.0, config)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsReversedThresholds() {
        DecisionConfig(
            observationThreshold = 5.0,
            checkInThreshold = 2.0
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEqualThresholds() {
        DecisionConfig(
            observationThreshold = 5.0,
            checkInThreshold = 5.0
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUndefinedScore() {
        DecisionEngine.evaluate(Double.NaN)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInfiniteScore() {
        DecisionEngine.evaluate(Double.POSITIVE_INFINITY)
    }
}
