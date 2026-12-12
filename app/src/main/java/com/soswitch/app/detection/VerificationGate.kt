
package com.soswitch.app.detection

data class VerificationConfig(
    val checkInDurationMs: Long = 30000L,
    val cancelWindowDurationMs: Long = 10000L
) {
    init {
        require(checkInDurationMs > 0L)
        require(cancelWindowDurationMs > 0L)
    }
}

object VerificationGate {

    fun transition(
        current: EmergencySnapshot,
        event: EmergencyEvent,
        nowMs: Long,
        config: VerificationConfig = VerificationConfig(),
        reason: String? = null
    ): EmergencySnapshot {

        require(nowMs >= 0L)
        require(nowMs >= current.enteredAtMs)

        fun enter(
            state: EmergencyState,
            durationMs: Long? = null,
            newReason: String? = current.reason
        ): EmergencySnapshot {

            val deadline = durationMs?.let {
                Math.addExact(nowMs, it)
            }

            return EmergencySnapshot(
                state = state,
                enteredAtMs = nowMs,
                deadlineMs = deadline,
                reason = newReason
            )
        }

        fun deadlineReached(): Boolean {
            val deadline = current.deadlineMs
                ?: return false

            return nowMs >= deadline
        }


// Resolve expired verification windows before
// processing subsequent input events.

        if (
            current.state == EmergencyState.CHECK_IN ||
            current.state == EmergencyState.CANCEL_WINDOW
        ) {
            if (deadlineReached()) {
                return enter(EmergencyState.ALERTING)
            }
        }


        return when (current.state) {

            EmergencyState.MONITORING -> {

                when (event) {

                    EmergencyEvent.CHECK_IN_REQUIRED ->
                        enter(
                            EmergencyState.CHECK_IN,
                            config.checkInDurationMs,
                            reason
                        )

                    EmergencyEvent.EXPLICIT_HELP ->
                        enter(
                            EmergencyState.CANCEL_WINDOW,
                            config.cancelWindowDurationMs,
                            reason
                        )

                    else -> current
                }
            }

            EmergencyState.CHECK_IN -> {

                when (event) {

                    EmergencyEvent.USER_OK ->
                        enter(
                            EmergencyState.MONITORING,
                            newReason = null
                        )

                    EmergencyEvent.USER_HELP ->
                        enter(EmergencyState.ALERTING)

                    EmergencyEvent.EXPLICIT_HELP ->
                        enter(
                            EmergencyState.CANCEL_WINDOW,
                            config.cancelWindowDurationMs
                        )

                    EmergencyEvent.DEADLINE_REACHED ->
                        if (deadlineReached()) {
                            enter(EmergencyState.ALERTING)
                        } else {
                            current
                        }

                    else -> current
                }
            }

            EmergencyState.CANCEL_WINDOW -> {

                when (event) {

                    EmergencyEvent.USER_CANCEL ->
                        enter(
                            EmergencyState.MONITORING,
                            newReason = null
                        )

                    EmergencyEvent.DEADLINE_REACHED ->
                        if (deadlineReached()) {
                            enter(EmergencyState.ALERTING)
                        } else {
                            current
                        }

                    else -> current
                }
            }

            else -> current
        }
    }
}
