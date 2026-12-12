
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
import java.io.File
import java.time.Instant
import java.util.concurrent.Executors
import java.util.UUID
import android.os.PowerManager


class ProtectionService : Service(), SensorEventListener {

    private val handler = Handler(Looper.getMainLooper())

    private lateinit var sensorManager: SensorManager

    private var startTime = 0L
    private var startAwakeTime = 0L
    private var wakeLock: PowerManager.WakeLock? = null
    private var heartbeatCount = 0
    private var motionSamples = 0L
    private var running = false
    private var accelerometerRegistered = false
    private var previousSampleCount = 0L
    private var previousSampleTime = 0L
    private var sampleRateHz: Double? = null
    private val sessionId = UUID.randomUUID().toString()
    private val logWriter = Executors.newSingleThreadExecutor()

    private val liveUpdate = object : Runnable {
        override fun run() {
            if (running) {
                publishMonitoringState()
                handler.postDelayed(this, 1000L)
            }
        }
    }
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

            saveHeartbeat(uptime)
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
            startAwakeTime = SystemClock.uptimeMillis()

            val powerManager =
                getSystemService(POWER_SERVICE) as PowerManager

            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "SOSwitch:Monitoring"
            ).apply {
                setReferenceCounted(false)
                acquire(40 * 60 * 1000L)
            }

            Log.d("SOSwitch", "Wake lock acquired: ${wakeLock?.isHeld}")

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
            accelerometerRegistered = registered
            previousSampleTime = SystemClock.elapsedRealtime()
            previousSampleCount = motionSamples

            Log.d(
                "SOSwitch",
                "Accelerometer registered: $registered"
            )

            handler.post(heartbeat)
            handler.post(liveUpdate)

            Log.d("SOSwitch", "Foreground service started")
        }

        return START_NOT_STICKY
    }




    private fun publishMonitoringState() {

        val now = SystemClock.elapsedRealtime()

        val elapsedSeconds =
            (now - previousSampleTime) / 1000.0

        if (running && elapsedSeconds >= 1.0) {
            sampleRateHz =
                (motionSamples - previousSampleCount) / elapsedSeconds

            previousSampleCount = motionSamples
            previousSampleTime = now
        }

        val uptime = if (running) {
            (now - startTime) / 1000
        } else {
            0L
        }

        MonitoringState.update(
            MonitoringSnapshot(
                running = running,
                accelerometerRegistered =
                    running && accelerometerRegistered,
                uptimeSeconds = uptime,
                heartbeatCount = heartbeatCount,
                motionSamples = motionSamples,
                sampleRateHz = if (running) sampleRateHz else null
            )
        )
    }


    private fun saveHeartbeat(uptime: Long) {

        val timestamp = Instant.now().toString()
        val count = heartbeatCount
        val samples = motionSamples
        val elapsedMillis =
            SystemClock.elapsedRealtime() - startTime

        val awakeMillis =
            SystemClock.uptimeMillis() - startAwakeTime

        val sleepMillis =
            (elapsedMillis - awakeMillis).coerceAtLeast(0L)

        logWriter.execute {
            try {
                val file = File(
                    noBackupFilesDir,
                    "heartbeat-$sessionId.csv"
                )

                if (!file.exists()) {
                    file.writeText(
                        "timestamp,heartbeat,uptime_seconds,motion_samples,elapsed_ms,awake_ms,sleep_ms\n"
                    )
                }

                file.appendText(
                    "$timestamp,$count,$uptime,$samples,$elapsedMillis,$awakeMillis,$sleepMillis\n"
                )

                Log.d("SOSwitch", "Heartbeat saved to CSV")

            } catch (e: Exception) {
                Log.e("SOSwitch", "Failed to save heartbeat", e)
            }
        }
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
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
            }
        }

        wakeLock = null

        Log.d("SOSwitch", "Wake lock released")
        handler.removeCallbacks(heartbeat)
        handler.removeCallbacks(liveUpdate)
        logWriter.shutdown()
        sensorManager.unregisterListener(this)

        running = false
        publishMonitoringState()

        stopForeground(STOP_FOREGROUND_REMOVE)

        Log.d("SOSwitch", "Protection service stopped")

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
