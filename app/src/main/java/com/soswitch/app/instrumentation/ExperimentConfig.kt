package com.soswitch.app.instrumentation

// 007 and 008 must differ in one thing only, so both arms come from the same apk and the
// arm is chosen per session. rebuilding between arms would bring back the confound the
// pairing exists to remove
data class ExperimentConfig(
    val label: String,
    val wakeLockEnabled: Boolean
) {
    companion object {

        // a missing wake lock setting means enabled, because every run from 004 onward requested
        // the lock and an ordinary start has to reproduce them. defaulting to disabled would turn
        // an unconfigured run into a control run that looks like every other file
        fun of(rawLabel: String?, rawWakeLockEnabled: Boolean?): ExperimentConfig =
            ExperimentConfig(
                label = HeartbeatSchema.sanitiseLabel(rawLabel),
                wakeLockEnabled = rawWakeLockEnabled ?: true
            )
    }
}
