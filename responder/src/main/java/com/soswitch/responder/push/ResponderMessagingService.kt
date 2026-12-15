package com.soswitch.responder.push

import android.app.ActivityManager
import android.os.PowerManager
import android.os.SystemClock
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.soswitch.responder.ResponderState
import com.soswitch.responder.work.ReceiptWorker

/**
 * Receives every SOSwitch push (data-only, high priority: backend transport.ts).
 *
 * Order, per architecture VIII.5: capture the receipt time, QUEUE the delivery receipt,
 * then post the notification. If posting fails or the process dies, the delivery is
 * still reported. The receipt goes through WorkManager, which survives process death and
 * retries when the network returns, because in Doze the network may not be available
 * at the moment the push arrives.
 */
class ResponderMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        val receivedElapsed = SystemClock.elapsedRealtime()
        val receivedWall = System.currentTimeMillis()
        val m = PushMessage.parse(message.data)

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
                appState = appState(),
            ))
        }
    }

    override fun onNewToken(token: String) {
        val state = ResponderState(this)
        state.token = token
        for (hid in state.households) ReceiptWorker.enqueueToken(this, hid, token)
    }

    private fun appState(): String {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return if (info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) "foreground" else "background"
    }
}
