package com.soswitch.responder

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.soswitch.responder.push.NotificationPlan
import com.soswitch.responder.work.ReceiptWorker

/**
 * The responder app: receives alerts for someone in the circle and reports back. It
 * senses nothing and has no access to the protected person's phone or data beyond what
 * the backend's rules allow a responder to read.
 */
class ResponderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        createChannels()
        if (!initFirebase()) {
            Log.w(TAG, "Firebase is not configured (local.properties); this build cannot receive alerts.")
        }
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        // VIII.5: emergency alerts on their own IMPORTANCE_HIGH channel, so a user who
        // silences ordinary updates does not silence alerts with them.
        nm.createNotificationChannel(NotificationChannel(
            NotificationPlan.CHANNEL_ALERTS, getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH,
        ).apply { description = getString(R.string.channel_alerts_description) })
        nm.createNotificationChannel(NotificationChannel(
            NotificationPlan.CHANNEL_UPDATES, getString(R.string.channel_updates), NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { description = getString(R.string.channel_updates_description) })
        nm.createNotificationChannel(NotificationChannel(
            ReceiptWorker.CHANNEL_SYNC, getString(R.string.channel_sync), NotificationManager.IMPORTANCE_MIN,
        ))
    }

    private fun initFirebase(): Boolean {
        if (FirebaseApp.getApps(this).isNotEmpty()) return true
        val values = listOf(BuildConfig.FIREBASE_PROJECT_ID, BuildConfig.FIREBASE_APP_ID,
            BuildConfig.FIREBASE_API_KEY, BuildConfig.FIREBASE_SENDER_ID)
        if (values.any { it.isBlank() }) return false
        FirebaseApp.initializeApp(this, FirebaseOptions.Builder()
            .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
            .setApplicationId(BuildConfig.FIREBASE_APP_ID)
            .setApiKey(BuildConfig.FIREBASE_API_KEY)
            .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
            .build())
        return true
    }

    companion object {
        const val TAG = "SOSwitchResponder"
    }
}
