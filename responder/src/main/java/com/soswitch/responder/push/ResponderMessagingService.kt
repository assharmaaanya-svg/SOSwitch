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
        if (m is PushMessage.IncidentAlert && m.messageId != null && !firstTime(m.messageId)) return

        if (m is PushMessage.IncidentAlert) {
            ReceiptWorker.enqueueIncident(this, m.householdId, m.incidentId, "delivered", receivedWall)
        }
        val posted = Notifier.post(this, NotificationPlan.forMessage(m))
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

    // copies of an alert are dropped before any receipt or notification, since the first copy
    // already produced both. the lock matters because fcm may call this from several threads
    private fun firstTime(mid: String): Boolean = synchronized(LOCK) {
        val state = ResponderState(this)
        val seen = SeenMessages(initial = state.seenMessageIds)
        val first = seen.firstTime(mid)
        if (first) state.seenMessageIds = seen.snapshot()
        first
    }

    override fun onNewToken(token: String) {
        val state = ResponderState(this)
        state.token = token
        for (hid in state.households) ReceiptWorker.enqueueToken(this, hid, token)
    }

    private companion object {
        val LOCK = Any()
    }

    private fun appState(): String {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return if (info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) "foreground" else "background"
    }
}
