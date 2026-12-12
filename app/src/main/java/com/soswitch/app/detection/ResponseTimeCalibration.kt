
package com.soswitch.app.detection

import kotlin.math.floor
import kotlin.math.ceil

object ResponseTimeCalibration {

    const val MINIMUM_TRIALS = 5

    fun percentile(
        values: List<Double>,
        probability: Double
    ): Double {

        require(values.isNotEmpty())
        require(probability in 0.0..1.0)

        require(values.all {
            it.isFinite() && it >= 0.0
        })

        val sorted = values.sorted()

        val index =
            probability * (sorted.size - 1)

        val lower = floor(index).toInt()
        val upper = ceil(index).toInt()

        val fraction = index - lower

        return sorted[lower] +
                fraction *
                (sorted[upper] - sorted[lower])
    }

    fun calculateCheckInDuration(
        responseTimesSeconds: List<Double>
    ): Long {

        require(
            responseTimesSeconds.size >= MINIMUM_TRIALS
        )

        val p95 = percentile(
            responseTimesSeconds,
            0.95
        )

        val durationSeconds = maxOf(
            30.0,
            1.5 * p95
        )

        val durationMs = ceil(
            durationSeconds * 1000.0
        )

        require(durationMs.isFinite())
        require(durationMs < Long.MAX_VALUE.toDouble())

        return durationMs.toLong()
    }
}
