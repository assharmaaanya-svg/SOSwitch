package com.soswitch.app.incident

import com.soswitch.app.detection.DetectionController
import com.soswitch.app.detection.EmergencyEvent
import com.soswitch.app.detection.EmergencyState
import com.soswitch.app.detection.Evidence
import com.soswitch.app.detection.EvidenceGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncidentUploadTest {
    private val store = InMemoryIncidentStore()
    private val clock = FakeClock()
    private val signer = SoftwareSigner()
    private val backend = FakeBackend(signer)
    private var who: DeviceIdentity? = DeviceIdentity("hh_test", "dev_test")
    private val coordinator = IncidentCoordinator(store, clock)
    private val pipeline = ProtectedPipeline(DetectionController(), coordinator, clock).also { it.start() }

    private fun uploader(onAccepted: (Long, String) -> Unit = coordinator::reportAccepted) = IncidentUploader(
        store, backend, signer, { who }, clock, "0.1.0-test", demoMode = true, onAccepted = onAccepted,
    )

    private fun alert() {
        pipeline.addEvidence(Evidence("accelerometer", EvidenceGroup.IMPACT, clock.elapsedMs, 2.0))
        pipeline.addEvidence(Evidence("stillness", EvidenceGroup.IMMOBILITY, clock.elapsedMs, 1.2))
        clock.advance(30_000)
        pipeline.tick()
        assertEquals(EmergencyState.ALERTING, coordinator.current.state)
    }

    @Test
    fun anAlertIsUploadedOnceAndTheIncidentIdComesBack() {
        alert()
        val r = uploader().drain()
        assertEquals(1, r.sent)
        assertFalse(r.needsRetry)
        val iid = ReportBuilder.incidentKey("dev_test", 1)
        assertEquals(iid, coordinator.current.incidentId)
        assertEquals(OutboxStatus.DONE, store.outbox().single().status)
        assertEquals(0, uploader().drain().sent)
        assertEquals(1, backend.payloads.size)
    }

    @Test
    fun nothingIsSentBeforeTheGateEndsInAnAlert() {
        pipeline.addEvidence(Evidence("accelerometer", EvidenceGroup.IMPACT, clock.elapsedMs, 2.0))
        pipeline.addEvidence(Evidence("stillness", EvidenceGroup.IMMOBILITY, clock.elapsedMs, 1.2))
        clock.advance(29_999)
        pipeline.tick()
        assertEquals(EmergencyState.CHECK_IN, coordinator.current.state)
        assertEquals(0, uploader().drain().sent)
        assertTrue(backend.payloads.isEmpty())
    }

    @Test
    fun aNetworkLossKeepsTheReportQueuedUntilTheNetworkReturns() {
        alert()
        backend.mode = FakeBackend.Mode.OFFLINE
        repeat(3) { assertTrue(uploader().drain().needsRetry) }
        assertEquals(3, store.outbox().single().attempts)
        assertEquals("offline", store.outbox().single().lastError)
        backend.mode = FakeBackend.Mode.OK
        assertEquals(1, uploader().drain().sent)
        assertEquals(1, backend.incidents.size)
    }

    @Test
    fun anAcceptedUploadWhoseReplyWasLostLandsOnTheSameIncidentWhenRetried() {
        alert()
        backend.mode = FakeBackend.Mode.LOSE_REPLY
        assertTrue(uploader().drain().needsRetry)
        assertNull(coordinator.current.incidentId)
        assertEquals(1, uploader().drain().sent)
        assertEquals(2, backend.payloads.size)
        assertEquals(1, backend.incidents.size)
        assertEquals(ReportBuilder.incidentKey("dev_test", 1), coordinator.current.incidentId)
    }

    @Test
    fun anInterruptedUploadSurvivesProcessDeath() {
        alert()
        backend.mode = FakeBackend.Mode.OFFLINE
        uploader().drain()
        // a new process: new coordinator, the same store
        val c2 = IncidentCoordinator(store, clock)
        ProtectedPipeline(DetectionController(), c2, clock).start()
        backend.mode = FakeBackend.Mode.OK
        IncidentUploader(store, backend, signer, { who }, clock, "0.1.0-test", true, c2::reportAccepted).drain()
        assertEquals(1, backend.incidents.size)
        assertEquals(ReportBuilder.incidentKey("dev_test", 1), c2.current.incidentId)
    }

    @Test
    fun theWorkerPathRecordsTheIdInTheOutboxAndTheCoordinatorPicksItUp() {
        alert()
        uploader(onAccepted = { _, _ -> }).drain()
        assertNull(coordinator.current.incidentId)
        coordinator.refreshFromOutbox()
        assertEquals(ReportBuilder.incidentKey("dev_test", 1), coordinator.current.incidentId)
    }

    @Test
    fun twoUploadersDrainingTheSameEntryStillMakeOneIncident() {
        alert()
        val a = uploader()
        val b = uploader()
        // both read the entry as pending before either records the result
        val entry = store.outbox().single()
        a.drain()
        store.updateOutbox(entry)
        b.drain()
        assertEquals(2, backend.payloads.size)
        assertEquals(1, backend.incidents.size)
    }

    @Test
    fun aRefusedReportIsKeptAndReportedRatherThanDropped() {
        alert()
        backend.mode = FakeBackend.Mode.REFUSE
        val r = uploader().drain()
        assertEquals(1, r.refused.size)
        assertEquals(OutboxStatus.REFUSED, store.outbox().single().status)
        assertEquals(EmergencyState.ALERTING, coordinator.current.state)
    }

    @Test
    fun aResolveWhoseReportWasRefusedStopsWaitingInsteadOfRetryingForever() {
        alert()
        backend.mode = FakeBackend.Mode.REFUSE
        uploader().drain()
        pipeline.resolveFromPhone("person_ok")
        backend.mode = FakeBackend.Mode.OK
        val r = uploader().drain()
        assertFalse(r.needsRetry)
        assertEquals(2, r.refused.size)
        assertEquals(0, backend.resolveCalls)
    }

    @Test
    fun withoutARegisteredHouseholdTheReportWaitsInsteadOfBeingLost() {
        who = null
        alert()
        assertTrue(uploader().drain().needsRetry)
        assertEquals(0, store.outbox().single().attempts)
        who = DeviceIdentity("hh_test", "dev_test")
        assertEquals(1, uploader().drain().sent)
    }

    @Test
    fun theUploadedReportIsSignedAndMatchesWhatTheGateDecided() {
        alert()
        uploader().drain()
        val json = backend.payloads.single()
        assertTrue(json.startsWith("{\"schema\":\"incident-report/1\",\"householdId\":\"hh_test\",\"deviceId\":\"dev_test\",\"localSeq\":1,"))
        assertTrue(json.contains("\"trigger\":\"checkin_timeout\",\"gateOutcome\":\"checkin_timeout\""))
        assertTrue(json.contains("{\"type\":\"accelerometer\",\"group\":\"IMPACT\""))
        assertTrue(json.contains("\"demoMode\":true"))
    }

    @Test
    fun evidenceAgeIsMeasuredAtUploadAndCappedForAVeryLateUpload() {
        alert()
        backend.mode = FakeBackend.Mode.OFFLINE
        uploader().drain()
        clock.advance(2 * 3_600_000L)
        backend.mode = FakeBackend.Mode.OK
        uploader().drain()
        assertTrue(backend.payloads.single().contains("\"ageSec\":3600.000"))
    }

    @Test
    fun aResolveFromThePhoneWaitsForItsReportAndIsSentOnce() {
        alert()
        backend.mode = FakeBackend.Mode.OFFLINE
        uploader().drain()
        pipeline.resolveFromPhone("person_ok")
        assertEquals(EmergencyState.MONITORING, coordinator.current.state)
        backend.mode = FakeBackend.Mode.OK
        uploader().drain()
        uploader().drain()
        assertEquals(1, backend.resolveCalls)
        assertEquals("resolved", backend.incidents.values.single())
        assertTrue(store.outbox().all { it.status == OutboxStatus.DONE })
    }

    @Test
    fun backendUpdatesApplyInOrderAndStaleOrForeignOnesAreIgnored() {
        alert()
        uploader().drain()
        val iid = coordinator.current.incidentId!!
        val first = backend.remote(iid)
        assertTrue(pipeline.applyRemote(first))
        backend.claim(iid)
        val claimed = backend.remote(iid)
        assertTrue(pipeline.applyRemote(claimed))
        assertEquals(EmergencyState.ACKNOWLEDGED, coordinator.current.state)
        // a delayed copy of the earlier read must not move the state back
        assertFalse(pipeline.applyRemote(first))
        assertFalse(pipeline.applyRemote(claimed))
        assertFalse(pipeline.applyRemote(RemoteIncident("i_someone_else", "resolved", 99)))
        assertEquals(EmergencyState.ACKNOWLEDGED, coordinator.current.state)
    }

    @Test
    fun aBackendResolutionReturnsThePhoneToMonitoringAndANewEpisodeStartsCleanly() {
        alert()
        uploader().drain()
        val iid = coordinator.current.incidentId!!
        backend.resolve("hh_test", iid, "help_given")
        assertTrue(pipeline.applyRemote(backend.remote(iid)))
        assertEquals(EmergencyState.MONITORING, coordinator.current.state)
        // the old evidence was cleared, so ticking does not start a check-in by itself
        pipeline.tick()
        assertEquals(EmergencyState.MONITORING, coordinator.current.state)
        pipeline.userEvent(EmergencyEvent.EXPLICIT_HELP)
        assertEquals(EmergencyState.CANCEL_WINDOW, coordinator.current.state)
    }
}
