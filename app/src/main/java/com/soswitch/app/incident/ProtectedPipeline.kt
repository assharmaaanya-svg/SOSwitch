package com.soswitch.app.incident

import com.soswitch.app.detection.DetectionController
import com.soswitch.app.detection.DetectionResult
import com.soswitch.app.detection.EmergencyEvent
import com.soswitch.app.detection.EmergencyState
import com.soswitch.app.detection.Evidence

// joins the detection controller to the saved incident state. the controller runs the
// verification gate exactly as before and this class records each result, so the only way
// into an alert is still a check-in or a cancel window
class ProtectedPipeline(
    private val controller: DetectionController,
    private val coordinator: IncidentCoordinator,
    private val clock: DeviceClock,
) {
    // evidence fed in, kept so a report can say what started the check-in. the controller keeps
    // its own copy for scoring and this one is never used for decisions
    private val recent = ArrayDeque<Evidence>()

    // call once at start. recovery runs first and the controller is given the recovered state,
    // so a deadline set before the process died is kept instead of starting again
    fun start(): Recovery {
        val r = coordinator.recover()
        controller.restore(coordinator.snapshot, clock.now().elapsedMs)
        return r
    }

    fun addEvidence(e: Evidence): DetectionResult {
        recent.addLast(e)
        while (recent.size > ReportBuilder.MAX_EVIDENCE) recent.removeFirst()
        return record(controller.addEvidence(e, clock.now().elapsedMs), null, Trigger.FUSION)
    }

    fun tick(): DetectionResult = record(controller.evaluate(clock.now().elapsedMs), null, Trigger.FUSION)

    fun alarmBeeps(beepTimesMs: List<Long>): DetectionResult =
        record(controller.evaluateAlarmPattern(beepTimesMs, clock.now().elapsedMs), null, Trigger.ALARM)

    fun userEvent(event: EmergencyEvent): DetectionResult =
        record(controller.handleEvent(event, clock.now().elapsedMs), event, null)

    // the incident was closed on this phone. the controller is told as well, otherwise it would
    // still think it was alerting and the next check-in would never start
    fun resolveFromPhone(outcome: String) {
        coordinator.resolveFromPhone(outcome)
        resync()
    }

    // the backend's view of the incident, applied the same way
    fun applyRemote(r: RemoteIncident): Boolean = coordinator.applyRemote(r).also { if (it) resync() }

    private fun resync() {
        controller.restore(coordinator.snapshot, clock.now().elapsedMs)
        if (coordinator.current.state == EmergencyState.MONITORING) recent.clear()
    }

    private fun record(r: DetectionResult, cause: EmergencyEvent?, trigger: Trigger?): DetectionResult {
        val nowMs = r.timestampMs
        val before = coordinator.current.state
        val evidence = recent.map {
            EvidenceSummary(it.source, it.group.name, it.logLikelihoodRatio, (nowMs - it.timestampMs) / 1000.0)
        }
        coordinator.adopt(r.emergency, cause, trigger, evidence)
        // only a return to monitoring ends an episode. clearing on every monitoring result would
        // forget the first piece of evidence before the second one starts the check-in
        if (before != EmergencyState.MONITORING && r.emergency.state == EmergencyState.MONITORING) recent.clear()
        return r
    }
}
