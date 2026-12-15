package com.soswitch.responder.push

// part VIII.5 says a high priority push must always produce a visible notification, and
// every push the backend sends is high priority, so every message maps to one here,
// including one the app cannot read
data class NotificationSpec(
    val channel: String,
    // one id per incident so an update replaces the alert instead of stacking another
    val notificationId: Int,
    val title: String,
    val body: String,
    // the alarm category lets do not disturb settings allow alerts through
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
        // a delivery test has to look like a real alert to test the real path
        is PushMessage.DeliveryTest ->
            NotificationSpec(CHANNEL_ALERTS, idFor("e3:${m.trialId}"), m.title, m.body, isAlert = true)
        // an unreadable push might be an alert from a newer backend so it uses the alert channel
        is PushMessage.Unreadable ->
            NotificationSpec(CHANNEL_ALERTS, idFor("unreadable"), m.title, m.body, isAlert = true)
    }

    // String.hashCode is specified, so this stays the same across process restarts
    fun idFor(key: String): Int = key.hashCode() and 0x7fffffff
}
