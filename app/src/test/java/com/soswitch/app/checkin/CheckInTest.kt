package com.soswitch.app.checkin

import com.soswitch.app.detection.DetectionController
import com.soswitch.app.detection.EmergencyEvent
import com.soswitch.app.detection.EmergencySnapshot
import com.soswitch.app.detection.EmergencyState
import com.soswitch.app.detection.Evidence
import com.soswitch.app.detection.EvidenceGroup
import com.soswitch.app.detection.VerificationConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckInTest {

    private fun drills(vararg s: Double?) = s.map { ResponseDrill(it) }

    // the worked example of CLAUDE.md section 5: P95 26.4 s, so 1.5 x P95 = 39.6 s
    private val example = drills(8.0, 9.0, 11.0, 12.0, 14.0, 15.0, 16.0, 18.0, 22.0, 30.0)

    @Test
    fun fewerThanFiveUsableDrillsKeepsTheDefault() {
        val d = CheckInPolicy.duration(drills(10.0, 12.0, null, 14.0, Double.NaN, 11.0))
        assertEquals(30_000L, d.checkInMs)
        assertEquals(DurationSource.DEFAULT, d.source)
        assertEquals(4, d.trialsUsed)
        assertEquals(1, d.nonResponses)
        assertEquals(1, d.rejected)
    }

    @Test
    fun theWorkedExampleGivesExactly39600Ms() {
        val d = CheckInPolicy.duration(example)
        assertEquals(39_600L, d.checkInMs)
        assertEquals(DurationSource.PERSONALISED, d.source)
        assertEquals(10, d.trialsUsed)
    }

    @Test
    fun aFastPersonStillGetsTheThirtySecondFloor() {
        assertEquals(30_000L, CheckInPolicy.duration(drills(2.0, 3.0, 2.5, 4.0, 3.5)).checkInMs)
    }

    @Test
    fun nonResponsesAndBadTimesAreCountedNotUsed() {
        val d = CheckInPolicy.duration(example + drills(null, null, -1.0, Double.POSITIVE_INFINITY))
        assertEquals(39_600L, d.checkInMs)
        assertEquals(2, d.nonResponses)
        assertEquals(2, d.rejected)
    }

    @Test
    fun thePersonalisedDurationSetsTheControllersDeadline() {
        val config = CheckInPolicy.verificationConfig(example)
        assertEquals(10_000L, config.cancelWindowDurationMs)
        val c = DetectionController(verificationConfig = config)
        c.addEvidence(Evidence("a", EvidenceGroup.IMPACT, 1_000, 2.0), 1_000)
        val r = c.addEvidence(Evidence("b", EvidenceGroup.IMMOBILITY, 1_000, 1.2), 1_000)
        assertEquals(EmergencyState.CHECK_IN, r.emergency.state)
        assertEquals(1_000L + 39_600L, r.emergency.deadlineMs)
    }

    @Test
    fun checkInOffersOkAndHelpAndCountsDownInWholeSeconds() {
        val s = EmergencySnapshot(EmergencyState.CHECK_IN, 10_000, 40_000, "test")
        val v = CheckInCountdown.view(s, 10_250)
        assertEquals(listOf(EmergencyEvent.USER_OK, EmergencyEvent.USER_HELP), v.actions)
        assertEquals(29_750L, v.remainingMs)
        assertEquals(30_000L, v.totalMs)
        assertEquals(30L, v.secondsShown)
        assertEquals(750L, v.nextUpdateInMs)
        assertFalse(v.expired)
    }

    @Test
    fun theLastMomentBeforeTheDeadlineStillOffersAnswers() {
        val v = CheckInCountdown.view(EmergencySnapshot(EmergencyState.CHECK_IN, 0, 30_000), 29_999)
        assertEquals(1L, v.remainingMs)
        assertEquals(1L, v.secondsShown)
        assertEquals(1L, v.nextUpdateInMs)
        assertEquals(2, v.actions.size)
    }

    // the window is half open, [entry, deadline), and the gate processes the timeout first, so
    // at the deadline the view offers nothing rather than an answer the gate would discard
    @Test
    fun atTheDeadlineNoAnswerIsOffered() {
        val v = CheckInCountdown.view(EmergencySnapshot(EmergencyState.CHECK_IN, 0, 30_000), 30_000)
        assertTrue(v.expired)
        assertTrue(v.actions.isEmpty())
        assertEquals(0L, v.remainingMs)
    }

    @Test
    fun theCancelWindowOffersOnlyCancel() {
        val v = CheckInCountdown.view(EmergencySnapshot(EmergencyState.CANCEL_WINDOW, 0, 10_000), 4_000)
        assertEquals(listOf(EmergencyEvent.USER_CANCEL), v.actions)
        assertEquals(6L, v.secondsShown)
    }

    @Test
    fun statesWithoutADeadlineShowNoCountdown() {
        val m = CheckInCountdown.view(EmergencySnapshot(), 5)
        assertNull(m.remainingMs)
        assertEquals(listOf(EmergencyEvent.EXPLICIT_HELP), m.actions)
        val a = CheckInCountdown.view(EmergencySnapshot(EmergencyState.ALERTING, 0, null), 5)
        assertTrue(a.actions.isEmpty())
        assertNull(a.nextUpdateInMs)
    }

    @Test
    fun theViewAgreesWithTheGateAtEveryMillisecondAroundTheDeadline() {
        val cfg = VerificationConfig(checkInDurationMs = 30_000)
        for (offset in listOf(29_998L, 29_999L, 30_000L, 30_001L)) {
            val c = DetectionController(verificationConfig = cfg)
            c.addEvidence(Evidence("a", EvidenceGroup.IMPACT, 0, 2.0), 0)
            val entered = c.addEvidence(Evidence("b", EvidenceGroup.IMMOBILITY, 0, 1.2), 0).emergency
            val view = CheckInCountdown.view(entered, offset)
            val after = c.handleEvent(EmergencyEvent.USER_OK, offset).emergency
            if (view.actions.contains(EmergencyEvent.USER_OK)) {
                assertEquals("at $offset", EmergencyState.MONITORING, after.state)
            } else {
                assertEquals("at $offset", EmergencyState.ALERTING, after.state)
            }
        }
    }
}
