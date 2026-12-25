package com.soswitch.app.sensing.imu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

// the expected values come from eval/imu/reference_features.py, which was written from the
// specification rather than from this code. regenerate them with
// python3 -I eval/imu/reference_features.py app/src/test/resources/imu
class ImpactGoldenVectorTest {

    private val tol = 1e-9

    private fun resource(name: String): String {
        val stream = javaClass.classLoader!!.getResourceAsStream("imu/$name")
        assertNotNull("missing test resource imu/$name", stream)
        return stream!!.bufferedReader().use { it.readText() }
    }

    private fun samples(): List<ImuSample> =
        resource("golden-samples.csv").lines().drop(1).filter { it.isNotBlank() }.map {
            val p = it.split(",")
            ImuSample(p[0].toLong(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble())
        }

    private fun expected(): Map<String, String> {
        val pattern = Regex("\"(\\w+)\"\\s*:\\s*([^,\\n}]+)")
        return pattern.findAll(resource("golden-features.json")).associate {
            it.groupValues[1] to it.groupValues[2].trim()
        }
    }

    private fun assertMatches(e: Map<String, String>, f: ImpactFeatures) {
        assertEquals(e.getValue("peakTimestampNs").toLong(), f.peakTimestampNs)
        assertEquals(e.getValue("peakSvmG").toDouble(), f.peakSvmG, tol)
        assertEquals(e.getValue("preImpactMinSvmG").toDouble(), f.preImpactMinSvmG!!, tol)
        assertEquals(e.getValue("jerkGPerS").toDouble(), f.jerkGPerS!!, tol)
        assertEquals(e.getValue("orientationChangeDeg").toDouble(), f.orientationChangeDeg!!, tol)
        assertEquals(e.getValue("postStillnessStdG").toDouble(), f.postStillnessStdG!!, tol)
        assertEquals(e.getValue("maxGapMs").toDouble(), f.maxGapMs, tol)
        assertEquals(e.getValue("valid").toBoolean(), f.valid)
    }

    @Test
    fun extractorMatchesTheIndependentReference() {
        val s = samples()
        val config = ImpactFeatureConfig()
        val crossing = s.indexOfFirst { ImuMath.toG(it.svm) > config.gateG }
        val peak = ImpactFeatureExtractor.findPeak(s, crossing, config)
        assertMatches(expected(), ImpactFeatureExtractor.extract(s, peak, config))
    }

    @Test
    fun streamingDetectorMatchesTheIndependentReference() {
        val d = ImpactCandidateDetector()
        val emitted = samples().mapNotNull { d.add(it) }
        assertEquals(1, emitted.size)
        assertMatches(expected(), emitted.single())
    }
}
