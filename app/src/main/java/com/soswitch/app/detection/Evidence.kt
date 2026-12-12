
package com.soswitch.app.detection

enum class EvidenceGroup {
    IMPACT,
    IMMOBILITY,
    VOICE,
    ALARM,
    ROUTINE,
    RESPONSE
}

data class Evidence(
    val source: String,
    val group: EvidenceGroup,
    val timestampMs: Long,
    val logLikelihoodRatio: Double
)
