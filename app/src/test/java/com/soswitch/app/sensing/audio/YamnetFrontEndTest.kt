package com.soswitch.app.sensing.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

class YamnetFrontEndTest {

    private fun resource(name: String): List<String> =
        javaClass.getResourceAsStream("/audio/$name")!!.bufferedReader().readLines().filter { it.isNotBlank() }

    @Test
    fun windowAndHopMatchTheLiteRtInputAndTheFullModelsPatchHop() {
        assertEquals(15_600, YamnetParams.WINDOW_SAMPLES)
        assertEquals(7_680, YamnetParams.WINDOW_HOP_SAMPLES)
        assertEquals(257, YamnetParams.SPECTROGRAM_BINS)
    }

    @Test
    fun logMelMatchesTheIndependentDirectDftReference() {
        val wave = resource("golden-waveform.csv").map { it.toDouble().toFloat() }.toFloatArray()
        val expected = resource("golden-logmel.csv").map { line -> line.split(",").map { it.toDouble() } }
        val got = LogMelFrontEnd.logMel(wave)
        assertEquals(expected.size, got.size)
        var worst = 0.0
        for (f in expected.indices) {
            assertEquals(64, got[f].size)
            for (b in 0 until 64) worst = maxOf(worst, abs(got[f][b] - expected[f][b]))
        }
        assertTrue("worst absolute difference $worst", worst < 1e-9)
    }

    @Test
    fun melTrianglesPeakAtOneAndLeaveDcEmpty() {
        val w = LogMelFrontEnd.melWeights()
        assertTrue(w[0].all { it == 0.0 })
        for (b in 0 until 64) {
            val peak = w.maxOf { it[b] }
            assertTrue("band $b peak $peak", peak in 0.5..1.0)
        }
        // above 7500 Hz every weight is zero, bin 241 is 7531 Hz
        assertTrue(w[241].all { it == 0.0 })
    }

    @Test
    fun melScaleRoundTrips() {
        for (hz in listOf(0.0, 125.0, 1000.0, 7500.0)) {
            assertEquals(hz, LogMelFrontEnd.melToHertz(LogMelFrontEnd.hertzToMel(hz)), 1e-9)
        }
        assertEquals(1127.0 * ln(2.0), LogMelFrontEnd.hertzToMel(700.0), 1e-12)
    }

    @Test
    fun fftMatchesADirectDft() {
        val n = 64
        val re = DoubleArray(n) { sin(it * 0.37) + 0.5 * cos(it * 1.9) }
        val im = DoubleArray(n)
        val x = re.copyOf()
        LogMelFrontEnd.fft(re, im)
        for (k in 0 until n) {
            var r = 0.0
            var i = 0.0
            for (t in 0 until n) {
                r += x[t] * cos(2 * PI * k * t / n)
                i -= x[t] * sin(2 * PI * k * t / n)
            }
            assertEquals(r, re[k], 1e-9)
            assertEquals(i, im[k], 1e-9)
        }
    }

    @Test
    fun silenceGivesTheLogOfTheOffset() {
        val frames = LogMelFrontEnd.logMel(FloatArray(400))
        assertEquals(1, frames.size)
        assertTrue(frames[0].all { abs(it - ln(0.001)) < 1e-12 })
        assertEquals(0, LogMelFrontEnd.logMel(FloatArray(399)).size)
    }

    @Test
    fun pcmScalingFollowsInferencePy() {
        assertEquals(-1f, Pcm.toFloat(Short.MIN_VALUE))
        assertEquals(32767f / 32768f, Pcm.toFloat(Short.MAX_VALUE))
        assertArrayEquals(floatArrayOf(0.5f, -0.25f), Pcm.downmix(floatArrayOf(1f, 0f, -0.5f, 0f), 2), 0f)
    }

    @Test
    fun rmsLevelIsZeroDbForFullScaleSquareAndMinusInfinityForSilence() {
        assertEquals(0.0, Pcm.rmsDbfs(FloatArray(100) { if (it % 2 == 0) 1f else -1f }), 1e-12)
        assertEquals(-6.0206, Pcm.rmsDbfs(FloatArray(100) { 0.5f }), 1e-4)
        assertEquals(Double.NEGATIVE_INFINITY, Pcm.rmsDbfs(FloatArray(10)), 0.0)
    }

    @Test
    fun framerEmitsWindowsEveryHopWithTheRightSamples() {
        val f = YamnetFramer(windowSamples = 10, hopSamples = 4)
        val stream = FloatArray(30) { it.toFloat() }
        val out = f.push(stream.copyOfRange(0, 7)) + f.push(stream.copyOfRange(7, 30))
        assertEquals(listOf(0L, 4L, 8L, 12L, 16L, 20L), out.map { it.startSample })
        for (w in out) {
            assertArrayEquals(FloatArray(10) { (w.startSample + it).toFloat() }, w.samples, 0f)
        }
    }

    @Test
    fun aResetNeverSplicesAcrossAGap() {
        val f = YamnetFramer(windowSamples = 10, hopSamples = 4)
        f.push(FloatArray(12) { it.toFloat() })
        f.reset()
        val after = f.push(FloatArray(10) { 100f + it })
        assertEquals(1, after.size)
        assertEquals(12L, after[0].startSample)
        assertArrayEquals(FloatArray(10) { 100f + it }, after[0].samples, 0f)
        assertEquals(1, f.resets)
    }

    @Test
    fun theDefaultFramerProducesLiteRtSizedWindows() {
        val f = YamnetFramer()
        val out = f.push(FloatArray(16_000 * 2))
        // windows start at 0, 7680 and 15360; the next would need samples up to 38640
        assertEquals(listOf(0L, 7680L, 15360L), out.map { it.startSample })
        assertTrue(out.all { it.samples.size == 15_600 })
    }
}
