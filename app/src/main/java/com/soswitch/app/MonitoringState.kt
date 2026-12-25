package com.soswitch.app

import com.soswitch.app.instrumentation.MonitoringStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MonitoringSnapshot(
    val running: Boolean = false,
    val accelerometerRegistered: Boolean = false,
    val uptimeSeconds: Long = 0,
    val heartbeatCount: Int = 0,
    val motionSamples: Long = 0,
    val sampleRateHz: Double? = null,
    val status: MonitoringStatus = MonitoringStatus.STOPPED
)

object MonitoringState {

    private val _snapshot =
        MutableStateFlow(MonitoringSnapshot())

    val snapshot = _snapshot.asStateFlow()

    fun update(value: MonitoringSnapshot) {
        _snapshot.value = value
    }
}
