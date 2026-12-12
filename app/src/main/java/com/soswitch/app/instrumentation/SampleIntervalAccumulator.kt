package com.soswitch.app.instrumentation

/**
 * Collects gaps between consecutive accelerometer event timestamps within one heartbeat
 * interval, in BOUNDED memory.
 *
 * Product code must never grow a list per sensor event; at 90 Hz that is 5400 entries a
 * minute and unbounded over a 72-hour E1 run. This keeps at most [capacity] gaps for the
 * percentiles while tracking count, min and max exactly, and reports [truncated] when the
 * buffer was not enough.
 *
 * NOT thread-safe, deliberately. `onSensorChanged` and the heartbeat runnable both run on
 * the main looper — `SensorManager.registerListener` without an explicit Handler delivers
 * on the main looper, and the heartbeat Handler is constructed with
 * `Looper.getMainLooper()` — so there is one thread and a lock would be noise. If either
 * ever moves to its own thread, this class needs revisiting; that is why the invariant is
 * written down here.
 */
class SampleIntervalAccumulator(private val capacity: Int = DEFAULT_CAPACITY) {

    private val deltas = LongArray(capacity)
    private var retained = 0
    private var total = 0
    private var minNs = Long.MAX_VALUE
    private var maxNs = Long.MIN_VALUE
    private var previousTimestampNs: Long? = null

    /** Number of sensor events recorded since the last [resetForNextInterval]. */
    var events = 0
        private set

    /**
     * @param timestampNs the event's own `SensorEvent.timestamp`, not wall-clock time.
     *   A non-positive timestamp is counted as an event but contributes no gap: some
     *   devices report zero, and a gap computed from it would be fiction.
     */
    fun record(timestampNs: Long) {
        events++

        if (timestampNs <= 0L) {
            previousTimestampNs = null
            return
        }

        val previous = previousTimestampNs
        previousTimestampNs = timestampNs

        if (previous == null) return

        val delta = timestampNs - previous
        // A non-positive delta means out-of-order or duplicate delivery. Counted as an
        // anomaly rather than folded into the statistics as if it were a real gap.
        if (delta <= 0L) {
            outOfOrder++
            return
        }

        total++
        if (delta < minNs) minNs = delta
        if (delta > maxNs) maxNs = delta
        if (retained < capacity) deltas[retained++] = delta
    }

    /** Events delivered out of order or with a duplicate timestamp since the last reset. */
    var outOfOrder = 0
        private set

    fun snapshot(): SampleIntervalStats =
        SampleIntervalStats.from(
            deltas = deltas,
            retainedCount = retained,
            totalCount = total,
            exactMin = if (minNs == Long.MAX_VALUE) 0L else minNs,
            exactMax = if (maxNs == Long.MIN_VALUE) 0L else maxNs
        )

    /**
     * Clears the interval statistics. The last timestamp is deliberately KEPT, so the gap
     * spanning a heartbeat boundary is measured rather than silently dropped — that gap is
     * precisely where a delivery interruption would show up.
     */
    fun resetForNextInterval() {
        retained = 0
        total = 0
        events = 0
        outOfOrder = 0
        minNs = Long.MAX_VALUE
        maxNs = Long.MIN_VALUE
    }

    /** Called when the listener is unregistered: the next gap would span the outage. */
    fun invalidateContinuity() {
        previousTimestampNs = null
    }

    companion object {
        /**
         * 8192 gaps covers a 60-second interval up to ~136 Hz without truncation, so the
         * ~90 Hz seen in Experiment 006 is comfortably exact. 64 KB of longs.
         */
        const val DEFAULT_CAPACITY = 8192
    }
}
