package com.soswitch.app.incident

import com.soswitch.app.detection.DetectionController
import com.soswitch.app.detection.EmergencyEvent
import com.soswitch.app.detection.EmergencyState
import com.soswitch.app.detection.Evidence
import com.soswitch.app.detection.EvidenceGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// each test builds a new pipeline over the same store to stand for the app after its process
// was killed, and uses FakeClock.reboot to stand for the phone restarting
class IncidentRecoveryTest {
    private val store = InMemoryIncidentStore()
    private val clock = FakeClock()

    private fun pipeline(): Pair<ProtectedPipeline, IncidentCoordinator> {
        val c = IncidentCoordinator(store, clock)
        return ProtectedPipeline(DetectionController(), c, clock) to c
    }

    private fun startCheckIn(p: ProtectedPipeline) {
        p.addEvidence(Evidence("accelerometer", EvidenceGroup.IMPACT, clock.elapsedMs, 2.0))
        p.addEvidence(Evidence("stillness", EvidenceGroup.IMMOBILITY, clock.elapsedMs, 1.2))
    }

    private fun started(): Pair<ProtectedPipeline, IncidentCoordinator> = pipeline().also { it.first.start() }

    @Test
    fun aFreshInstallStartsMonitoring() {
        val (p, c) = pipeline()
        assertEquals(Recovery.NOTHING_STORED, p.start())
        assertEquals(EmergencyState.MONITORING, c.current.state)
    }

    @Test
    fun theCheckInIsSavedBeforeAnythingElseHappens() {
        val (p, c) = started()
        startCheckIn(p)
        val saved = (store.load() as StoredEmergency.Valid).value
        assertEquals(EmergencyState.CHECK_IN, saved.state)
        assertEquals(clock.elapsedMs + 30_000, saved.deadlineElapsedMs)
        assertEquals(2, saved.evidence.size)
        assertEquals(c.current, saved)
    }

    @Test
    fun processDeathBeforeTheDeadlineKeepsTheSameDeadline() {
        val (p, _) = started()
        startCheckIn(p)
        val deadline = (store.load() as StoredEmergency.Valid).value.deadlineElapsedMs
        clock.advance(12_000)
        val (p2, c2) = pipeline()
        assertEquals(Recovery.DEADLINE_KEPT, p2.start())
        assertEquals(deadline, c2.current.deadlineElapsedMs)
        clock.advance(17_999)
        p2.tick()
        assertEquals(EmergencyState.CHECK_IN, c2.current.state)
        clock.advance(1)
        p2.tick()
        assertEquals(EmergencyState.ALERTING, c2.current.state)
    }

    @Test
    fun processDeathPastTheDeadlineAlertsOnRecoveryWithOneReport() {
        val (p, _) = started()
        startCheckIn(p)
        clock.advance(45_000)
        val (p2, c2) = pipeline()
        assertEquals(Recovery.DEADLINE_PASSED_ALERTING, p2.start())
        assertEquals(EmergencyState.ALERTING, c2.current.state)
        val report = store.outbox().single()
        assertEquals(GateOutcome.CHECKIN_TIMEOUT, report.gateOutcome)
        assertEquals(Trigger.FUSION, report.trigger)
        // the controller was handed the alert, so ticking does not queue it again
        p2.tick()
        val (p3, _) = pipeline()
        assertEquals(Recovery.RESUMED, p3.start())
        assertEquals(1, store.outbox().size)
    }

    @Test
    fun aRebootDuringACheckInReopensTheWindowOnceFromNow() {
        val (p, _) = started()
        startCheckIn(p)
        clock.advance(10_000)
        clock.reboot(offMs = 120_000)
        val (p2, c2) = pipeline()
        assertEquals(Recovery.REOPENED_AFTER_REBOOT, p2.start())
        assertEquals(EmergencyState.CHECK_IN, c2.current.state)
        assertEquals(clock.elapsedMs + 30_000, c2.current.deadlineElapsedMs)
        assertEquals(1, c2.current.rebootReopens)
        assertTrue(store.outbox().isEmpty())
    }

    @Test
    fun aSecondRebootAlertsSoARestartLoopCannotHoldTheAlertBack() {
        val (p, _) = started()
        startCheckIn(p)
        clock.reboot()
        pipeline().first.start()
        clock.reboot()
        val (p3, c3) = pipeline()
        assertEquals(Recovery.REBOOT_LIMIT_ALERTING, p3.start())
        assertEquals(EmergencyState.ALERTING, c3.current.state)
        assertEquals(GateOutcome.CHECKIN_TIMEOUT, store.outbox().single().gateOutcome)
    }

