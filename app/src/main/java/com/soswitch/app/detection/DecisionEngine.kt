
package com.soswitch.app.detection

// there is no alert contacts decision here on purpose. part VI.3 says nothing reaches the
// circle without a check in or a cancel window first, so contact alerts are decided by
// VerificationGate from the person's answer or silence and never by a score
//
// OBSERVE_MORE_CLOSELY is our own prototype label so tests can see the score approaching
// the check in threshold, and it triggers nothing
enum class Decision {
    CONTINUE_MONITORING,
    OBSERVE_MORE_CLOSELY,
    INITIATE_CHECK_IN
}

// thresholds on the summed log likelihood ratio scale of part VI.1, and neither default is
// calibrated
//
// 2.5 is the illustrative check in threshold from the worked examples in part VI.5. it is
// used everywhere because the standalone default of 5.0 once disagreed with the controller's
// 2.5 (decision 0003). the real value has to come from the part VI.6 procedure on
// validation data, so no sensitivity or false alarm figure can be attached to it yet
//
// the wald bounds in part VI.2 are only starting points, because correlation discounting
// and decay break the independence his error guarantees rely on
data class DecisionConfig(
    val observationThreshold: Double = 2.0,
    val checkInThreshold: Double = 2.5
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
