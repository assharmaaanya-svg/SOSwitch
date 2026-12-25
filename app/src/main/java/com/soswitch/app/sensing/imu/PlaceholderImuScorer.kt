package com.soswitch.app.sensing.imu

import com.soswitch.app.detection.Evidence
import com.soswitch.app.detection.EvidenceGroup

// this is not a model and its numbers are not log likelihood ratios. they are copied from
// the architecture's illustrative worked example in part VI (impact 2.0, stillness 1.2) so
// that the fusion engine behaves as already documented while M1 does not exist. the rule is
// to be deleted when M1 lands, not tuned
object PlaceholderImuScorer {

    const val SOURCE = "imu-placeholder-unvalidated"
    const val IMPACT_PLACEHOLDER = 2.0
    const val IMMOBILITY_PLACEHOLDER = 1.2
    const val STILLNESS_LIMIT_G = 0.05

    fun evidence(features: ImpactFeatures, config: ImpactFeatureConfig = ImpactFeatureConfig()): List<Evidence> {
        if (!features.valid || features.peakSvmG <= config.gateG) return emptyList()
        val timeMs = features.peakTimestampNs / 1_000_000
        val out = mutableListOf(Evidence(SOURCE, EvidenceGroup.IMPACT, timeMs, IMPACT_PLACEHOLDER))
        val still = features.postStillnessStdG
        if (still != null && still < STILLNESS_LIMIT_G) {
            out += Evidence(SOURCE, EvidenceGroup.IMMOBILITY, timeMs, IMMOBILITY_PLACEHOLDER)
        }
        return out
    }
}
