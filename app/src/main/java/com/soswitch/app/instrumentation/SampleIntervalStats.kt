package com.soswitch.app.instrumentation

/**
 * Statistics over the gaps between consecutive accelerometer event timestamps.
 *
 * Experiment 006 could only count callbacks, so a steady 90 Hz stream and a burst of
 * batched events flushed at once were indistinguishable: both produce the same count over
 * the same minute. These statistics separate them, because a burst has many near-zero
 * gaps and one large one.
 *
 * All values are nanoseconds, the unit of `SensorEvent.timestamp`.
 *
 * [minNs], [maxNs] and [count] are EXACT over every interval seen. [medianNs] and [p95Ns]
 * are computed over the retained sample only; when [truncated] is true the accumulator
 * ran out of buffer and the percentiles describe the retained subset, not the whole
 * interval. That distinction is kept rather than hidden, because a percentile over an
 * unknown subset is not the percentile it claims to be.
 *
 * A null value means NOT MEASURED, never zero. Fewer than two events in an interval means
 * there is no gap to measure at all.
 */
data class SampleIntervalStats(
    val count: Int,
    val minNs: Long?,
    val medianNs: Long?,
    val p95Ns: Long?,
    val maxNs: Long?,
    val retained: Int,
    val truncated: Boolean
) {
    companion object {

        /** No events, or one event, so no interval exists. Every statistic is unmeasured. */
        val NOT_MEASURED = SampleIntervalStats(
            count = 0, minNs = null, medianNs = null, p95Ns = null, maxNs = null,
            retained = 0, truncated = false
        )

        /**
         * @param deltas retained gaps, nanoseconds; only the first [retainedCount] are read
         * @param totalCount every gap seen, which may exceed [retainedCount]
         * @param exactMin smallest gap over ALL gaps seen
         * @param exactMax largest gap over ALL gaps seen
         */
        fun from(
            deltas: LongArray,
            retainedCount: Int,
            totalCount: Int,
            exactMin: Long,
            exactMax: Long
        ): SampleIntervalStats {
            if (totalCount <= 0 || retainedCount <= 0) return NOT_MEASURED

            val sorted = deltas.copyOf(retainedCount)
            sorted.sort()

            return SampleIntervalStats(
                count = totalCount,
                minNs = exactMin,
                medianNs = percentile(sorted, 0.50),
                p95Ns = percentile(sorted, 0.95),
                maxNs = exactMax,
                retained = retainedCount,
                truncated = totalCount > retainedCount
            )
        }

        /**
         * Linear-interpolated percentile over a SORTED array, zero-based:
         * `h = p(n-1)`, `q = x[floor(h)] + (h - floor(h)) * (x[ceil(h)] - x[floor(h)])`.
         *
         * The same convention the project already uses for response-time percentiles, so
         * the codebase has one definition of "percentile" rather than two. Implemented
         * separately on purpose: this is instrumentation and must not depend on the
         * detection engine.
         *
         * The result is a convex combination of two sample values, so it can never exceed
         * the sample maximum.
         */
        fun percentile(sorted: LongArray, probability: Double): Long? {
            if (sorted.isEmpty()) return null
            if (sorted.size == 1) return sorted[0]

            val h = probability * (sorted.size - 1)
            val lower = kotlin.math.floor(h).toInt()
            val upper = kotlin.math.ceil(h).toInt()
            if (lower == upper) return sorted[lower]

            val weight = h - lower
            val span = (sorted[upper] - sorted[lower]).toDouble()
            return sorted[lower] + Math.round(weight * span)
        }
    }
}
