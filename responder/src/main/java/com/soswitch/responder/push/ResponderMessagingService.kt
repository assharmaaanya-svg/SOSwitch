package com.soswitch.responder.push

import android.app.ActivityManager
import android.os.PowerManager
import android.os.SystemClock
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.soswitch.responder.ResponderState
import com.soswitch.responder.work.ReceiptWorker

// following part VIII.5 the receipt time is captured and the delivery receipt queued before
// the notification is posted, so the delivery is reported even if posting fails or the
// process dies. WorkManager survives process death and waits for the network, which doze
// may hold back when the push arrives
class ResponderMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        val receivedElapsed = SystemClock.elapsedRealtime()
        val receivedWall = System.currentTimeMillis()
        val m = PushMessage.parse(message.data)
        val mid = (m as? PushMessage.IncidentAlert)?.messageId
        if (mid != null && !dedup(this).begin(mid)) return

        if (m is PushMessage.IncidentAlert) {
            ReceiptWorker.enqueueIncident(this, m.householdId, m.incidentId, "delivered", receivedWall)
        }
        var postedOk = false
        val posted = try {
            Notifier.post(this, NotificationPlan.forMessage(m)).also { postedOk = it }
        } finally {
            // runs even if posting throws, so the id is never left marked as in progress
            if (mid != null) dedup(this).finish(mid, postedOk)
        }
        val postedElapsed = if (posted) SystemClock.elapsedRealtime() else null
        if (m is PushMessage.IncidentAlert && posted) {
            ReceiptWorker.enqueueIncident(this, m.householdId, m.incidentId, "notification_posted", System.currentTimeMillis())
        }
        if (m is PushMessage.DeliveryTest) {
            val pm = getSystemService(PowerManager::class.java)
            ReceiptWorker.enqueueTrial(this, m.householdId, m.trialId, Capture(
                receivedElapsedMs = receivedElapsed, receivedWallMs = receivedWall,
                postedElapsedMs = postedElapsed, notificationPosted = posted,
                deviceIdle = pm?.isDeviceIdleMode, powerSave = pm?.isPowerSaveMode,
                appState = appState(), receivedBootCount = ReceiptWorker.bootCount(this),
            ))
        }
    }


    override fun onNewToken(token: String) {
        val state = ResponderState(this)
        state.token = token
        for (hid in state.households) ReceiptWorker.enqueueToken(this, hid, token)
    }

    private companion object {
        @Volatile private var instance: AlertDeduplicator? = null

        // one shared filter per process, so its in progress set covers every fcm thread
        fun dedup(service: ResponderMessagingService): AlertDeduplicator = instance ?: synchronized(this) {
            instance ?: ResponderState(service).let { st ->
                AlertDeduplicator({ st.seenMessageIds }, { st.seenMessageIds = it })
            }.also { instance = it }
        }
    }

    private fun appState(): String {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return if (info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) "foreground" else "background"
    }
}
