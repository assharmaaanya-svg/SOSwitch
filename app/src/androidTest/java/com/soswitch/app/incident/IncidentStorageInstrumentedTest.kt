package com.soswitch.app.incident

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.soswitch.app.detection.DetectionController
import com.soswitch.app.detection.EmergencyState
import com.soswitch.app.detection.Evidence
import com.soswitch.app.detection.EvidenceGroup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.security.Signature

// runs on an android device or emulator. these check what the laptop tests cannot: that Room
// really stores and reloads the state, that the alert and its upload are one transaction, and
// that the keystore signs with a key the public key verifies. an emulator run says nothing about
// a real phone's storage, power management or keystore hardware
@RunWith(AndroidJUnit4::class)
class IncidentStorageInstrumentedTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val name = "incidents-test.db"
    private lateinit var db: IncidentDatabase

    private fun open() = Room.databaseBuilder(ctx, IncidentDatabase::class.java, name).build()

    @Before
    fun setUp() {
        ctx.deleteDatabase(name)
        db = open()
    }

    @After
    fun tearDown() {
        db.close()
        ctx.deleteDatabase(name)
    }

    private fun entry(seq: Long, kind: OutboxKind = OutboxKind.REPORT) = OutboxEntry(
        seq, kind, Trigger.FUSION, if (kind == OutboxKind.REPORT) GateOutcome.CHECKIN_TIMEOUT else null,
        1_797_000_000_000L, 1_000L, 5, listOf(EvidenceSummary("accelerometer", "IMPACT", 2.0, 3.5)),
        if (kind == OutboxKind.RESOLVE) "person_ok" else null, OutboxStatus.PENDING, 0, null, null,
    )

    @Test
    fun stateOutboxAndCounterSurviveClosingAndReopeningTheDatabase() {
        val store = RoomIncidentStore(db)
        assertEquals(1L, store.nextLocalSeq())
        val s = PersistedEmergency.monitoring(DeviceTime(1_000, 1_797_000_000_000L, 5))
            .copy(state = EmergencyState.ALERTING, localSeq = 1, evidence = entry(1).evidence)
        store.commit(s, entry(1))
        db.close()
        db = open()
        val again = RoomIncidentStore(db)
        assertEquals(StoredEmergency.Valid(s), again.load())
        assertEquals(listOf(entry(1)), again.outbox())
        assertEquals(2L, again.nextLocalSeq())
    }

    @Test
    fun aSecondCommitOfTheSameUploadKeepsTheFirst() {
        val store = RoomIncidentStore(db)
        val s = PersistedEmergency.monitoring(DeviceTime(1_000, 1_797_000_000_000L, 5))
        store.commit(s, entry(1))
        store.updateOutbox(entry(1).copy(attempts = 3, lastError = "offline"))
        store.commit(s, entry(1))
        assertEquals(3, store.outbox().single().attempts)
    }

    @Test
    fun theReportIsListedBeforeItsResolve() {
        val store = RoomIncidentStore(db)
        val s = PersistedEmergency.monitoring(DeviceTime(1_000, 1_797_000_000_000L, 5))
        store.commit(s, entry(1, OutboxKind.RESOLVE))
        store.commit(s, entry(1, OutboxKind.REPORT))
        assertEquals(listOf(OutboxKind.REPORT, OutboxKind.RESOLVE), store.outbox().map { it.kind })
    }

    @Test
    fun aDamagedRowIsReportedAsUnreadableNotAsMonitoring() {
        db.dao().putEmergency(EmergencyRow(state = "NOT_A_STATE", enteredElapsedMs = 0, enteredWallMs = 0,
            bootCount = null, deadlineElapsedMs = null, reason = null, trigger = null, evidence = "",
            evidenceCapturedElapsedMs = null, rebootReopens = 0, localSeq = null, incidentId = null, remoteSeq = 0))
        assertTrue(RoomIncidentStore(db).load() is StoredEmergency.Corrupt)
    }

    @Test
    fun aCheckInSavedInRoomIsRecoveredWithItsDeadlineAfterTheProcessRestarts() {
        var elapsed = 1_000_000L
        val clock = DeviceClock { DeviceTime(elapsed, 1_797_000_000_000L + elapsed, 5) }
        val c1 = IncidentCoordinator(RoomIncidentStore(db), clock)
        val p1 = ProtectedPipeline(DetectionController(), c1, clock).also { it.start() }
        p1.addEvidence(Evidence("accelerometer", EvidenceGroup.IMPACT, elapsed, 2.0))
        p1.addEvidence(Evidence("stillness", EvidenceGroup.IMMOBILITY, elapsed, 1.2))
        val deadline = c1.current.deadlineElapsedMs
        db.close()
        db = open()
        elapsed += 5_000
        val c2 = IncidentCoordinator(RoomIncidentStore(db), clock)
        assertEquals(Recovery.DEADLINE_KEPT, ProtectedPipeline(DetectionController(), c2, clock).start())
        assertEquals(deadline, c2.current.deadlineElapsedMs)
        assertEquals(2, c2.current.evidence.size)
    }

    @Test
    fun theKeystoreSignsWithAKeyItsPublicKeyVerifiesAndKeepsTheSameKey() {
        val alias = "soswitch-test-key"
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        val signer = KeystoreSigner(alias)
        val bytes = "{\"schema\":\"incident-report/1\"}".toByteArray()
        val sig = signer.sign(bytes)
        val pub = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getCertificate(alias).publicKey
        assertTrue(Signature.getInstance("SHA256withECDSA").run { initVerify(pub); update(bytes); verify(sig) })
        assertTrue(signer.publicKeySpki().contentEquals(KeystoreSigner(alias).publicKeySpki()))
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
    }
}
