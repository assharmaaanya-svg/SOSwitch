package com.soswitch.app.sensing.imu

import kotlin.math.abs

// every window and threshold follows docs/specs/imu-features-v1.md, where the four
// interpretations of the architecture are explained. the gate is the architecture's
// illustrative 2.5 g and nothing here is calibrated
data class ImpactFeatureConfig(
    val gateG: Double = 2.5,
    val peakSearchS: Double = 0.5,
    val preImpactS: Double = 1.0,
    val jerkAfterS: Double = 0.5,
    val gravityOffsetS: Double = 2.0,
    val gravityWindowS: Double = 1.0,
    val stillnessStartS: Double = 1.0,
    val stillnessEndS: Double = 3.0,
    val maxGapMs: Double = 100.0
) {
    init {
        require(gateG.isFinite() && gateG > 1.0) { "the gate must sit above resting gravity" }
        require(peakSearchS > 0 && preImpactS > 0 && jerkAfterS >= 0) { "windows must be positive" }
        require(gravityOffsetS > 0 && gravityWindowS > 0) { "gravity windows must be positive" }
        require(stillnessEndS > stillnessStartS && stillnessStartS >= 0) { "stillness window is empty" }
        require(maxGapMs > 0) { "the gap limit must be positive" }
    }

    // how far either side of the peak the extractor needs samples
    val reachS: Double get() = maxOf(gravityOffsetS + gravityWindowS, stillnessEndS, preImpactS)
}

data class ImpactFeatures(
    val peakTimestampNs: Long,
    val peakSvmG: Double,
    val preImpactMinSvmG: Double?,
    val jerkGPerS: Double?,
    val orientationChangeDeg: Double?,
    val postStillnessStdG: Double?,
    val maxGapMs: Double,
    val invalidReason: String?
) {
    val valid: Boolean get() = invalidReason == null
}

object ImpactFeatureExtractor {

    private fun ns(seconds: Double): Long = (seconds * 1e9).toLong()

    // samples must be in timestamp order. the peak is the largest svm in the search window
    // that starts at the crossing, the earliest if two are equal
    fun findPeak(samples: List<ImuSample>, crossingIndex: Int, config: ImpactFeatureConfig): Int {
        val start = samples[crossingIndex].timestampNs
        val end = start + ns(config.peakSearchS)
        var best = crossingIndex
        var i = crossingIndex + 1
        while (i < samples.size && samples[i].timestampNs <= end) {
            if (samples[i].svm > samples[best].svm) best = i
            i++
        }
        return best
    }

