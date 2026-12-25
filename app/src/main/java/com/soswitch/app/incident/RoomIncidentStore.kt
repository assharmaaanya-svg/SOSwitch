package com.soswitch.app.incident

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.soswitch.app.detection.EmergencyState

@Entity(tableName = "emergency")
data class EmergencyRow(
    @androidx.room.PrimaryKey val id: Int = 0,
    val state: String,
    val enteredElapsedMs: Long,
    val enteredWallMs: Long,
    val bootCount: Int?,
    val deadlineElapsedMs: Long?,
    val reason: String?,
    val trigger: String?,
    val evidence: String,
    val evidenceCapturedElapsedMs: Long?,
    val rebootReopens: Int,
    val localSeq: Long?,
    val incidentId: String?,
    val remoteSeq: Long,
)

@Entity(tableName = "outbox", primaryKeys = ["localSeq", "kind"])
data class OutboxRow(
    val localSeq: Long,
    val kind: String,
    val trigger: String,
    val gateOutcome: String?,
    val detectedWallMs: Long,
    val detectedElapsedMs: Long,
    val bootCount: Int?,
    val evidence: String,
    val resolution: String?,
    val status: String,
    val attempts: Int,
    val lastError: String?,
    val incidentId: String?,
)

@Entity(tableName = "counter")
data class CounterRow(@androidx.room.PrimaryKey val name: String, val value: Long)

@Dao
interface IncidentDao {
    @Query("SELECT * FROM emergency WHERE id = 0")
    fun emergency(): EmergencyRow?

    @Upsert
    fun putEmergency(row: EmergencyRow)

    // an alert's report is queued once. a second commit for the same entry keeps the first
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun enqueue(row: OutboxRow)

    @Upsert
    fun putOutbox(row: OutboxRow)

    @Query("SELECT * FROM outbox ORDER BY localSeq, kind ASC")
    fun outbox(): List<OutboxRow>

    @Query("SELECT value FROM counter WHERE name = :name")
    fun counter(name: String): Long?

    @Upsert
    fun putCounter(row: CounterRow)
}

@Database(entities = [EmergencyRow::class, OutboxRow::class, CounterRow::class], version = 1, exportSchema = false)
abstract class IncidentDatabase : RoomDatabase() {
    abstract fun dao(): IncidentDao

    companion object {
        @Volatile private var instance: IncidentDatabase? = null

        // the database sits in the app's databases folder, which the backup rules keep out of
        // cloud backup and device transfer (decision 0005)
        fun get(ctx: Context): IncidentDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(ctx.applicationContext, IncidentDatabase::class.java, "incidents.db")
                .build().also { instance = it }
        }
    }
}

class RoomIncidentStore(private val db: IncidentDatabase) : IncidentStore {
    private val dao = db.dao()

    override fun load(): StoredEmergency {
        val r = dao.emergency() ?: return StoredEmergency.Empty
        return try {
            StoredEmergency.Valid(PersistedEmergency(
                state = EmergencyState.valueOf(r.state), enteredElapsedMs = r.enteredElapsedMs,
                enteredWallMs = r.enteredWallMs, bootCount = r.bootCount, deadlineElapsedMs = r.deadlineElapsedMs,
                reason = r.reason, trigger = r.trigger?.let { Trigger.valueOf(it) },
                evidence = EvidenceCodec.decode(r.evidence), evidenceCapturedElapsedMs = r.evidenceCapturedElapsedMs,
                rebootReopens = r.rebootReopens, localSeq = r.localSeq, incidentId = r.incidentId, remoteSeq = r.remoteSeq,
            ))
        } catch (e: IllegalArgumentException) {
            StoredEmergency.Corrupt(r.toString(), e.message ?: "unreadable")
        }
    }

    override fun commit(state: PersistedEmergency, enqueue: OutboxEntry?) {
        db.runInTransaction {
            dao.putEmergency(EmergencyRow(
                state = state.state.name, enteredElapsedMs = state.enteredElapsedMs, enteredWallMs = state.enteredWallMs,
                bootCount = state.bootCount, deadlineElapsedMs = state.deadlineElapsedMs, reason = state.reason,
                trigger = state.trigger?.name, evidence = EvidenceCodec.encode(state.evidence),
                evidenceCapturedElapsedMs = state.evidenceCapturedElapsedMs, rebootReopens = state.rebootReopens,
                localSeq = state.localSeq, incidentId = state.incidentId, remoteSeq = state.remoteSeq,
            ))
            if (enqueue != null) dao.enqueue(row(enqueue))
        }
    }

    override fun nextLocalSeq(): Long = db.runInTransaction<Long> {
        val next = (dao.counter(SEQ) ?: 0L) + 1
        dao.putCounter(CounterRow(SEQ, next))
        next
    }

    override fun nextHeartbeatSeq(): Long = db.runInTransaction<Long> {
        val next = (dao.counter(HEARTBEAT_SEQ) ?: 0L) + 1
        dao.putCounter(CounterRow(HEARTBEAT_SEQ, next))
        next
    }

    override fun outbox(): List<OutboxEntry> = dao.outbox().map {
        OutboxEntry(
            localSeq = it.localSeq, kind = OutboxKind.valueOf(it.kind), trigger = Trigger.valueOf(it.trigger),
            gateOutcome = it.gateOutcome?.let { g -> GateOutcome.valueOf(g) }, detectedWallMs = it.detectedWallMs,
            detectedElapsedMs = it.detectedElapsedMs, bootCount = it.bootCount, evidence = EvidenceCodec.decode(it.evidence),
            resolution = it.resolution, status = OutboxStatus.valueOf(it.status), attempts = it.attempts,
            lastError = it.lastError, incidentId = it.incidentId,
        )
    }

    override fun updateOutbox(entry: OutboxEntry) = dao.putOutbox(row(entry))

    private fun row(e: OutboxEntry) = OutboxRow(
        localSeq = e.localSeq, kind = e.kind.name, trigger = e.trigger.name, gateOutcome = e.gateOutcome?.name,
        detectedWallMs = e.detectedWallMs, detectedElapsedMs = e.detectedElapsedMs, bootCount = e.bootCount,
        evidence = EvidenceCodec.encode(e.evidence), resolution = e.resolution, status = e.status.name,
        attempts = e.attempts, lastError = e.lastError, incidentId = e.incidentId,
    )

    private companion object {
        const val SEQ = "localSeq"
        const val HEARTBEAT_SEQ = "heartbeatSeq"
    }
}
