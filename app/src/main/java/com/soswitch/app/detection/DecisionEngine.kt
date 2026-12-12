
package com.soswitch.app.detection

/**
 * What the fusion score alone suggests doing next.
 *
 * Note what is NOT here. There is no "alert contacts" decision, and that is
 * deliberate: architecture Part VI.3 states the invariant that no path reaches the
 * circle without passing through a check-in or a cancel window. Contact notification
 * is therefore decided by [VerificationGate] on the basis of the person's response or
 * silence, never by a score. A higher number must never be able to alert anybody.
 *
 * [OBSERVE_MORE_CLOSELY] is a prototype label of our own, not an architecture state.
 * It exists so tests and the developer screen can see the score approaching
 * theta_check. It triggers nothing.
 */
enum class Decision {
    CONTINUE_MONITORING,
    OBSERVE_MORE_CLOSELY,
    INITIATE_CHECK_IN
}

/**
 * Decision thresholds on the summed log-likelihood-ratio scale of Part VI.1.
 *
 * UNCALIBRATED. Both defaults are development values, not measured ones.
 *
 * [checkInThreshold] defaults to 2.5, the illustrative theta_check used in the
 * architecture's worked examples (Part VI.5). It is the single value used everywhere
 * in the codebase so that standalone and integrated behaviour cannot diverge; before
 * 12 December 2026 this default was 5.0 while [DetectionController] passed 2.5, which
 * meant two different operating points depending on the caller. See
 * docs/decisions/0003.
 *
 * The real value must be chosen by the Part VI.6 step 3 procedure: on validation data,
 * take the highest theta that still meets the sensitivity target on simulated
 * positives, then confirm that false check-ins per day stay inside the burden budget
 * the users set in interviews. Until that procedure has been run on real data, no
 * sensitivity or false-alarm claim may be attached to this number.
 *
 * Wald's SPRT bounds (Part VI.2: A = 4.50, B = -2.29 at alpha = 0.01, beta = 0.10) are
 * starting values only. Our correlation discount and temporal decay break the
 * independence and exactness Wald assumes, so his error guarantees do not transfer.
 */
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
