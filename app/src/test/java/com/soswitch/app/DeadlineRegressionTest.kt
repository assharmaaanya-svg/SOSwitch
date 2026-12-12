
package com.soswitch.app

import com.soswitch.app.detection.*
import org.junit.Assert.assertEquals
import org.junit.Test

class DeadlineRegressionTest {

    private val initial = EmergencySnapshot()

    private fun checkIn(): EmergencySnapshot {
        return VerificationGate.transition(
            initial,
            EmergencyEvent.CHECK_IN_REQUIRED,
            1000L
        )
    }

    private fun cancelWindow(): EmergencySnapshot {
        return VerificationGate.transition(
            initial,
            EmergencyEvent.EXPLICIT_HELP,
            1000L
        )
    }

    @Test
    fun okOneMillisecondBeforeDeadlineIsAccepted() {

        val result = VerificationGate.transition(
            checkIn(),
            EmergencyEvent.USER_OK,
            30999L
        )

        assertEquals(
            EmergencyState.MONITORING,
            result.state
        )
    }

    @Test
    fun okAtExactDeadlineDoesNotBypassTimeout() {

        val result = VerificationGate.transition(
            checkIn(),
            EmergencyEvent.USER_OK,
            31000L
        )

        assertEquals(
            EmergencyState.ALERTING,
            result.state
        )
    }

    @Test
    fun lateOkDoesNotBypassTimeout() {

        val result = VerificationGate.transition(
            checkIn(),
            EmergencyEvent.USER_OK,
            32000L
        )

        assertEquals(
            EmergencyState.ALERTING,
            result.state
        )
    }

    @Test
    fun cancellationBeforeDeadlineIsAccepted() {

        val result = VerificationGate.transition(
            cancelWindow(),
            EmergencyEvent.USER_CANCEL,
            10999L
        )

        assertEquals(
            EmergencyState.MONITORING,
            result.state
        )
    }

    @Test
    fun cancellationAtExactDeadlineDoesNotBypassTimeout() {

        val result = VerificationGate.transition(
            cancelWindow(),
            EmergencyEvent.USER_CANCEL,
            11000L
        )

        assertEquals(
            EmergencyState.ALERTING,
            result.state
        )
    }

    @Test
    fun lateCancellationDoesNotBypassTimeout() {

        val result = VerificationGate.transition(
            cancelWindow(),
            EmergencyEvent.USER_CANCEL,
            12000L
        )

        assertEquals(
            EmergencyState.ALERTING,
            result.state
        )
    }

    @Test
    fun simultaneousOkAndTimeoutHaveConsistentOutcome() {

        val snapshot = checkIn()

        val okFirst = VerificationGate.transition(
            snapshot,
            EmergencyEvent.USER_OK,
            31000L
        )

        val timeoutFirst = VerificationGate.transition(
            snapshot,
            EmergencyEvent.DEADLINE_REACHED,
            31000L
        )

        val resultA = VerificationGate.transition(
            okFirst,
            EmergencyEvent.DEADLINE_REACHED,
            31000L
        )

        val resultB = VerificationGate.transition(
            timeoutFirst,
            EmergencyEvent.USER_OK,
            31000L
        )

        assertEquals(resultA, resultB)

        assertEquals(
            EmergencyState.ALERTING,
            resultA.state
        )
    }

    @Test
    fun simultaneousCancellationAndTimeoutAreConsistent() {

        val snapshot = cancelWindow()

        val cancelFirst = VerificationGate.transition(
            snapshot,
            EmergencyEvent.USER_CANCEL,
            11000L
        )

        val timeoutFirst = VerificationGate.transition(
            snapshot,
            EmergencyEvent.DEADLINE_REACHED,
            11000L
        )

        val resultA = VerificationGate.transition(
            cancelFirst,
            EmergencyEvent.DEADLINE_REACHED,
            11000L
        )

        val resultB = VerificationGate.transition(
            timeoutFirst,
            EmergencyEvent.USER_CANCEL,
            11000L
        )

        assertEquals(resultA, resultB)

        assertEquals(
            EmergencyState.ALERTING,
            resultA.state
        )
    }

    @Test
    fun repeatedEvidenceCannotBypassExpiredDeadline() {

        val result = VerificationGate.transition(
            checkIn(),
            EmergencyEvent.CHECK_IN_REQUIRED,
            32000L
        )

        assertEquals(
            EmergencyState.ALERTING,
            result.state
        )
    }

    @Test
    fun controllerEnforcesDeadlinePrecedence() {

        val controller = DetectionController()

        controller.handleEvent(
            EmergencyEvent.CHECK_IN_REQUIRED,
            1000L
        )

        val result = controller.handleEvent(
            EmergencyEvent.USER_OK,
            31000L
        )

        assertEquals(
            EmergencyState.ALERTING,
            result.emergency.state
        )
    }
}
