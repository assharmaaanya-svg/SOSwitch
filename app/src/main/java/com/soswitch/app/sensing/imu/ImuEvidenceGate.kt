package com.soswitch.app.sensing.imu

import com.soswitch.app.detection.Evidence

// evidence an imu scorer proposes, with the scorer that produced it and the features behind
// it, so a shadow log can show why the number exists
data class ProposedEvidence(
    val evidence: Evidence,
    val scorerId: String,
    val features: ImpactFeatures
)

// the only way imu evidence reaches live detection. a scorer is admitted by being named in
// liveScorers, which is empty, so no scorer is live today. the decision rests on this list
// alone and not on anything the evidence says about itself, so a placeholder cannot promote
// itself by mistake or by a typo in a flag
//
// adding a scorer here is a decision for Aanya, made only after the scorer has calibrated
// output on held out data as Part VII requires. it is not an engineering default
object ImuEvidenceGate {

    val liveScorers: Set<String> = emptySet()

    fun admitsLive(proposed: ProposedEvidence, allowed: Set<String> = liveScorers): Boolean =
        proposed.scorerId in allowed &&
            proposed.scorerId != PlaceholderImuScorer.SOURCE &&
            proposed.evidence.source == proposed.scorerId
}