    fun extract(samples: List<ImuSample>, peakIndex: Int, config: ImpactFeatureConfig): ImpactFeatures {
        val peak = samples[peakIndex]
        val tp = peak.timestampNs

        fun between(fromNs: Long, toNs: Long, includeFrom: Boolean, includeTo: Boolean) =
            samples.filter {
                val t = it.timestampNs
                (if (includeFrom) t >= fromNs else t > fromNs) && (if (includeTo) t <= toNs else t < toNs)
            }

        val pre = between(tp - ns(config.preImpactS), tp, includeFrom = true, includeTo = false)
        val preMin = pre.minOfOrNull { ImuMath.toG(it.svm) }

        val jerkWindow = between(tp - ns(config.preImpactS), tp + ns(config.jerkAfterS), true, true)
        var jerk: Double? = null
        for (k in 1 until jerkWindow.size) {
            val dtNs = jerkWindow[k].timestampNs - jerkWindow[k - 1].timestampNs
            if (dtNs <= 0) continue
            val value = abs(ImuMath.toG(jerkWindow[k].svm) - ImuMath.toG(jerkWindow[k - 1].svm)) / (dtNs / 1e9)
            if (jerk == null || value > jerk) jerk = value
        }

        val offset = ns(config.gravityOffsetS)
        val width = ns(config.gravityWindowS)
        val gPre = ImuMath.meanVector(between(tp - offset - width, tp - offset, true, false))
        val gPost = ImuMath.meanVector(between(tp + offset, tp + offset + width, false, true))
        val angle = if (gPre != null && gPost != null) ImuMath.angleDegrees(gPre, gPost) else null

        val still = between(tp + ns(config.stillnessStartS), tp + ns(config.stillnessEndS), false, true)
        val stillness = ImuMath.populationStd(still.map { ImuMath.toG(it.svm) })

        val reach = ns(config.reachS)
        val span = between(tp - reach, tp + reach, true, true)
        var maxGapNs = 0L
        for (k in 1 until span.size) {
            maxGapNs = maxOf(maxGapNs, span[k].timestampNs - span[k - 1].timestampNs)
        }
        val maxGapMs = maxGapNs / 1e6
        val reason = when {
            span.isEmpty() || span.first().timestampNs > tp - reach + ns(config.maxGapMs / 1000) ->
                "signal does not reach ${config.reachS} s before the impact"
            span.last().timestampNs < tp + reach - ns(config.maxGapMs / 1000) ->
                "signal does not reach ${config.reachS} s after the impact"
            maxGapMs > config.maxGapMs -> "gap of $maxGapMs ms inside the feature window"
            else -> null
        }

        return ImpactFeatures(
            peakTimestampNs = tp,
            peakSvmG = ImuMath.toG(peak.svm),
            preImpactMinSvmG = preMin,
            jerkGPerS = jerk,
            orientationChangeDeg = angle,
            postStillnessStdG = stillness,
            maxGapMs = maxGapMs,
            invalidReason = reason
        )
    }
}

// keeps only as much signal as one feature vector needs, so memory stays bounded however
// long monitoring runs. one crossing yields one feature vector, and no new candidate opens
// until it has been emitted
class ImpactCandidateDetector(private val config: ImpactFeatureConfig = ImpactFeatureConfig()) {

    private val buffer = ArrayDeque<ImuSample>()
    private var crossingNs: Long? = null
    var outOfOrderSamples: Int = 0
        private set

    // a sensor value that is NaN or infinite says nothing about motion, so it is counted and
    // dropped before it can reach a window. the gap it leaves is then judged by the gap rule
    var invalidSamples: Int = 0
        private set

    private fun ns(seconds: Double): Long = (seconds * 1e9).toLong()

    fun bufferedSamples(): Int = buffer.size

    fun add(sample: ImuSample): ImpactFeatures? {
        if (!(sample.ax.isFinite() && sample.ay.isFinite() && sample.az.isFinite())) {
            invalidSamples++
            return null
        }
        val last = buffer.lastOrNull()
        if (last != null && sample.timestampNs <= last.timestampNs) {
            outOfOrderSamples++
            return null
        }
        buffer.addLast(sample)

        val crossing = crossingNs
        if (crossing == null) {
            if (ImuMath.toG(sample.svm) > config.gateG) crossingNs = sample.timestampNs
            trim(sample.timestampNs - ns(config.reachS) - ns(config.peakSearchS))
            return null
        }

        val list = buffer.toList()
        val crossingIndex = list.indexOfFirst { it.timestampNs == crossing }
        val peakIndex = ImpactFeatureExtractor.findPeak(list, crossingIndex, config)
        val peakNs = list[peakIndex].timestampNs
        val searchClosed = sample.timestampNs > crossing + ns(config.peakSearchS)
        if (!searchClosed || sample.timestampNs < peakNs + ns(config.reachS)) return null

        val features = ImpactFeatureExtractor.extract(list, peakIndex, config)
        crossingNs = null
        trim(sample.timestampNs - ns(config.reachS) - ns(config.peakSearchS))
        return features
    }

    private fun trim(oldestKeptNs: Long) {
        while (buffer.isNotEmpty() && buffer.first().timestampNs < oldestKeptNs) buffer.removeFirst()
    }
}
