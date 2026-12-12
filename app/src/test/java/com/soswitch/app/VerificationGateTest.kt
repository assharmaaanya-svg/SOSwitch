
package com.soswitch.app

import com.soswitch.app.detection.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VerificationGateTest {

    private val start = 1000L

    private val initial = EmergencySnapshot()

    private fun startCheckIn(): EmergencySnapshot {
        return VerificationGate.transition(
            initial,
            EmergencyEvent.CHECK_IN_REQUIRED,
            start
        )
    }

    private fun startCancelWindow(): EmergencySnapshot {
        return VerificationGate.transition(
            initial,
            EmergencyEvent.EXPLICIT_HELP,
            start
        )
    }

    @Test
    fun monitoringCannotDirectlyAlert() {

        for (event in EmergencyEvent.values()) {

            val result = VerificationGate.transition(
                initial, event, start
            )

            assertNotEquals(
                "Unsafe transition caused by $event",
                EmergencyState.ALERTING,
                result.state
            )
        }
    }

    @Test
    fun suspectedEmergencyStartsCheckIn() {

        val result = startCheckIn()

        assertEquals(
            EmergencyState.CHECK_IN,
            result.state
        )

        assertEquals(31000L, result.deadlineMs)
    }

    @Test
    fun userOkPreventsAlert() {

        val result = VerificationGate.transition(
            startCheckIn(),
            EmergencyEvent.USER_OK,
            5000L
        )

        assertEquals(
            EmergencyState.MONITORING,
            result.state
        )

        assertNull(result.deadlineMs)
    }

    @Test
    fun earlyTimeoutDoesNotAlert() {

        val result = VerificationGate.transition(
            startCheckIn(),
            EmergencyEvent.DEADLINE_REACHED,
            30999L
        )

        assertEquals(
            EmergencyState.CHECK_IN,
            result.state
        )
    }

    @Test
    fun exactDeadlineTriggersAlert() {

        val result = VerificationGate.transition(
            startCheckIn(),
            EmergencyEvent.DEADLINE_REACHED,
            31000L
        )

        assertEquals(
            EmergencyState.ALERTING,
            result.state
        )
    }

    @Test
    fun lateTimeoutStillTriggersAlert() {

        val result = VerificationGate.transition(
            startCheckIn(),
            EmergencyEvent.DEADLINE_REACHED,
            50000L
        )

        assertEquals(
            EmergencyState.ALERTING,
            result.state
        )
    }

    @Test
    fun helpDuringCheckInTriggersAlert() {

        val result = VerificationGate.transition(
            startCheckIn(),
            EmergencyEvent.USER_HELP,
            5000L
        )

        assertEquals(
            EmergencyState.ALERTING,
            result.state
        )
    }

    @Test
    fun explicitHelpStartsCancelWindow() {

        val result = startCancelWindow()

        assertEquals(
            EmergencyState.CANCEL_WINDOW,
            result.state
        )

        assertEquals(11000L, result.deadlineMs)
    }

    @Test
    fun cancellationPreventsAlert() {

        val result = VerificationGate.transition(
            startCancelWindow(),
            EmergencyEvent.USER_CANCEL,
            5000L
        )

        assertEquals(
            EmergencyState.MONITORING,
            result.state
        )

        assertNull(result.deadlineMs)
    }

    @Test
    fun cancelWindowCannotExpireEarly() {

        val result = VerificationGate.transition(
            startCancelWindow(),
            EmergencyEvent.DEADLINE_REACHED,
            10999L
        )

        assertEquals(
            EmergencyState.CANCEL_WINDOW,
            result.state
        )
    }

    @Test
    fun expiredCancelWindowTriggersAlert() {

        val result = VerificationGate.transition(
            startCancelWindow(),
            EmergencyEvent.DEADLINE_REACHED,
            11000L
        )

        assertEquals(
            EmergencyState.ALERTING,
            result.state
        )
    }

    @Test
    fun repeatedEvidenceDoesNotExtendDeadline() {

        val original = startCheckIn()

        val result = VerificationGate.transition(
            original,
            EmergencyEvent.CHECK_IN_REQUIRED,
            15000L
        )

        assertEquals(original, result)
    }

    @Test
    fun customCheckInDurationIsRespected() {

        val config = VerificationConfig(
            checkInDurationMs = 60000L
        )

        val result = VerificationGate.transition(
            initial,
            EmergencyEvent.CHECK_IN_REQUIRED,
            start,
            config
        )

        assertEquals(61000L, result.deadlineMs)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTimeMovingBackwards() {

        VerificationGate.transition(
            startCheckIn(),
            EmergencyEvent.USER_OK,
            999L
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidCountdown() {

        VerificationConfig(
            checkInDurationMs = 0L
        )
    }
}
