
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

/**
 * Experimental foreground monitoring service.
 *
 * THREADING INVARIANT. `onSensorChanged`, the heartbeat runnable, the live-update
 * runnable and the transition receiver all run on the MAIN looper:
 * `registerListener` is called without a Handler, so SensorManager delivers on the main
 * looper, and both Handlers are built from `Looper.getMainLooper()`. There is therefore
 * one thread touching the counters and no lock is needed. Only immutable captured values
 * cross to [logWriter]. If any of those ever moves to its own thread, the counters and
 * [sampleIntervals] need synchronising.
 *
 * This writes schema version 3; see [HeartbeatSchema] for why, and for the rule that an
 * unavailable measurement is an empty field rather than a zero.
 */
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

    // ---- experiment configuration, supplied per session ----------------------------

    /** Names the experiment, so a retrieved file says what it is. */
    private var sessionLabel = HeartbeatSchema.DEFAULT_SESSION_LABEL

    /**
     * Whether this session should REQUEST the partial wake lock. Experiment 007 runs with
     * it false (control) and 008 with it true (intervention), from the same APK so nothing
     * else can differ between the two.
     */
    private var wakeLockRequested = true

    // ---- instrumentation state -----------------------------------------------------

    private var appVersion: String? = null
    private var bootId: Long? = null
    private var requestedDelayMode: Int? = null
    private var lockAcquiredAtMs: Long? = null
    private var lockReleasedAtMs: Long? = null

    /** When the heartbeat that is about to run was due. Null for the first one. */
    private var expectedHeartbeatAtMs: Long? = null

    private val sampleIntervals = SampleIntervalAccumulator()

    private var transitionSeq = 0

    /**
     * Records power-environment changes AS THEY HAPPEN. A 60-second snapshot can miss a
     * screen that woke and slept again between heartbeats, which would leave a broken run
     * looking clean.
     */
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

            // Scheduling is UNCHANGED from the earlier builds on purpose: altering it
            // would change what experiments 007 and 008 measure relative to 003, 005 and
            // 006. The expected time for the NEXT heartbeat is simply this one plus the
            // interval, which is what makes the delay figure meaningful.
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
                // The control arm. No lock object exists, so lock_held is reported as
                // false rather than unknown: we know it is not held, because none was
                // requested.
                Log.d("SOSwitch", "Wake lock DISABLED for this session (control arm)")
            }

            registerTransitionReceiver()

            val accelerometer =
                sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

            // The MODE constant, not a duration. HeartbeatSchema maps it to microseconds.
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

        // targetSdk is above 33, so the export flag is required. These are protected
        // system broadcasts, so NOT_EXPORTED is correct.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(transitionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(transitionReceiver, filter)
        }
    }

    // ---- power-environment reads; null means NOT MEASURABLE, never false -------------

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

    /** Battery level and plug state from the sticky broadcast. No permission needed. */
    private fun readBattery(): Pair<Boolean?, Int?> = try {
        val status = registerReceiver(
            null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        val plugged = status?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1

        // "On a cable", which is the condition the protocol states, rather than "current
        // is flowing": a full battery on a cable still invalidates an unplugged run.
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

        // Everything is read HERE, on the heartbeat thread, so each value describes the
        // heartbeat instant rather than whenever the IO executor happens to run.
        val timestamp = Instant.now().toString()
        val count = heartbeatCount
        val samples = motionSamples

        val elapsedMillis = firedAtMs - startTime
        val awakeMillis = SystemClock.uptimeMillis() - startAwakeTime
        val sleepMillis = (elapsedMillis - awakeMillis).coerceAtLeast(0L)

        val expected = expectedHeartbeatAtMs
        val delay = HeartbeatSchema.schedulingDelayMs(expected, firedAtMs)

        // isHeld reports that the lock was requested and not released or timed out. It is
        // NOT evidence that the platform honoured it continuously; only the dual clock
        // above can speak to that, which is why both are recorded.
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
            // Not registered, for instance if onStartCommand never ran.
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

        /** Names the experiment this session belongs to, e.g. "exp008-lock-on". */
        const val EXTRA_SESSION_LABEL = "session_label"

        /** False runs the control arm with no partial wake lock. Default true. */
        const val EXTRA_WAKE_LOCK_ENABLED = "wake_lock_enabled"

        private const val HEARTBEAT_INTERVAL_MS = 60_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 40 * 60 * 1000L
    }
}
