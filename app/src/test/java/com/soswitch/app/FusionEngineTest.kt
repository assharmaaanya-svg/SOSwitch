
package com.soswitch.app

import com.soswitch.app.detection.Evidence
import com.soswitch.app.detection.EvidenceGroup
import com.soswitch.app.detection.FusionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionEngineTest {

    private val tolerance = 0.000001
    private val now = 120000L

    @Test
    fun noEvidenceProducesZeroScore() {
        val score = FusionEngine.calculateScore(
            emptyList(), now
        )
        assertEquals(0.0, score, tolerance)
    }

    @Test
    fun singleEvidencePreservesItsScore() {
        val evidence = listOf(
            Evidence("accelerometer",
                EvidenceGroup.IMPACT, now, 4.0)
        )

        assertEquals(
            4.0,
            FusionEngine.calculateScore(evidence, now),
            tolerance
        )
    }

    @Test
    fun correlatedEvidenceIsDiscounted() {
        val evidence = listOf(
            Evidence("accelerometer",
                EvidenceGroup.IMPACT, now, 4.0),
            Evidence("microphone",
                EvidenceGroup.IMPACT, now, 3.0)
        )

        assertEquals(
            4.9,
            FusionEngine.calculateScore(evidence, now),
            tolerance
        )
    }

    @Test
    fun separateGroupsAreCombined() {
        val evidence = listOf(
            Evidence("accelerometer",
                EvidenceGroup.IMPACT, now, 4.0),
            Evidence("microphone",
                EvidenceGroup.IMPACT, now, 3.0),
            Evidence("stillness",
                EvidenceGroup.IMMOBILITY, now, 2.0)
        )

        assertEquals(
            6.9,
            FusionEngine.calculateScore(evidence, now),
            tolerance
        )
    }

    @Test
    fun negativeEvidenceReducesScore() {
        val evidence = listOf(
            Evidence("accelerometer",
                EvidenceGroup.IMPACT, now, 4.0),
            Evidence("user_response",
                EvidenceGroup.RESPONSE, now, -3.0)
        )

        assertEquals(
            1.0,
            FusionEngine.calculateScore(evidence, now),
            tolerance
        )
    }

    @Test
    fun repeatedSourceDoesNotInflateScore() {
        val evidence = listOf(
            Evidence("accelerometer",
                EvidenceGroup.IMPACT, now - 1000L, 6.0),
            Evidence("accelerometer",
                EvidenceGroup.IMPACT, now, 4.0)
        )

        assertEquals(
            4.0,
            FusionEngine.calculateScore(evidence, now),
            tolerance
        )
    }

    @Test
    fun oldEvidenceHasLessInfluence() {
        val recent = listOf(
            Evidence("accelerometer",
                EvidenceGroup.IMPACT, now, 4.0)
        )

        val older = listOf(
            Evidence("accelerometer",
                EvidenceGroup.IMPACT, now - 60000L, 4.0)
        )

        assertTrue(
            FusionEngine.calculateScore(older, now) <
                    FusionEngine.calculateScore(recent, now)
        )
    }

    @Test
    fun evidenceOrderDoesNotChangeScore() {
        val evidence = listOf(
            Evidence("accelerometer",
                EvidenceGroup.IMPACT, now, 4.0),
            Evidence("microphone",
                EvidenceGroup.IMPACT, now, 3.0),
            Evidence("stillness",
                EvidenceGroup.IMMOBILITY, now, 2.0)
        )

        assertEquals(
            FusionEngine.calculateScore(evidence, now),
            FusionEngine.calculateScore(
                evidence.reversed(), now
            ),
            tolerance
        )
    }
}
