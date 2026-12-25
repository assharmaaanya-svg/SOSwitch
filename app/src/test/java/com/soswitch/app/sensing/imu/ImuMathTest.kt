package com.soswitch.app.sensing.imu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class ImuMathTest {

    private val tol = 1e-9

    @Test
    fun svmOfThreeFourTwelveIsThirteen() {
        assertEquals(13.0, ImuMath.svm(3.0, 4.0, 12.0), tol)
        assertEquals(1.3256310768713069, ImuMath.toG(13.0), tol)
    }

    @Test
    fun svmDoesNotDependOnOrientation() {
        val flat = ImuMath.svm(0.0, 0.0, STANDARD_GRAVITY)
        val edge = ImuMath.svm(STANDARD_GRAVITY, 0.0, 0.0)
        val tilted = ImuMath.svm(STANDARD_GRAVITY / sqrt(3.0), STANDARD_GRAVITY / sqrt(3.0), STANDARD_GRAVITY / sqrt(3.0))
        assertEquals(1.0, ImuMath.toG(flat), tol)
        assertEquals(1.0, ImuMath.toG(edge), tol)
        assertEquals(1.0, ImuMath.toG(tilted), tol)
    }

    @Test
    fun alphaAtFiftyHertzIsOneOverOnePointZeroTwo() {
        assertEquals(1.0 / 1.02, ImuMath.gravityAlpha(1.0, 0.02), tol)
        assertEquals(0.980392156862745, ImuMath.gravityAlpha(1.0, 0.02), tol)
    }

    @Test
    fun alphaRejectsNonPositiveOrNonFiniteInputs() {
        assertThrows(IllegalArgumentException::class.java) { ImuMath.gravityAlpha(0.0, 0.02) }
        assertThrows(IllegalArgumentException::class.java) { ImuMath.gravityAlpha(1.0, 0.0) }
        assertThrows(IllegalArgumentException::class.java) { ImuMath.gravityAlpha(1.0, -0.02) }
        assertThrows(IllegalArgumentException::class.java) { ImuMath.gravityAlpha(Double.NaN, 0.02) }
        assertThrows(IllegalArgumentException::class.java) { ImuMath.gravityAlpha(1.0, Double.POSITIVE_INFINITY) }
    }

    @Test
    fun rightAngleParallelAndOpposite() {
        val z = Vector3(0.0, 0.0, 9.81)
        assertEquals(90.0, ImuMath.angleDegrees(z, Vector3(9.81, 0.0, 0.0))!!, tol)
        assertEquals(0.0, ImuMath.angleDegrees(z, z)!!, tol)
        assertEquals(180.0, ImuMath.angleDegrees(z, Vector3(0.0, 0.0, -9.81))!!, tol)
    }

    @Test
    fun clampKeepsNearlyParallelVectorsFromBecomingNaN() {
        // without the clamp some parallel pairs round to a cosine just above one
        val values = listOf(0.1, 0.2, 0.3, 1.1, 7.7, 1e-3, 123.456)
        for (a in values) for (b in values) for (c in values) {
            val u = Vector3(a, b, c)
            val v = Vector3(a * 3.0, b * 3.0, c * 3.0)
            val angle = ImuMath.angleDegrees(u, v)!!
            assertTrue("angle for $u was $angle", !angle.isNaN() && angle < 1e-5)
        }
    }

    @Test
    fun angleToAZeroVectorIsMissing() {
        assertNull(ImuMath.angleDegrees(Vector3(0.0, 0.0, 0.0), Vector3(0.0, 0.0, 9.81)))
        assertNull(ImuMath.angleDegrees(Vector3(0.0, 0.0, 9.81), Vector3(1e-12, 0.0, 0.0)))
    }

    @Test
    fun populationStdOfOneToFour() {
        assertEquals(sqrt(1.25), ImuMath.populationStd(listOf(1.0, 2.0, 3.0, 4.0))!!, tol)
        assertEquals(0.0, ImuMath.populationStd(listOf(1.0, 1.0, 1.0))!!, tol)
        assertEquals(0.0, ImuMath.populationStd(listOf(5.0))!!, tol)
        assertNull(ImuMath.populationStd(emptyList()))
    }

    @Test
    fun gravityFilterStartsAtTheFirstSample() {
        val f = GravityFilter()
        val g = f.update(ImuSample(0, 1.0, 2.0, 3.0))!!
        assertEquals(Vector3(1.0, 2.0, 3.0), g)
    }

    @Test
    fun gravityFilterAppliesOneStepByHand() {
        val f = GravityFilter(1.0)
        f.update(ImuSample(0, 0.0, 0.0, 10.0))
        val g = f.update(ImuSample(20_000_000, 0.0, 0.0, 0.0))!!
        // alpha = 1 / 1.02, so g = 10 / 1.02 = 9.803921568627452
        assertEquals(10.0 / 1.02, g.z, tol)
    }

    @Test
    fun gravityFilterIgnoresRepeatedAndOutOfOrderTimestamps() {
        val f = GravityFilter()
        f.update(ImuSample(1_000, 0.0, 0.0, 10.0))
        val same = f.update(ImuSample(1_000, 0.0, 0.0, 0.0))!!
        val older = f.update(ImuSample(500, 0.0, 0.0, 0.0))!!
        assertEquals(10.0, same.z, tol)
        assertEquals(10.0, older.z, tol)
        assertEquals(2, f.ignoredSamples)
    }

    @Test
    fun gravityFilterForgetsAfterALongGap() {
        val f = GravityFilter(1.0)
        f.update(ImuSample(0, 0.0, 0.0, 10.0))
        // after 600 s of sleep alpha is 1 / 601, so the estimate moves almost all the way
        val g = f.update(ImuSample(600_000_000_000, 10.0, 0.0, 0.0))!!
        assertEquals(10.0 * 600.0 / 601.0, g.x, tol)
        assertEquals(10.0 / 601.0, g.z, tol)
    }

    @Test
    fun gravityFilterRejectsBadTau() {
        assertThrows(IllegalArgumentException::class.java) { GravityFilter(0.0) }
        assertThrows(IllegalArgumentException::class.java) { GravityFilter(-1.0) }
    }
}
