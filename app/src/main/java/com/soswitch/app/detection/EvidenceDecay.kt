
package com.soswitch.app.detection

import kotlin.math.exp

object EvidenceDecay {

    fun calculate(
        initialEvidence: Double,
        elapsedSeconds: Double,
        timeConstantSeconds: Double
    ): Double {

        require(initialEvidence.isFinite())
        require(elapsedSeconds.isFinite())
        require(elapsedSeconds >= 0.0)
        require(timeConstantSeconds.isFinite())
        require(timeConstantSeconds > 0.0)

        return initialEvidence *
                exp(-elapsedSeconds / timeConstantSeconds)
    }
}
