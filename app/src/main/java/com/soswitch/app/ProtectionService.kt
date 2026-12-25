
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
import com.soswitch.app.instrumentation.LeaseLock
import com.soswitch.app.instrumentation.MonitoringFacts
import com.soswitch.app.instrumentation.MonitoringStatus
import com.soswitch.app.instrumentation.MonitoringStatusRule
import com.soswitch.app.instrumentation.RenewalOutcome
import com.soswitch.app.instrumentation.WakeLockLease
import com.soswitch.app.instrumentation.SampleIntervalAccumulator
import com.soswitch.app.instrumentation.x1.X1Encoder
import com.soswitch.app.instrumentation.x1.X1Header
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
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
    private var lease: WakeLockLease? = null
    private var lastSampleAtMs: Long? = null
    private var status = MonitoringStatus.STOPPED

    // x1 raw recording, null unless the developer extra asked for it. the encoder lives on
    // the main looper with the sensor callback and the stream only on the writer thread
    private var x1: X1Encoder? = null
    private var x1CapLogged = false
    private var x1Output: OutputStream? = null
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
            renewLease()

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
                val newLease = WakeLockLease(
                    platformLock("SOSwitch:Monitoring:a"),
                    platformLock("SOSwitch:Monitoring:b"),
                    LEASE_MS
                ) { e -> logTransition("lock_release_error", e.javaClass.simpleName) }
                lease = newLease
                val held = newLease.start()
                lockAcquiredAtMs = SystemClock.elapsedRealtime()
                if (!held) logTransition("lock_start_failed", "1")
                Log.d("SOSwitch", "Wake lock lease started: $held")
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

            if (intent?.getBooleanExtra(EXTRA_X1_RECORD, false) == true) {
                startX1(accelerometer, intent.getStringExtra(EXTRA_X1_CONDITIONS))
            }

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

        updateStatus(now)

        MonitoringState.update(
            MonitoringSnapshot(
                running = running,
                accelerometerRegistered = running && accelerometerRegistered,
                uptimeSeconds = uptime,
                heartbeatCount = heartbeatCount,
                motionSamples = motionSamples,
                sampleRateHz = if (running) sampleRateHz else null,
                status = status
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
        val lockHeld = if (wakeLockRequested) lease?.isHeld else false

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

        // a transition raised while the service is being destroyed must not crash it
        if (logWriter.isShutdown) return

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

    private fun platformLock(tag: String): LeaseLock {
        val lock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag).apply {
            setReferenceCounted(false)
        }
        return object : LeaseLock {
            override val isHeld: Boolean get() = lock.isHeld
            override fun acquire(timeoutMs: Long) = lock.acquire(timeoutMs)
            override fun release() = lock.release()
        }
    }

    private fun renewLease() {
        when (lease?.renew()) {
            RenewalOutcome.RENEWED_AFTER_LAPSE -> logTransition("lock_lapsed_before_renewal", "1")
            RenewalOutcome.FAILED -> logTransition("lock_renew_failed", "1")
            else -> {}
        }
    }

    // the status separates the heartbeat from sensor delivery and from detection, which is
    // not connected yet, and the notification shows it so a fault is not hidden behind the
    // word active
    private fun updateStatus(nowMs: Long) {
        val next = MonitoringStatusRule.evaluate(
            MonitoringFacts(
                running = running,
                lockRequested = wakeLockRequested,
                lockHeld = lease?.isHeld,
                sensorRegistered = accelerometerRegistered,
                msSinceLastSample = lastSampleAtMs?.let { nowMs - it },
                detectionConnected = false
            )
        )
        if (next == status) return
        status = next
        // after stop the writer is shut down and session_stop already records the end
        if (!running) return
        logTransition("status", next.name)
        getSystemService(NotificationManager::class.java).notify(1, createNotification())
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
            .setContentText(status.notificationText)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    override fun onSensorChanged(event: SensorEvent) {
        motionSamples++
        lastSampleAtMs = SystemClock.elapsedRealtime()
        sampleIntervals.record(event.timestamp)

        x1?.let {
            val accepted = it.add(
                event.timestamp,
                SystemClock.elapsedRealtimeNanos(),
                event.values[0],
                event.values[1],
                event.values[2]
            )
            if (!accepted && !x1CapLogged) {
                x1CapLogged = true
                logTransition("x1_capped", it.recordsWritten.toString())
            }
        }
    }

    // x1 is diagnostic only. it never feeds detection, is off unless the developer extra turns
    // it on, and writes to no_backup so decision 0005 keeps it out of cloud backup and device
    // transfer. the cap is half the free space or X1_MAX_BYTES, whichever is smaller, so a long
    // recording cannot fill the phone
    private fun startX1(sensor: Sensor?, conditions: String?) {
        if (sensor == null) {
            logTransition("x1_not_started", "no_accelerometer")
            return
        }
        val dir = noBackupFilesDir
        val maxBytes = minOf(X1_MAX_BYTES, dir.usableSpace / 2)
        val blockRecords = X1Encoder.DEFAULT_BLOCK_RECORDS
        val header = X1Header(
            sessionId = sessionId,
            sessionLabel = sessionLabel,
            appVersion = appVersion,
            deviceManufacturer = Build.MANUFACTURER,
            deviceModel = Build.MODEL,
            androidSdk = Build.VERSION.SDK_INT,
            sensorName = sensor.name,
            sensorVendor = sensor.vendor,
            sensorMaxRangeMs2 = sensor.maximumRange,
            sensorResolutionMs2 = sensor.resolution,
            sensorMinDelayUs = sensor.minDelay,
            sensorMaxDelayUs = sensor.maxDelay,
            sensorFifoMaxEventCount = sensor.fifoMaxEventCount,
            requestedDelayMode = requestedDelayMode,
            requestedDelayUs = requestedDelayMode?.let { HeartbeatSchema.requestedDelayMicroseconds(it) },
            conditions = conditions,
            startedElapsedNs = SystemClock.elapsedRealtimeNanos(),
            startedWallUtc = Instant.now().toString(),
            blockRecords = blockRecords,
            maxBytes = maxBytes
        )
        val encoder = try {
            X1Encoder(header.toJson(), blockRecords, maxBytes) { bytes -> writeX1(bytes) }
        } catch (e: IllegalArgumentException) {
            logTransition("x1_not_started", "low_space")
            return
        }
        val file = File(dir, "x1-$sessionId.bin")
        logWriter.execute {
            try {
                x1Output = FileOutputStream(file)
            } catch (e: IOException) {
                Log.w("SOSwitch", "x1 file could not be opened", e)
                handler.post { logTransition("x1_write_failed", "open") }
            }
        }
        encoder.begin()
        x1 = encoder
        logTransition("x1_started", file.name)
    }

    private fun writeX1(bytes: ByteArray) {
        if (logWriter.isShutdown) return
        logWriter.execute {
            val out = x1Output ?: return@execute
            try {
                out.write(bytes)
            } catch (e: IOException) {
                // a failed write leaves a gap the reader reports as truncation or corruption, so
                // the stream is dropped instead of writing later blocks after the hole
                Log.w("SOSwitch", "x1 write failed", e)
                x1Output = null
                try { out.close() } catch (_: IOException) {}
                handler.post { logTransition("x1_write_failed", "write") }
            }
        }
    }

    private fun finishX1() {
        val encoder = x1 ?: return
        encoder.finish()
        logTransition("x1_finished", "${encoder.recordsWritten},${encoder.recordsRefused}")
        x1 = null
        logWriter.execute {
            try {
                x1Output?.close()
            } catch (e: IOException) {
                Log.w("SOSwitch", "x1 close failed", e)
            }
            x1Output = null
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
    }

    override fun onDestroy() {
        logTransition("session_stop", "ondestroy")

        lease?.let {
            val wasHeld = it.isHeld
            it.stop()
            if (wasHeld) {
                lockReleasedAtMs = SystemClock.elapsedRealtime()
                logTransition("lock_released", HeartbeatSchema.number(lockReleasedAtMs))
            }
        }
        lease = null

        Log.d("SOSwitch", "Wake lock released")

        handler.removeCallbacks(heartbeat)
        handler.removeCallbacks(liveUpdate)

        sensorManager.unregisterListener(this)
        sampleIntervals.invalidateContinuity()
        finishX1()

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

        // x1 raw recording, false unless given. conditions is free text kept in the file header
        const val EXTRA_X1_RECORD = "x1_record"
        const val EXTRA_X1_CONDITIONS = "x1_conditions"

        // about 2.5 days at the 67 Hz measured in 011 and 013
        private const val X1_MAX_BYTES = 400L * 1024 * 1024

        private const val HEARTBEAT_INTERVAL_MS = 60_000L

        // decision 0019: three heartbeat intervals, so one late heartbeat never drops the lock
        // and a stopped heartbeat frees it within three minutes of the last renewal
        private const val LEASE_MS = 3 * HEARTBEAT_INTERVAL_MS
    }
}
