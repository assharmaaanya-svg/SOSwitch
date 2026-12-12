
package com.soswitch.app.detection

object AlarmPatternDetector {

    const val WINDOW_MS = 10000L
    const val MINIMUM_BEEPS = 3

    fun isPatternDetected(
        beepTimesMs: List<Long>,
        nowMs: Long
    ): Boolean {

        require(nowMs >= 0L)

        require(beepTimesMs.all {
            it in 0L..nowMs
        })

        val windowStartMs = nowMs - WINDOW_MS

        val recentBeeps = beepTimesMs
            .filter { it >= windowStartMs }
            .distinct()

        return recentBeeps.size >= MINIMUM_BEEPS
    }
}
