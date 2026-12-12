package com.soswitch.app.instrumentation

/**
 * Schema version 3 of the monitoring log, and the pure functions that build its rows.
 *
 * WHY THERE IS A VERSION AT ALL. Experiment 006 recorded zero deep sleep and 100%
 * heartbeat completeness, yet could not establish whether the wake lock was held, whether
 * the screen was on, or whether the device was on a cable. The result was unattributable.
 * Version 3 records the test condition as MEASUREMENT rather than leaving it to inference.
 *
 * HISTORICAL FILES ARE NOT TOUCHED. Generations 1 (4 columns) and 2 (7 columns) remain
 * readable exactly as written; see tools/analyse_heartbeats.py, which dispatches on the
 * presence of the `schema_version` column and otherwise on column count. Each session
 * writes its own UUID-named file, so no file ever mixes generations.
 *
 * MISSING IS NOT ZERO. Every field that can be unavailable is nullable, and a null is
 * written as an EMPTY FIELD, never as 0 or false. `device_idle` is empty on a device whose
 * platform cannot report it; that is different from reporting "not idle". A reader that
 * treats empty as zero would convert "we do not know" into "the answer is no", which is the
 * exact error that made Experiment 006 look better than it was.
 *
 * UNITS. Durations in milliseconds unless the name says otherwise. Sensor interval
 * statistics are in NANOSECONDS, stored exactly as `SensorEvent.timestamp` reports them,
 * with no conversion, so nothing is lost before analysis.
 */
object HeartbeatSchema {

    /**
     * Version 4, 12 December 2026. Version 3 had one defect, found on the device within
     * minutes of first use: its `requested_delay_us` column stored
     * `SensorManager.SENSOR_DELAY_GAME`, whose value is the MODE CONSTANT 1, not a
     * duration in microseconds. A column named `_us` holding an enum ordinal would
     * mislead any analysis that took the name at face value.
     *
     * Version 4 splits them: `requested_delay_mode` holds the constant, and
     * `requested_delay_us` holds the documented microsecond period for that mode. The
     * version is bumped rather than the meaning of a v3 column being quietly changed,
     * because a schema version has to mean a fixed thing. Only one throwaway diagnostic
     * file was ever written as v3; it remains correctly interpretable, and
     * tools/analyse_heartbeats.py knows about the quirk.
     */
    const val SCHEMA_VERSION = 4

    /**
     * `schema_version` is deliberately FIRST so a reader can branch before parsing
     * anything else.
     */
    val HEARTBEAT_COLUMNS = listOf(
        // identity
        "schema_version", "session_id", "session_label", "app_version", "boot_id",
        // when
        "wall_timestamp", "heartbeat", "uptime_seconds",
        // the dual clock, retained from generation 2. isHeld says the lock was REQUESTED
        // and not released; only these three say whether the CPU actually stayed awake.
        "elapsed_ms", "awake_ms", "sleep_ms",
        // heartbeat scheduling: did the handler run when it was supposed to?
        "hb_expected_ms", "hb_actual_ms", "hb_delay_ms",
        // wake lock: requested state is the experiment's independent variable; held state
        // is what the framework reports back. They are different questions.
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

    /**
     * Transitions are logged as they happen, in their own file. A 60-second snapshot can
     * miss a screen that came on and went off again between heartbeats, which would leave
     * the run looking clean while the condition was broken.
     */
    val TRANSITION_COLUMNS = listOf(
        "schema_version", "session_id", "session_label",
        "event_seq", "wall_timestamp", "elapsed_ms", "transition", "value"
    )

    val TRANSITION_HEADER = TRANSITION_COLUMNS.joinToString(",")

    const val DEFAULT_SESSION_LABEL = "unlabelled"
    const val MAX_LABEL_LENGTH = 32

    /** An unavailable measurement. Distinct from "0" and from "false". */
    const val MISSING = ""

    /** Writes a boolean as 1/0, and an unknown as [MISSING]. */
    fun flag(value: Boolean?): String = when (value) {
        true -> "1"
        false -> "0"
        null -> MISSING
    }

    /** Writes a number, or [MISSING] when it was not measured. */
    fun number(value: Long?): String = value?.toString() ?: MISSING

    fun number(value: Int?): String = value?.toString() ?: MISSING

    /**
     * Keeps a value safe inside a comma-separated field. A comma or newline would shift
     * every column after it and silently corrupt the file.
     */
    fun field(value: String?): String =
        value?.filter { it != ',' && it != '\n' && it != '\r' && it != '"' } ?: MISSING

    /**
     * Restricts an experiment label to characters that cannot disturb the CSV, and bounds
     * its length. An empty or absent label becomes [DEFAULT_SESSION_LABEL] rather than an
     * empty field, because "which experiment is this" should never be silently blank.
     */
    fun sanitiseLabel(raw: String?): String {
        val cleaned = raw
            ?.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            ?.take(MAX_LABEL_LENGTH)
            .orEmpty()

        return cleaned.ifEmpty { DEFAULT_SESSION_LABEL }
    }

    /**
     * Identifies the boot the session belongs to, as approximate boot wall-clock time:
     * `currentTimeMillis - elapsedRealtime`, quantised to [quantumMillis].
     *
     * CAVEAT, and it matters for interpretation: this is derived from the WALL clock, so
     * setting the clock or an NTP correction changes it without a reboot. It is therefore
     * a hint, not proof. The reliable reboot signal is `elapsed_ms` against
     * `hb_actual_ms`: monotonic time since boot cannot decrease without one. Both are
     * recorded so a reader can cross-check rather than trust either alone.
     */
    fun bootIdentifier(
        currentTimeMillis: Long,
        elapsedRealtimeMillis: Long,
        quantumMillis: Long = 1000L
    ): Long {
        require(quantumMillis > 0) { "quantumMillis must be positive" }
        return Math.floorDiv(currentTimeMillis - elapsedRealtimeMillis, quantumMillis)
    }

    /**
     * The nominal sampling period, in microseconds, for one of SensorManager's four
     * delay MODE constants.
     *
     * These are the periods the platform documents for each mode. They are what was
     * REQUESTED, not what was delivered: the rate is a hint, the accelerometer is shared
     * between clients, and the hardware delivers at the fastest rate any client asked
     * for. Experiment 006 showed delivery at roughly 90 Hz against a 50 Hz request, so
     * the requested period must never be read as the achieved one. The achieved intervals
     * are the `sensor_dt_*` columns.
     *
     * Returns null for an unrecognised constant, since an unknown mode has no documented
     * period and inventing one would be worse than recording that it is unknown.
     */
    fun requestedDelayMicroseconds(modeConstant: Int): Int? = when (modeConstant) {
        0 -> 0          // SENSOR_DELAY_FASTEST: as fast as the sensor supplies
        1 -> 20_000     // SENSOR_DELAY_GAME
        2 -> 66_667     // SENSOR_DELAY_UI
        3 -> 200_000    // SENSOR_DELAY_NORMAL
        else -> null
    }

    /**
     * How late the heartbeat ran, in milliseconds. Negative values are clamped to zero:
     * the handler cannot genuinely run early, so a negative figure is clock noise and
     * reporting it as a negative delay would be misleading.
     *
     * Returns null when the expected time is unknown, which is the case for the first
     * heartbeat of a session, since nothing was scheduled before it.
     */
    fun schedulingDelayMs(expectedMillis: Long?, actualMillis: Long): Long? {
        if (expectedMillis == null) return null
        return (actualMillis - expectedMillis).coerceAtLeast(0L)
    }
}
