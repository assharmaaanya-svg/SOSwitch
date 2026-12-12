
package com.soswitch.app

import com.soswitch.app.detection.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionControllerTest {

    private val tolerance = 0.000001

    private fun simulateFall(): DetectionController {

        val controller = DetectionController()

        controller.addEvidence(
            Evidence(
                "imu_impact",
                EvidenceGroup.IMPACT,
                0L,
                2.0
            ), 0L
        )

        controller.addEvidence(
            Evidence(
                "impact_sound",
                EvidenceGroup.IMPACT,
                0L,
                1.5
            ), 0L
        )

        controller.addEvidence(
            Evidence(
                "stillness",
                EvidenceGroup.IMMOBILITY,
                45000L,
                1.2
            ), 45000L
        )

        controller.addEvidence(
            Evidence(
                "no_phone_use",
                EvidenceGroup.IMMOBILITY,
                45000L,
                0.2
            ), 45000L
        )

        return controller
    }

    @Test
    fun initialStateIsMonitoring() {

        val controller = DetectionController()
        val result = controller.evaluate(0L)

        assertEquals(
            EmergencyState.MONITORING,
            result.emergency.state
        )

        assertEquals(
            0.0, result.evidenceScore, tolerance
        )
    }

    @Test
    fun fallScenarioInitiatesCheckIn() {

        val controller = simulateFall()
        val result = controller.evaluate(45000L)

        assertEquals(
            2.9438587328,
            result.evidenceScore,
            tolerance
        )

        assertEquals(
            EmergencyState.CHECK_IN,
            result.emergency.state
        )
    }

    @Test
    fun successfulResponsePreventsAlert() {

        val controller = simulateFall()

        val result = controller.handleEvent(
            EmergencyEvent.USER_OK,
            50000L
        )

        assertEquals(
            EmergencyState.MONITORING,
            result.emergency.state
        )

        assertEquals(0, result.activeEvidenceCount)

        assertEquals(
            0.0, result.evidenceScore, tolerance
        )
    }

    @Test
    fun unansweredCheckInRequestsAlert() {

        val controller = simulateFall()

        val result = controller.evaluate(75000L)

        assertEquals(
            EmergencyState.ALERTING,
            result.emergency.state
        )
    }

    @Test
    fun checkInCannotExpireEarly() {

        val controller = simulateFall()

        val result = controller.evaluate(74999L)

        assertEquals(
            EmergencyState.CHECK_IN,
            result.emergency.state
        )
    }

    @Test
    fun droppedPhoneDoesNotTriggerCheckIn() {

        val controller = DetectionController()

        controller.addEvidence(
            Evidence(
                "imu_impact",
                EvidenceGroup.IMPACT,
                0L,
                2.0
            ), 0L
        )

        val result = controller.addEvidence(
            Evidence(
                "phone_unlock",
                EvidenceGroup.RESPONSE,
                4000L,
                -3.0
            ), 4000L
        )

        assertTrue(result.evidenceScore < 0.0)

        assertEquals(
            EmergencyState.MONITORING,
            result.emergency.state
        )
    }

    @Test
    fun explicitHelpUsesCancelWindow() {

        val controller = DetectionController()

        val result = controller.handleEvent(
            EmergencyEvent.EXPLICIT_HELP,
            1000L
        )

        assertEquals(
            EmergencyState.CANCEL_WINDOW,
            result.emergency.state
        )
    }

    @Test
    fun explicitHelpEventuallyRequestsAlert() {

        val controller = DetectionController()

        controller.handleEvent(
            EmergencyEvent.EXPLICIT_HELP,
            1000L
        )

        val result = controller.evaluate(11000L)

        assertEquals(
            EmergencyState.ALERTING,
            result.emergency.state
        )
    }

    @Test
    fun cancelledHelpRequestDoesNotAlert() {

        val controller = DetectionController()

        controller.handleEvent(
            EmergencyEvent.EXPLICIT_HELP,
            1000L
        )

        controller.handleEvent(
            EmergencyEvent.USER_CANCEL,
            5000L
        )

        val result = controller.evaluate(20000L)

        assertEquals(
            EmergencyState.MONITORING,
            result.emergency.state
        )
    }

    @Test
    fun expiredEvidenceIsRemoved() {

        val controller = DetectionController()

        controller.addEvidence(
            Evidence(
                "imu_impact",
                EvidenceGroup.IMPACT,
                0L,
                2.0
            ), 0L
        )

        val result = controller.evaluate(600000L)

        assertEquals(0, result.activeEvidenceCount)

        assertEquals(
            0.0, result.evidenceScore, tolerance
        )
    }

    @Test
    fun repeatedEvidenceDoesNotAccumulate() {

        val controller = DetectionController()

        repeat(100) { index ->

            val time = index * 1000L

            controller.addEvidence(
                Evidence(
                    "imu_impact",
                    EvidenceGroup.IMPACT,
                    time,
                    1.0
                ), time
            )
        }

        val result = controller.evaluate(99000L)

        assertEquals(1, result.activeEvidenceCount)

        assertEquals(
            1.0, result.evidenceScore, tolerance
        )
    }

    @Test
    fun olderEvidenceCannotReplaceNewerEvidence() {

        val controller = DetectionController()

        controller.addEvidence(
            Evidence(
                "imu_impact",
                EvidenceGroup.IMPACT,
                1000L,
                1.0
            ), 1000L
        )

        val result = controller.addEvidence(
            Evidence(
                "imu_impact",
                EvidenceGroup.IMPACT,
                500L,
                2.0
            ), 1000L
        )

        assertEquals(
            1.0, result.evidenceScore, tolerance
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTimeMovingBackwards() {

        val controller = DetectionController()

        controller.evaluate(1000L)
        controller.evaluate(500L)
    }
}
