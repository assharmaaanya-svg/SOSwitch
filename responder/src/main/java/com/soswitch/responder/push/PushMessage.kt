package com.soswitch.responder.push

/**
 * A push from the SOSwitch backend, schema "push/1" (backend/functions/src/notify.ts and
 * services/e3.ts). Every field arrives as a string, because FCM data messages carry only
 * strings.
 *
 * Parsing is strict: an unknown kind, a missing field or a malformed number gives
 * [Unreadable], never a guessed alert. An unreadable message is still shown to the user
 * (see [NotificationPlan]), because a high-priority push the app cannot read may still be
 * an emergency sent by a newer backend.
 */
sealed class PushMessage {
    abstract val householdId: String
    abstract val title: String
    abstract val body: String
    /** Server time of dispatch. Metadata only: never subtracted from a phone clock. */
    abstract val sentAtMs: Long

    data class IncidentAlert(
        override val householdId: String, val incidentId: String, val reason: String,
        override val title: String, override val body: String, override val sentAtMs: Long,
    ) : PushMessage()

    data class IncidentUpdate(
        override val householdId: String, val incidentId: String,
        override val title: String, override val body: String, override val sentAtMs: Long,
    ) : PushMessage()

    /** Coverage, circle changes and help-status messages: informational, never alerts. */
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
            return when (kind) {
                "incident_alert" -> IncidentAlert(hid, iid ?: return Unreadable("alert without iid"),
                    data["reason"] ?: "opened", title, body, sent)
                "incident_update" -> IncidentUpdate(hid, iid ?: return Unreadable("update without iid"), title, body, sent)
                "help_status", "circle_changed", "coverage" -> Info(kind, hid, iid, title, body, sent)
                "e3_trial" -> DeliveryTest(hid, data["trialId"]?.takeIf { ID.matches(it) } ?: return Unreadable("bad trialId"),
                    title, body, sent)
                else -> Unreadable("unknown kind $kind")
            }
        }
    }
}
