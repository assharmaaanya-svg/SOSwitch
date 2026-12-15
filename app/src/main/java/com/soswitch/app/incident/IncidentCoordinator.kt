package com.soswitch.app.incident

import com.soswitch.app.detection.EmergencyEvent
import com.soswitch.app.detection.EmergencySnapshot
import com.soswitch.app.detection.EmergencyState
import com.soswitch.app.detection.VerificationConfig
import com.soswitch.app.detection.VerificationGate

// what recovery found and did, so the caller can tell the person and the log the truth
enum class Recovery {
    NOTHING_STORED,
    RESUMED,
    DEADLINE_KEPT,
    DEADLINE_PASSED_ALERTING,
    REOPENED_AFTER_REBOOT,
    REBOOT_LIMIT_ALERTING,
    UNREADABLE_STATE_CHECK_IN,
}

// owns the saved verification state. the verification gate still decides every transition,
// and this class only records them, queues the upload when the gate ends in an alert, and
// puts the state back after the process or the phone restarts
//
// it is not thread safe on purpose. every call has to come from the one serial event loop the
// architecture asks for, the same one that drives the detection controller
class IncidentCoordinator(
    private val store: IncidentStore,
    private val clock: DeviceClock,
    private val config: VerificationConfig = VerificationConfig(),
    // a reboot can reopen a verification window this many times before the next one alerts
    private val maxRebootReopens: Int = 1,
) {
    var current: PersistedEmergency = PersistedEmergency.monitoring(clock.now())
        private set

    // the gate's view of the saved state, in elapsed time of the current boot. it is only valid
    // after recover has rewritten the state for this boot
    val snapshot: EmergencySnapshot
        get() = EmergencySnapshot(current.state, current.enteredElapsedMs, current.deadlineElapsedMs, current.reason)

    fun recover(): Recovery {
        val now = clock.now()
        return when (val stored = store.load()) {
            StoredEmergency.Empty -> {
                save(PersistedEmergency.monitoring(now))
                Recovery.NOTHING_STORED
            }
            is StoredEmergency.Corrupt -> {
                // the saved state might have been a check-in or an alert, so it cannot simply be
                // dropped. asking the person costs little, and an alert already queued is still
                // in the outbox, which is stored separately
                val s = PersistedEmergency.monitoring(now).copy(
                    state = EmergencyState.CHECK_IN,
                    deadlineElapsedMs = Math.addExact(now.elapsedMs, config.checkInDurationMs),
                    reason = "Saved incident state could not be read",
                    trigger = Trigger.FUSION,
                )
                save(s)
                Recovery.UNREADABLE_STATE_CHECK_IN
            }
            is StoredEmergency.Valid -> recoverFrom(stored.value, now).also { refreshFromOutbox() }
        }
    }

    private fun recoverFrom(s: PersistedEmergency, now: DeviceTime): Recovery {
        val sameBoot = now.sameBootAs(s.enteredElapsedMs, s.bootCount)
        if (!s.windowOpen) {
            // nothing is timed outside a window, so the state only has to move into this boot.
            // an alert stays an alert and its upload stays queued
            current = if (sameBoot) s else rebase(s, now, deadline = null)
            if (!sameBoot) save(current)
            return Recovery.RESUMED
        }
        if (sameBoot) {
            // the process died but the phone did not, so the elapsed deadline is still exact and
            // is kept as it was. if it has passed, the gate's own timeout rule decides
            current = s
            val next = VerificationGate.transition(snapshot, EmergencyEvent.DEADLINE_REACHED, now.elapsedMs, config)
            if (next.state == EmergencyState.ALERTING) {
                apply(next, EmergencyEvent.DEADLINE_REACHED, now)
                return Recovery.DEADLINE_PASSED_ALERTING
            }
            return Recovery.DEADLINE_KEPT
        }
        // after a reboot the saved elapsed deadline means nothing. the person may never have seen
        // the prompt while the phone was off, so alerting on the wall clock alone could alert
        // someone who would have answered. the window is opened again once, from now, and a
        // second reboot alerts so a phone stuck restarting cannot hold an alert back
        if (s.rebootReopens >= maxRebootReopens) {
            val outcome = if (s.state == EmergencyState.CANCEL_WINDOW) GateOutcome.CANCEL_WINDOW_ELAPSED
            else GateOutcome.CHECKIN_TIMEOUT
            val base = rebase(s, now, deadline = null)
            current = base
            enterAlert(base, outcome, now, "${s.reason ?: "Check-in"} (no answer across restarts)")
            return Recovery.REBOOT_LIMIT_ALERTING
        }
        val length = if (s.state == EmergencyState.CANCEL_WINDOW) config.cancelWindowDurationMs else config.checkInDurationMs
        save(rebase(s, now, Math.addExact(now.elapsedMs, length)).copy(rebootReopens = s.rebootReopens + 1))
        return Recovery.REOPENED_AFTER_REBOOT
    }

    private fun rebase(s: PersistedEmergency, now: DeviceTime, deadline: Long?) = s.copy(
        enteredElapsedMs = now.elapsedMs, enteredWallMs = now.wallMs, bootCount = now.bootCount,
        deadlineElapsedMs = deadline,
        // evidence ages were measured in the old boot. they are kept as they were at capture and
        // the time since then is taken from the wall clock at upload
        evidenceCapturedElapsedMs = null,
    )

    // records what the gate decided. trigger and evidence describe the cause when a window opens
    fun adopt(
        next: EmergencySnapshot,
        cause: EmergencyEvent?,
        trigger: Trigger? = null,
        evidence: List<EvidenceSummary> = emptyList(),
    ) = apply(next, cause, clock.now(), trigger, evidence)

    private fun apply(
        next: EmergencySnapshot,
        cause: EmergencyEvent?,
        now: DeviceTime,
        trigger: Trigger? = null,
        evidence: List<EvidenceSummary> = emptyList(),
    ) {
        val prev = current
        if (next.state == prev.state && next.deadlineMs == prev.deadlineElapsedMs) return
        // the gate never goes straight from monitoring to an alert, and this keeps it that way
        // even if a caller builds a snapshot by hand
        check(!(prev.state == EmergencyState.MONITORING && next.state == EmergencyState.ALERTING)) {
            "an alert must pass through a check-in or a cancel window"
        }
        when {
            next.state == EmergencyState.ALERTING -> {
                val outcome = when {
                    prev.state == EmergencyState.CANCEL_WINDOW -> GateOutcome.CANCEL_WINDOW_ELAPSED
                    cause == EmergencyEvent.USER_HELP -> GateOutcome.USER_HELP
                    else -> GateOutcome.CHECKIN_TIMEOUT
                }
                enterAlert(prev, outcome, now, next.reason)
            }
            next.state == EmergencyState.CHECK_IN || next.state == EmergencyState.CANCEL_WINDOW -> {
                val t = if (cause == EmergencyEvent.EXPLICIT_HELP) Trigger.EXPLICIT_HELP
                else trigger ?: prev.trigger ?: Trigger.FUSION
                val keepEvidence = prev.windowOpen
                save(prev.copy(
                    state = next.state, enteredElapsedMs = next.enteredAtMs, enteredWallMs = now.wallMs,
                    bootCount = now.bootCount, deadlineElapsedMs = next.deadlineMs, reason = next.reason,
                    trigger = t,
                    evidence = if (keepEvidence) prev.evidence else evidence.take(ReportBuilder.MAX_EVIDENCE),
                    evidenceCapturedElapsedMs = if (keepEvidence) prev.evidenceCapturedElapsedMs else now.elapsedMs,
                    rebootReopens = if (keepEvidence) prev.rebootReopens else 0,
                ))
            }
            next.state == EmergencyState.MONITORING -> save(PersistedEmergency.monitoring(now))
            else -> save(prev.copy(state = next.state, enteredElapsedMs = next.enteredAtMs,
                enteredWallMs = now.wallMs, bootCount = now.bootCount, deadlineElapsedMs = next.deadlineMs))
        }
    }

    // the alert and its upload are written in one commit, so neither can exist without the other
    private fun enterAlert(prev: PersistedEmergency, outcome: GateOutcome, now: DeviceTime, reason: String?) {
        val seq = store.nextLocalSeq()
        val trigger = prev.trigger ?: Trigger.FUSION
        val evidence = prev.evidence.map { e ->
            val captured = prev.evidenceCapturedElapsedMs
            val extra = if (captured != null && now.sameBootAs(captured, prev.bootCount))
                (now.elapsedMs - captured) / 1000.0 else 0.0
            e.copy(ageAtCaptureSec = e.ageAtCaptureSec + extra)
        }
        val alert = prev.copy(
            state = EmergencyState.ALERTING, enteredElapsedMs = now.elapsedMs, enteredWallMs = now.wallMs,
            bootCount = now.bootCount, deadlineElapsedMs = null, reason = reason ?: prev.reason,
            localSeq = seq, incidentId = null, remoteSeq = 0, evidence = evidence,
            evidenceCapturedElapsedMs = now.elapsedMs,
        )
        val entry = OutboxEntry(
            localSeq = seq, kind = OutboxKind.REPORT, trigger = trigger, gateOutcome = outcome,
            detectedWallMs = now.wallMs, detectedElapsedMs = now.elapsedMs, bootCount = now.bootCount,
            evidence = evidence, resolution = null, status = OutboxStatus.PENDING, attempts = 0,
            lastError = null, incidentId = null,
        )
        store.commit(alert, entry)
        current = alert
    }

    // the person or a responder closed the incident from this phone. the local state returns to
    // monitoring at once and the backend is told through the outbox
    fun resolveFromPhone(outcome: String) {
        val seq = current.localSeq
        check(current.state == EmergencyState.ALERTING || current.state == EmergencyState.ACKNOWLEDGED) {
            "nothing to resolve"
        }
        require(outcome in RESOLUTION_OUTCOMES)
        val now = clock.now()
        val entry = OutboxEntry(
            localSeq = seq!!, kind = OutboxKind.RESOLVE, trigger = current.trigger ?: Trigger.FUSION,
            gateOutcome = null, detectedWallMs = now.wallMs, detectedElapsedMs = now.elapsedMs,
            bootCount = now.bootCount, evidence = emptyList(), resolution = outcome,
            status = OutboxStatus.PENDING, attempts = 0, lastError = null, incidentId = current.incidentId,
        )
        val next = PersistedEmergency.monitoring(now)
        store.commit(next, entry)
        current = next
    }

    // the backend accepted this phone's report, possibly merging it into another device's incident
    fun reportAccepted(localSeq: Long, incidentId: String) {
        if (current.localSeq == localSeq && current.incidentId == null) save(current.copy(incidentId = incidentId))
    }

    // picks up an incident id that the background worker recorded in the outbox
    fun refreshFromOutbox() {
        val seq = current.localSeq ?: return
        if (current.incidentId != null) return
        store.outbox().firstOrNull { it.localSeq == seq && it.kind == OutboxKind.REPORT && it.status == OutboxStatus.DONE }
            ?.incidentId?.let { save(current.copy(incidentId = it)) }
    }

    // applies the backend's view. only a newer timeline number for the incident this phone
    // reported can change anything, so duplicated, delayed and reordered reads are harmless
    fun applyRemote(r: RemoteIncident): Boolean {
        val c = current
        if (c.incidentId != r.incidentId || r.timelineSeq <= c.remoteSeq) return false
        if (c.state != EmergencyState.ALERTING && c.state != EmergencyState.ACKNOWLEDGED) return false
        val now = clock.now()
        when (r.state) {
            "claimed", "arrived" -> save(c.copy(state = EmergencyState.ACKNOWLEDGED, remoteSeq = r.timelineSeq,
                enteredElapsedMs = now.elapsedMs, enteredWallMs = now.wallMs, bootCount = now.bootCount))
            "alerting" -> save(c.copy(state = EmergencyState.ALERTING, remoteSeq = r.timelineSeq))
            "resolved" -> save(PersistedEmergency.monitoring(now))
            else -> return false
        }
        return true
    }

    private fun save(s: PersistedEmergency) {
        store.commit(s)
        current = s
    }

    companion object {
        val RESOLUTION_OUTCOMES = setOf("person_ok", "help_given", "false_alarm", "emergency_services", "other")
    }
}
