package com.soswitch.app.instrumentation

// collects the gaps between accelerometer timestamps within one heartbeat interval using a
// fixed amount of memory. at 90 Hz a growing list would add 5400 entries a minute and never
// stop over a 72 hour run, so only capacity gaps are kept for the percentiles while count
// min and max stay exact, and truncated says when the buffer ran out
//
// this is not thread safe on purpose because the sensor callback and the heartbeat both run
// on the main looper. if either moves to its own thread this class has to change
class SampleIntervalAccumulator(private val capacity: Int = DEFAULT_CAPACITY) {

    private val deltas = LongArray(capacity)
    private var retained = 0
    private var total = 0
    private var minNs = Long.MAX_VALUE
    private var maxNs = Long.MIN_VALUE
    private var previousTimestampNs: Long? = null

    var events = 0
        private set

    // some devices report a zero timestamp, so a non positive one is counted as an event but
    // gives no gap rather than an invented one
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
        // a non positive delta means duplicate or out of order delivery, which is counted as
        // an anomaly instead of being treated as a real gap
        if (delta <= 0L) {
            outOfOrder++
            return
        }

        total++
        if (delta < minNs) minNs = delta
        if (delta > maxNs) maxNs = delta
        if (retained < capacity) deltas[retained++] = delta
    }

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

    // the last timestamp is kept so the gap across a heartbeat boundary is still measured,
    // since that is exactly where an interruption in delivery would show up
    fun resetForNextInterval() {
        retained = 0
        total = 0
        events = 0
        outOfOrder = 0
        minNs = Long.MAX_VALUE
        maxNs = Long.MIN_VALUE
    }

    // after unregistering, the next gap would span the outage, so it is forgotten
    fun invalidateContinuity() {
        previousTimestampNs = null
    }

    companion object {
        // 8192 gaps cover a 60 second interval up to about 136 Hz, so the 90 Hz seen in 006 is
        // measured exactly, at a cost of 64 KB
        const val DEFAULT_CAPACITY = 8192
    }
}
