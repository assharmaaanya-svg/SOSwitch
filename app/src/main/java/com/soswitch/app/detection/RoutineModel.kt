
package com.soswitch.app.detection

data class RoutineObservation(
    val hourOfWeek: Int,
    val inactivityMinutes: Double
)

data class RoutineConfig(
    val minimumSamples: Int = 100,
    val absoluteFloorMinutes: Double = 60.0,
    val percentileProbability: Double = 0.99
) {

    init {
        require(minimumSamples > 0)

        require(absoluteFloorMinutes.isFinite())
        require(absoluteFloorMinutes > 0.0)

        require(percentileProbability in 0.0..1.0)
    }
}

enum class RoutineStatus {
    INSUFFICIENT_HISTORY,
    CONTEXT_UNAVAILABLE,
    NORMAL_ACTIVITY,
    UNUSUAL_INACTIVITY
}

data class RoutineResult(
    val hourOfWeek: Int,
    val sampleCount: Int,
    val currentGapMinutes: Double,
    val historicalPercentile: Double?,
    val effectiveThreshold: Double?,
    val status: RoutineStatus
)

object RoutineModel {

    const val HOURS_PER_WEEK = 168

    fun calculateHourOfWeek(
        dayOfWeek: Int,
        hourOfDay: Int
    ): Int {

        require(dayOfWeek in 1..7)
        require(hourOfDay in 0..23)

        return (dayOfWeek - 1) * 24 +
                hourOfDay
    }

    fun evaluate(
        hourOfWeek: Int,
        history: List<RoutineObservation>,
        minutesSinceMotion: Double,
        minutesSincePhoneUse: Double,
        isAtHome: Boolean?,
        monitoringCoverageAvailable: Boolean,
        config: RoutineConfig = RoutineConfig()
    ): RoutineResult {

        require(hourOfWeek in 0 until HOURS_PER_WEEK)

        require(minutesSinceMotion.isFinite())
        require(minutesSincePhoneUse.isFinite())

        require(minutesSinceMotion >= 0.0)
        require(minutesSincePhoneUse >= 0.0)

        require(history.all {
            it.hourOfWeek in 0 until HOURS_PER_WEEK &&
                    it.inactivityMinutes.isFinite() &&
                    it.inactivityMinutes >= 0.0
        })

        val currentGap = minOf(
            minutesSinceMotion,
            minutesSincePhoneUse
        )

        val relevantHistory = history
            .filter {
                it.hourOfWeek == hourOfWeek
            }
            .map {
                it.inactivityMinutes
            }

        val sampleCount = relevantHistory.size

        if (sampleCount < config.minimumSamples) {

            return RoutineResult(
                hourOfWeek,
                sampleCount,
                currentGap,
                null,
                null,
                RoutineStatus.INSUFFICIENT_HISTORY
            )
        }

        val historicalPercentile =
            ResponseTimeCalibration.percentile(
                relevantHistory,
                config.percentileProbability
            )

        val threshold = maxOf(
            historicalPercentile,
            config.absoluteFloorMinutes
        )

        val status = when {

            isAtHome != true ||
                    !monitoringCoverageAvailable ->
                RoutineStatus.CONTEXT_UNAVAILABLE

            currentGap > threshold ->
                RoutineStatus.UNUSUAL_INACTIVITY

            else ->
                RoutineStatus.NORMAL_ACTIVITY
        }

        return RoutineResult(
            hourOfWeek,
            sampleCount,
            currentGap,
            historicalPercentile,
            threshold,
            status
        )
    }
}
