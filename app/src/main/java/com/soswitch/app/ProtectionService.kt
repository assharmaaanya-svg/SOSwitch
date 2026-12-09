
package com.soswitch.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log

class ProtectionService : Service(), SensorEventListener {

    private val handler = Handler(Looper.getMainLooper())

    private lateinit var sensorManager: SensorManager

    private var startTime = 0L
    private var heartbeatCount = 0
    private var motionSamples = 0L
    private var running = false

    private val heartbeat = object : Runnable {
        override fun run() {
            heartbeatCount++

            val uptime =
                (SystemClock.elapsedRealtime() - startTime) / 1000

            Log.d(
                "SOSwitch",
                "Heartbeat #$heartbeatCount | " +
                        "Uptime: ${uptime}s | " +
                        "Motion samples: $motionSamples"
            )

            handler.postDelayed(this, 60_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()

        sensorManager =
            getSystemService(SENSOR_SERVICE) as SensorManager

        createNotificationChannel()

        Log.d("SOSwitch", "Protection service created")
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        startForeground(1, createNotification())

        if (!running) {
            running = true
            startTime = SystemClock.elapsedRealtime()

            val accelerometer =
                sensorManager.getDefaultSensor(
                    Sensor.TYPE_ACCELEROMETER
                )

            val registered = accelerometer != null &&
                    sensorManager.registerListener(
                        this,
                        accelerometer,
                        SensorManager.SENSOR_DELAY_GAME
                    )

            Log.d(
                "SOSwitch",
                "Accelerometer registered: $registered"
            )

            handler.post(heartbeat)

            Log.d("SOSwitch", "Foreground service started")
        }

        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            "soswitch_monitoring",
            "SOSwitch Monitoring",
            NotificationManager.IMPORTANCE_LOW
        )

        val manager =
            getSystemService(NotificationManager::class.java)

        manager.createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        return Notification.Builder(
            this,
            "soswitch_monitoring"
        )
            .setContentTitle("SOSwitch")
            .setContentText("Experimental monitoring active")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    override fun onSensorChanged(event: SensorEvent) {
        motionSamples++
    }

    override fun onAccuracyChanged(
        sensor: Sensor?,
        accuracy: Int
    ) {
    }

    override fun onDestroy() {
        handler.removeCallbacks(heartbeat)
        sensorManager.unregisterListener(this)

        running = false

        stopForeground(STOP_FOREGROUND_REMOVE)

        Log.d("SOSwitch", "Protection service stopped")

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
