package com.soswitch.app.sensing.imu

import com.soswitch.app.detection.DetectionController
import com.soswitch.app.detection.Evidence
import com.soswitch.app.detection.EvidenceGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImuEvidenceGateTest {

    private val g0 = STANDARD_GRAVITY
    private val step = 20_000_000L

    // flat, one 3 g sample at 3 s, then still on its edge: the placeholder gives IMPACT 2.0 and
    // IMMOBILITY 1.2, which together would pass the 2.5 check in threshold if they were fused
    private fun impactStream(): List<ImuSample> = (0..325).map { i ->
        val t = i * step
        when {
            i < 150 -> ImuSample(t, 0.0, 0.0, g0)
            i == 150 -> ImuSample(t, 0.0, 0.0, 3.0 * g0)
            else -> ImuSample(t, g0, 0.0, 0.0)
        }
    }

    private fun proposed(source: String, scorer: String) = ProposedEvidence(
        Evidence(source, EvidenceGroup.IMPACT, 0, 2.0), scorer,
        ImpactFeatures(0, 3.0, 1.0, 100.0, 90.0, 0.0, 20.0, null)
    )

    @Test
    fun noScorerIsLiveToday() {
        assertTrue(ImuEvidenceGate.liveScorers.isEmpty())
    }

    @Test
    fun thePlaceholderIsRefusedEvenWhenSomeoneListsIt() {
        val p = proposed(PlaceholderImuScorer.SOURCE, PlaceholderImuScorer.SOURCE)
        assertFalse(ImuEvidenceGate.admitsLive(p, setOf(PlaceholderImuScorer.SOURCE)))
    }

    @Test
    fun aListedScorerIsAdmittedOnlyForItsOwnEvidence() {
        assertTrue(ImuEvidenceGate.admitsLive(proposed("m1-v1", "m1-v1"), setOf("m1-v1")))
        assertFalse(ImuEvidenceGate.admitsLive(proposed("m1-v1", "m1-v1"), emptySet()))
        assertFalse(ImuEvidenceGate.admitsLive(proposed("other", "m1-v1"), setOf("m1-v1")))
    }

    @Test
    fun placeholderEvidenceGoesToShadowAndNeverReachesTheController() {
        val controller = DetectionController()
        val shadow = mutableListOf<ProposedEvidence>()
        val router = ImuEvidenceRouter(
            BaselineImuPipeline(),
            live = { controller.addEvidence(it, it.timestampMs) },
            shadow = { shadow += it }
        )
        impactStream().forEach(router::onSample)

        assertEquals(0L, router.liveCount)
        assertEquals(2L, router.shadowCount)
        assertEquals(listOf(EvidenceGroup.IMPACT, EvidenceGroup.IMMOBILITY), shadow.map { it.evidence.group })
        assertTrue(shadow.all { it.scorerId == PlaceholderImuScorer.SOURCE })
        assertEquals(3000L, shadow.first().evidence.timestampMs)
        val result = controller.evaluate(4000L)
        assertEquals(0, result.activeEvidenceCount)
        assertEquals(0.0, result.evidenceScore, 0.0)
    }

    @Test
    fun theSensorClockMappingIsApplied() {
        val shadow = mutableListOf<ProposedEvidence>()
        val router = ImuEvidenceRouter(
            BaselineImuPipeline(sensorToControllerMs = { it / 1_000_000 + 500 }),
            live = {}, shadow = { shadow += it }
        )
        impactStream().forEach(router::onSample)
        assertEquals(3500L, shadow.first().evidence.timestampMs)
    }

    @Test
    fun countersReportSamplesCandidatesAndBadInput() {
        val pipeline = BaselineImuPipeline()
        val s = impactStream().toMutableList()
        s.add(200, ImuSample(199 * step, 0.0, 0.0, g0))
        s.add(10, ImuSample(9 * step + 1, Double.NaN, 0.0, 0.0))
        s.forEach { pipeline.onSample(it) }
        val c = pipeline.counters
        assertEquals(328L, c.samples)
        assertEquals(1, c.outOfOrder)
        assertEquals(1, c.invalid)
        assertEquals(1L, c.candidates)
        assertEquals(0L, c.invalidCandidates)
    }
}
