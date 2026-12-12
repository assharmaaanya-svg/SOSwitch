package com.soswitch.app

import com.soswitch.app.detection.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Characterisation tests for an OPEN RESEARCH QUESTION, not a specification.
 *
 * FusionEngine applies the correlation discount kappa to co-firing POSITIVE evidence
 * only. Negative evidence inside one correlation group is summed at full weight.
 *
 * This is faithful to the Part VI.4 reference sketch, where combine() filters
 * `e.lambda > 0` and the negatives are added by a separate `sum(negatives(t))`.
 * That sketch is labelled UNTESTED in the architecture.
 *
 * The asymmetry matters because Part VI.1 defines G_response as "Unlock, screen use,
 * steps, normal speech" -- several signals that one physical act produces at once,
 * grouped precisely BECAUSE they are correlated. Summing them raw therefore
 * over-weights "the person is fine" in exactly the direction that suppresses a
 * check-in, which is the direction that can mask a real emergency.
 *
 * Decision (12 Dec 2026, docs/decisions/0002): keep the positive-only discount.
 * Changing it moves the operating point and requires kappa estimated from
 * development data per Part VI.6 step 2. These tests exist so the asymmetry is
 * visible and measured rather than accidental, and so that any future change to it
 * fails loudly here.
 *
 * All lambda values below are synthetic and chosen to expose the arithmetic. They
 * are not calibrated and carry no claim about real detection behaviour.
 */
class NegativeEvidenceCorrelationTest {

    private val tolerance = 0.000001

    private val config = DecisionConfig(
        observationThreshold = 2.0,
        checkInThreshold = 2.5
    )

    /** Mirror of the positive rule, applied to negatives. Reference only; not used in production. */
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

        // One physical act -- the person picks up and unlocks the phone -- observed
        // by three separate G_response sources.
        val oneUnlockEvent = listOf(
            Evidence("unlock", EvidenceGroup.RESPONSE, 0L, -3.0),
            Evidence("screen_on", EvidenceGroup.RESPONSE, 0L, -1.0),
            Evidence("step_detected", EvidenceGroup.RESPONSE, 0L, -1.0)
        )

        val actual = FusionEngine.calculateScore(oneUnlockEvent, 0L)

        // Current behaviour: full-weight sum.
        assertEquals(-5.0, actual, tolerance)

        // What a symmetric correlation-aware rule would give, with kappa = 0.30.
        val symmetric = symmetricallyDiscountedNegativeSum(
            oneUnlockEvent.map { it.logLikelihoodRatio },
            FusionConfig.forGroup(EvidenceGroup.RESPONSE).correlationDiscount
        )

        assertEquals(-3.6, symmetric, tolerance)

        // The gap is 1.40 log-odds of extra suppression from one physical event.
        assertEquals(1.40, symmetric - actual, tolerance)
        assertTrue(
            "raw summing must be the more suppressive of the two",
            actual < symmetric
        )
    }

    @Test
    fun correlatedNegativeEvidenceCanSuppressAnOtherwiseSufficientCheckIn() {

        // Architecture Part VI.5 Example 1, which reaches 2.943859 at t = 45 s and
        // crosses theta_check = 2.5.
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

        // Now add three weak, mutually correlated G_response signals from a single
        // spurious event at the same instant.
        val correlatedNegatives = listOf(
            Evidence("screen_on", EvidenceGroup.RESPONSE, 45000L, -0.2),
            Evidence("unlock", EvidenceGroup.RESPONSE, 45000L, -0.2),
            Evidence("step_detected", EvidenceGroup.RESPONSE, 45000L, -0.2)
        )

        val withNegatives = FusionEngine.calculateScore(
            fallEvidence + correlatedNegatives,
            45000L
        )

        // Raw summing subtracts the full 0.6 and drops the score below theta_check.
        assertEquals(2.343859, withNegatives, tolerance)
        assertEquals(
            Decision.OBSERVE_MORE_CLOSELY,
            DecisionEngine.evaluate(withNegatives, config)
        )

        // Under a symmetric rule the same three signals would subtract only 0.32,
        // and the check-in would still start.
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

        // theta_check sits between the two, so the choice of rule decides the outcome
        // for this synthetic case. Which rule is correct is an empirical question for
        // calibration and the Part VI.8 ablations.
        assertTrue(withNegatives < config.checkInThreshold)
        assertTrue(hypothetical >= config.checkInThreshold)
    }

    @Test
    fun negativeEvidenceInShortTauGroupExpiresSoonerThanPositiveEvidence() {

        // RESPONSE has tau = 60 s and IMPACT tau = 120 s, so the reassuring evidence
        // fades twice as fast as the worrying evidence. The score therefore RISES with
        // no new evidence at all. This is a direct consequence of per-group decay and
        // is worth seeing explicitly.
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

        // Monotonically decreasing here because the positive term still dominates,
        // but the RATIO of reassurance to concern collapses.
        val reassuranceShareAtZero = 1.0 / 2.0
        val reassuranceShareAtOneTwenty = 0.135335283 / 0.735758882
        assertTrue(reassuranceShareAtOneTwenty < reassuranceShareAtZero)
    }
}
