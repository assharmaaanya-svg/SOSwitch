package com.soswitch.app.instrumentation

// 006 could only count callbacks, so a steady 90 Hz stream looked the same as a burst of
// batched events flushed at once. gap statistics tell them apart because a burst has many
// near zero gaps and one large one
//
// values are nanoseconds. min max and count are exact, while the median and p95 come from
// the retained gaps only, and truncated says when that was a subset. null means not
// measured, and fewer than two events leave no gap to measure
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

        val NOT_MEASURED = SampleIntervalStats(
            count = 0, minNs = null, medianNs = null, p95Ns = null, maxNs = null,
            retained = 0, truncated = false
        )

        // only the first retainedCount deltas are read, while totalCount min and max cover every
        // gap seen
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

        // linear interpolation on a sorted array with h = p(n-1), the same convention as the
        // response time percentiles. it is written separately so instrumentation does not depend on
        // the detection engine, and as a blend of two sample values it can never exceed the maximum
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
