package com.soswitch.app.incident

import com.soswitch.app.instrumentation.MonitoringStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class HeartbeatReporterTest {

    private val who = DeviceIdentity("hh_fixture", "dev_fixture")
    private val signer = SoftwareSigner()

    // backend/functions/test/emu/android-contract.test.ts runs this fixture through the
    // backend's own heartbeat validation, so a change to the builder fails one side or the other
    private val fixture = File("../backend/functions/test/fixtures/android-heartbeat.json")
    private val built = HeartbeatBuilder.build(who, 7, 3600, HeartbeatStatus(mic = false, imu = true, net = true), "0.1.0-test")

    @Test
    fun theBuilderStillProducesTheFixturePayload() {
        if (System.getenv("SOSWITCH_WRITE_FIXTURE") == "1") {
            val b64 = Base64.getEncoder()
            val bytes = built.toByteArray()
            fixture.writeText("{\n  \"payload\": \"${b64.encodeToString(bytes)}\",\n" +
                "  \"sig\": \"${b64.encodeToString(signer.sign(bytes))}\",\n" +
                "  \"publicKey\": \"${b64.encodeToString(signer.keys.public.encoded)}\"\n}\n")
        }
        val payload = Regex("\"payload\": \"([^\"]+)\"").find(fixture.readText())!!.groupValues[1]
        assertEquals(built, String(Base64.getDecoder().decode(payload)))
    }

    @Test
    fun imuIsTrueOnlyWhileSamplesArrive() {
        assertTrue(HeartbeatStatus.from(MonitoringStatus.SENSING_DETECTION_NOT_CONNECTED, true).imu)
        assertTrue(HeartbeatStatus.from(MonitoringStatus.SENSING_AND_DETECTION, true).imu)
        for (s in listOf(MonitoringStatus.STOPPED, MonitoringStatus.LOCK_LOST,
                MonitoringStatus.SENSOR_NOT_REGISTERED, MonitoringStatus.SENSOR_SILENT)) {
            assertFalse(s.name, HeartbeatStatus.from(s, true).imu)
        }
        assertFalse(HeartbeatStatus.from(MonitoringStatus.SENSING_AND_DETECTION, true).mic)
    }

    @Test
    fun malformedInputIsRefusedBeforeAnythingIsSigned() {
        val ok = HeartbeatStatus(false, true, true)
        assertThrows(IllegalArgumentException::class.java) { HeartbeatBuilder.build(DeviceIdentity("hh\"x", "d"), 1, 1, ok, "1") }
        assertThrows(IllegalArgumentException::class.java) { HeartbeatBuilder.build(who, -1, 1, ok, "1") }
        assertThrows(IllegalArgumentException::class.java) { HeartbeatBuilder.build(who, 1, -1, ok, "1") }
        assertThrows(IllegalArgumentException::class.java) { HeartbeatBuilder.build(who, 1, 1, ok, "1 \"x\"") }
    }

    @Test
    fun eachSendIsSignedAndItsSeqRisesAcrossFailures() {
        val store = InMemoryIncidentStore()
        val seen = mutableListOf<Long>()
        var fail = true
        val r = HeartbeatReporter(store, { p, s ->
            val bytes = Base64.getDecoder().decode(p)
            assertTrue(signer.verifies(bytes, Base64.getDecoder().decode(s)))
            seen += Regex("\"seq\":(\\d+)").find(String(bytes))!!.groupValues[1].toLong()
            if (fail) { fail = false; throw java.io.IOException("no network") }
            TransportResult.Accepted(null)
        }, signer, { who }, "0.1.0-test")
        assertTrue(r.send(60, HeartbeatStatus(false, true, true)) is TransportResult.Retry)
        assertTrue(r.send(120, HeartbeatStatus(false, true, true)) is TransportResult.Accepted)
        // the failed one is not retried with the same seq; the backend only needs each to be higher
        assertEquals(listOf(1L, 2L), seen)
    }

    @Test
    fun anUnregisteredPhoneSendsNothingAndUsesNoSeq() {
        val store = InMemoryIncidentStore()
        var calls = 0
        val r = HeartbeatReporter(store, { _, _ -> calls++; TransportResult.Accepted(null) }, signer, { null }, "1")
        assertTrue(r.send(1, HeartbeatStatus(false, false, false)) is TransportResult.Retry)
        assertEquals(0, calls)
        assertEquals(1L, store.nextHeartbeatSeq())
    }

    @Test
    fun heartbeatAndIncidentCountersAreSeparate() {
        val store = InMemoryIncidentStore()
        store.nextHeartbeatSeq(); store.nextHeartbeatSeq()
        assertEquals(1L, store.nextLocalSeq())
    }
}
