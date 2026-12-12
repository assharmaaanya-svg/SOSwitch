
package com.soswitch.app

import com.soswitch.app.detection.*
import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmIntegrationTest {

    private val beeps = listOf(
        2000L, 6000L, 9000L
    )

    @Test
    fun alarmInitiatesCheckInWithoutFusionEvidence() {

        val controller = DetectionController()

        val result = controller.evaluateAlarmPattern(
            beeps, 10000L
        )

        assertEquals(
            0.0, result.evidenceScore, 0.000001
        )

        assertEquals(
            EmergencyState.CHECK_IN,
            result.emergency.state
        )
    }

    @Test
    fun insufficientBeepsDoNotInitiateCheckIn() {

        val controller = DetectionController()

        val result = controller.evaluateAlarmPattern(
            listOf(2000L, 6000L),
            10000L
        )

        assertEquals(
            EmergencyState.MONITORING,
            result.emergency.state
        )
    }

    @Test
    fun alarmRecordsCorrectReason() {

        val controller = DetectionController()

        val result = controller.evaluateAlarmPattern(
            beeps, 10000L
        )

        assertEquals(
            "Repeated alarm sound detected",
            result.emergency.reason
        )
    }

    @Test
    fun alarmUsesNormalCheckInDuration() {

        val controller = DetectionController()

        val result = controller.evaluateAlarmPattern(
            beeps, 10000L
        )

        assertEquals(
            40000L,
            result.emergency.deadlineMs!!
        )
    }

    @Test
    fun alarmCannotBypassVerificationGate() {

        val controller = DetectionController()

        val result = controller.evaluateAlarmPattern(
            beeps, 10000L
        )

        assertEquals(
            EmergencyState.CHECK_IN,
            result.emergency.state
        )
    }

    @Test
    fun userOkReturnsToMonitoring() {

        val controller = DetectionController()

        controller.evaluateAlarmPattern(
            beeps, 10000L
        )

        val result = controller.handleEvent(
            EmergencyEvent.USER_OK,
            11000L
        )

        assertEquals(
            EmergencyState.MONITORING,
            result.emergency.state
        )
    }

    @Test
    fun unansweredAlarmCheckInRequestsAlert() {

        val controller = DetectionController()

        controller.evaluateAlarmPattern(
            beeps, 10000L
        )

        val result = controller.evaluate(40000L)

        assertEquals(
            EmergencyState.ALERTING,
            result.emergency.state
        )
    }

    @Test
    fun alarmCannotExpireBeforeDeadline() {

        val controller = DetectionController()

        controller.evaluateAlarmPattern(
            beeps, 10000L
        )

        val result = controller.evaluate(39999L)

        assertEquals(
            EmergencyState.CHECK_IN,
            result.emergency.state
        )
    }

    @Test
    fun consumedAlarmCannotTriggerAnotherCheckIn() {

        val controller = DetectionController()

        controller.evaluateAlarmPattern(
            beeps, 10000L
        )

        controller.handleEvent(
            EmergencyEvent.USER_OK,
            11000L
        )

        val result = controller.evaluateAlarmPattern(
            beeps, 12000L
        )

        assertEquals(
            EmergencyState.MONITORING,
            result.emergency.state
        )
    }

    @Test
    fun newAlarmBeepsCanTriggerAnotherCheckIn() {

        val controller = DetectionController()

        controller.evaluateAlarmPattern(
            beeps, 10000L
        )

        controller.handleEvent(
            EmergencyEvent.USER_OK,
            11000L
        )

        val result = controller.evaluateAlarmPattern(
            listOf(12000L, 15000L, 18000L),
            18000L
        )

        assertEquals(
            EmergencyState.CHECK_IN,
            result.emergency.state
        )
    }

    @Test
    fun repeatedAlarmsDoNotExtendActiveDeadline() {

        val controller = DetectionController()

        controller.evaluateAlarmPattern(
            beeps, 10000L
        )

        val result = controller.evaluateAlarmPattern(
            listOf(12000L, 15000L, 18000L),
            18000L
        )

        assertEquals(
            40000L,
            result.emergency.deadlineMs!!
        )
    }

    @Test
    fun alarmDoesNotInterruptExplicitHelpWindow() {

        val controller = DetectionController()

        controller.handleEvent(
            EmergencyEvent.EXPLICIT_HELP,
            1000L
        )

        val result = controller.evaluateAlarmPattern(
            beeps, 10000L
        )

        assertEquals(
            EmergencyState.CANCEL_WINDOW,
            result.emergency.state
        )

        assertEquals(
            11000L,
            result.emergency.deadlineMs!!
        )
    }

    @Test
    fun oldAlarmBeepsDoNotTriggerCheckIn() {

        val controller = DetectionController()

        val result = controller.evaluateAlarmPattern(
            beeps, 30000L
        )

        assertEquals(
            EmergencyState.MONITORING,
            result.emergency.state
        )
    }
}
