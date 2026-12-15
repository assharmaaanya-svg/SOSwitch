package com.soswitch.app.incident

import java.util.Base64

// signs with the device key. on the phone the key lives in the android keystore, and tests use
// an ordinary software key of the same kind
fun interface DeviceSigner {
    fun sign(bytes: ByteArray): ByteArray
}

sealed class TransportResult {
    // the backend has the report or the resolution. a report names the incident it landed in,
    // which differs from this phone's own key when the backend merged it into another report
    data class Accepted(val incidentId: String?) : TransportResult()

    // worth trying again later: no network, a timeout, a server error, or no answer at all
    data class Retry(val why: String) : TransportResult()

    // the backend said no for a reason a retry cannot change, such as a malformed report
    data class Refused(val why: String) : TransportResult()
}

interface IncidentTransport {
    fun sendReport(payloadBase64: String, sigBase64: String): TransportResult
    fun resolve(householdId: String, incidentId: String, outcome: String): TransportResult
}

data class DrainResult(val sent: Int, val waiting: Int, val refused: List<OutboxEntry>) {
    val needsRetry: Boolean get() = waiting > 0
}

// sends whatever the outbox holds, oldest first. it never deletes an entry. a successful upload
// whose reply was lost is simply sent again, and the backend answers with the same incident
// because it keys reports on the device id and localSeq
class IncidentUploader(
    private val store: IncidentStore,
    private val transport: IncidentTransport,
    private val signer: DeviceSigner,
    private val identity: () -> DeviceIdentity?,
    private val clock: DeviceClock,
    private val engineVersion: String,
    private val demoMode: Boolean,
    // called when the backend accepts a report. the service passes the coordinator here, on its
    // own event loop. the background worker passes nothing and leaves the incident id in the
    // outbox, where the coordinator reads it later, so two threads never change the same state
    private val onAccepted: (localSeq: Long, incidentId: String) -> Unit,
) {
    fun drain(): DrainResult {
        var sent = 0
        var waiting = 0
        val refused = mutableListOf<OutboxEntry>()
        for (e in store.outbox()) {
            if (e.status != OutboxStatus.PENDING) {
                if (e.status == OutboxStatus.REFUSED) refused += e
                continue
            }
            val who = identity()
            if (who == null) {
                // not registered with a household yet, so there is nowhere to send it. it stays
                // queued rather than being dropped
                waiting++
                continue
            }
            val result = when (e.kind) {
                OutboxKind.REPORT -> sendReport(e, who)
                OutboxKind.RESOLVE -> {
                    val iid = e.incidentId ?: reportIncidentId(e.localSeq)
                    if (iid == null && reportRefused(e.localSeq)) {
                        // the report never reached the backend and never will, so there is no
                        // incident to close. waiting on it would keep the worker retrying forever
                        val r = e.copy(status = OutboxStatus.REFUSED, lastError = "its report was refused")
                        store.updateOutbox(r)
                        refused += r
                        continue
                    }
                    if (iid == null) {
                        // the report has not reached the backend, so there is nothing to close yet
                        waiting++
                        continue
                    }
                    transport.resolve(who.householdId, iid, e.resolution!!)
                }
            }
            when (result) {
                is TransportResult.Accepted -> {
                    val iid = result.incidentId ?: e.incidentId
                    store.updateOutbox(e.copy(status = OutboxStatus.DONE, attempts = e.attempts + 1,
                        lastError = null, incidentId = iid))
                    if (e.kind == OutboxKind.REPORT && iid != null) onAccepted(e.localSeq, iid)
                    sent++
                }
                is TransportResult.Retry -> {
                    store.updateOutbox(e.copy(attempts = e.attempts + 1, lastError = result.why))
                    waiting++
                }
                is TransportResult.Refused -> {
                    val r = e.copy(status = OutboxStatus.REFUSED, attempts = e.attempts + 1, lastError = result.why)
                    store.updateOutbox(r)
                    refused += r
                }
            }
        }
        return DrainResult(sent, waiting, refused)
    }

    private fun reportRefused(localSeq: Long): Boolean =
        store.outbox().any { it.localSeq == localSeq && it.kind == OutboxKind.REPORT && it.status == OutboxStatus.REFUSED }

    private fun reportIncidentId(localSeq: Long): String? =
        store.outbox().firstOrNull { it.localSeq == localSeq && it.kind == OutboxKind.REPORT && it.status == OutboxStatus.DONE }
            ?.incidentId

    private fun sendReport(e: OutboxEntry, who: DeviceIdentity): TransportResult {
        val json = ReportBuilder.build(e, who, engineVersion, demoMode, clock.now()).toByteArray(Charsets.UTF_8)
        val b64 = Base64.getEncoder()
        return try {
            transport.sendReport(b64.encodeToString(json), b64.encodeToString(signer.sign(json)))
        } catch (t: Exception) {
            TransportResult.Retry(t.javaClass.simpleName)
        }
    }
}
