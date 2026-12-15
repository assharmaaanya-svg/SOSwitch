package com.soswitch.app.instrumentation

// this defines the monitoring log format and the small functions that build its rows
//
// experiment 006 recorded no deep sleep and complete heartbeats but could not say whether
// the wake lock was held or whether the screen was on or the phone was charging, so its
// result could not be attributed to anything. the versioned schema records those conditions
// directly instead of leaving them to guesswork
//
// older files with 4 or 7 columns are never rewritten. each session writes its own file so
// no file mixes formats, and tools/analyse_heartbeats.py reads every generation
//
// a measurement we could not take is written as an empty field and never as 0 or false,
// because treating unknown as no is the mistake that made experiment 006 look better than
// it was
//
// durations are in milliseconds unless the column name says otherwise. sensor intervals stay
// in nanoseconds exactly as SensorEvent.timestamp reports them so nothing is lost before
// analysis
object HeartbeatSchema {

    // version 3 stored the SENSOR_DELAY_GAME mode constant in a column called
    // requested_delay_us, which reads like a 1 microsecond request. version 4 keeps the mode
    // and the documented period in separate columns. the number was bumped instead of
    // quietly changing what a v3 column means, because a schema version should always mean
    // the same thing
    const val SCHEMA_VERSION = 4

    // schema_version comes first so a reader can tell the format before parsing anything else
    val HEARTBEAT_COLUMNS = listOf(
        // identity
        "schema_version", "session_id", "session_label", "app_version", "boot_id",
        // when
        "wall_timestamp", "heartbeat", "uptime_seconds",
        // isHeld only says the lock was requested and not released, so these three clocks
        // are what show whether the cpu really stayed awake
        "elapsed_ms", "awake_ms", "sleep_ms",
        // whether the handler ran when it was supposed to
        "hb_expected_ms", "hb_actual_ms", "hb_delay_ms",
        // what the experiment asked for and what the framework reports back are different
        // questions so both are kept
        "lock_requested", "lock_held", "lock_acquired_at_ms", "lock_released_at_ms",
        // power environment
        "screen_on", "charging", "battery_pct", "power_save", "device_idle",
        "ignoring_battery_optimisations",
        // sensor delivery
        "requested_delay_mode", "requested_delay_us",
        "motion_samples", "sensor_events", "sensor_gap_count",
        "sensor_dt_min_ns", "sensor_dt_median_ns", "sensor_dt_p95_ns", "sensor_dt_max_ns",
        "sensor_dt_truncated", "sensor_out_of_order"
    )

    val HEARTBEAT_HEADER = HEARTBEAT_COLUMNS.joinToString(",")

    // transitions get their own file and are written as they happen, because a screen that
    // turns on and off between two heartbeats would otherwise leave no trace
    val TRANSITION_COLUMNS = listOf(
        "schema_version", "session_id", "session_label",
        "event_seq", "wall_timestamp", "elapsed_ms", "transition", "value"
    )

    val TRANSITION_HEADER = TRANSITION_COLUMNS.joinToString(",")

    const val DEFAULT_SESSION_LABEL = "unlabelled"
    const val MAX_LABEL_LENGTH = 32

    // an unavailable measurement, which is different from 0 and from false
    const val MISSING = ""

    fun flag(value: Boolean?): String = when (value) {
        true -> "1"
        false -> "0"
        null -> MISSING
    }

    fun number(value: Long?): String = value?.toString() ?: MISSING

    fun number(value: Int?): String = value?.toString() ?: MISSING

    // a stray comma or newline would shift every later column and quietly corrupt the file
    fun field(value: String?): String =
        value?.filter { it != ',' && it != '\n' && it != '\r' && it != '"' } ?: MISSING

    // a missing label becomes unlabelled rather than blank so a file never hides which
    // experiment it belongs to
    fun sanitiseLabel(raw: String?): String {
        val cleaned = raw
            ?.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            ?.take(MAX_LABEL_LENGTH)
            .orEmpty()

        return cleaned.ifEmpty { DEFAULT_SESSION_LABEL }
    }

    // this approximates when the phone booted as wall time minus time since boot. it comes
    // from the wall clock so a clock change can alter it without a reboot, which makes it a
    // hint. the reliable sign of a reboot is elapsed time going backwards, and both are
    // recorded so neither has to be trusted alone
    fun bootIdentifier(
        currentTimeMillis: Long,
        elapsedRealtimeMillis: Long,
        quantumMillis: Long = 1000L
    ): Long {
        require(quantumMillis > 0) { "quantumMillis must be positive" }
        return Math.floorDiv(currentTimeMillis - elapsedRealtimeMillis, quantumMillis)
    }

    // these are the documented periods for each delay mode and describe what was requested,
    // not what arrived. the accelerometer is shared and runs at the fastest rate any app asks
    // for, and experiment 006 saw about 90 Hz against a 50 Hz request, so the achieved
    // intervals live in the sensor_dt columns. an unknown mode returns null rather than an
    // invented period
    fun requestedDelayMicroseconds(modeConstant: Int): Int? = when (modeConstant) {
        0 -> 0          // SENSOR_DELAY_FASTEST
        1 -> 20_000     // SENSOR_DELAY_GAME
        2 -> 66_667     // SENSOR_DELAY_UI
        3 -> 200_000    // SENSOR_DELAY_NORMAL
        else -> null
    }

    // the handler cannot really run early so a negative delay is clock noise and is clamped to
    // zero. the first heartbeat has nothing scheduled before it so its delay is unknown
    fun schedulingDelayMs(expectedMillis: Long?, actualMillis: Long): Long? {
        if (expectedMillis == null) return null
        return (actualMillis - expectedMillis).coerceAtLeast(0L)
    }
}
