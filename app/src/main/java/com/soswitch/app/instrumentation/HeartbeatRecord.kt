package com.soswitch.app.instrumentation

// one heartbeat row kept as data so the column order can be tested instead of trusted.
// a mismatch with the header would shift every later column and mislabel the data
data class HeartbeatRecord(
    // identity
    val sessionId: String,
    val sessionLabel: String,
    val appVersion: String?,
    val bootId: Long?,
    // when
    val wallTimestamp: String,
    val heartbeat: Int,
    val uptimeSeconds: Long,
    // dual clock
    val elapsedMs: Long,
    val awakeMs: Long,
    val sleepMs: Long,
    // heartbeat scheduling
    val expectedAtMs: Long?,
    val actualAtMs: Long,
    val delayMs: Long?,
    // wake lock
    val lockRequested: Boolean?,
    val lockHeld: Boolean?,
    val lockAcquiredAtMs: Long?,
    val lockReleasedAtMs: Long?,
    // power environment
    val screenOn: Boolean?,
    val charging: Boolean?,
    val batteryPct: Int?,
    val powerSave: Boolean?,
    val deviceIdle: Boolean?,
    val ignoringBatteryOptimisations: Boolean?,
    // sensor delivery
    val requestedDelayMode: Int?,
    val motionSamples: Long,
    val sensorEvents: Int,
    val intervals: SampleIntervalStats,
    val outOfOrder: Int
) {
    fun toFields(): List<String> = listOf(
        HeartbeatSchema.SCHEMA_VERSION.toString(),
        HeartbeatSchema.field(sessionId),
        HeartbeatSchema.field(sessionLabel),
        HeartbeatSchema.field(appVersion),
        HeartbeatSchema.number(bootId),

        HeartbeatSchema.field(wallTimestamp),
        heartbeat.toString(),
        uptimeSeconds.toString(),

        elapsedMs.toString(),
        awakeMs.toString(),
        sleepMs.toString(),

        HeartbeatSchema.number(expectedAtMs),
        actualAtMs.toString(),
        HeartbeatSchema.number(delayMs),

        HeartbeatSchema.flag(lockRequested),
        HeartbeatSchema.flag(lockHeld),
        HeartbeatSchema.number(lockAcquiredAtMs),
        HeartbeatSchema.number(lockReleasedAtMs),

        HeartbeatSchema.flag(screenOn),
        HeartbeatSchema.flag(charging),
        HeartbeatSchema.number(batteryPct),
        HeartbeatSchema.flag(powerSave),
        HeartbeatSchema.flag(deviceIdle),
        HeartbeatSchema.flag(ignoringBatteryOptimisations),

        HeartbeatSchema.number(requestedDelayMode),
        HeartbeatSchema.number(
            requestedDelayMode?.let { HeartbeatSchema.requestedDelayMicroseconds(it) }
        ),
        motionSamples.toString(),
        sensorEvents.toString(),
        HeartbeatSchema.number(intervals.count),
        HeartbeatSchema.number(intervals.minNs),
        HeartbeatSchema.number(intervals.medianNs),
        HeartbeatSchema.number(intervals.p95Ns),
        HeartbeatSchema.number(intervals.maxNs),
        HeartbeatSchema.flag(intervals.truncated),
        outOfOrder.toString()
    )

    fun toCsvRow(): String = toFields().joinToString(",")
}
