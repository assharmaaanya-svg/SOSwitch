package com.soswitch.app.incident

import com.soswitch.app.checkin.CheckInPolicy
import com.soswitch.app.checkin.ResponseDrill
import com.soswitch.app.detection.DetectionController
import com.soswitch.app.detection.EmergencyState
import com.soswitch.app.detection.Evidence
import com.soswitch.app.detection.EvidenceGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SimulatedEscalationTest {

    private val clock = FakeClock()
    private val circle = listOf(
        SimulatedContact("Test contact 1", 1),
        SimulatedContact("Test contact 2", 2),
        SimulatedContact("Test contact 3", 3)
    )
    private val signer = SoftwareSigner()
    private val who = DeviceIdentity("hh-test", "device-test")

    private fun payload(seq: Long) = java.util.Base64.getEncoder()
        .encodeToString("{\"deviceId\":\"device-test\",\"localSeq\":$seq}".toByteArray())

    @Test
    fun contactsMustBeLabelledAsTests() {
        assertThrows(IllegalArgumentException::class.java) {
            SimulatedEscalation(listOf(SimulatedContact("Mum", 1)), { 0 })
        }
    }

    @Test
    fun escalationFollowsTheBackendStages() {
        val sim = SimulatedEscalation(circle.map { if (it.tier == 1) it.copy(phoneReachable = false) else it }, { clock.elapsedMs })
        val iid = (sim.sendReport(payload(1), "") as TransportResult.Accepted).incidentId!!
        assertEquals(listOf("Test contact 1"), sim.notices.map { it.contact })

        clock.advance(29_999); sim.advance()
        assertEquals(1, sim.tierOf(iid))
        // tier one's phone never confirmed delivery, so the deliver stage reaches tier two
        clock.advance(1); sim.advance()
        assertEquals(2, sim.tierOf(iid))
        clock.advance(150_000); sim.advance()
        assertEquals(3, sim.tierOf(iid))
        assertEquals(listOf(1, 2, 3), sim.notices.map { it.tier })
        assertTrue(sim.notices.all { it.text.startsWith("[TEST]") })
    }

    @Test
    fun aClaimStopsEscalationAndOnlyANotifiedContactCanClaim() {
        val sim = SimulatedEscalation(circle, { clock.elapsedMs })
        val iid = (sim.sendReport(payload(1), "") as TransportResult.Accepted).incidentId!!
        clock.advance(30_000); sim.advance()
        // tier one's phone was reached, so the deliver stage does not escalate
        assertEquals(1, sim.tierOf(iid))
        assertFalse(sim.claim(iid, "Test contact 3"))
        assertTrue(sim.claim(iid, "Test contact 1"))
        assertFalse(sim.claim(iid, "Test contact 1"))
        clock.advance(500_000); sim.advance()
        assertEquals(1, sim.tierOf(iid))
        assertEquals("claimed", sim.remote(iid)!!.state)
    }

    @Test
    fun aRepeatedReportLandsOnTheSameIncidentAndASecondOneMerges() {
        val sim = SimulatedEscalation(circle, { clock.elapsedMs })
        val a = sim.sendReport(payload(1), "")
        assertEquals(a, sim.sendReport(payload(1), ""))
        assertEquals(a, sim.sendReport(payload(2), ""))
        assertEquals(1, sim.notices.size)
    }

    // the full loop on one phone with nothing leaving it: personalised check-in, no answer,
    // alert, upload with a lost reply, escalation, claim, resolution and back to monitoring
    @Test
    fun theWholeLoopRunsAgainstTheSimulation() {
        val drills = listOf(8.0, 9.0, 11.0, 12.0, 14.0, 15.0, 16.0, 18.0, 22.0, 30.0).map { ResponseDrill(it) }
        val config = CheckInPolicy.verificationConfig(drills)
        val store = InMemoryIncidentStore()
        val coordinator = IncidentCoordinator(store, clock, config)
        val pipeline = ProtectedPipeline(DetectionController(verificationConfig = config), coordinator, clock)
        pipeline.start()
        val sim = SimulatedEscalation(circle, { clock.elapsedMs })
        val uploader = IncidentUploader(store, sim, signer, { who }, clock, "0.1.0-test", true, coordinator::reportAccepted)

        pipeline.addEvidence(Evidence("imu-test", EvidenceGroup.IMPACT, clock.elapsedMs, 2.0))
        pipeline.addEvidence(Evidence("imu-test", EvidenceGroup.IMMOBILITY, clock.elapsedMs, 1.2))
        assertEquals(EmergencyState.CHECK_IN, coordinator.current.state)

        clock.advance(39_599); pipeline.tick()
        assertEquals(EmergencyState.CHECK_IN, coordinator.current.state)
        clock.advance(1); pipeline.tick()
        assertEquals(EmergencyState.ALERTING, coordinator.current.state)

        assertEquals(1, uploader.drain().sent)
        val iid = coordinator.current.incidentId!!
        assertEquals(0, uploader.drain().sent)

        clock.advance(90_000); sim.advance()
        assertEquals(2, sim.tierOf(iid))
        assertTrue(sim.claim(iid, "Test contact 2"))
        assertTrue(pipeline.applyRemote(sim.remote(iid)!!))
        assertEquals(EmergencyState.ACKNOWLEDGED, coordinator.current.state)
        assertFalse(pipeline.applyRemote(sim.remote(iid)!!))

        sim.resolve("hh-test", iid, "person_ok")
        assertTrue(pipeline.applyRemote(sim.remote(iid)!!))
        assertEquals(EmergencyState.MONITORING, coordinator.current.state)
        assertTrue(sim.notices.all { it.contact.startsWith("Test contact") })
    }
}
