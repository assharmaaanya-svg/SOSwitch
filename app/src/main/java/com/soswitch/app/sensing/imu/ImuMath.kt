package com.soswitch.app.sensing.imu

import kotlin.math.acos
import kotlin.math.sqrt

// the defined value of standard gravity, used only to express accelerations in g
const val STANDARD_GRAVITY = 9.80665

data class ImuSample(
    val timestampNs: Long,
    val ax: Double,
    val ay: Double,
    val az: Double
) {
    val svm: Double get() = ImuMath.svm(ax, ay, az)
}

data class Vector3(val x: Double, val y: Double, val z: Double) {
    val norm: Double get() = sqrt(x * x + y * y + z * z)
    infix fun dot(o: Vector3): Double = x * o.x + y * o.y + z * o.z
}

object ImuMath {

    // below this length a vector has no usable direction
    const val ZERO_NORM = 1e-9

    fun svm(ax: Double, ay: Double, az: Double): Double = sqrt(ax * ax + ay * ay + az * az)

    fun toG(metresPerSecondSquared: Double): Double = metresPerSecondSquared / STANDARD_GRAVITY

    fun gravityAlpha(tauSeconds: Double, dtSeconds: Double): Double {
        require(tauSeconds.isFinite() && tauSeconds > 0.0) { "tau must be finite and positive" }
        require(dtSeconds.isFinite() && dtSeconds > 0.0) { "dt must be finite and positive" }
        return tauSeconds / (tauSeconds + dtSeconds)
    }

    // returns null when either vector is too short to have a direction, because an angle
    // to a zero vector does not exist. the clamp stops rounding pushing the cosine just past
    // one, where acos would return NaN
    fun angleDegrees(u: Vector3, v: Vector3): Double? {
        val nu = u.norm
        val nv = v.norm
        if (nu < ZERO_NORM || nv < ZERO_NORM) return null
        val cos = ((u dot v) / (nu * nv)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(cos))
    }

    // population form, dividing by n, because the window is the whole of what is described
    fun populationStd(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val mean = values.sum() / values.size
        var squares = 0.0
        for (v in values) {
            val d = v - mean
            squares += d * d
        }
        return sqrt(squares / values.size)
    }

    fun meanVector(samples: List<ImuSample>): Vector3? {
        if (samples.isEmpty()) return null
        var x = 0.0
        var y = 0.0
        var z = 0.0
        for (s in samples) {
            x += s.ax
            y += s.ay
            z += s.az
        }
        val n = samples.size.toDouble()
        return Vector3(x / n, y / n, z / n)
    }
}

// the architecture's first order low pass, with alpha recomputed from each measured interval
class GravityFilter(private val tauSeconds: Double = 1.0) {

    init {
        require(tauSeconds.isFinite() && tauSeconds > 0.0) { "tau must be finite and positive" }
    }

    var gravity: Vector3? = null
        private set
    var ignoredSamples: Int = 0
        private set
    private var lastNs: Long? = null

    fun update(sample: ImuSample): Vector3? {
        val previous = lastNs
        val g = gravity
        if (previous == null || g == null) {
            gravity = Vector3(sample.ax, sample.ay, sample.az)
            lastNs = sample.timestampNs
            return gravity
        }
        val dtNs = sample.timestampNs - previous
        if (dtNs <= 0L) {
            ignoredSamples++
            return g
        }
        val alpha = ImuMath.gravityAlpha(tauSeconds, dtNs / 1e9)
        gravity = Vector3(
            alpha * g.x + (1 - alpha) * sample.ax,
            alpha * g.y + (1 - alpha) * sample.ay,
            alpha * g.z + (1 - alpha) * sample.az
        )
        lastNs = sample.timestampNs
        return gravity
    }
}
