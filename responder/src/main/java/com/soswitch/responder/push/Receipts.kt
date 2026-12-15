package com.soswitch.responder.push

// elapsed time counts through deep sleep and cannot be changed by the user, so it measures
// intervals on the phone such as how long a receipt was held. wall time can be wrong or
// jump, so it only travels as metadata. the server stamps its own times, as e3-protocol.md
// section 4 explains
data class Capture(
    val receivedElapsedMs: Long,
    val receivedWallMs: Long,
    val postedElapsedMs: Long?,
    val notificationPosted: Boolean,
    // null means the phone could not tell, which is never reported as false
    val deviceIdle: Boolean?,
    val powerSave: Boolean?,
    val appState: String,
    // Settings.Global.BOOT_COUNT when the push arrived, null if the phone would not say
    val receivedBootCount: Int? = null,
)

object Receipts {
    fun incident(householdId: String, incidentId: String, kind: String, deviceWallMs: Long): Map<String, Any> {
        require(kind == "delivered" || kind == "notification_posted" || kind == "opened") { "unknown receipt kind $kind" }
        return mapOf("householdId" to householdId, "incidentId" to incidentId, "kind" to kind, "deviceTimeMs" to deviceWallMs)
    }

    // uploadElapsedMs is read just before upload so the server can subtract the hold time the
    // phone measured on its own clock. elapsed time restarts at a reboot, so the hold is only
    // sent when both readings come from the same boot. otherwise it travels as unknown with a
    // reason and the analysis falls back to a bound that needs no hold time. this used to throw,
    // which meant a delivered push whose phone rebooted before uploading was never reported
    // and would have been counted as lost
    fun holdProblem(c: Capture, uploadElapsedMs: Long, uploadBootCount: Int?): String? = when {
        c.receivedBootCount == null || uploadBootCount == null -> "boot_unknown"
        c.receivedBootCount != uploadBootCount -> "reboot"
        uploadElapsedMs < c.receivedElapsedMs -> "clock_backwards"
        else -> null
    }

    fun deliveryTest(
        householdId: String, trialId: String, c: Capture, uploadElapsedMs: Long, uploadBootCount: Int?,
    ): Map<String, Any?> {
        val problem = holdProblem(c, uploadElapsedMs, uploadBootCount)
        return mapOf(
            "householdId" to householdId, "trialId" to trialId,
            "receivedElapsedMs" to c.receivedElapsedMs, "postedElapsedMs" to c.postedElapsedMs,
            "uploadElapsedMs" to if (problem == null) uploadElapsedMs else null,
            "holdUnknown" to problem,
            "receivedBootCount" to c.receivedBootCount, "uploadBootCount" to uploadBootCount,
            "receivedWallMs" to c.receivedWallMs,
            "notificationPosted" to c.notificationPosted, "appState" to c.appState,
            "deviceIdle" to c.deviceIdle, "powerSave" to c.powerSave,
        )
    }
}
