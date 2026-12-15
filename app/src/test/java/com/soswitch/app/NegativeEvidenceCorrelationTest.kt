package com.soswitch.app

import com.soswitch.app.detection.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// these tests describe an open research question rather than a specification
//
// the correlation discount only applies to positive evidence, so negative evidence in one
// group is added at full weight. that follows the untested part VI.4 sketch. it matters
// because the response group holds unlock, screen use, steps and speech, which one action
// produces together, so adding them in full overweights the person is fine in exactly the
// direction that can hide an emergency
//
// decision 0002 keeps the current rule until kappa can be estimated from development data,
// and these tests make the asymmetry visible so any change to it fails loudly. the values
// are synthetic
class NegativeEvidenceCorrelationTest {

    private val tolerance = 0.000001

    private val config = DecisionConfig(
        observationThreshold = 2.0,
        checkInThreshold = 2.5
    )

    private fun symmetricallyDiscountedNegativeSum(
        values: List<Double>,
        kappa: Double
    ): Double {
        val sorted = values.sorted()            // most negative first
        if (sorted.isEmpty()) return 0.0
        return sorted[0] + kappa * sorted.drop(1).sum()
    }

    @Test
    fun correlatedNegativeEvidenceInOneGroupIsSummedRawNotDiscounted() {

        // one act of picking up and unlocking the phone seen by three response sources
        val oneUnlockEvent = listOf(
            Evidence("unlock", EvidenceGroup.RESPONSE, 0L, -3.0),
            Evidence("screen_on", EvidenceGroup.RESPONSE, 0L, -1.0),
            Evidence("step_detected", EvidenceGroup.RESPONSE, 0L, -1.0)
        )

        val actual = FusionEngine.calculateScore(oneUnlockEvent, 0L)

        assertEquals(-5.0, actual, tolerance)

        // what a symmetric rule with kappa 0.30 would give
        val symmetric = symmetricallyDiscountedNegativeSum(
            oneUnlockEvent.map { it.logLikelihoodRatio },
            FusionConfig.forGroup(EvidenceGroup.RESPONSE).correlationDiscount
        )

        assertEquals(-3.6, symmetric, tolerance)

        // one physical event adds 1.40 log odds of extra suppression
        assertEquals(1.40, symmetric - actual, tolerance)
        assertTrue(
            "raw summing must be the more suppressive of the two",
            actual < symmetric
        )
    }

    @Test
    fun correlatedNegativeEvidenceCanSuppressAnOtherwiseSufficientCheckIn() {

        // example 1 from part VI.5 reaches 2.943859 at 45 s and crosses the 2.5 threshold
        val fallEvidence = listOf(
            Evidence("imu_impact", EvidenceGroup.IMPACT, 0L, 2.0),
            Evidence("impact_sound", EvidenceGroup.IMPACT, 0L, 1.5),
            Evidence("post_impact_stillness", EvidenceGroup.IMMOBILITY, 45000L, 1.2),
            Evidence("no_phone_use", EvidenceGroup.IMMOBILITY, 45000L, 0.2)
        )

        assertEquals(
            2.943859,
            FusionEngine.calculateScore(fallEvidence, 45000L),
            tolerance
        )

        // three weak correlated response signals from one spurious event at the same moment
        val correlatedNegatives = listOf(
            Evidence("screen_on", EvidenceGroup.RESPONSE, 45000L, -0.2),
            Evidence("unlock", EvidenceGroup.RESPONSE, 45000L, -0.2),
            Evidence("step_detected", EvidenceGroup.RESPONSE, 45000L, -0.2)
        )

        val withNegatives = FusionEngine.calculateScore(
            fallEvidence + correlatedNegatives,
            45000L
        )

        // adding them in full subtracts 0.6 and drops the score below the threshold
        assertEquals(2.343859, withNegatives, tolerance)
        assertEquals(
            Decision.OBSERVE_MORE_CLOSELY,
            DecisionEngine.evaluate(withNegatives, config)
        )

        // a symmetric rule would subtract only 0.32 and the check in would still start
        val discountedNegative = symmetricallyDiscountedNegativeSum(
            correlatedNegatives.map { it.logLikelihoodRatio },
            FusionConfig.forGroup(EvidenceGroup.RESPONSE).correlationDiscount
        )
        assertEquals(-0.32, discountedNegative, tolerance)

        val hypothetical = 2.943858733037882 + discountedNegative
        assertEquals(2.623859, hypothetical, tolerance)
        assertEquals(
            Decision.INITIATE_CHECK_IN,
            DecisionEngine.evaluate(hypothetical, config)
        )

        // the threshold sits between the two, so the rule decides this case, and which rule
        // is right is a question for calibration and the part VI.8 ablations
        assertTrue(withNegatives < config.checkInThreshold)
        assertTrue(hypothetical >= config.checkInThreshold)
    }

    @Test
    fun negativeEvidenceInShortTauGroupExpiresSoonerThanPositiveEvidence() {

        // reassuring evidence decays twice as fast as impact evidence, so the balance shifts
        // towards concern without any new evidence
        val evidence = listOf(
            Evidence("imu_impact", EvidenceGroup.IMPACT, 0L, 2.0),
            Evidence("unlock", EvidenceGroup.RESPONSE, 0L, -1.0)
        )

        val atZero = FusionEngine.calculateScore(evidence, 0L)
        val atSixty = FusionEngine.calculateScore(evidence, 60000L)
        val atOneTwenty = FusionEngine.calculateScore(evidence, 120000L)

        assertEquals(1.0, atZero, tolerance)

        // 2*exp(-60/120) - 1*exp(-60/60) = 1.213061 - 0.367879
        assertEquals(0.845182, atSixty, tolerance)

        // 2*exp(-1) - 1*exp(-2) = 0.735759 - 0.135335
        assertEquals(0.600424, atOneTwenty, tolerance)

        // the score still falls because the positive term dominates, but the ratio of
        // reassurance to concern collapses
        val reassuranceShareAtZero = 1.0 / 2.0
        val reassuranceShareAtOneTwenty = 0.135335283 / 0.735758882
        assertTrue(reassuranceShareAtOneTwenty < reassuranceShareAtZero)
    }
}
