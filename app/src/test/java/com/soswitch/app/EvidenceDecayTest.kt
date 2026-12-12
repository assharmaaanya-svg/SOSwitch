
package com.soswitch.app

import com.soswitch.app.detection.EvidenceDecay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp

class EvidenceDecayTest {

    private val tolerance = 0.000001

    @Test
    fun zeroElapsedTimePreservesEvidence() {

        val result = EvidenceDecay.calculate(
            5.0, 0.0, 120.0
        )

        assertEquals(5.0, result, tolerance)
    }

    @Test
    fun oneTimeConstantLeavesExpectedEvidence() {

        val result = EvidenceDecay.calculate(
            5.0, 120.0, 120.0
        )

        assertEquals(
            5.0 / exp(1.0),
            result,
            tolerance
        )
    }

    @Test
    fun evidenceDecreasesOverTime() {

        val earlier = EvidenceDecay.calculate(
            5.0, 30.0, 120.0
        )

        val later = EvidenceDecay.calculate(
            5.0, 60.0, 120.0
        )

        assertTrue(later < earlier)
    }

    @Test
    fun negativeEvidenceRetainsItsSign() {

        val result = EvidenceDecay.calculate(
            -5.0, 120.0, 120.0
        )

        assertEquals(
            -5.0 / exp(1.0),
            result,
            tolerance
        )

        assertTrue(result < 0.0)
    }

    @Test
    fun oldEvidenceApproachesZero() {

        val result = EvidenceDecay.calculate(
            5.0, 2400.0, 120.0
        )

        assertTrue(result < tolerance)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroTimeConstant() {

        EvidenceDecay.calculate(5.0, 60.0, 0.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeElapsedTime() {

        EvidenceDecay.calculate(5.0, -60.0, 120.0)
    }
}
