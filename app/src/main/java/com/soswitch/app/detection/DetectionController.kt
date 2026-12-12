
package com.soswitch.app.detection

data class DetectionResult(
    val timestampMs: Long,
    val evidenceScore: Double,
    val decision: Decision,
    val emergency: EmergencySnapshot,
    val activeEvidenceCount: Int
)

class DetectionController(

    // Uses the shared DecisionConfig defaults deliberately. Restating the numbers
    // here is how the standalone and integrated thresholds drifted apart before
    // 12 December 2026 (docs/decisions/0003). One source, overridable per instance.
    private val decisionConfig: DecisionConfig = DecisionConfig(),

    private val verificationConfig: VerificationConfig =
        VerificationConfig()

) {

    private val evidenceStore =
        mutableMapOf<Pair<EvidenceGroup, String>, Evidence>()

    private var emergency = EmergencySnapshot()

    private var lastEvaluationMs = 0L
    private var lastConsumedAlarmBeepMs = -1L

    private fun validateTime(nowMs: Long) {
        require(nowMs >= lastEvaluationMs)
    }

    fun addEvidence(
        evidence: Evidence,
        nowMs: Long
    ): DetectionResult {

        validateTime(nowMs)

        require(evidence.source.isNotBlank())
        require(evidence.timestampMs in 0L..nowMs)
        require(evidence.logLikelihoodRatio.isFinite())

        val key = evidence.group to evidence.source

        val previous = evidenceStore[key]

        if (previous == null ||
            evidence.timestampMs >= previous.timestampMs
        ) {
            evidenceStore[key] = evidence
        }

        return evaluate(nowMs)
    }

    private fun removeExpiredEvidence(nowMs: Long) {

        val iterator = evidenceStore.iterator()

        while (iterator.hasNext()) {

            val item = iterator.next().value

            val config =
                FusionConfig.forGroup(item.group)

            val maximumAgeSeconds =
                5.0 * config.timeConstantSeconds

            val ageSeconds =
                (nowMs - item.timestampMs) / 1000.0

            if (ageSeconds >= maximumAgeSeconds) {
                iterator.remove()
            }
        }
    }

    fun evaluate(nowMs: Long): DetectionResult {

        validateTime(nowMs)

        lastEvaluationMs = nowMs

        removeExpiredEvidence(nowMs)

        val score = FusionEngine.calculateScore(
            evidenceStore.values.toList(),
            nowMs
        )

        val decision = DecisionEngine.evaluate(
            score,
            decisionConfig
        )

        val deadline = emergency.deadlineMs

        if (
            deadline != null &&
            nowMs >= deadline
        ) {

            emergency = VerificationGate.transition(
                emergency,
                EmergencyEvent.DEADLINE_REACHED,
                nowMs,
                verificationConfig
            )

        } else if (
            emergency.state == EmergencyState.MONITORING &&
            decision == Decision.INITIATE_CHECK_IN
        ) {

            emergency = VerificationGate.transition(
                emergency,
                EmergencyEvent.CHECK_IN_REQUIRED,
                nowMs,
                verificationConfig,
                reason = "Evidence threshold exceeded"
            )
        }

        return DetectionResult(
            timestampMs = nowMs,
            evidenceScore = score,
            decision = decision,
            emergency = emergency,
            activeEvidenceCount = evidenceStore.size
        )
    }


    fun evaluateAlarmPattern(
        beepTimesMs: List<Long>,
        nowMs: Long
    ): DetectionResult {

        validateTime(nowMs)

        require(beepTimesMs.all {
            it in 0L..nowMs
        })

        val newBeeps = beepTimesMs.filter {
            it > lastConsumedAlarmBeepMs
        }

        val alarmDetected =
            AlarmPatternDetector.isPatternDetected(
                newBeeps,
                nowMs
            )

        if (alarmDetected) {

            lastConsumedAlarmBeepMs =
                newBeeps.maxOrNull()
                    ?: lastConsumedAlarmBeepMs

            if (
                emergency.state ==
                EmergencyState.MONITORING
            ) {

                emergency = VerificationGate.transition(
                    emergency,
                    EmergencyEvent.CHECK_IN_REQUIRED,
                    nowMs,
                    verificationConfig,
                    reason = "Repeated alarm sound detected"
                )
            }
        }

        return evaluate(nowMs)
    }

    fun handleEvent(
        event: EmergencyEvent,
        nowMs: Long
    ): DetectionResult {

        validateTime(nowMs)

        val previousState = emergency.state

        emergency = VerificationGate.transition(
            emergency,
            event,
            nowMs,
            verificationConfig
        )

        if (
            previousState != EmergencyState.MONITORING &&
            emergency.state == EmergencyState.MONITORING
        ) {
            evidenceStore.clear()
        }

        return evaluate(nowMs)
    }
}
