package com.soswitch.app.incident

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

// the backend test backend/functions/test/emu/android-contract.test.ts reads the fixture this
// class checks against, verifies its signature with node's crypto and runs it through the
// backend's own validation. if the builder changes, this test fails until the fixture is
// regenerated, so the two sides cannot drift apart without someone noticing
class ReportContractTest {
    private val fixture = File("../backend/functions/test/fixtures/android-report.json")

    private val entry = OutboxEntry(
        localSeq = 1, kind = OutboxKind.REPORT, trigger = Trigger.FUSION, gateOutcome = GateOutcome.CHECKIN_TIMEOUT,
        detectedWallMs = 1_797_000_000_000L, detectedElapsedMs = 1_000_000L, bootCount = 5,
        evidence = listOf(EvidenceSummary("accelerometer", "IMPACT", 2.0, 75.0),
            EvidenceSummary("stillness", "IMMOBILITY", 1.2, 30.0)),
        resolution = null, status = OutboxStatus.PENDING, attempts = 0, lastError = null, incidentId = null,
    )
    private val built = ReportBuilder.build(entry, DeviceIdentity("hh_fixture", "dev_fixture"), "0.1.0-test", true,
        DeviceTime(1_005_000L, 1_797_000_005_000L, 5))

    @Test
    fun theBuilderStillProducesTheFixturePayload() {
        if (System.getenv("SOSWITCH_WRITE_FIXTURE") == "1") {
            val signer = SoftwareSigner()
            val b64 = Base64.getEncoder()
            val bytes = built.toByteArray()
            fixture.parentFile.mkdirs()
            fixture.writeText("{\n  \"payload\": \"${b64.encodeToString(bytes)}\",\n" +
                "  \"sig\": \"${b64.encodeToString(signer.sign(bytes))}\",\n" +
                "  \"publicKey\": \"${b64.encodeToString(signer.keys.public.encoded)}\"\n}\n")
        }
        val payload = Regex("\"payload\": \"([^\"]+)\"").find(fixture.readText())!!.groupValues[1]
        assertEquals(built, String(Base64.getDecoder().decode(payload)))
    }

    @Test
    fun evidenceAgesIncludeTheTimeSinceTheAlert() {
        assertTrue(built.contains("\"ageSec\":80.000"))
        assertTrue(built.contains("\"ageSec\":35.000"))
        assertTrue(built.contains("\"detectedAtDevice\":\"2026-12-11T14:40:00Z\""))
    }
}
