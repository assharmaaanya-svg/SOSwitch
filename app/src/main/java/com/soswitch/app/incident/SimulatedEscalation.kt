package com.soswitch.app.incident

import java.util.Base64

// a synthetic member of the circle, for demonstrations and tests only. names are generated as
// "Test contact" labels so nothing here can be taken for a real person
data class SimulatedContact(val label: String, val tier: Int, val phoneReachable: Boolean = true)

data class SimulatedNotice(val atMs: Long, val contact: String, val tier: Int, val text: String)

data class SimulatedEscalationConfig(
    // the same illustrative values as DEFAULT_CONFIG in backend/functions/src/config.ts, so a
    // demonstration shows the timing the real backend would use
    val tDeliverMs: Long = 30_000,
    val tAckMs: Long = 90_000,
    val tAllMs: Long = 180_000
)

// an in process stand in for the backend's escalation, used by demo mode and by tests to run the
// whole loop on one phone with no network: report, tier one, tier two when nobody's phone has
// confirmed delivery or nobody has claimed, everyone at the last stage, claim and resolution.
// the TypeScript backend stays the authority; this copies its stages without its storage,
// authentication or push, and it never sends anything anywhere. every notice says [TEST]
//
// the signature is not checked here because there is no key registry; the real backend checks it
class SimulatedEscalation(
    private val contacts: List<SimulatedContact>,
    private val nowMs: () -> Long,
    private val config: SimulatedEscalationConfig = SimulatedEscalationConfig()
) : IncidentTransport {

    init {
        require(contacts.isNotEmpty()) { "a circle needs at least one test contact" }
        require(contacts.all { it.tier in 1..3 }) { "tiers are 1 to 3" }
        require(contacts.all { it.label.startsWith("Test contact") }) { "simulated contacts must be labelled as tests" }
    }

    private class Incident(val id: String, val openedAtMs: Long) {
        var state = "alerting"
        var tier = 1
        var timelineSeq = 1L
        var claimedBy: String? = null
        var tier1Delivered = false
        val stagesDone = mutableSetOf<String>()
    }

    private val keys = mutableMapOf<String, String>()
    private val incidents = linkedMapOf<String, Incident>()

    val notices = mutableListOf<SimulatedNotice>()
    val timeline = mutableListOf<String>()

    override fun sendReport(payloadBase64: String, sigBase64: String): TransportResult {
        val json = try {
            String(Base64.getDecoder().decode(payloadBase64))
        } catch (e: IllegalArgumentException) {
            return TransportResult.Refused("invalid-argument")
        }
        val did = Regex("\"deviceId\":\"([^\"]+)\"").find(json)?.groupValues?.get(1)
        val seq = Regex("\"localSeq\":(\\d+)").find(json)?.groupValues?.get(1)?.toLongOrNull()
        if (did == null || seq == null) return TransportResult.Refused("invalid-argument")
        val key = ReportBuilder.incidentKey(did, seq)
        keys[key]?.let { return TransportResult.Accepted(it) }
        val open = incidents.values.firstOrNull { it.state != "resolved" }
        if (open != null) {
            keys[key] = open.id
            timeline += "${nowMs()} merged $key into ${open.id}"
            return TransportResult.Accepted(open.id)
        }
        val inc = Incident(key, nowMs())
        incidents[key] = inc
        keys[key] = key
        timeline += "${nowMs()} opened ${inc.id}"
        notify(inc, 1)
        return TransportResult.Accepted(inc.id)
    }

    override fun resolve(householdId: String, incidentId: String, outcome: String): TransportResult {
        val inc = incidents[incidentId] ?: return TransportResult.Refused("not-found")
        if (inc.state != "resolved") {
            inc.state = "resolved"
            inc.timelineSeq++
            timeline += "${nowMs()} resolved ${inc.id} $outcome"
        }
        return TransportResult.Accepted(incidentId)
    }

    // runs every escalation stage that has fallen due, in order, as the backend's scheduled
    // tasks would. a claimed or resolved incident does not escalate
    fun advance() {
        val now = nowMs()
        for (inc in incidents.values) {
            if (inc.state != "alerting") continue
            val elapsed = now - inc.openedAtMs
            if (elapsed >= config.tDeliverMs && "deliver" !in inc.stagesDone) {
                inc.stagesDone += "deliver"
                if (!inc.tier1Delivered) escalate(inc, 2, "deliver")
            }
            if (elapsed >= config.tAckMs && "ack" !in inc.stagesDone) {
                inc.stagesDone += "ack"
                escalate(inc, 2, "ack")
            }
            if (elapsed >= config.tAllMs && "all" !in inc.stagesDone) {
                inc.stagesDone += "all"
                escalate(inc, 3, "all")
            }
        }
    }

    // a test contact says they are going. only a contact who was actually notified can claim,
    // and only the first claim wins, as the backend's transaction makes it
    fun claim(incidentId: String, contact: String): Boolean {
        val inc = incidents[incidentId] ?: return false
        if (inc.state != "alerting") return false
        if (notices.none { it.contact == contact }) return false
        inc.state = "claimed"
        inc.claimedBy = contact
        inc.timelineSeq++
        timeline += "${nowMs()} claimed by $contact"
        return true
    }

    fun remote(incidentId: String): RemoteIncident? =
        incidents[incidentId]?.let { RemoteIncident(it.id, it.state, it.timelineSeq) }

    fun tierOf(incidentId: String): Int? = incidents[incidentId]?.tier

    private fun escalate(inc: Incident, target: Int, stage: String) {
        if (target <= inc.tier) return
        timeline += "${nowMs()} $stage escalates ${inc.id} from tier ${inc.tier} to $target"
        for (t in inc.tier + 1..target) notify(inc, t)
        inc.tier = target
        inc.timelineSeq++
    }

    private fun notify(inc: Incident, tier: Int) {
        for (c in contacts.filter { it.tier == tier }) {
            notices += SimulatedNotice(nowMs(), c.label, tier, "[TEST] SOSwitch demonstration alert, not a real emergency")
            if (tier == 1 && c.phoneReachable) inc.tier1Delivered = true
        }
    }
}
