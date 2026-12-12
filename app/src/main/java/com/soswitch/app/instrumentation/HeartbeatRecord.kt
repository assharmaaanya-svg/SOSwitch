package com.soswitch.app.instrumentation

/**
 * One heartbeat row, as data, so the 34-field ordering can be unit-tested instead of
 * being trusted inline in the service. A mismatch between the header and the row would
 * shift every column after the error and silently mislabel the data.
 *
 * Nullable fields mean NOT MEASURED and are written as empty fields, never as zero or
 * false. See [HeartbeatSchema].
 */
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
    /** Fields in exactly the order of [HeartbeatSchema.HEARTBEAT_COLUMNS]. */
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