    @Test
    fun aRebootDuringTheCancelWindowGivesBackOnlyTheShortWindow() {
        val (p, c) = started()
        p.userEvent(EmergencyEvent.EXPLICIT_HELP)
        assertEquals(Trigger.EXPLICIT_HELP, c.current.trigger)
        clock.reboot()
        val (p2, c2) = pipeline()
        p2.start()
        assertEquals(EmergencyState.CANCEL_WINDOW, c2.current.state)
        assertEquals(clock.elapsedMs + 10_000, c2.current.deadlineElapsedMs)
        clock.advance(10_000)
        p2.tick()
        assertEquals(GateOutcome.CANCEL_WINDOW_ELAPSED, store.outbox().single().gateOutcome)
        assertEquals(Trigger.EXPLICIT_HELP, store.outbox().single().trigger)
    }

    @Test
    fun anUnknownBootCountIsTreatedAsAReboot() {
        val (p, _) = started()
        startCheckIn(p)
        clock.boot = null
        val (p2, _) = pipeline()
        assertEquals(Recovery.REOPENED_AFTER_REBOOT, p2.start())
    }

    @Test
    fun aClockThatWentBackwardsInTheSameBootIsTreatedAsAReboot() {
        val (p, _) = started()
        startCheckIn(p)
        clock.elapsedMs -= 50_000
        assertEquals(Recovery.REOPENED_AFTER_REBOOT, pipeline().first.start())
    }

    @Test
    fun anAlertSurvivesARebootAndItsUploadStaysQueued() {
        val (p, _) = started()
        startCheckIn(p)
        clock.advance(30_000)
        p.tick()
        clock.reboot()
        val (p2, c2) = pipeline()
        assertEquals(Recovery.RESUMED, p2.start())
        assertEquals(EmergencyState.ALERTING, c2.current.state)
        assertEquals(OutboxStatus.PENDING, store.outbox().single().status)
    }

    @Test
    fun unreadableSavedStateAsksThePersonInsteadOfAssumingTheyAreFine() {
        store.corrupt("state=GARBAGE", "No enum constant")
        val (p, c) = pipeline()
        assertEquals(Recovery.UNREADABLE_STATE_CHECK_IN, p.start())
        assertEquals(EmergencyState.CHECK_IN, c.current.state)
        assertEquals("Saved incident state could not be read", c.current.reason)
    }

    @Test
    fun aRepeatedCheckInRequestAfterRecoveryDoesNotExtendTheDeadline() {
        val (p, _) = started()
        startCheckIn(p)
        clock.advance(5_000)
        val (p2, c2) = pipeline()
        p2.start()
        val deadline = c2.current.deadlineElapsedMs
        p2.addEvidence(Evidence("accelerometer", EvidenceGroup.IMPACT, clock.elapsedMs, 3.0))
        p2.userEvent(EmergencyEvent.CHECK_IN_REQUIRED)
        assertEquals(deadline, c2.current.deadlineElapsedMs)
    }

    @Test
    fun answeringOkReturnsToMonitoringAndClearsTheSavedEvidence() {
        val (p, c) = started()
        startCheckIn(p)
        p.userEvent(EmergencyEvent.USER_OK)
        assertEquals(EmergencyState.MONITORING, c.current.state)
        assertTrue(c.current.evidence.isEmpty())
        assertTrue(store.outbox().isEmpty())
    }

    @Test
    fun aFailedSaveLeavesTheLastSavedStateInCharge() {
        val (p, c) = started()
        store.failNextCommit = true
        try {
            startCheckIn(p)
        } catch (e: IllegalStateException) {
            // the event loop would log this and stay on the saved state
        }
        assertEquals(EmergencyState.MONITORING, c.current.state)
        assertEquals(EmergencyState.MONITORING, (store.load() as StoredEmergency.Valid).value.state)
    }

    // the controller moves on even when the save fails, and the next result it reports is saved
    // then. checked here for the alert, where a lost save would matter most
    @Test
    fun aFailedSaveOfTheAlertIsMadeGoodOnTheNextTick() {
        val (p, c) = started()
        startCheckIn(p)
        clock.advance(30_000)
        store.failNextCommit = true
        try {
            p.tick()
        } catch (e: IllegalStateException) {
        }
        assertEquals(EmergencyState.CHECK_IN, c.current.state)
        assertTrue(store.outbox().isEmpty())
        clock.advance(1_000)
        p.tick()
        assertEquals(EmergencyState.ALERTING, c.current.state)
        assertEquals(1, store.outbox().size)
    }

    @Test(expected = IllegalStateException::class)
    fun nothingCanJumpFromMonitoringStraightToAnAlert() {
        val (_, c) = started()
        c.adopt(com.soswitch.app.detection.EmergencySnapshot(EmergencyState.ALERTING, clock.elapsedMs), null)
    }

    @Test
    fun localSequenceNumbersNeverRepeatAcrossIncidents() {
        val (p, c) = started()
        startCheckIn(p)
        p.userEvent(EmergencyEvent.USER_HELP)
        p.resolveFromPhone("person_ok")
        p.userEvent(EmergencyEvent.EXPLICIT_HELP)
        clock.advance(10_000)
        p.tick()
        val seqs = store.outbox().filter { it.kind == OutboxKind.REPORT }.map { it.localSeq }
        assertEquals(listOf(1L, 2L), seqs)
        assertNull(c.current.incidentId)
    }
}
