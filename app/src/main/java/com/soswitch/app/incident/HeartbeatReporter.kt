package com.soswitch.app.incident

import com.soswitch.app.instrumentation.MonitoringStatus
import java.util.Base64

// what the phone tells the backend's watchdog each minute, in the heartbeat/1 shape that
// heartbeatReport in backend/functions/src/validate.ts accepts. the watchdog marks a phone
// offline after watchdogSilenceMs without a valid heartbeat, so this is how the circle learns
// that SOSwitch has stopped watching, which is never the same as learning that something
// happened
data class HeartbeatStatus(val mic: Boolean, val imu: Boolean, val net: Boolean) {
    companion object {
        // imu is true only while samples are actually arriving, not merely while the sensor is
        // registered, because a registered sensor that delivers nothing watches nothing. there is
        // no microphone pathway yet, so mic is false
        fun from(status: MonitoringStatus, networkAvailable: Boolean) = HeartbeatStatus(
            mic = false,
            imu = status == MonitoringStatus.SENSING_DETECTION_NOT_CONNECTED ||
                status == MonitoringStatus.SENSING_AND_DETECTION,
            net = networkAvailable
        )
    }
}

fun interface HeartbeatTransport {
    fun send(payloadBase64: String, sigBase64: String): TransportResult
}

object HeartbeatBuilder {
    const val SCHEMA = "heartbeat/1"
    private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val VERSION = Regex("^[A-Za-z0-9._+-]{1,64}$")
    private const val MAX_UPTIME_SEC = 10L * 365 * 24 * 3600

    // keys in the order the validator lists them; the backend parses the json, so the order
    // matters only for the contract fixture staying byte for byte the same
    fun build(who: DeviceIdentity, seq: Long, uptimeSec: Long, status: HeartbeatStatus, appVersion: String): String {
        require(ID.matches(who.householdId) && ID.matches(who.deviceId)) { "identifiers must be plain ids" }
        require(seq >= 0) { "seq must not be negative" }
        require(uptimeSec in 0..MAX_UPTIME_SEC) { "uptime out of range" }
        require(VERSION.matches(appVersion)) { "app version must be a plain version string" }
        return "{\"schema\":\"$SCHEMA\",\"householdId\":\"${who.householdId}\",\"deviceId\":\"${who.deviceId}\"," +
            "\"seq\":$seq,\"uptimeSec\":$uptimeSec," +
            "\"status\":{\"mic\":${status.mic},\"imu\":${status.imu},\"net\":${status.net}}," +
            "\"appVersion\":\"$appVersion\"}"
    }
}

// sends one signed heartbeat. heartbeats are not queued: a heartbeat from ten minutes ago says
// nothing about now, so a failed send is simply missed and the next minute's one carries the
// truth. the sequence number comes from the store and survives restarts, because the backend
// ignores any heartbeat whose seq is not above the last one it accepted. if the store is ever
// lost while the device id is kept, every later heartbeat is ignored and the circle is told the
// phone is offline; that fails visibly rather than silently, and the fix proposed for F5 in the
// failure audit, registering as a new device when stored identity is lost, covers it
class HeartbeatReporter(
    private val store: IncidentStore,
    private val transport: HeartbeatTransport,
    private val signer: DeviceSigner,
    private val identity: () -> DeviceIdentity?,
    private val appVersion: String
) {
    var lastResult: TransportResult? = null
        private set

    fun send(uptimeSec: Long, status: HeartbeatStatus): TransportResult {
        val who = identity() ?: return TransportResult.Retry("not registered").also { lastResult = it }
        val json = HeartbeatBuilder.build(who, store.nextHeartbeatSeq(), uptimeSec, status, appVersion)
        val bytes = json.toByteArray(Charsets.UTF_8)
        val b64 = Base64.getEncoder()
        val result = try {
            transport.send(b64.encodeToString(bytes), b64.encodeToString(signer.sign(bytes)))
        } catch (e: java.io.IOException) {
            TransportResult.Retry(e.javaClass.simpleName)
        }
        lastResult = result
        return result
    }
}
