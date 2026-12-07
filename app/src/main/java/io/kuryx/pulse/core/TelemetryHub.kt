package io.kuryx.pulse.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object TelemetryHub {

    private val _isMonitoring = MutableStateFlow(false)
    val isMonitoring: StateFlow<Boolean> = _isMonitoring.asStateFlow()

    private val _dailyMonitoring = MutableStateFlow(false)
    val dailyMonitoring: StateFlow<Boolean> = _dailyMonitoring.asStateFlow()

    private val _gameOverlayActive = MutableStateFlow(false)
    val gameOverlayActive: StateFlow<Boolean> = _gameOverlayActive.asStateFlow()

    private val _monitorConfig = MutableStateFlow(MonitorConfig())
    val monitorConfig: StateFlow<MonitorConfig> = _monitorConfig.asStateFlow()

    private val _dailySummary = MutableStateFlow(DailyPowerSummary())
    val dailySummary: StateFlow<DailyPowerSummary> = _dailySummary.asStateFlow()

    private val _dailyHistory = MutableStateFlow<List<DailyHistoryRecord>>(emptyList())
    val dailyHistory: StateFlow<List<DailyHistoryRecord>> = _dailyHistory.asStateFlow()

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

    fun updateDailyMonitoring(active: Boolean) {
        _dailyMonitoring.value = active
        _isMonitoring.value = active || _gameOverlayActive.value
    }

    fun updateGameOverlayActive(active: Boolean) {
        _gameOverlayActive.value = active
        _isMonitoring.value = _dailyMonitoring.value || active
    }

    fun updateMonitorConfig(config: MonitorConfig) {
        _monitorConfig.value = config
        _calibration.value = config.calibration
        _overlayConfig.value = config.overlayConfig
    }

    fun updateDailySummary(summary: DailyPowerSummary) {
        _dailySummary.value = summary
    }

    fun updateDailyHistory(list: List<DailyHistoryRecord>) {
        _dailyHistory.value = list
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
        _appStats.value = list.sortedByDescending { it.effectiveChargeMah }
    }

    fun updateSessions(list: List<BenchmarkSession>) {
        _sessions.value = list
    }

    fun updateRecordingState(state: ActiveRecordingState) {
        _recordingState.value = state
    }

    fun updateCalibration(config: CalibrationConfig) {
        _calibration.value = config
        _monitorConfig.value = _monitorConfig.value.copy(calibration = config)
    }

    fun updateOverlayConfig(config: OverlayConfig) {
        _overlayConfig.value = config
        _monitorConfig.value = _monitorConfig.value.copy(overlayConfig = config)
    }

    fun updateStealthStatus(status: StealthStatus) {
        _stealthStatus.value = status
    }
}
