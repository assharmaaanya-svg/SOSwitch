package com.soswitch.responder.push

/**
 * What notification a push must produce. Pure, so it is tested on the laptop.
 *
 * Architecture VIII.5: a high-priority FCM message must ALWAYS produce a visible
 * notification. Every push the backend sends is high priority, so every message,
 * including an unreadable one, maps to a notification here; there is no "ignore".
 */
data class NotificationSpec(
    val channel: String,
    /** Stable per incident, so an update replaces the alert instead of stacking. */
    val notificationId: Int,
    val title: String,
    val body: String,
    /** Alerts use the alarm category so Do Not Disturb settings can let them through. */
    val isAlert: Boolean,
)

object NotificationPlan {
    const val CHANNEL_ALERTS = "emergency_alerts"
    const val CHANNEL_UPDATES = "updates"

    fun forMessage(m: PushMessage): NotificationSpec = when (m) {
        is PushMessage.IncidentAlert ->
            NotificationSpec(CHANNEL_ALERTS, idFor("incident:${m.incidentId}"), m.title, m.body, isAlert = true)
        is PushMessage.IncidentUpdate ->
            NotificationSpec(CHANNEL_UPDATES, idFor("incident:${m.incidentId}"), m.title, m.body, isAlert = false)
        is PushMessage.Info ->
            NotificationSpec(CHANNEL_UPDATES, idFor("${m.kind}:${m.householdId}:${m.incidentId}"), m.title, m.body, isAlert = false)
        // A delivery test must look like the real thing to be a valid test of it.
        is PushMessage.DeliveryTest ->
            NotificationSpec(CHANNEL_ALERTS, idFor("e3:${m.trialId}"), m.title, m.body, isAlert = true)
        // Shown on the alert channel: if it was an alert, it must not be missed.
        is PushMessage.Unreadable ->
            NotificationSpec(CHANNEL_ALERTS, idFor("unreadable"), m.title, m.body, isAlert = true)
    }

    /** Non-negative and stable across process restarts (String.hashCode is specified). */
    fun idFor(key: String): Int = key.hashCode() and 0x7fffffff
}
