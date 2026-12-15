
package com.soswitch.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.soswitch.app.instrumentation.HeartbeatRecord
import com.soswitch.app.instrumentation.HeartbeatSchema
import com.soswitch.app.instrumentation.SampleIntervalAccumulator
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors

// experimental foreground monitoring service
//
// the sensor callback, both heartbeat runnables and the transition receiver all run on the
// main looper because registerListener gets no handler and both handlers use the main
// looper. only one thread touches the counters so no lock is needed. if any of them moves to
// its own thread the counters and sampleIntervals will need synchronising
//
// the log format and the rule that an unmeasured value is an empty field are explained in
// HeartbeatSchema
class ProtectionService : Service(), SensorEventListener {

    private val handler = Handler(Looper.getMainLooper())

    private lateinit var sensorManager: SensorManager
    private lateinit var powerManager: PowerManager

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


    private var sessionLabel = HeartbeatSchema.DEFAULT_SESSION_LABEL

    // experiment 007 runs with this off and 008 with it on, from the same apk, so the wake
    // lock is the only thing that differs between them
    private var wakeLockRequested = true


    private var appVersion: String? = null
    private var bootId: Long? = null
    private var requestedDelayMode: Int? = null
    private var lockAcquiredAtMs: Long? = null
    private var lockReleasedAtMs: Long? = null

    // null for the first heartbeat because nothing was due before it
    private var expectedHeartbeatAtMs: Long? = null

    private val sampleIntervals = SampleIntervalAccumulator()

    private var transitionSeq = 0

