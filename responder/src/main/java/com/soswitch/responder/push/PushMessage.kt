package com.soswitch.responder.push

// a push in the push/1 format from notify.ts and e3.ts. fcm data messages carry only
// strings, and parsing is strict so an unknown kind or a bad field gives Unreadable and never
// a guessed alert
sealed class PushMessage {
    abstract val householdId: String
    abstract val title: String
    abstract val body: String
    // server dispatch time, kept as metadata and never subtracted from a phone clock
    abstract val sentAtMs: Long

    // messageId is the same on every resend of one alert within one round, and null from a
    // backend that predates it
    data class IncidentAlert(
        override val householdId: String, val incidentId: String, val reason: String,
        override val title: String, override val body: String, override val sentAtMs: Long,
        val messageId: String? = null,
    ) : PushMessage()

    data class IncidentUpdate(
        override val householdId: String, val incidentId: String,
        override val title: String, override val body: String, override val sentAtMs: Long,
    ) : PushMessage()

    // coverage, circle changes and help status, which are informational and never alerts
    data class Info(
        val kind: String, override val householdId: String, val incidentId: String?,
        override val title: String, override val body: String, override val sentAtMs: Long,
    ) : PushMessage()

    data class DeliveryTest(
        override val householdId: String, val trialId: String,
        override val title: String, override val body: String, override val sentAtMs: Long,
    ) : PushMessage()

    data class Unreadable(val why: String) : PushMessage() {
        override val householdId = ""
        override val title = "SOSwitch"
        override val body = "SOSwitch received a message it could not read. Please open the app or check with your circle."
        override val sentAtMs = 0L
    }

    companion object {
        const val SCHEMA = "push/1"
        private val ID = Regex("^[A-Za-z0-9_-]{1,128}$")
        private const val MAX_TEXT = 300

        fun parse(data: Map<String, String>): PushMessage {
            if (data["schema"] != SCHEMA) return Unreadable("schema ${data["schema"]}")
            val kind = data["kind"] ?: return Unreadable("no kind")
            val hid = data["hid"]?.takeIf { ID.matches(it) } ?: return Unreadable("bad hid")
            val title = data["title"]?.takeIf { it.isNotBlank() && it.length <= MAX_TEXT } ?: return Unreadable("bad title")
            val body = data["body"]?.takeIf { it.isNotBlank() && it.length <= MAX_TEXT } ?: return Unreadable("bad body")
            val sent = data["sentAtMs"]?.toLongOrNull()?.takeIf { it >= 0 } ?: return Unreadable("bad sentAtMs")
            val iid = data["iid"]
            if (iid != null && !ID.matches(iid)) return Unreadable("bad iid")
            val mid = data["mid"]
            if (mid != null && !ID.matches(mid)) return Unreadable("bad mid")
            return when (kind) {
                "incident_alert" -> IncidentAlert(hid, iid ?: return Unreadable("alert without iid"),
                    data["reason"] ?: "opened", title, body, sent, mid)
                "incident_update" -> IncidentUpdate(hid, iid ?: return Unreadable("update without iid"), title, body, sent)
                "help_status", "circle_changed", "coverage" -> Info(kind, hid, iid, title, body, sent)
                "e3_trial" -> DeliveryTest(hid, data["trialId"]?.takeIf { ID.matches(it) } ?: return Unreadable("bad trialId"),
                    title, body, sent)
                else -> Unreadable("unknown kind $kind")
            }
        }
    }
}
