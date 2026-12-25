package com.soswitch.app.instrumentation

// 007 and 008 must differ in one thing only, so both arms come from the same apk and the
// arm is chosen per session. rebuilding between arms would bring back the confound the
// pairing exists to remove
data class ExperimentConfig(
    val label: String,
    val wakeLockEnabled: Boolean,
    val x1Record: Boolean = false,
    val x1Conditions: String? = null
) {
    companion object {

        // a missing wake lock setting means enabled, because every run from 004 onward requested
        // the lock and an ordinary start has to reproduce them. defaulting to disabled would turn
        // an unconfigured run into a control run that looks like every other file
        // x1 raw recording is personal motion data, so it is never on unless asked for
        fun of(
            rawLabel: String?,
            rawWakeLockEnabled: Boolean?,
            rawX1Record: Boolean? = null,
            rawX1Conditions: String? = null
        ): ExperimentConfig =
            ExperimentConfig(
                label = HeartbeatSchema.sanitiseLabel(rawLabel),
                wakeLockEnabled = rawWakeLockEnabled ?: true,
                x1Record = rawX1Record ?: false,
                x1Conditions = rawX1Conditions?.take(MAX_CONDITIONS_LENGTH)
            )

        const val MAX_CONDITIONS_LENGTH = 500
    }
}
