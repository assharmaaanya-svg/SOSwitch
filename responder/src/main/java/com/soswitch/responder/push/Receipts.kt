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
)

object Receipts {
    fun incident(householdId: String, incidentId: String, kind: String, deviceWallMs: Long): Map<String, Any> {
        require(kind == "delivered" || kind == "notification_posted" || kind == "opened") { "unknown receipt kind $kind" }
        return mapOf("householdId" to householdId, "incidentId" to incidentId, "kind" to kind, "deviceTimeMs" to deviceWallMs)
    }

    // uploadElapsedMs is read just before upload so the server can subtract the hold time the
    // phone measured on its own clock
    fun deliveryTest(householdId: String, trialId: String, c: Capture, uploadElapsedMs: Long): Map<String, Any?> {
        require(uploadElapsedMs >= c.receivedElapsedMs) { "upload before receipt: clocks mixed?" }
        return mapOf(
            "householdId" to householdId, "trialId" to trialId,
            "receivedElapsedMs" to c.receivedElapsedMs, "postedElapsedMs" to c.postedElapsedMs,
            "uploadElapsedMs" to uploadElapsedMs, "receivedWallMs" to c.receivedWallMs,
            "notificationPosted" to c.notificationPosted, "appState" to c.appState,
            "deviceIdle" to c.deviceIdle, "powerSave" to c.powerSave,
        )
    }
}
