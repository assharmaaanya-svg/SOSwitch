
package com.soswitch.app.detection

object FusionEngine {

    fun calculateScore(
        evidence: List<Evidence>,
        currentTimeMs: Long
    ): Double {

        require(currentTimeMs >= 0L)

        evidence.forEach {
            require(it.source.isNotBlank())
            require(it.timestampMs in 0L..currentTimeMs)
            require(it.logLikelihoodRatio.isFinite())
        }

        // Keep the latest evidence from each source.
        val latestEvidence = evidence
            .groupBy { it.group to it.source }
            .values
            .map { items ->
                items.maxByOrNull { it.timestampMs }!!
            }

        val groupedEvidence =
            latestEvidence.groupBy { it.group }

        var totalScore = 0.0

        for ((group, items) in groupedEvidence) {

            val config = FusionConfig.forGroup(group)

            val decayedEvidence = items.map { item ->

                val elapsedSeconds =
                    (currentTimeMs - item.timestampMs) / 1000.0

                EvidenceDecay.calculate(
                    initialEvidence = item.logLikelihoodRatio,
                    elapsedSeconds = elapsedSeconds,
                    timeConstantSeconds =
                        config.timeConstantSeconds
                )
            }


            var strongestEvidence = 0.0
            var additionalEvidence = 0.0
            var negativeEvidence = 0.0

            for (value in decayedEvidence) {

                when {

                    value > strongestEvidence -> {
                        additionalEvidence += strongestEvidence
                        strongestEvidence = value
                    }

                    value > 0.0 -> {
                        additionalEvidence += value
                    }

                    value < 0.0 -> {
                        negativeEvidence += value
                    }
                }
            }

            val groupScore =
                strongestEvidence +
                        config.correlationDiscount * additionalEvidence +
                        negativeEvidence


            totalScore += groupScore
        }

        return totalScore
    }
}
