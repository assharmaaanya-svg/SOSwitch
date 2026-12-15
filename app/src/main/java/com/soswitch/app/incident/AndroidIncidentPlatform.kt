package com.soswitch.app.incident

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.TimeUnit

class AndroidDeviceClock(private val ctx: Context) : DeviceClock {
    override fun now() = DeviceTime(SystemClock.elapsedRealtime(), System.currentTimeMillis(), bootCount(ctx))

    companion object {
        fun bootCount(ctx: Context): Int? =
            try { Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT) } catch (e: Settings.SettingNotFoundException) { null }
    }
}

// a p-256 key created inside the android keystore. the private key never leaves it, and the
// backend checks every report against the public key registered for this device
class KeystoreSigner(private val alias: String = "soswitch-device") : DeviceSigner {
    private fun key(): PrivateKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? PrivateKey)?.let { return it }
        val gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        gen.initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build())
        return gen.generateKeyPair().private
    }

    // the encoded public key, in the spki form the backend's registerDevice expects
    fun publicKeySpki(): ByteArray {
        key()
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getCertificate(alias).publicKey.encoded
    }

    override fun sign(bytes: ByteArray): ByteArray =
        Signature.getInstance("SHA256withECDSA").run { initSign(key()); update(bytes); sign() }
}

// used until a firebase project exists. every upload waits in the outbox instead of failing,
// so nothing is lost and nothing is sent anywhere
object UnconfiguredTransport : IncidentTransport {
    override fun sendReport(payloadBase64: String, sigBase64: String) = TransportResult.Retry("backend not configured")
    override fun resolve(householdId: String, incidentId: String, outcome: String) =
        TransportResult.Retry("backend not configured")
}

// drains the outbox when there is a network. workmanager keeps the job across process death and
// reboots, and runs it again with growing delays while anything is still waiting
class IncidentUploadWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val store = RoomIncidentStore(IncidentDatabase.get(applicationContext))
        val clock = AndroidDeviceClock(applicationContext)
        val uploader = IncidentUploader(
            store = store, transport = UnconfiguredTransport, signer = KeystoreSigner(),
            identity = { null }, clock = clock, engineVersion = ENGINE_VERSION, demoMode = true,
            onAccepted = { _, _ -> },
        )
        return if (uploader.drain().needsRetry) Result.retry() else Result.success()
    }

    companion object {
        const val ENGINE_VERSION = "0.1.0"
        private const val NAME = "incident-upload"

        // replacing the queued job starts a fresh attempt now instead of waiting out a long
        // backoff left over from an earlier failure
        fun schedule(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<IncidentUploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, req)
        }
    }
}
