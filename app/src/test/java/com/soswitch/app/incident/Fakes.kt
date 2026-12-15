package com.soswitch.app.incident

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class FakeClock(var elapsedMs: Long = 1_000_000L, var wallMs: Long = 1_797_000_000_000L, var boot: Int? = 5) : DeviceClock {
    override fun now() = DeviceTime(elapsedMs, wallMs, boot)

    fun advance(ms: Long) {
        elapsedMs += ms
        wallMs += ms
    }

    // the phone restarts: elapsed time starts again near zero and the boot count goes up
    fun reboot(offMs: Long = 60_000L) {
        wallMs += offMs
        elapsedMs = 20_000L
        boot = boot?.plus(1)
    }
}

class SoftwareSigner : DeviceSigner {
    val keys: KeyPair = KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }

    override fun sign(bytes: ByteArray): ByteArray =
        Signature.getInstance("SHA256withECDSA").run { initSign(keys.private); update(bytes); sign() }

    fun verifies(bytes: ByteArray, sig: ByteArray) =
        Signature.getInstance("SHA256withECDSA").run { initVerify(keys.public); update(bytes); verify(sig) }
}

// a stand in for the backend that keeps the rules the phone depends on: a report is keyed on the
// device id and localSeq, a repeated key answers with the incident it landed in, and a second
// report while one is open merges into it. it can lose the reply after accepting, refuse, or be
// unreachable
class FakeBackend(private val signer: SoftwareSigner) : IncidentTransport {
    enum class Mode { OK, OFFLINE, LOSE_REPLY, REFUSE }

    var mode = Mode.OK
    val keys = mutableMapOf<String, String>()
    val incidents = linkedMapOf<String, String>()
    val payloads = mutableListOf<String>()
    var timelineSeq = 1L
    var resolveCalls = 0

    override fun sendReport(payloadBase64: String, sigBase64: String): TransportResult {
        if (mode == Mode.OFFLINE) return TransportResult.Retry("offline")
        if (mode == Mode.REFUSE) return TransportResult.Refused("invalid-argument")
        val bytes = Base64.getDecoder().decode(payloadBase64)
        check(signer.verifies(bytes, Base64.getDecoder().decode(sigBase64))) { "bad signature" }
        val json = String(bytes)
        payloads += json
        val did = Regex("\"deviceId\":\"([^\"]+)\"").find(json)!!.groupValues[1]
        val seq = Regex("\"localSeq\":(\\d+)").find(json)!!.groupValues[1].toLong()
        val key = ReportBuilder.incidentKey(did, seq)
        val iid = keys.getOrPut(key) {
            incidents.entries.firstOrNull { it.value != "resolved" }?.key ?: key.also { incidents[it] = "alerting" }
        }
        if (mode == Mode.LOSE_REPLY) {
            mode = Mode.OK
            throw java.io.IOException("reply lost")
        }
        return TransportResult.Accepted(iid)
    }

    override fun resolve(householdId: String, incidentId: String, outcome: String): TransportResult {
        if (mode == Mode.OFFLINE) return TransportResult.Retry("offline")
        resolveCalls++
        // the real backend refuses a second resolve as a conflict and the transport treats that
        // as done, so this answers accepted either way
        if (incidents[incidentId] != null) {
            if (incidents[incidentId] != "resolved") timelineSeq++
            incidents[incidentId] = "resolved"
        }
        return TransportResult.Accepted(incidentId)
    }

    fun claim(iid: String) {
        incidents[iid] = "claimed"
        timelineSeq++
    }

    fun remote(iid: String) = RemoteIncident(iid, incidents.getValue(iid), timelineSeq)
}
