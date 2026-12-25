package com.soswitch.app.sensing.imu

import com.soswitch.app.detection.EvidenceGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImpactFeaturesTest {

    private val tol = 1e-9
    private val g0 = STANDARD_GRAVITY
    private val step = 20_000_000L
    private val config = ImpactFeatureConfig()

    // the hand example of the specification, section 7: flat at 1 g, one sample of 3 g at
    // 3.00 s, then on its edge at 1 g, sampled every 20 ms from 0 to 6.5 s
    private fun handExample(
        impactG: Double = 3.0,
        gapFromNs: Long? = null,
        gapToNs: Long? = null
    ): List<ImuSample> {
        val out = mutableListOf<ImuSample>()
        for (i in 0..325) {
            val t = i * step
            if (gapFromNs != null && gapToNs != null && t > gapFromNs && t < gapToNs) continue
            out += when {
                i < 150 -> ImuSample(t, 0.0, 0.0, g0)
                i == 150 -> ImuSample(t, 0.0, 0.0, impactG * g0)
                else -> ImuSample(t, g0, 0.0, 0.0)
            }
        }
        return out
    }

    private fun extractFirst(samples: List<ImuSample>): ImpactFeatures {
        val crossing = samples.indexOfFirst { ImuMath.toG(it.svm) > config.gateG }
        val peak = ImpactFeatureExtractor.findPeak(samples, crossing, config)
        return ImpactFeatureExtractor.extract(samples, peak, config)
    }

    @Test
    fun handExampleMatchesTheSpecification() {
        val f = extractFirst(handExample())
        assertEquals(150 * step, f.peakTimestampNs)
        assertEquals(3.0, f.peakSvmG, tol)
        assertEquals(1.0, f.preImpactMinSvmG!!, tol)
        assertEquals(100.0, f.jerkGPerS!!, 1e-6)
        assertEquals(90.0, f.orientationChangeDeg!!, tol)
        assertEquals(0.0, f.postStillnessStdG!!, tol)
        assertEquals(20.0, f.maxGapMs, tol)
        assertTrue(f.valid)
    }

    @Test
    fun peakIsTheLargestSampleInTheSearchWindow() {
        val s = handExample().toMutableList()
        s[152] = ImuSample(152 * step, 0.0, 0.0, 4.0 * g0)
        // a larger sample outside the 0.5 s search window must not be chosen
        s[180] = ImuSample(180 * step, 0.0, 0.0, 9.0 * g0)
        val f = extractFirst(s)
        assertEquals(152 * step, f.peakTimestampNs)
        assertEquals(4.0, f.peakSvmG, tol)
    }

    @Test
    fun equalPeaksResolveToTheEarliest() {
        val s = handExample().toMutableList()
        s[151] = ImuSample(151 * step, 0.0, 0.0, 3.0 * g0)
        assertEquals(150 * step, extractFirst(s).peakTimestampNs)
    }

    @Test
    fun aGapInsideTheWindowMakesTheVectorInvalid() {
        // 200 ms with no samples, one second after the impact
        val f = extractFirst(handExample(gapFromNs = 200 * step, gapToNs = 210 * step))
        assertFalse(f.valid)
        assertEquals(200.0, f.maxGapMs, 1e-6)
        assertTrue(f.invalidReason!!.contains("gap"))
    }

    @Test
    fun aGapOfExactlyTheLimitIsStillValid() {
        // samples at 3.96 s and 4.06 s, a gap of exactly 100 ms
        val f = extractFirst(handExample(gapFromNs = 198 * step, gapToNs = 203 * step))
        assertEquals(100.0, f.maxGapMs, 1e-6)
        assertTrue(f.valid)
    }

    @Test
    fun signalThatStopsTooSoonIsInvalid() {
        val short = handExample().filter { it.timestampNs <= 5 * 1_000_000_000L }
        val f = extractFirst(short)
        assertFalse(f.valid)
        assertTrue(f.invalidReason!!.contains("after"))
        // the angle needs samples at 5 to 6 s, so it is missing rather than guessed
        assertNull(f.orientationChangeDeg)
    }

    @Test
    fun signalThatStartsTooLateIsInvalid() {
        val late = handExample().filter { it.timestampNs >= 1 * 1_000_000_000L }
        val f = extractFirst(late)
        assertFalse(f.valid)
        assertTrue(f.invalidReason!!.contains("before"))
    }

    @Test
    fun freeFallShowsAsALowPreImpactMinimum() {
        val s = handExample().map {
            val i = (it.timestampNs / step).toInt()
            if (i in 135..149) ImuSample(it.timestampNs, 0.0, 0.0, 0.1 * g0) else it
        }
        assertEquals(0.1, extractFirst(s).preImpactMinSvmG!!, tol)
    }

    @Test
    fun stillnessMeasuresMovementAfterTheImpact() {
        // alternating 0.9 g and 1.1 g in the stillness window has a population std of 0.1 g
        val s = handExample().map {
            val i = (it.timestampNs / step).toInt()
            if (i > 150) ImuSample(it.timestampNs, if (i % 2 == 0) 0.9 * g0 else 1.1 * g0, 0.0, 0.0) else it
        }
        assertEquals(0.1, extractFirst(s).postStillnessStdG!!, 1e-6)
    }

    @Test
    fun configRejectsAGateAtOrBelowRestingGravity() {
        assertThrows(IllegalArgumentException::class.java) { ImpactFeatureConfig(gateG = 1.0) }
        assertThrows(IllegalArgumentException::class.java) { ImpactFeatureConfig(stillnessStartS = 3.0, stillnessEndS = 3.0) }
        assertThrows(IllegalArgumentException::class.java) { ImpactFeatureConfig(maxGapMs = 0.0) }
    }

    @Test
    fun detectorEmitsOneVectorPerImpact() {
        val d = ImpactCandidateDetector(config)
        val emitted = handExample().mapNotNull { d.add(it) }
        assertEquals(1, emitted.size)
        assertEquals(extractFirst(handExample()), emitted.single())
    }

    @Test
    fun detectorIgnoresASampleExactlyAtTheGate() {
        val d = ImpactCandidateDetector(config)
        val emitted = handExample(impactG = 2.5).mapNotNull { d.add(it) }
        assertTrue(emitted.isEmpty())
    }

    @Test
    fun detectorCountsAndDropsOutOfOrderSamples() {
        val d = ImpactCandidateDetector(config)
        d.add(ImuSample(1_000, 0.0, 0.0, g0))
        d.add(ImuSample(1_000, 0.0, 0.0, g0))
        d.add(ImuSample(900, 0.0, 0.0, g0))
        assertEquals(2, d.outOfOrderSamples)
        assertEquals(1, d.bufferedSamples())
    }

    @Test
    fun detectorMemoryStaysBoundedWhileNothingHappens() {
        val d = ImpactCandidateDetector(config)
        for (i in 0 until 100 * 60 * 10) d.add(ImuSample(i * 10_000_000L, 0.0, 0.0, g0))
        // ten minutes at 100 Hz keeps only reach plus search, 3.5 s, about 351 samples
        assertTrue(d.bufferedSamples() <= 352)
    }

    @Test
    fun twoSeparateImpactsGiveTwoVectors() {
        val first = handExample()
        val offset = 10_000_000_000L
        val second = handExample().map { ImuSample(it.timestampNs + offset, it.ax, it.ay, it.az) }
        val d = ImpactCandidateDetector(config)
        val emitted = (first + second).mapNotNull { d.add(it) }
        assertEquals(2, emitted.size)
        assertEquals(150 * step + offset, emitted[1].peakTimestampNs)
    }

    @Test
    fun placeholderLabelsItsEvidenceAsUnvalidated() {
        val ev = PlaceholderImuScorer.evidence(extractFirst(handExample()))
        assertEquals(2, ev.size)
        assertTrue(ev.all { it.source == "imu-placeholder-unvalidated" })
        assertEquals(EvidenceGroup.IMPACT, ev[0].group)
        assertEquals(2.0, ev[0].logLikelihoodRatio, tol)
        assertEquals(EvidenceGroup.IMMOBILITY, ev[1].group)
        assertEquals(1.2, ev[1].logLikelihoodRatio, tol)
        assertEquals(3000L, ev[0].timestampMs)
    }

    @Test
    fun placeholderGivesNothingForAnInvalidVector() {
        val f = extractFirst(handExample(gapFromNs = 200 * step, gapToNs = 210 * step))
        assertTrue(PlaceholderImuScorer.evidence(f).isEmpty())
    }

    @Test
    fun placeholderGivesNoImmobilityWhenThePhoneKeepsMoving() {
        val s = handExample().map {
            val i = (it.timestampNs / step).toInt()
            if (i > 150) ImuSample(it.timestampNs, if (i % 2 == 0) 0.9 * g0 else 1.1 * g0, 0.0, 0.0) else it
        }
        val ev = PlaceholderImuScorer.evidence(extractFirst(s))
        assertEquals(listOf(EvidenceGroup.IMPACT), ev.map { it.group })
        assertNotNull(ev.single())
    }

    // a NaN sample used to reach the features and leave them NaN while the vector still read as
    // valid, found when running the baseline on the proposal's TV13 stream on 25 December 2026
    @Test
    fun nonFiniteSamplesAreRefusedAndCountedNotPassedIntoFeatures() {
        val d = ImpactCandidateDetector(config)
        var out: ImpactFeatures? = null
        for (sample in handExample()) {
            val t = sample.timestampNs
            val s = when (t) {
                // 3.4 s sits in the jerk window and 5.2 s in the stillness and orientation windows
                170 * step -> ImuSample(t, Double.NaN, 0.0, g0)
                260 * step -> ImuSample(t, Double.POSITIVE_INFINITY, 0.0, 0.0)
                else -> sample
            }
            d.add(s)?.let { out = it }
        }
        val f = out!!
        assertTrue(f.valid)
        assertEquals(100.0, f.jerkGPerS!!, 1e-6)
        assertEquals(0.0, f.postStillnessStdG!!, tol)
        assertEquals(90.0, f.orientationChangeDeg!!, tol)
        assertEquals(2, d.invalidSamples)
    }

    @Test
    fun aNonFiniteValueNeverOpensACandidate() {
        val d = ImpactCandidateDetector(config)
        assertNull(d.add(ImuSample(0, Double.POSITIVE_INFINITY, 0.0, 0.0)))
        assertEquals(0, d.bufferedSamples())
        assertEquals(1, d.invalidSamples)
    }
}
