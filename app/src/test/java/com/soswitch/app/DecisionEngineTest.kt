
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
            DecisionEngine.evaluate(2.499999)
        )
    }

    @Test
    fun exactCheckInThreshold() {
        assertEquals(
            Decision.INITIATE_CHECK_IN,
            DecisionEngine.evaluate(2.5)
        )
    }

    @Test
    fun justAboveCheckInThreshold() {
        assertEquals(
            Decision.INITIATE_CHECK_IN,
            DecisionEngine.evaluate(2.500001)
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

    @Test
    fun defaultThresholdsAreTheIllustrativeArchitectureValues() {

        // 2.5 is the uncalibrated illustrative threshold from part VI.5, pinned so any
        // change is deliberate
        val defaults = DecisionConfig()

        assertEquals(2.0, defaults.observationThreshold, 0.0)
        assertEquals(2.5, defaults.checkInThreshold, 0.0)
    }

    @Test
    fun theControllerUsesTheSameThresholdsAsAStandaloneEvaluation() {

        // decision 0003 fixed a default of 5.0 that disagreed with the controller's 2.5, and a
        // score between the two is what exposed it
        val score = 2.943858733037882   // example 1 of part VI.5 at 45 s

        assertEquals(
            Decision.INITIATE_CHECK_IN,
            DecisionEngine.evaluate(score)
        )

        val controller = com.soswitch.app.detection.DetectionController()
        val result = controller.evaluate(0L)

        // an empty store scores zero, so this only checks the controller uses the shared config
        assertEquals(Decision.CONTINUE_MONITORING, result.decision)
        assertEquals(
            Decision.INITIATE_CHECK_IN,
            DecisionEngine.evaluate(score, DecisionConfig())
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
