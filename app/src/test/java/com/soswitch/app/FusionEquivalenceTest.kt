
package com.soswitch.app

import com.soswitch.app.detection.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random

class FusionEquivalenceTest {

    private val tolerance = 0.000001
    private val now = 1800000L

    // the original sorting reference, kept independent of the optimised engine
    private fun referenceScore(
        evidence: List<Evidence>,
        currentTimeMs: Long
    ): Double {

        val latestEvidence = evidence
            .groupBy { it.group to it.source }
            .values
            .map { items ->
                items.maxByOrNull {
                    it.timestampMs
                }!!
            }

        return latestEvidence
            .groupBy { it.group }
            .entries
            .sumOf { (group, items) ->

                val config =
                    FusionConfig.forGroup(group)

                val decayed = items.map {

                    val ageSeconds =
                        (currentTimeMs -
                                it.timestampMs) / 1000.0

                    it.logLikelihoodRatio *
                            exp(
                                -ageSeconds /
                                        config.timeConstantSeconds
                            )
                }

                val positive = decayed
                    .filter { it > 0.0 }
                    .sortedDescending()

                val negative = decayed
                    .filter { it < 0.0 }
                    .sum()

                val strongest =
                    positive.firstOrNull() ?: 0.0

                strongest +
                        config.correlationDiscount *
                        positive.drop(1).sum() +
                        negative
            }
    }

    @Test
    fun tenThousandRandomCasesMatchReference() {

        val random = Random(20261210)
        val groups = EvidenceGroup.values()

        var maximumError = 0.0

        repeat(10000) { caseNumber ->

            val evidence = List(
                random.nextInt(0, 101)
            ) { index ->

                Evidence(
                    source = "source_$index",

                    group = groups[
                        random.nextInt(groups.size)
                    ],

                    timestampMs =
                        now - random.nextLong(
                            0L, 600001L
                        ),

                    logLikelihoodRatio =
                        random.nextDouble(-10.0, 10.0)
                )
            }

            val expected =
                referenceScore(evidence, now)

            val actual =
                FusionEngine.calculateScore(
                    evidence, now
                )

            val error = abs(expected - actual)

            maximumError = maxOf(
                maximumError, error
            )

            assertEquals(
                "Mismatch in case $caseNumber",
                expected,
                actual,
                tolerance
            )
        }

        println("Random cases tested: 10000")
        println("Maximum absolute error: $maximumError")
    }

    @Test
    fun positiveGroupScoreRemainsWithinBounds() {

        val random = Random(42)

        repeat(1000) {

            val values = List(
                random.nextInt(1, 101)
            ) {
                random.nextDouble(0.01, 10.0)
            }

            val evidence = values.mapIndexed {
                    index, value ->

                Evidence(
                    "source_$index",
                    EvidenceGroup.IMPACT,
                    now,
                    value
                )
            }

            val score =
                FusionEngine.calculateScore(
                    evidence, now
                )

            assertTrue(
                score >= values.max() - tolerance
            )

            assertTrue(
                score <= values.sum() + tolerance
            )
        }
    }

    @Test
    fun randomReorderingPreservesScore() {

        val random = Random(123)

        repeat(1000) {

            val evidence = List(20) { index ->

                Evidence(
                    "source_$index",
                    EvidenceGroup.IMPACT,
                    now,
                    random.nextDouble(-10.0, 10.0)
                )
            }

            val original =
                FusionEngine.calculateScore(
                    evidence, now
                )

            val shuffled =
                FusionEngine.calculateScore(
                    evidence.shuffled(random),
                    now
                )

            assertEquals(
                original,
                shuffled,
                tolerance
            )
        }
    }

    @Test
    fun equalPositiveValuesAreCombinedCorrectly() {

        val evidence = List(100) { index ->

            Evidence(
                "source_$index",
                EvidenceGroup.IMPACT,
                now,
                2.0
            )
        }

        val expected =
            2.0 + 0.3 * 99 * 2.0

        assertEquals(
            expected,
            FusionEngine.calculateScore(
                evidence, now
            ),
            tolerance
        )
    }
}
