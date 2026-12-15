package com.soswitch.app.incident

import java.security.MessageDigest
import java.time.Instant
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

data class DeviceIdentity(val householdId: String, val deviceId: String)

// builds the incident-report/1 json the backend validates in validate.ts. it is written by hand
// because org.json is not available in local unit tests, and every field it emits is a number,
// a boolean or an identifier the backend restricts to letters, digits, underscore and hyphen
object ReportBuilder {
    const val SCHEMA = "incident-report/1"
    const val MAX_EVIDENCE = 20
    const val MAX_AGE_SEC = 3600.0
    const val MAX_ABS_LLR = 50.0
    private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")

    // the same id the backend derives, so the phone can name an incident before it is uploaded
    fun incidentKey(deviceId: String, localSeq: Long): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$deviceId:$localSeq".toByteArray())
        return "i_" + digest.joinToString("") { "%02x".format(it) }.substring(0, 40)
    }

    // evidence age is measured at upload. a report delayed for over an hour would otherwise be
    // refused for good, which is worse than an age that says at least an hour
    fun ageAtUpload(e: EvidenceSummary, entry: OutboxEntry, now: DeviceTime): Double {
        val since = if (now.sameBootAs(entry.detectedElapsedMs, entry.bootCount)) {
            (now.elapsedMs - entry.detectedElapsedMs) / 1000.0
        } else {
            max(0L, now.wallMs - entry.detectedWallMs) / 1000.0
        }
        return min(MAX_AGE_SEC, max(0.0, e.ageAtCaptureSec + since))
    }

    fun build(entry: OutboxEntry, who: DeviceIdentity, engineVersion: String, demoMode: Boolean, now: DeviceTime): String {
        require(entry.kind == OutboxKind.REPORT && entry.gateOutcome != null)
        require(ID.matches(who.householdId) && ID.matches(who.deviceId))
        val ev = entry.evidence.filter { ID.matches(it.type) }.take(MAX_EVIDENCE).joinToString(",") {
            val llr = it.llr.coerceIn(-MAX_ABS_LLR, MAX_ABS_LLR)
            // the logistic of the llr with an even prior. it is not a calibrated probability and
            // the backend keeps it only for later analysis
            val score = 1.0 / (1.0 + exp(-llr))
            "{\"type\":\"${it.type}\",\"group\":\"${it.group}\",\"score\":${num(score)}," +
                "\"llr\":${num(llr)},\"ageSec\":${num(ageAtUpload(it, entry, now))}}"
        }
        return "{\"schema\":\"$SCHEMA\",\"householdId\":\"${who.householdId}\",\"deviceId\":\"${who.deviceId}\"," +
            "\"localSeq\":${entry.localSeq},\"trigger\":\"${entry.trigger.wire}\"," +
            "\"gateOutcome\":\"${entry.gateOutcome.wire}\"," +
            "\"detectedAtDevice\":\"${Instant.ofEpochMilli(entry.detectedWallMs)}\"," +
            "\"evidence\":[$ev],\"engineVersion\":\"${safe(engineVersion)}\",\"modelVersions\":{}," +
            "\"demoMode\":$demoMode}"
    }

    // three decimals is far finer than any of these values means, and it keeps the output free
    // of exponents and locale separators
    private fun num(v: Double): String {
        require(v.isFinite())
        val scaled = (v * 1000).roundToLong()
        val sign = if (scaled < 0) "-" else ""
        val a = kotlin.math.abs(scaled)
        return "$sign${a / 1000}.${(a % 1000).toString().padStart(3, '0')}"
    }

    private fun safe(s: String) = s.filter { it.isLetterOrDigit() || it in "._-+" }.take(40)
}
