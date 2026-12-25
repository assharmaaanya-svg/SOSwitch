package com.soswitch.app.sensing.imu

import com.soswitch.app.detection.Evidence

// what the service will feed accelerometer samples into once IMU evidence is wired. it keeps
// the sensor callback ignorant of features and scores, so a v2 pipeline can replace the
// baseline behind the same interface without touching the service
interface ImuPipeline {
    fun onSample(sample: ImuSample): List<ProposedEvidence>
    val counters: ImuPipelineCounters
}

data class ImuPipelineCounters(
    val samples: Long,
    val outOfOrder: Int,
    val invalid: Int,
    val candidates: Long,
    val invalidCandidates: Long
)

// the 249e5c4 baseline behind the pipeline interface: the candidate detector, then the
// placeholder scorer. its evidence is marked with the placeholder source, which the gate never
// admits. sensorToControllerMs maps sensor timestamps onto the clock DetectionController uses;
// android does not promise the two share a base, which X1 is meant to measure, so the mapping
// is supplied by the caller and not assumed here
class BaselineImuPipeline(
    private val config: ImpactFeatureConfig = ImpactFeatureConfig(),
    private val sensorToControllerMs: (Long) -> Long = { it / 1_000_000 }
) : ImuPipeline {

    private val detector = ImpactCandidateDetector(config)
    private var samples = 0L
    private var candidates = 0L
    private var invalidCandidates = 0L

    override val counters: ImuPipelineCounters
        get() = ImuPipelineCounters(
            samples, detector.outOfOrderSamples, detector.invalidSamples, candidates, invalidCandidates
        )

    override fun onSample(sample: ImuSample): List<ProposedEvidence> {
        samples++
        val features = detector.add(sample) ?: return emptyList()
        candidates++
        if (!features.valid) invalidCandidates++
        val timeMs = sensorToControllerMs(features.peakTimestampNs)
        return PlaceholderImuScorer.evidence(features, config).map {
            ProposedEvidence(
                Evidence(it.source, it.group, timeMs, it.logLikelihoodRatio),
                PlaceholderImuScorer.SOURCE,
                features
            )
        }
    }
}

// splits proposed evidence between the live sink, which feeds DetectionController, and the
// shadow sink, which only records. with the gate as it is every proposal goes to the shadow
// sink, which is how placeholder scores are kept away from check ins and alerts
class ImuEvidenceRouter(
    private val pipeline: ImuPipeline,
    private val live: (Evidence) -> Unit,
    private val shadow: (ProposedEvidence) -> Unit,
    private val allowedScorers: Set<String> = ImuEvidenceGate.liveScorers
) {
    var liveCount = 0L
        private set
    var shadowCount = 0L
        private set

    fun onSample(sample: ImuSample) {
        for (proposed in pipeline.onSample(sample)) {
            if (ImuEvidenceGate.admitsLive(proposed, allowedScorers)) {
                liveCount++
                live(proposed.evidence)
            } else {
                shadowCount++
                shadow(proposed)
            }
        }
    }
}
