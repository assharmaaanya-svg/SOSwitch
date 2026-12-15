package com.soswitch.responder.work

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.firebase.functions.FirebaseFunctionsException
import com.soswitch.responder.R
import com.soswitch.responder.net.Backend
import com.soswitch.responder.net.FirebaseBackend
import com.soswitch.responder.push.Capture
import com.soswitch.responder.push.Receipts
import java.util.concurrent.TimeUnit

// each upload has a unique job name so a receipt queued twice is uploaded once, and the
// backend also ignores repeats of a receipt it already has. expedited work needs no
// notification on android 12 and newer, while older versions may run it as a short
// foreground job, which is what getForegroundInfo is for
class ReceiptWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val backend: Backend = FirebaseBackend(applicationContext)
        if (!backend.ready) {
            Log.w(TAG, "not signed in or not configured; will retry")
            return Result.retry()
        }
        val d = inputData
        val hid = d.getString(K_HID) ?: return Result.failure()
        val (name, args) = when (d.getString(K_TYPE)) {
            TYPE_INCIDENT -> "receipt" to Receipts.incident(hid, d.getString(K_IID)!!, d.getString(K_KIND)!!, d.getLong(K_WALL, 0))
            TYPE_TRIAL -> "e3Receipt" to Receipts.deliveryTest(hid, d.getString(K_TRIAL)!!, captureOf(d),
                // read just before upload so the hold time comes from this phone's own clock
                uploadElapsedMs = SystemClock.elapsedRealtime(), uploadBootCount = bootCount(applicationContext))
            TYPE_TOKEN -> "registerToken" to mapOf("householdId" to hid, "token" to d.getString(K_TOKEN)!!)
            else -> return Result.failure()
        }
        return try {
            backend.call(name, args)
            Result.success()
        } catch (e: Exception) {
            val code = (e.cause as? FirebaseFunctionsException ?: e as? FirebaseFunctionsException)?.code
            // a request refused on its merits will never succeed, while network and server
            // trouble is worth retrying
            val permanent = code in setOf(
                FirebaseFunctionsException.Code.INVALID_ARGUMENT, FirebaseFunctionsException.Code.NOT_FOUND,
                FirebaseFunctionsException.Code.PERMISSION_DENIED, FirebaseFunctionsException.Code.FAILED_PRECONDITION,
            )
            Log.w(TAG, "$name failed (${code ?: e.javaClass.simpleName}); ${if (permanent) "giving up" else "retrying"}")
            if (permanent) Result.failure() else Result.retry()
        }
    }

    override fun getForegroundInfo(): ForegroundInfo = ForegroundInfo(
        NOTIFICATION_ID,
        NotificationCompat.Builder(applicationContext, CHANNEL_SYNC)
            .setSmallIcon(R.drawable.ic_stat_soswitch)
            .setContentTitle(applicationContext.getString(R.string.channel_sync))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build(),
    )

    companion object {
        const val TAG = "SOSwitchReceipt"
        const val CHANNEL_SYNC = "receipts_sync"
        private const val NOTIFICATION_ID = 0x5050
        private const val K_TYPE = "type"; private const val K_HID = "hid"; private const val K_IID = "iid"
        private const val K_KIND = "kind"; private const val K_WALL = "wall"; private const val K_TRIAL = "trial"
        private const val K_TOKEN = "token"; private const val K_RECV = "recv"; private const val K_POSTED = "posted"
        private const val K_POSTED_AT = "postedAt"; private const val K_IDLE = "idle"; private const val K_SAVER = "saver"
        private const val K_STATE = "state"; private const val K_BOOT = "boot"
        private const val TYPE_INCIDENT = "incident"; private const val TYPE_TRIAL = "trial"; private const val TYPE_TOKEN = "token"

        // stored as an int so unknown survives the trip instead of becoming false
        private fun tri(b: Boolean?) = when (b) { null -> -1; false -> 0; true -> 1 }
        private fun untri(i: Int): Boolean? = when (i) { 0 -> false; 1 -> true; else -> null }

        private fun captureOf(d: Data) = Capture(
            receivedElapsedMs = d.getLong(K_RECV, 0), receivedWallMs = d.getLong(K_WALL, 0),
            postedElapsedMs = d.getLong(K_POSTED_AT, -1).takeIf { it >= 0 },
            notificationPosted = d.getBoolean(K_POSTED, false),
            deviceIdle = untri(d.getInt(K_IDLE, -1)), powerSave = untri(d.getInt(K_SAVER, -1)),
            appState = d.getString(K_STATE) ?: "unknown",
            receivedBootCount = d.getInt(K_BOOT, -1).takeIf { it >= 0 },
        )

        fun bootCount(ctx: Context): Int? =
            runCatching { Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT) }.getOrNull()

        fun enqueueIncident(ctx: Context, hid: String, iid: String, kind: String, wallMs: Long) =
            enqueue(ctx, "receipt-$iid-$kind", Data.Builder().putString(K_TYPE, TYPE_INCIDENT).putString(K_HID, hid)
                .putString(K_IID, iid).putString(K_KIND, kind).putLong(K_WALL, wallMs).build())

        fun enqueueTrial(ctx: Context, hid: String, trialId: String, c: Capture) =
            enqueue(ctx, "e3-$trialId", Data.Builder().putString(K_TYPE, TYPE_TRIAL).putString(K_HID, hid)
                .putString(K_TRIAL, trialId).putLong(K_RECV, c.receivedElapsedMs).putLong(K_WALL, c.receivedWallMs)
                .putLong(K_POSTED_AT, c.postedElapsedMs ?: -1).putBoolean(K_POSTED, c.notificationPosted)
                .putInt(K_IDLE, tri(c.deviceIdle)).putInt(K_SAVER, tri(c.powerSave)).putString(K_STATE, c.appState)
                .putInt(K_BOOT, c.receivedBootCount ?: -1).build())

        fun enqueueToken(ctx: Context, hid: String, token: String) =
            enqueue(ctx, "token-$hid", Data.Builder().putString(K_TYPE, TYPE_TOKEN).putString(K_HID, hid)
                .putString(K_TOKEN, token).build(), ExistingWorkPolicy.REPLACE)

        private fun enqueue(ctx: Context, name: String, data: Data, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
            val req = OneTimeWorkRequestBuilder<ReceiptWorker>()
                .setInputData(data)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(name, policy, req)
        }
    }
}
