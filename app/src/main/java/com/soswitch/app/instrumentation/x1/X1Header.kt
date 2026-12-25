package com.soswitch.app.instrumentation.x1

// what x1 records about the session and the sensor once, at the start of the file. a value
// the platform did not give is written as json null, never as 0, for the same reason the
// heartbeat log leaves unknown fields empty
//
// device model and sensor details are recorded because X1 is about this hardware. nothing
// here identifies the person carrying the phone
data class X1Header(
    val sessionId: String,
    val sessionLabel: String,
    val appVersion: String?,
    val deviceManufacturer: String?,
    val deviceModel: String?,
    val androidSdk: Int?,
    val sensorName: String?,
    val sensorVendor: String?,
    val sensorMaxRangeMs2: Float?,
    val sensorResolutionMs2: Float?,
    val sensorMinDelayUs: Int?,
    val sensorMaxDelayUs: Int?,
    val sensorFifoMaxEventCount: Int?,
    val requestedDelayMode: Int?,
    val requestedDelayUs: Int?,
    val conditions: String?,
    val startedElapsedNs: Long,
    val startedWallUtc: String?,
    val blockRecords: Int,
    val maxBytes: Long
) {
    // keys are written in a fixed order so the same header always gives the same bytes, which
    // the hash chain and the cross language golden file both rely on
    fun toJson(): String {
        val fields = listOf(
            "format" to str("soswitch-x1"),
            "format_version" to X1Format.FORMAT_VERSION.toString(),
            "session_id" to str(sessionId),
            "session_label" to str(sessionLabel),
            "app_version" to str(appVersion),
            "device_manufacturer" to str(deviceManufacturer),
            "device_model" to str(deviceModel),
            "android_sdk" to num(androidSdk),
            "sensor_name" to str(sensorName),
            "sensor_vendor" to str(sensorVendor),
            "sensor_max_range_ms2" to num(sensorMaxRangeMs2),
            "sensor_resolution_ms2" to num(sensorResolutionMs2),
            "sensor_min_delay_us" to num(sensorMinDelayUs),
            "sensor_max_delay_us" to num(sensorMaxDelayUs),
            "sensor_fifo_max_event_count" to num(sensorFifoMaxEventCount),
            "requested_delay_mode" to num(requestedDelayMode),
            "requested_delay_us" to num(requestedDelayUs),
            "conditions" to str(conditions),
            "started_elapsed_ns" to startedElapsedNs.toString(),
            "started_wall_utc" to str(startedWallUtc),
            "block_records" to blockRecords.toString(),
            "max_bytes" to maxBytes.toString()
        )
        return fields.joinToString(",", "{", "}") { (k, v) -> "\"$k\":$v" }
    }

    companion object {
        fun str(value: String?): String {
            if (value == null) return "null"
            val out = StringBuilder("\"")
            for (c in value) {
                when {
                    c == '"' -> out.append("\\\"")
                    c == '\\' -> out.append("\\\\")
                    c == '\n' -> out.append("\\n")
                    c == '\r' -> out.append("\\r")
                    c == '\t' -> out.append("\\t")
                    c < ' ' -> out.append(String.format("\\u%04x", c.code))
                    else -> out.append(c)
                }
            }
            return out.append('"').toString()
        }

        // a float range of NaN or infinity cannot be json, so it becomes null rather than an
        // invalid file
        fun num(value: Number?): String = when (value) {
            null -> "null"
            is Float -> if (value.isFinite()) value.toString() else "null"
            is Double -> if (value.isFinite()) value.toString() else "null"
            else -> value.toString()
        }
    }
}
