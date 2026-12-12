
package com.soswitch.app

import com.soswitch.app.detection.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchitectureScenarioTest {

    private val tolerance = 0.000001

    private val config = DecisionConfig(
        observationThreshold = 2.0,
        checkInThreshold = 2.5
    )

    private val initialEvidence = listOf(
        Evidence(
            "imu_impact",
            EvidenceGroup.IMPACT,
            0L,
            2.0
        ),
        Evidence(
            "impact_sound",
            EvidenceGroup.IMPACT,
            0L,
            1.5
        )
    )

    @Test
    fun initialImpactDoesNotTriggerCheckIn() {

        val score = FusionEngine.calculateScore(
            initialEvidence, 0L
        )

        assertEquals(2.45, score, tolerance)

        assertEquals(
            Decision.OBSERVE_MORE_CLOSELY,
            DecisionEngine.evaluate(score, config)
        )
    }

    @Test
    fun subsequentImmobilityTriggersCheckIn() {

        val evidence = initialEvidence + listOf(
            Evidence(
                "post_impact_stillness",
                EvidenceGroup.IMMOBILITY,
                45000L,
                1.2
            ),
            Evidence(
                "no_phone_use",
                EvidenceGroup.IMMOBILITY,
                45000L,
                0.2
            )
        )

        val score = FusionEngine.calculateScore(
            evidence, 45000L
        )

        assertEquals(
            2.943859, score, tolerance
        )

        assertEquals(
            Decision.INITIATE_CHECK_IN,
            DecisionEngine.evaluate(score, config)
        )
    }

    @Test
    fun naiveAdditionTriggersEarlierCheckIn() {

        val naiveScore = initialEvidence.sumOf {
            it.logLikelihoodRatio
        }

        val fusedScore = FusionEngine.calculateScore(
            initialEvidence, 0L
        )

        assertEquals(3.5, naiveScore, tolerance)

        assertTrue(naiveScore > fusedScore)

        assertEquals(
            Decision.INITIATE_CHECK_IN,
            DecisionEngine.evaluate(naiveScore, config)
        )

        assertEquals(
            Decision.OBSERVE_MORE_CLOSELY,
            DecisionEngine.evaluate(fusedScore, config)
        )
    }
}
