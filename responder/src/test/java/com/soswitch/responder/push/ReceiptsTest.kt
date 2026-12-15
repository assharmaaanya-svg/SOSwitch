package com.soswitch.responder.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// receipt arguments have to match the backend validators
class ReceiptsTest {
    private val capture = Capture(receivedElapsedMs = 50_000, receivedWallMs = 1_797_321_600_123,
        postedElapsedMs = 50_020, notificationPosted = true, deviceIdle = null, powerSave = false, appState = "background",
        receivedBootCount = 7)

    @Test fun deliveryTestCarriesBothPhoneIntervalsOnOneClockAndKeepsUnknownAsNull() {
        val a = Receipts.deliveryTest("h_1", "e3r1-001", capture, uploadElapsedMs = 52_500, uploadBootCount = 7)
        assertEquals(setOf("householdId", "trialId", "receivedElapsedMs", "postedElapsedMs", "uploadElapsedMs",
            "holdUnknown", "receivedBootCount", "uploadBootCount",
            "receivedWallMs", "notificationPosted", "appState", "deviceIdle", "powerSave"), a.keys)
        assertNull(a["holdUnknown"])
        assertEquals(2_500L, (a["uploadElapsedMs"] as Long) - (a["receivedElapsedMs"] as Long))
        assertNull("unknown must stay unknown, not become false", a["deviceIdle"])
        assertEquals(false, a["powerSave"])
    }

    // this replaced a test that expected a throw, because throwing meant a delivered push was
    // never reported (decision 0016)
    @Test fun aRebootOrABackwardsClockSendsTheReceiptWithTheHoldMarkedUnknown() {
        val reboot = Receipts.deliveryTest("h_1", "t", capture, uploadElapsedMs = 9_000, uploadBootCount = 8)
        assertEquals("reboot", reboot["holdUnknown"])
        assertNull("a hold measured across two boots is meaningless", reboot["uploadElapsedMs"])
        assertEquals(50_000L, reboot["receivedElapsedMs"])
        val sameBootLater = Receipts.deliveryTest("h_1", "t", capture, uploadElapsedMs = 60_000, uploadBootCount = 8)
        assertEquals("a later reading after a reboot looks valid but is not", "reboot", sameBootLater["holdUnknown"])
        val backwards = Receipts.deliveryTest("h_1", "t", capture, uploadElapsedMs = 49_999, uploadBootCount = 7)
        assertEquals("clock_backwards", backwards["holdUnknown"])
        val unknown = Receipts.deliveryTest("h_1", "t", capture.copy(receivedBootCount = null), 52_500, 7)
        assertEquals("boot_unknown", unknown["holdUnknown"])
    }

    @Test fun incidentReceiptKindsAreTheBackendsThree() {
        for (k in listOf("delivered", "notification_posted", "opened")) Receipts.incident("h", "i", k, 1)
        try {
            Receipts.incident("h", "i", "seen", 1)
            throw AssertionError("'seen' is not a receipt kind")
        } catch (e: IllegalArgumentException) { /* expected */ }
    }
}
