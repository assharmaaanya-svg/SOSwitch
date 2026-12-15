package com.soswitch.app.incident

import com.soswitch.app.detection.DetectionController
import com.soswitch.app.detection.EmergencyEvent
import com.soswitch.app.detection.EmergencyState
import com.soswitch.app.detection.Evidence
import com.soswitch.app.detection.EvidenceGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// the whole loop on synthetic input with the backend simulated: detection, verification,
// saving, upload, claim and resolution, with a process death and a lost reply along the way.
// this shows the phone side holds together. it says nothing about real delivery or detection
class EndToEndWorkflowTest {
    @Test
    fun theArchitectureFallExampleRunsFromEvidenceToResolution() {
        val store = InMemoryIncidentStore()
        val clock = FakeClock(elapsedMs = 0L + 1_000_000)
        val signer = SoftwareSigner()
        val backend = FakeBackend(signer)
        val who = DeviceIdentity("hh_demo", "dev_demo")
        val t0 = clock.elapsedMs

        var coordinator = IncidentCoordinator(store, clock)
        var pipeline = ProtectedPipeline(DetectionController(), coordinator, clock).also { it.start() }

        // part vi worked example: impact 2 and sound 1.5 at t = 0 stay below the threshold
        pipeline.addEvidence(Evidence("accelerometer", EvidenceGroup.IMPACT, t0, 2.0))
        pipeline.addEvidence(Evidence("impact_sound", EvidenceGroup.IMPACT, t0, 1.5))
        assertEquals(EmergencyState.MONITORING, coordinator.current.state)

        // stillness and no phone use at t = 45 s start the check-in
        clock.advance(45_000)
        pipeline.addEvidence(Evidence("stillness", EvidenceGroup.IMMOBILITY, clock.elapsedMs, 1.2))
        pipeline.addEvidence(Evidence("no_phone_use", EvidenceGroup.IMMOBILITY, clock.elapsedMs, 0.2))
        assertEquals(EmergencyState.CHECK_IN, coordinator.current.state)
        assertTrue(store.outbox().isEmpty())

        // the process is killed ten seconds into the check-in and comes back on the same boot
        clock.advance(10_000)
        coordinator = IncidentCoordinator(store, clock)
        pipeline = ProtectedPipeline(DetectionController(), coordinator, clock)
        assertEquals(Recovery.DEADLINE_KEPT, pipeline.start())

        // nobody answers, so the deadline at t = 75 s ends the check-in in an alert
        clock.advance(20_000)
        pipeline.tick()
        assertEquals(EmergencyState.ALERTING, coordinator.current.state)

        // the first upload is accepted but its reply is lost, and the retry lands on the same incident
        backend.mode = FakeBackend.Mode.LOSE_REPLY
        val up = IncidentUploader(store, backend, signer, { who }, clock, "0.1.0-test", true, coordinator::reportAccepted)
        assertTrue(up.drain().needsRetry)
        assertEquals(1, up.drain().sent)
        val iid = coordinator.current.incidentId!!
        assertEquals(1, backend.incidents.size)
        assertTrue(backend.payloads.last().contains("\"evidence\":[{\"type\":\"accelerometer\""))

        // a responder claims it, then marks it resolved
        backend.claim(iid)
        pipeline.applyRemote(backend.remote(iid))
        assertEquals(EmergencyState.ACKNOWLEDGED, coordinator.current.state)
        backend.resolve("hh_demo", iid, "help_given")
        pipeline.applyRemote(backend.remote(iid))
        assertEquals(EmergencyState.MONITORING, coordinator.current.state)

        // and a fresh episode is possible afterwards with a new sequence number
        pipeline.userEvent(EmergencyEvent.EXPLICIT_HELP)
        clock.advance(10_000)
        pipeline.tick()
        assertEquals(2L, store.outbox().last { it.kind == OutboxKind.REPORT }.localSeq)
    }
}
