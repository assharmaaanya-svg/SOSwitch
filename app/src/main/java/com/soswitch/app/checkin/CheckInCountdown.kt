package com.soswitch.app.checkin

import com.soswitch.app.detection.EmergencyEvent
import com.soswitch.app.detection.EmergencySnapshot
import com.soswitch.app.detection.EmergencyState

// what a check-in screen, notification or spoken prompt needs to know at one moment, worked
// out from the saved snapshot and the current elapsed time. it holds no state and changes
// nothing, so any number of views can ask and none of them can move a deadline. the screen
// itself waits for Aanya's sketch
data class CountdownView(
    val state: EmergencyState,
    // the answers the gate will accept now, in the order a person would look for them
    val actions: List<EmergencyEvent>,
    // null when there is no deadline in this state
    val remainingMs: Long?,
    val totalMs: Long?,
    // the deadline has passed but the controller has not yet processed it. the gate puts the
    // timeout first, so an answer given now arrives too late and the view must not offer it
    val expired: Boolean,
    // when the caller should look again: at the next whole second of the countdown, or at the
    // deadline itself if that comes first, so the last second is never shown as one
    val nextUpdateInMs: Long?
) {
    val secondsShown: Long? get() = remainingMs?.let { (it + 999) / 1000 }
}

object CheckInCountdown {

    fun view(snapshot: EmergencySnapshot, nowMs: Long): CountdownView {
        val deadline = snapshot.deadlineMs
        val actions = when (snapshot.state) {
            EmergencyState.CHECK_IN -> listOf(EmergencyEvent.USER_OK, EmergencyEvent.USER_HELP)
            EmergencyState.CANCEL_WINDOW -> listOf(EmergencyEvent.USER_CANCEL)
            EmergencyState.MONITORING -> listOf(EmergencyEvent.EXPLICIT_HELP)
            else -> emptyList()
        }
        if (deadline == null || (snapshot.state != EmergencyState.CHECK_IN &&
                snapshot.state != EmergencyState.CANCEL_WINDOW)) {
            return CountdownView(snapshot.state, actions, null, null, false, null)
        }
        val remaining = deadline - nowMs
        if (remaining <= 0) {
            return CountdownView(snapshot.state, emptyList(), 0, deadline - snapshot.enteredAtMs, true, 0)
        }
        val toNextSecond = remaining % 1000
        val next = if (toNextSecond == 0L) 1000L else toNextSecond
        return CountdownView(
            snapshot.state, actions, remaining, deadline - snapshot.enteredAtMs, false,
            minOf(next, remaining)
        )
    }
}
