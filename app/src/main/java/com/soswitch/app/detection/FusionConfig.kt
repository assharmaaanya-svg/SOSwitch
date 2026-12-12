
package com.soswitch.app.detection

data class GroupConfig(
    val timeConstantSeconds: Double,
    val correlationDiscount: Double
) {
    init {
        require(timeConstantSeconds.isFinite())
        require(timeConstantSeconds > 0.0)
        require(correlationDiscount in 0.0..1.0)
    }
}

object FusionConfig {

    private val groups = mapOf(

        EvidenceGroup.IMPACT to
                GroupConfig(120.0, 0.30),

        EvidenceGroup.IMMOBILITY to
                GroupConfig(60.0, 0.30),

        EvidenceGroup.VOICE to
                GroupConfig(120.0, 0.20),

        EvidenceGroup.ALARM to
                GroupConfig(90.0, 0.20),

        EvidenceGroup.ROUTINE to
                GroupConfig(300.0, 0.30),

        EvidenceGroup.RESPONSE to
                GroupConfig(60.0, 0.30)
    )

    fun forGroup(group: EvidenceGroup): GroupConfig {
        return groups.getValue(group)
    }
}
