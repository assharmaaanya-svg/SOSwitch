package com.soswitch.responder.push

/**
 * What the phone reports back, and when it captured it. Times come from two clocks and
 * are never mixed:
 *
 *  - elapsed: SystemClock.elapsedRealtime(), counts through deep sleep, cannot be changed
 *    by the user. Used for intervals ON THE PHONE (how long it held a receipt).
 *  - wall: System.currentTimeMillis(). Can be wrong or jump. Sent as metadata only.
 *
 * The server stamps its own times; e3-protocol.md section 4 explains the measurement.
 */
data class Capture(
    val receivedElapsedMs: Long,
    val receivedWallMs: Long,
    val postedElapsedMs: Long?,
    val notificationPosted: Boolean,
    /** null = the phone could not tell. Never reported as false when unknown. */
    val deviceIdle: Boolean?,
    val powerSave: Boolean?,
    val appState: String,
)

object Receipts {
    /** Arguments for the backend's `receipt` callable (an incident alert). */
    fun incident(householdId: String, incidentId: String, kind: String, deviceWallMs: Long): Map<String, Any> {
        require(kind == "delivered" || kind == "notification_posted" || kind == "opened") { "unknown receipt kind $kind" }
        return mapOf("householdId" to householdId, "incidentId" to incidentId, "kind" to kind, "deviceTimeMs" to deviceWallMs)
    }

    /**
     * Arguments for `e3Receipt`. uploadElapsedMs is read just before the upload, so the
     * server can subtract the phone's hold time measured on the phone's own clock.
     */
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
