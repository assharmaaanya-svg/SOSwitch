
package com.soswitch.app.detection

enum class EmergencyState {
    MONITORING,
    CHECK_IN,
    CANCEL_WINDOW,
    ALERTING,
    ACKNOWLEDGED,
    RESOLVED,
    DEGRADED,
    PAUSED
}

enum class EmergencyEvent {
    CHECK_IN_REQUIRED,
    EXPLICIT_HELP,
    USER_OK,
    USER_HELP,
    USER_CANCEL,
    DEADLINE_REACHED,
    RESPONDER_ACKNOWLEDGED,
    RESPONDER_RELEASED,
    INCIDENT_RESOLVED,
    COVERAGE_LOST,
    USER_PAUSE,
    RESUME
}

data class EmergencySnapshot(
    val state: EmergencyState =
        EmergencyState.MONITORING,

    val enteredAtMs: Long = 0L,

    val deadlineMs: Long? = null,

    val reason: String? = null
)
