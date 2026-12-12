
package com.soswitch.app.detection

enum class Decision {
    CONTINUE_MONITORING,
    OBSERVE_MORE_CLOSELY,
    INITIATE_CHECK_IN
}

data class DecisionConfig(
    val observationThreshold: Double = 2.0,
    val checkInThreshold: Double = 5.0
) {
    init {
        require(observationThreshold.isFinite())
        require(checkInThreshold.isFinite())
        require(observationThreshold > 0.0)
        require(checkInThreshold > observationThreshold)
    }
}

object DecisionEngine {

    fun evaluate(
        score: Double,
        config: DecisionConfig = DecisionConfig()
    ): Decision {

        require(score.isFinite())

        return when {
            score >= config.checkInThreshold ->
                Decision.INITIATE_CHECK_IN

            score >= config.observationThreshold ->
                Decision.OBSERVE_MORE_CLOSELY

            else ->
                Decision.CONTINUE_MONITORING
        }
    }
}
