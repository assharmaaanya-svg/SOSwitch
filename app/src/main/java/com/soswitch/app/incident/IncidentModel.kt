package com.soswitch.app.incident

import com.soswitch.app.detection.EmergencyState

// one reading of the phone's clocks. elapsed time counts through deep sleep but restarts at
// every reboot, so it is only comparable with another reading from the same boot. wall time
// survives a reboot but can be wrong or jump. bootCount tells the two cases apart, and null
// means the phone would not say, which recovery treats the same as a reboot
data class DeviceTime(val elapsedMs: Long, val wallMs: Long, val bootCount: Int?) {
    fun sameBootAs(elapsedThen: Long, bootThen: Int?): Boolean =
        bootCount != null && bootThen != null && bootCount == bootThen && elapsedMs >= elapsedThen
}

fun interface DeviceClock {
    fun now(): DeviceTime
}

// what led the phone to start verification, in the backend's own words. a fused evidence
// check-in is reported as checkin_timeout because that is the name the backend gives it
enum class Trigger(val wire: String) {
    FUSION("checkin_timeout"),
    EXPLICIT_HELP("explicit_help"),
    ALARM("alarm"),
    INACTIVITY("inactivity"),
}

// which exit of the verification gate ended in an alert
enum class GateOutcome(val wire: String) {
    CHECKIN_TIMEOUT("checkin_timeout"),
    USER_HELP("user_help"),
    CANCEL_WINDOW_ELAPSED("cancel_window_elapsed"),
}

// evidence as it was when verification began. ageAtCaptureSec is measured on the elapsed clock
// at capture, and the upload adds the time since then so the backend can rebuild when it
// happened on its own clock
data class EvidenceSummary(val type: String, val group: String, val llr: Double, val ageAtCaptureSec: Double)

// the verification state saved on every transition before anything acts on it. an elapsed
// deadline only means something within the boot it was taken in, so the wall time of the
// same moment is kept as well, for the record and for recovery after a reboot
data class PersistedEmergency(
    val state: EmergencyState,
    val enteredElapsedMs: Long,
    val enteredWallMs: Long,
    val bootCount: Int?,
    val deadlineElapsedMs: Long?,
    val reason: String?,
    val trigger: Trigger?,
    val evidence: List<EvidenceSummary>,
    val evidenceCapturedElapsedMs: Long?,
    // how many times a reboot has already reopened this verification window, so a phone that
    // keeps restarting cannot postpone the alert forever
    val rebootReopens: Int,
    val localSeq: Long?,
    val incidentId: String?,
    // the backend timeline number last applied, so a stale or reordered read is ignored
    val remoteSeq: Long,
) {
    val windowOpen: Boolean
        get() = state == EmergencyState.CHECK_IN || state == EmergencyState.CANCEL_WINDOW

    companion object {
        fun monitoring(t: DeviceTime) = PersistedEmergency(
            EmergencyState.MONITORING, t.elapsedMs, t.wallMs, t.bootCount, null, null, null,
            emptyList(), null, 0, null, null, 0,
        )
    }
}

// what storage held when the app started. an unreadable record keeps its raw text so it can be
// inspected, because it must never quietly turn into monitoring
sealed class StoredEmergency {
    data object Empty : StoredEmergency()
    data class Valid(val value: PersistedEmergency) : StoredEmergency()
    data class Corrupt(val raw: String, val why: String) : StoredEmergency()
}

enum class OutboxKind { REPORT, RESOLVE }

enum class OutboxStatus { PENDING, DONE, REFUSED }

// one durable upload. a report keeps what the gate decided rather than finished json, because
// the evidence ages have to be measured at upload. the backend recognises a repeated report by
// the device id and localSeq, so every retry lands on the same incident however the bytes differ
data class OutboxEntry(
    val localSeq: Long,
    val kind: OutboxKind,
    val trigger: Trigger,
    val gateOutcome: GateOutcome?,
    val detectedWallMs: Long,
    val detectedElapsedMs: Long,
    val bootCount: Int?,
    val evidence: List<EvidenceSummary>,
    val resolution: String?,
    val status: OutboxStatus,
    val attempts: Int,
    val lastError: String?,
    val incidentId: String?,
)

// the incident as the backend reports it
data class RemoteIncident(val incidentId: String, val state: String, val timelineSeq: Long)