    // power changes are logged as they happen because a screen that wakes and sleeps again
    // between heartbeats would otherwise leave a broken run looking clean
    private val transitionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (val action = intent?.action) {
                Intent.ACTION_SCREEN_ON -> logTransition("screen", "1")
                Intent.ACTION_SCREEN_OFF -> logTransition("screen", "0")
                Intent.ACTION_POWER_CONNECTED -> logTransition("power", "1")
                Intent.ACTION_POWER_DISCONNECTED -> logTransition("power", "0")
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED ->
                    logTransition("power_save", HeartbeatSchema.flag(readPowerSave()))
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED ->
                    logTransition("device_idle", HeartbeatSchema.flag(readDeviceIdle()))
                else -> if (action != null) logTransition("other", action)
            }
        }
    }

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
            val firedAt = SystemClock.elapsedRealtime()
            heartbeatCount++

            val uptime = (firedAt - startTime) / 1000

            Log.d(
                "SOSwitch",
                "Heartbeat #$heartbeatCount | Uptime: ${uptime}s | " +
                        "Motion samples: $motionSamples"
            )

            saveHeartbeat(uptime, firedAt)

            // scheduling is deliberately the same as in earlier builds so 007 and 008 stay
            // comparable with 003 005 and 006
            expectedHeartbeatAtMs = firedAt + HEARTBEAT_INTERVAL_MS
            handler.postDelayed(this, HEARTBEAT_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()

        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        powerManager = getSystemService(POWER_SERVICE) as PowerManager

        appVersion = readAppVersion()
        bootId = HeartbeatSchema.bootIdentifier(
            currentTimeMillis = System.currentTimeMillis(),
            elapsedRealtimeMillis = SystemClock.elapsedRealtime()
        )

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

            sessionLabel = HeartbeatSchema.sanitiseLabel(
                intent?.getStringExtra(EXTRA_SESSION_LABEL)
            )
            wakeLockRequested = intent?.getBooleanExtra(
                EXTRA_WAKE_LOCK_ENABLED, true
            ) ?: true

            if (wakeLockRequested) {
                wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "SOSwitch:Monitoring"
                ).apply {
                    setReferenceCounted(false)
                    acquire(WAKE_LOCK_TIMEOUT_MS)
                }
                lockAcquiredAtMs = SystemClock.elapsedRealtime()
                Log.d("SOSwitch", "Wake lock acquired: ${wakeLock?.isHeld}")
            } else {
                // in the control arm no lock was requested, so not held is known rather than
                // unknown
                Log.d("SOSwitch", "Wake lock DISABLED for this session (control arm)")
            }

            registerTransitionReceiver()

            val accelerometer =
                sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

            // this is the mode constant and HeartbeatSchema turns it into a period
            requestedDelayMode = SensorManager.SENSOR_DELAY_GAME

            val registered = accelerometer != null &&
                    sensorManager.registerListener(
                        this,
                        accelerometer,
                        SensorManager.SENSOR_DELAY_GAME
                    )
            accelerometerRegistered = registered
            previousSampleTime = SystemClock.elapsedRealtime()
            previousSampleCount = motionSamples

            Log.d("SOSwitch", "Accelerometer registered: $registered")

            logTransition("session_start", sessionLabel)
            logTransition("lock_requested", HeartbeatSchema.flag(wakeLockRequested))

            handler.post(heartbeat)
            handler.post(liveUpdate)

            Log.d("SOSwitch", "Foreground service started")
        }

        return START_NOT_STICKY
    }

    private fun registerTransitionReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        }

        // these are protected system broadcasts so they never need to be exported
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(transitionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(transitionReceiver, filter)
        }
    }

    // each of these returns null when the platform cannot tell us, never false

    private fun readPowerSave(): Boolean? = try {
        powerManager.isPowerSaveMode
    } catch (e: Exception) {
        Log.w("SOSwitch", "power save state unavailable", e)
        null
    }

    private fun readDeviceIdle(): Boolean? = try {
        powerManager.isDeviceIdleMode
    } catch (e: Exception) {
        Log.w("SOSwitch", "device idle state unavailable", e)
        null
    }

    private fun readIgnoringOptimisations(): Boolean? = try {
        powerManager.isIgnoringBatteryOptimizations(packageName)
    } catch (e: Exception) {
        Log.w("SOSwitch", "battery optimisation state unavailable", e)
        null
    }

    private fun readAppVersion(): String? = try {
        val info = packageManager.getPackageInfo(packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION") info.versionCode.toLong()
        }
        "${info.versionName}-$code"
    } catch (e: Exception) {
        Log.w("SOSwitch", "app version unavailable", e)
        null
    }

    private fun readBattery(): Pair<Boolean?, Int?> = try {
        val status = registerReceiver(
            null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        val plugged = status?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1

        // the protocol cares whether a cable is attached, and a full battery on a cable still
        // spoils an unplugged run even though no current flows
        val onPower = if (plugged >= 0) plugged > 0 else null
        val percent = if (level >= 0 && scale > 0) (level * 100) / scale else null
        onPower to percent
    } catch (e: Exception) {
        Log.w("SOSwitch", "battery state unavailable", e)
        null to null
    }

    private fun publishMonitoringState() {

        val now = SystemClock.elapsedRealtime()
        val elapsedSeconds = (now - previousSampleTime) / 1000.0

        if (running && elapsedSeconds >= 1.0) {
            sampleRateHz = (motionSamples - previousSampleCount) / elapsedSeconds
            previousSampleCount = motionSamples
            previousSampleTime = now
        }

        val uptime = if (running) (now - startTime) / 1000 else 0L

        MonitoringState.update(
            MonitoringSnapshot(
                running = running,
                accelerometerRegistered = running && accelerometerRegistered,
                uptimeSeconds = uptime,
                heartbeatCount = heartbeatCount,
                motionSamples = motionSamples,
                sampleRateHz = if (running) sampleRateHz else null
            )
        )
    }

    private fun saveHeartbeat(uptime: Long, firedAtMs: Long) {

        // values are read here so they describe the heartbeat moment and not whenever the
        // writer thread gets round to it
        val timestamp = Instant.now().toString()
        val count = heartbeatCount
        val samples = motionSamples

        val elapsedMillis = firedAtMs - startTime
        val awakeMillis = SystemClock.uptimeMillis() - startAwakeTime
        val sleepMillis = (elapsedMillis - awakeMillis).coerceAtLeast(0L)

        val expected = expectedHeartbeatAtMs
        val delay = HeartbeatSchema.schedulingDelayMs(expected, firedAtMs)

        // isHeld does not prove the platform honoured the lock the whole time, which is why
        // the dual clock is recorded alongside it
        val lockHeld = if (wakeLockRequested) wakeLock?.isHeld else false

        val screenOn = powerManager.isInteractive
        val (onPower, batteryPct) = readBattery()
        val powerSave = readPowerSave()
        val deviceIdle = readDeviceIdle()
        val ignoringOptimisations = readIgnoringOptimisations()

        val stats = sampleIntervals.snapshot()
        val sensorEvents = sampleIntervals.events
        val outOfOrder = sampleIntervals.outOfOrder
        sampleIntervals.resetForNextInterval()

        val row = HeartbeatRecord(
            sessionId = sessionId,
            sessionLabel = sessionLabel,
            appVersion = appVersion,
            bootId = bootId,
            wallTimestamp = timestamp,
            heartbeat = count,
            uptimeSeconds = uptime,
            elapsedMs = elapsedMillis,
            awakeMs = awakeMillis,
            sleepMs = sleepMillis,
            expectedAtMs = expected,
            actualAtMs = firedAtMs,
            delayMs = delay,
            lockRequested = wakeLockRequested,
            lockHeld = lockHeld,
            lockAcquiredAtMs = lockAcquiredAtMs,
            lockReleasedAtMs = lockReleasedAtMs,
            screenOn = screenOn,
            charging = onPower,
            batteryPct = batteryPct,
            powerSave = powerSave,
            deviceIdle = deviceIdle,
            ignoringBatteryOptimisations = ignoringOptimisations,
            requestedDelayMode = requestedDelayMode,
            motionSamples = samples,
            sensorEvents = sensorEvents,
            intervals = stats,
            outOfOrder = outOfOrder
        ).toCsvRow()

        logWriter.execute {
            try {
                val file = File(noBackupFilesDir, "heartbeat-$sessionId.csv")
                if (!file.exists()) {
                    file.writeText(HeartbeatSchema.HEARTBEAT_HEADER + "\n")
                }
                file.appendText(row + "\n")
                Log.d("SOSwitch", "Heartbeat saved to CSV")
            } catch (e: Exception) {
                Log.e("SOSwitch", "Failed to save heartbeat", e)
            }
        }
    }

    private fun logTransition(kind: String, value: String) {
        val seq = ++transitionSeq
        val timestamp = Instant.now().toString()
        val elapsed = if (running) SystemClock.elapsedRealtime() - startTime else 0L

        val row = listOf(
            HeartbeatSchema.SCHEMA_VERSION.toString(),
            HeartbeatSchema.field(sessionId),
            HeartbeatSchema.field(sessionLabel),
            seq.toString(),
            HeartbeatSchema.field(timestamp),
            elapsed.toString(),
            HeartbeatSchema.field(kind),
            HeartbeatSchema.field(value)
        ).joinToString(",")

        Log.d("SOSwitch", "Transition: $kind=$value")

        logWriter.execute {
            try {
                val file = File(noBackupFilesDir, "transitions-$sessionId.csv")
                if (!file.exists()) {
                    file.writeText(HeartbeatSchema.TRANSITION_HEADER + "\n")
                }
                file.appendText(row + "\n")
            } catch (e: Exception) {
                Log.e("SOSwitch", "Failed to save transition", e)
            }
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            "soswitch_monitoring",
            "SOSwitch Monitoring",
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        return Notification.Builder(this, "soswitch_monitoring")
            .setContentTitle("SOSwitch")
            .setContentText("Experimental monitoring active")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    override fun onSensorChanged(event: SensorEvent) {
        motionSamples++
        sampleIntervals.record(event.timestamp)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
    }

    override fun onDestroy() {
        logTransition("session_stop", "ondestroy")

        wakeLock?.let {
            if (it.isHeld) {
                it.release()
                lockReleasedAtMs = SystemClock.elapsedRealtime()
                logTransition("lock_released", HeartbeatSchema.number(lockReleasedAtMs))
            }
        }
        wakeLock = null

        Log.d("SOSwitch", "Wake lock released")

        handler.removeCallbacks(heartbeat)
        handler.removeCallbacks(liveUpdate)

        sensorManager.unregisterListener(this)
        sampleIntervals.invalidateContinuity()

        try {
            unregisterReceiver(transitionReceiver)
        } catch (e: IllegalArgumentException) {
            // it was never registered if onStartCommand did not run
            Log.w("SOSwitch", "transition receiver was not registered")
        }

        logWriter.shutdown()

        running = false
        publishMonitoringState()

        stopForeground(STOP_FOREGROUND_REMOVE)

        Log.d("SOSwitch", "Protection service stopped")

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {

        const val EXTRA_SESSION_LABEL = "session_label"

        // false runs the control arm, and true is the default
        const val EXTRA_WAKE_LOCK_ENABLED = "wake_lock_enabled"

        private const val HEARTBEAT_INTERVAL_MS = 60_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 40 * 60 * 1000L
    }
}
