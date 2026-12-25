package com.soswitch.app.incident

// durable storage for the verification state, the incident counter and the upload outbox.
// commit writes the state and an optional outbox entry together, so a crash can never leave an
// alert with no upload queued or an upload for a state that was never saved
interface IncidentStore {
    fun load(): StoredEmergency
    fun commit(state: PersistedEmergency, enqueue: OutboxEntry? = null)
    fun nextLocalSeq(): Long

    // a separate counter from localSeq so heartbeats never use up incident numbers
    fun nextHeartbeatSeq(): Long
    fun outbox(): List<OutboxEntry>
    fun updateOutbox(entry: OutboxEntry)
}

// for tests. a new coordinator built over the same instance behaves like the app after its
// process was killed, and a write can be made to fail
class InMemoryIncidentStore : IncidentStore {
    private var stored: StoredEmergency = StoredEmergency.Empty
    private var seq = 0L
    private val entries = linkedMapOf<Pair<Long, OutboxKind>, OutboxEntry>()
    var failNextCommit = false

    override fun load() = stored

    override fun commit(state: PersistedEmergency, enqueue: OutboxEntry?) {
        if (failNextCommit) {
            failNextCommit = false
            throw IllegalStateException("simulated storage failure")
        }
        stored = StoredEmergency.Valid(state)
        if (enqueue != null) entries.putIfAbsent(enqueue.localSeq to enqueue.kind, enqueue)
    }

    override fun nextLocalSeq(): Long = ++seq

    private var heartbeatSeq = 0L

    override fun nextHeartbeatSeq(): Long = ++heartbeatSeq

    override fun outbox() = entries.values.sortedWith(compareBy({ it.localSeq }, { it.kind.ordinal }))

    override fun updateOutbox(entry: OutboxEntry) {
        entries[entry.localSeq to entry.kind] = entry
    }

    fun corrupt(raw: String, why: String) {
        stored = StoredEmergency.Corrupt(raw, why)
    }
}
