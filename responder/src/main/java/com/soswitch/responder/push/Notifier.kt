package com.soswitch.responder.push

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.soswitch.responder.R

/**
 * Posts the notification a [NotificationSpec] describes and reports honestly whether it
 * could. "Posted" means handed to Android with notifications allowed; it does not mean a
 * person saw it.
 *
 * No tap action yet: opening an alert needs the alert screen, which waits for Aanya's
 * sketch. Until then the "opened" receipt cannot be produced, and is not faked.
 */
object Notifier {
    fun post(context: Context, spec: NotificationSpec): Boolean {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val channel = nm.getNotificationChannel(spec.channel)
        if (channel != null && channel.importance == android.app.NotificationManager.IMPORTANCE_NONE) return false
        val n = NotificationCompat.Builder(context, spec.channel)
            .setSmallIcon(R.drawable.ic_stat_soswitch)
            .setContentTitle(spec.title)
            .setContentText(spec.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(spec.body))
            .setPriority(if (spec.isAlert) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (spec.isAlert) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .build()
        return try {
            nm.notify(spec.notificationId, n)
            true
        } catch (e: SecurityException) {
            false
        }
    }
}
