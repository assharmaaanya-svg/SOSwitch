package com.soswitch.app.instrumentation

// a heartbeat that runs only shows that the handler ran. this status keeps that apart from
// sensor delivery and from whether any detection pipeline is connected, so that a running
// service is never described as protection it is not giving
enum class MonitoringStatus(val notificationText: String) {
    STOPPED("Experimental monitoring stopped"),
    LOCK_LOST("Experimental monitoring problem: wake lock lost"),
    SENSOR_NOT_REGISTERED("Experimental monitoring problem: accelerometer not registered"),
    SENSOR_SILENT("Experimental monitoring problem: motion data stopped"),
    SENSING_DETECTION_NOT_CONNECTED("Experimental: sensing only, detection not connected"),
    SENSING_AND_DETECTION("Experimental: sensing and detection running")
}

data class MonitoringFacts(
    val running: Boolean,
    val lockRequested: Boolean,
    val lockHeld: Boolean?,
    val sensorRegistered: Boolean,
    val msSinceLastSample: Long?,
    val detectionConnected: Boolean
)

object MonitoringStatusRule {

    // provisional: twice the one second accelerometer gap limit of the 009 to 013 protocols
    const val SENSOR_SILENT_MS = 2_000L

    fun evaluate(f: MonitoringFacts, silentMs: Long = SENSOR_SILENT_MS): MonitoringStatus = when {
        !f.running -> MonitoringStatus.STOPPED
        f.lockRequested && f.lockHeld != true -> MonitoringStatus.LOCK_LOST
        !f.sensorRegistered -> MonitoringStatus.SENSOR_NOT_REGISTERED
        // no sample yet, or none for too long, is a fault rather than a reason to assume all is well
        f.msSinceLastSample == null || f.msSinceLastSample > silentMs -> MonitoringStatus.SENSOR_SILENT
        !f.detectionConnected -> MonitoringStatus.SENSING_DETECTION_NOT_CONNECTED
        else -> MonitoringStatus.SENSING_AND_DETECTION
    }
}
