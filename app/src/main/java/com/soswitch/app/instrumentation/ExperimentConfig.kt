package com.soswitch.app.instrumentation

/**
 * Which experiment arm a monitoring session belongs to.
 *
 * Experiments 007 and 008 are a paired comparison that must differ in ONE thing only, so
 * both arms run from the SAME APK and the arm is chosen per session rather than per build.
 * A rebuild between arms would reintroduce the very confound the pairing exists to remove.
 */
data class ExperimentConfig(
    val label: String,
    val wakeLockEnabled: Boolean
) {
    companion object {

        /**
         * @param rawLabel the requested experiment name, or null when none was given
         * @param rawWakeLockEnabled the requested arm, or null when none was given
         *
         * An ABSENT wake-lock setting defaults to ENABLED. That default is deliberate and
         * load-bearing: every earlier experiment from 004 onward ran with the lock
         * requested, so an ordinary Start must reproduce them. A default of "disabled"
         * would mean an unconfigured run silently became a control-arm run, and the
         * resulting file would look like every other file.
         */
        fun of(rawLabel: String?, rawWakeLockEnabled: Boolean?): ExperimentConfig =
            ExperimentConfig(
                label = HeartbeatSchema.sanitiseLabel(rawLabel),
                wakeLockEnabled = rawWakeLockEnabled ?: true
            )
    }
}
