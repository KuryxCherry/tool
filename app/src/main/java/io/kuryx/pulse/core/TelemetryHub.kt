package io.kuryx.pulse.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object TelemetryHub {

    private val _isMonitoring = MutableStateFlow(false)
    val isMonitoring: StateFlow<Boolean> = _isMonitoring.asStateFlow()

    private val _capabilities = MutableStateFlow(HardwareCapabilities())
    val capabilities: StateFlow<HardwareCapabilities> = _capabilities.asStateFlow()

    private val _latestSample = MutableStateFlow(TelemetrySample())
    val latestSample: StateFlow<TelemetrySample> = _latestSample.asStateFlow()

    private val _historySamples = MutableStateFlow<List<TelemetrySample>>(emptyList())
    val historySamples: StateFlow<List<TelemetrySample>> = _historySamples.asStateFlow()

    private val _appStats = MutableStateFlow<List<AppPowerStat>>(emptyList())
    val appStats: StateFlow<List<AppPowerStat>> = _appStats.asStateFlow()

    private val _sessions = MutableStateFlow<List<BenchmarkSession>>(emptyList())
    val sessions: StateFlow<List<BenchmarkSession>> = _sessions.asStateFlow()

    private val _recordingState = MutableStateFlow(ActiveRecordingState())
    val recordingState: StateFlow<ActiveRecordingState> = _recordingState.asStateFlow()

    private val _calibration = MutableStateFlow(CalibrationConfig())
    val calibration: StateFlow<CalibrationConfig> = _calibration.asStateFlow()

    private val _overlayConfig = MutableStateFlow(OverlayConfig())
    val overlayConfig: StateFlow<OverlayConfig> = _overlayConfig.asStateFlow()

    private val _stealthStatus = MutableStateFlow(StealthStatus())
    val stealthStatus: StateFlow<StealthStatus> = _stealthStatus.asStateFlow()

    fun updateMonitoring(active: Boolean) {
        _isMonitoring.value = active
    }

    fun updateCapabilities(caps: HardwareCapabilities) {
        _capabilities.value = caps
    }

    fun pushSample(sample: TelemetrySample) {
        _latestSample.value = sample
        val current = _historySamples.value
        val next = if (current.size >= 90) current.drop(1) + sample else current + sample
        _historySamples.value = next
    }

    fun clearHistory() {
        _historySamples.value = emptyList()
    }

    fun updateAppStats(list: List<AppPowerStat>) {
        _appStats.value = list.sortedByDescending { it.energyMwh }
    }

    fun updateSessions(list: List<BenchmarkSession>) {
        _sessions.value = list
    }

    fun updateRecordingState(state: ActiveRecordingState) {
        _recordingState.value = state
    }

    fun updateCalibration(config: CalibrationConfig) {
        _calibration.value = config
    }

    fun updateOverlayConfig(config: OverlayConfig) {
        _overlayConfig.value = config
    }

    fun updateStealthStatus(status: StealthStatus) {
        _stealthStatus.value = status
    }
}
