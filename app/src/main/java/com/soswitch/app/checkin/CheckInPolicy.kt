package com.soswitch.app.checkin

import com.soswitch.app.detection.ResponseTimeCalibration
import com.soswitch.app.detection.VerificationConfig

// one response time drill. null means the person did not answer within the drill, which is a
// different thing from a slow answer and is never turned into a number
data class ResponseDrill(val responseSeconds: Double?)

enum class DurationSource {
    // fewer usable drills than the calculator needs, so the architecture's default applies
    DEFAULT,

    // max(30 s, 1.5 x P95) of the person's own drill times, from ResponseTimeCalibration
    PERSONALISED
}

data class CheckInDuration(
    val checkInMs: Long,
    val source: DurationSource,
    val trialsUsed: Int,
    val nonResponses: Int,
    val rejected: Int
)

// turns drill history into the check-in duration. the calculation itself is the existing
// ResponseTimeCalibration and is not changed here
//
// three choices are made here and are provisional until user research settles them. a drill
// with no answer is left out of the percentile and counted, because there is no time to put
// in it; leaving it out can only make the personal window shorter than it would otherwise be,
// but the calculator's 30 s floor means personalisation never makes the window shorter than
// the default. a time that is negative, NaN or infinite is a recording fault and is rejected
// and counted. and there is no ceiling, so one very slow drill lengthens the window and with it
// the delay before an alert; whether to cap that is a decision for Aanya, not a default
object CheckInPolicy {

    fun duration(drills: List<ResponseDrill>, defaultMs: Long = VerificationConfig().checkInDurationMs): CheckInDuration {
        val nonResponses = drills.count { it.responseSeconds == null }
        val times = drills.mapNotNull { it.responseSeconds }
        val usable = times.filter { it.isFinite() && it >= 0.0 }
        val rejected = times.size - usable.size
        return if (usable.size < ResponseTimeCalibration.MINIMUM_TRIALS) {
            CheckInDuration(defaultMs, DurationSource.DEFAULT, usable.size, nonResponses, rejected)
        } else {
            CheckInDuration(
                ResponseTimeCalibration.calculateCheckInDuration(usable),
                DurationSource.PERSONALISED, usable.size, nonResponses, rejected
            )
        }
    }

    // the controller and the incident coordinator each hold a VerificationConfig, and both must
    // get this same one: the controller sets the deadline and the coordinator uses the duration
    // again when it reopens a check-in after a reboot or unreadable state
    //
    // a new config only applies to check-ins that start after it is built. an open check-in keeps
    // the deadline it was given, so a drill finishing during a check-in never moves it
    fun verificationConfig(
        drills: List<ResponseDrill>,
        base: VerificationConfig = VerificationConfig()
    ): VerificationConfig =
        base.copy(checkInDurationMs = duration(drills, base.checkInDurationMs).checkInMs)
}
