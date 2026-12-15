package com.soswitch.responder.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Receipt arguments must match the backend's validators (backend/functions/src/services). */
class ReceiptsTest {
    private val capture = Capture(receivedElapsedMs = 50_000, receivedWallMs = 1_797_321_600_123,
        postedElapsedMs = 50_020, notificationPosted = true, deviceIdle = null, powerSave = false, appState = "background")

    @Test fun deliveryTestCarriesBothPhoneIntervalsOnOneClockAndKeepsUnknownAsNull() {
        val a = Receipts.deliveryTest("h_1", "e3r1-001", capture, uploadElapsedMs = 52_500)
        assertEquals(setOf("householdId", "trialId", "receivedElapsedMs", "postedElapsedMs", "uploadElapsedMs",
            "receivedWallMs", "notificationPosted", "appState", "deviceIdle", "powerSave"), a.keys)
        assertEquals(2_500L, (a["uploadElapsedMs"] as Long) - (a["receivedElapsedMs"] as Long))
        assertNull("unknown must stay unknown, not become false", a["deviceIdle"])
        assertEquals(false, a["powerSave"])
    }

    @Test(expected = IllegalArgumentException::class)
    fun anUploadBeforeTheReceiptIsRefused() {
        Receipts.deliveryTest("h_1", "t", capture, uploadElapsedMs = 49_999)
    }

    @Test fun incidentReceiptKindsAreTheBackendsThree() {
        for (k in listOf("delivered", "notification_posted", "opened")) Receipts.incident("h", "i", k, 1)
        try {
            Receipts.incident("h", "i", "seen", 1)
            throw AssertionError("'seen' is not a receipt kind")
        } catch (e: IllegalArgumentException) { /* expected */ }
    }
}
