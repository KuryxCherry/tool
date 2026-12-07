package io.kuryx.pulse.ui

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.kuryx.pulse.core.AppPowerStat
import io.kuryx.pulse.core.BackupEntry
import io.kuryx.pulse.core.BatterySensor
import io.kuryx.pulse.core.BenchmarkSession
import io.kuryx.pulse.core.CalibrationConfig
import io.kuryx.pulse.core.DailyHistoryRecord
import io.kuryx.pulse.core.DailyPowerSummary
import io.kuryx.pulse.core.DeviceFlashInfo
import io.kuryx.pulse.core.FlashOpResult
import io.kuryx.pulse.core.ForegroundTracker
import io.kuryx.pulse.core.HardwareProbe
import io.kuryx.pulse.core.ImageInspection
import io.kuryx.pulse.core.KeepAliveHelper
import io.kuryx.pulse.core.KeepAliveStatus
import io.kuryx.pulse.core.MonitorConfig
import io.kuryx.pulse.core.OverlayConfig
import io.kuryx.pulse.core.PartitionFlasher
import io.kuryx.pulse.core.PartitionInfo
import io.kuryx.pulse.core.RebootMode
import io.kuryx.pulse.core.StealthStatus
import io.kuryx.pulse.core.TelemetryHub
import io.kuryx.pulse.core.TelemetryStore
import io.kuryx.pulse.guard.AppGuardRepository
import io.kuryx.pulse.guard.GuardConfig
import io.kuryx.pulse.guard.GuardContract
import io.kuryx.pulse.guard.ManagedAppInfo
import io.kuryx.pulse.guard.PulseXposedBridge
import io.kuryx.pulse.service.MonitorIpc
import io.kuryx.pulse.service.MonitorService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class FlashUiState(
    val isScanning: Boolean = false,
    val isBusy: Boolean = false,
    val busyStep: String = "",
    val deviceInfo: DeviceFlashInfo = DeviceFlashInfo(),
    val partitions: List<PartitionInfo> = emptyList(),
    val backups: List<BackupEntry> = emptyList(),
    val stagedInspection: ImageInspection? = null,
    val selectedPartition: PartitionInfo? = null,
    val showFlashConfirmDialog: Boolean = false,
    val autoBackupBeforeFlash: Boolean = true,
    val statusMessage: String? = null
)

class PulseViewModel(application: Application) : AndroidViewModel(application) {

    private val store = TelemetryStore(application)
    private val tracker = ForegroundTracker(application)
    private val batterySensor = BatterySensor(application)

    val isMonitoring = TelemetryHub.isMonitoring
    val dailyMonitoring = TelemetryHub.dailyMonitoring
    val gameOverlayActive = TelemetryHub.gameOverlayActive
    val monitorConfig = TelemetryHub.monitorConfig
    val dailySummary = TelemetryHub.dailySummary
    val dailyHistory = TelemetryHub.dailyHistory
    val capabilities = TelemetryHub.capabilities
    val latestSample = TelemetryHub.latestSample
    val historySamples = TelemetryHub.historySamples
    val appStats = TelemetryHub.appStats
    val sessions = TelemetryHub.sessions
    val recordingState = TelemetryHub.recordingState
    val calibration = TelemetryHub.calibration
    val overlayConfig = TelemetryHub.overlayConfig
    val stealthStatus = TelemetryHub.stealthStatus

    private val _selectedTimedSec = MutableStateFlow(0)
    val selectedTimedSec: StateFlow<Int> = _selectedTimedSec.asStateFlow()

    private val _flashState = MutableStateFlow(FlashUiState(backups = store.loadBackups()))
    val flashState: StateFlow<FlashUiState> = _flashState.asStateFlow()

    val xposedStatus = PulseXposedBridge.status

    private val _guardConfig = MutableStateFlow(PulseXposedBridge.loadConfig())
    val guardConfig: StateFlow<GuardConfig> = _guardConfig.asStateFlow()

    private val _installedApps = MutableStateFlow<List<ManagedAppInfo>>(emptyList())
    val installedApps: StateFlow<List<ManagedAppInfo>> = _installedApps.asStateFlow()

    private val _isLoadingApps = MutableStateFlow(false)
    val isLoadingApps: StateFlow<Boolean> = _isLoadingApps.asStateFlow()

    private val _guardBusy = MutableStateFlow(false)
    val guardBusy: StateFlow<Boolean> = _guardBusy.asStateFlow()

    private val _guardMessage = MutableStateFlow<String?>(null)
    val guardMessage: StateFlow<String?> = _guardMessage.asStateFlow()

    private val _selectedFreezePackages = MutableStateFlow<Set<String>>(emptySet())
    val selectedFreezePackages: StateFlow<Set<String>> = _selectedFreezePackages.asStateFlow()

    private val _keepAliveStatus = MutableStateFlow(KeepAliveHelper.checkStatus(application))
    val keepAliveStatus: StateFlow<KeepAliveStatus> = _keepAliveStatus.asStateFlow()

    private val _keepAliveMessage = MutableStateFlow<String?>(null)
    val keepAliveMessage: StateFlow<String?> = _keepAliveMessage.asStateFlow()

    private var pendingCsvContent: String? = null
    private var pendingExportBackup: BackupEntry? = null

    private var serviceMessenger: Messenger? = null
    private var isServiceBound = false
    private var isClientAttached = false

    private val clientHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                MonitorIpc.MSG_SNAPSHOT -> {
                    val snap = MonitorIpc.decodeSnapshot(msg.data)
                    TelemetryHub.updateDailyMonitoring(snap.dailyEnabled)
                    TelemetryHub.updateGameOverlayActive(snap.gameOverlayActive)
                    if (snap.sample.timestampMs > 0L) {
                        TelemetryHub.pushSample(snap.sample)
                    }
                    TelemetryHub.updateRecordingState(snap.recordingState)
                    TelemetryHub.updateDailySummary(snap.dailySummary)
                    TelemetryHub.updateStealthStatus(
                        StealthStatus(
                            rootWorkerRunning = snap.rootShellActive,
                            overlayVisible = snap.gameOverlayActive,
                            usingUsageStats = snap.usingUsageStats,
                            fpsSourceLabel = snap.fpsSourceLabel,
                            separateMonitorProcess = true,
                            dailyZeroRoot = true,
                            dailyActive = snap.dailyEnabled,
                            gameOverlayActive = snap.gameOverlayActive
                        )
                    )
                    if (TelemetryHub.monitorConfig.value.dailyEnabled != snap.dailyEnabled) {
                        TelemetryHub.updateMonitorConfig(
                            TelemetryHub.monitorConfig.value.copy(dailyEnabled = snap.dailyEnabled)
                        )
                    }
                }
                MonitorIpc.MSG_DATA_UPDATED -> {
                    reloadTelemetryFromDisk()
                }
                MonitorIpc.MSG_CONFIG_UPDATED -> {
                    viewModelScope.launch(Dispatchers.IO) {
                        val cfg = store.loadMonitorConfig()
                        TelemetryHub.updateMonitorConfig(cfg)
                    }
                }
            }
        }
    }
    private val clientMessenger = Messenger(clientHandler)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val remote = Messenger(service)
            serviceMessenger = remote
            val reg = Message.obtain(null, MonitorIpc.MSG_REGISTER_CLIENT).apply {
                replyTo = clientMessenger
            }
            runCatching { remote.send(reg) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceMessenger = null
            TelemetryHub.updateGameOverlayActive(false)
            reloadTelemetryFromDisk()
        }
    }

    fun attachMonitorClient() {
        isClientAttached = true
        refreshKeepAliveStatus()
        reloadTelemetryFromDisk()
        refreshBatterySnapshotIfIdle()
        bindExistingMonitorService()
        viewModelScope.launch {
            delay(320L)
            if (!isClientAttached || serviceMessenger != null) return@launch
            val cfg = withContext(Dispatchers.IO) { store.loadMonitorConfig() }
            if (cfg.dailyEnabled) {
                PulseXposedBridge.setDailyKeepAlive(cfg.keepAliveEnabled)
                runCatching { MonitorService.reviveDailyMonitor(getApplication()) }
                rebindMonitorClient()
            }
        }
    }

    fun detachMonitorClient() {
        isClientAttached = false
        val remote = serviceMessenger
        if (remote != null) {
            val unreg = Message.obtain(null, MonitorIpc.MSG_UNREGISTER_CLIENT).apply {
                replyTo = clientMessenger
            }
            runCatching { remote.send(unreg) }
        }
        if (isServiceBound) {
            runCatching { getApplication<Application>().unbindService(serviceConnection) }
            isServiceBound = false
        }
        serviceMessenger = null
    }

    private fun bindExistingMonitorService() {
        if (isServiceBound) return
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, MonitorService::class.java)
        isServiceBound = runCatching {
            ctx.bindService(intent, serviceConnection, 0)
        }.getOrDefault(false)
    }

    private fun rebindMonitorClient() {
        viewModelScope.launch {
            delay(180L)
            if (!isClientAttached || serviceMessenger != null) return@launch
            if (isServiceBound) {
                runCatching { getApplication<Application>().unbindService(serviceConnection) }
                isServiceBound = false
            }
            bindExistingMonitorService()
        }
    }

    private fun reloadTelemetryFromDisk() {
        viewModelScope.launch(Dispatchers.IO) {
            val cfg = store.loadMonitorConfig()
            val summary = store.loadDailySummary()
            val history = store.loadDailyHistory()
            val stats = store.loadAppStats().values.toList()
            val sessionsList = store.loadSessions()
            TelemetryHub.updateMonitorConfig(cfg)
            TelemetryHub.updateDailySummary(summary)
            TelemetryHub.updateDailyHistory(history)
            TelemetryHub.updateAppStats(stats)
            TelemetryHub.updateSessions(sessionsList)
        }
    }

    fun refreshBatterySnapshotIfIdle() {
        if (serviceMessenger != null) return
        viewModelScope.launch(Dispatchers.IO) {
            batterySensor.seedFromStickyBroadcast()
            val sample = batterySensor.readSample(
                calibration = monitorConfig.value.calibration,
                foregroundPkg = "",
                foregroundLabel = "待机预览"
            )
            if (serviceMessenger == null) {
                TelemetryHub.pushSample(sample)
            }
        }
    }

    fun refreshUsagePermissionState() {
        TelemetryHub.updateStealthStatus(
            TelemetryHub.stealthStatus.value.copy(
                usingUsageStats = tracker.hasUsageStatsPermission()
            )
        )
        refreshKeepAliveStatus()
    }

    fun refreshKeepAliveStatus() {
        _keepAliveStatus.value = KeepAliveHelper.checkStatus(getApplication())
    }

    fun hardenKeepAliveNow() {
        viewModelScope.launch(Dispatchers.IO) {
            val (ok, msg) = KeepAliveHelper.hardenWithRoot(getApplication<Application>().packageName)
            val cfg = monitorConfig.value
            PulseXposedBridge.setDailyKeepAlive(cfg.dailyEnabled && cfg.keepAliveEnabled)
            _keepAliveStatus.value = KeepAliveHelper.checkStatus(getApplication())
            _keepAliveMessage.value = msg
            if (ok) {
                TelemetryHub.updateStealthStatus(
                    TelemetryHub.stealthStatus.value.copy(
                        usingUsageStats = tracker.hasUsageStatsPermission()
                    )
                )
            }
        }
    }

    fun clearKeepAliveMessage() {
        _keepAliveMessage.value = null
    }

    fun probeOnce() {
        viewModelScope.launch(Dispatchers.IO) {
            batterySensor.seedFromStickyBroadcast()
            val caps = HardwareProbe.probeCapabilities()
            TelemetryHub.updateCapabilities(caps)
            TelemetryHub.updateStealthStatus(
                TelemetryHub.stealthStatus.value.copy(
                    usingUsageStats = tracker.hasUsageStatsPermission(),
                    fpsSourceLabel = caps.fpsSource.label
                )
            )
        }
    }

    fun setDailyMonitorEnabled(enabled: Boolean) {
        val wasRunning = serviceMessenger != null || isServiceBound || dailyMonitoring.value || gameOverlayActive.value
        val next = monitorConfig.value.copy(dailyEnabled = enabled)
        store.saveMonitorConfig(next)
        TelemetryHub.updateMonitorConfig(next)
        TelemetryHub.updateDailyMonitoring(enabled)
        TelemetryHub.updateStealthStatus(
            TelemetryHub.stealthStatus.value.copy(dailyActive = enabled)
        )
        PulseXposedBridge.setDailyKeepAlive(enabled && next.keepAliveEnabled)

        if (enabled) {
            if (next.keepAliveEnabled) {
                viewModelScope.launch(Dispatchers.IO) {
                    KeepAliveHelper.hardenWithRoot(getApplication<Application>().packageName)
                    _keepAliveStatus.value = KeepAliveHelper.checkStatus(getApplication())
                    TelemetryHub.updateStealthStatus(
                        TelemetryHub.stealthStatus.value.copy(
                            usingUsageStats = tracker.hasUsageStatsPermission()
                        )
                    )
                }
            }
            MonitorService.startDailyMonitor(getApplication())
            rebindMonitorClient()
        } else if (wasRunning) {
            MonitorService.stopDailyMonitor(getApplication())
        }
    }

    fun startGameOverlay() {
        MonitorService.startGameHud(getApplication())
        TelemetryHub.updateGameOverlayActive(true)
        rebindMonitorClient()
    }

    fun stopGameOverlay() {
        val wasRunning = serviceMessenger != null || isServiceBound || gameOverlayActive.value || dailyMonitoring.value
        if (wasRunning) {
            MonitorService.stopGameHud(getApplication())
        }
        TelemetryHub.updateGameOverlayActive(false)
    }

    fun setTimedDurationPreset(seconds: Int) {
        _selectedTimedSec.value = seconds
    }

    fun startRecording() {
        MonitorService.startRecording(getApplication(), _selectedTimedSec.value)
        TelemetryHub.updateGameOverlayActive(true)
        rebindMonitorClient()
    }

    fun stopRecording() {
        if (serviceMessenger != null || gameOverlayActive.value || recordingState.value.isRecording) {
            MonitorService.stopRecording(getApplication())
        }
    }

    fun updateMonitorConfig(transform: (MonitorConfig) -> MonitorConfig) {
        val next = transform(monitorConfig.value)
        store.saveMonitorConfig(next)
        TelemetryHub.updateMonitorConfig(next)
        PulseXposedBridge.setDailyKeepAlive(next.dailyEnabled && next.keepAliveEnabled)
        if (serviceMessenger != null) {
            MonitorService.reloadConfig(getApplication())
        }
    }

    fun updateCalibration(transform: (CalibrationConfig) -> CalibrationConfig) {
        updateMonitorConfig { it.copy(calibration = transform(it.calibration)) }
    }

    fun updateOverlayConfig(transform: (OverlayConfig) -> OverlayConfig) {
        updateMonitorConfig { it.copy(overlayConfig = transform(it.overlayConfig)) }
    }

    fun clearAppStats() {
        if (serviceMessenger != null) {
            MonitorService.clearDailyStats(getApplication())
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                store.clearAppStats()
                store.clearDailySummary()
                TelemetryHub.updateAppStats(emptyList())
                TelemetryHub.updateDailySummary(DailyPowerSummary())
            }
        }
    }

    fun archiveAndResetDaily() {
        if (serviceMessenger != null) {
            MonitorService.archiveDailyStats(getApplication())
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                val prevSummary = store.loadDailySummary()
                val prevStats = store.loadAppStats().values.sortedByDescending { it.effectiveChargeMah }
                val hasData = prevSummary.screenOnSeconds >= 5.0 ||
                    prevSummary.screenOffSeconds >= 10.0 ||
                    prevSummary.totalEnergyMwh >= 0.5 ||
                    prevSummary.totalChargeMah >= 0.2 ||
                    prevStats.isNotEmpty()
                if (hasData) {
                    val nowMs = System.currentTimeMillis()
                    val startAt = when {
                        prevSummary.trackingSinceMs > 0L -> prevSummary.trackingSinceMs
                        prevSummary.lastUnplugMs > 0L -> prevSummary.lastUnplugMs
                        else -> nowMs
                    }
                    val startPct = if (prevSummary.startBatteryPercent > 0) {
                        prevSummary.startBatteryPercent
                    } else {
                        prevSummary.lastUnplugPercent
                    }
                    val record = DailyHistoryRecord(
                        id = "${nowMs}_${UUID.randomUUID().toString().take(8)}",
                        startedAtMs = startAt,
                        endedAtMs = nowMs,
                        startBatteryPercent = startPct,
                        endBatteryPercent = prevSummary.endBatteryPercent,
                        triggerReason = "手动归档",
                        summary = prevSummary.copy(chargingDetectedAtMs = 0L, chargingStartPercent = 0),
                        appStats = prevStats
                    )
                    store.saveDailyHistoryRecord(record)
                }
                store.clearAppStats()
                store.clearDailySummary()
                TelemetryHub.updateAppStats(emptyList())
                TelemetryHub.updateDailySummary(DailyPowerSummary())
                TelemetryHub.updateDailyHistory(store.loadDailyHistory())
            }
        }
    }

    fun deleteDailyHistoryRecord(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            store.deleteDailyHistoryRecord(id)
            TelemetryHub.updateDailyHistory(store.loadDailyHistory())
        }
    }

    fun clearDailyHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            store.clearDailyHistory()
            TelemetryHub.updateDailyHistory(emptyList())
        }
    }

    fun prepareDailyHistoryCsv(record: DailyHistoryRecord) {
        pendingCsvContent = store.dailyHistoryToCsv(record)
    }

    fun buildSessionTuningSummary(session: BenchmarkSession): String {
        return store.sessionToTuningSummary(session)
    }

    fun deleteSession(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            store.deleteSession(id)
            TelemetryHub.updateSessions(store.loadSessions())
        }
    }

    fun prepareSessionCsv(session: BenchmarkSession) {
        pendingCsvContent = store.sessionToCsv(session)
    }

    fun prepareAppStatsCsv(stats: List<AppPowerStat>) {
        pendingCsvContent = store.appStatsToCsv(stats)
    }

    fun writePendingCsvToUri(uri: Uri, onDone: (Boolean) -> Unit) {
        val content = pendingCsvContent ?: return onDone(false)
        pendingCsvContent = null
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                } ?: error("无法打开目标文件")
            }.isSuccess
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    fun inspectPartitions() {
        if (_flashState.value.isScanning || _flashState.value.isBusy) return
        _flashState.value = _flashState.value.copy(isScanning = true, statusMessage = null)
        viewModelScope.launch(Dispatchers.IO) {
            val (info, parts) = PartitionFlasher.inspectDevice()
            val backups = store.loadBackups()
            val curInspection = _flashState.value.stagedInspection
            val autoMatched = if (curInspection != null && _flashState.value.selectedPartition == null) {
                PartitionFlasher.resolveSuggestedPartition(curInspection, parts, info.activeSlot)
            } else {
                _flashState.value.selectedPartition
            }
            _flashState.value = _flashState.value.copy(
                isScanning = false,
                deviceInfo = info,
                partitions = parts,
                backups = backups,
                selectedPartition = autoMatched,
                statusMessage = if (parts.isEmpty()) "未检测到分区或尚未授予 Root 权限" else null
            )
        }
    }

    fun onImagePicked(uri: Uri?) {
        if (uri == null) return
        val oldStagedPath = _flashState.value.stagedInspection?.staged?.filePath
        if (!oldStagedPath.isNullOrEmpty()) {
            runCatching { File(oldStagedPath).delete() }
        }

        _flashState.value = _flashState.value.copy(
            isBusy = true,
            busyStep = "正在解析镜像头并匹配目标分区...",
            stagedInspection = null,
            selectedPartition = null,
            showFlashConfirmDialog = false,
            statusMessage = null
        )

        viewModelScope.launch(Dispatchers.IO) {
            var info = _flashState.value.deviceInfo
            var parts = _flashState.value.partitions
            if (parts.isEmpty()) {
                val inspected = PartitionFlasher.inspectDevice()
                info = inspected.first
                parts = inspected.second
            }

            val res = PartitionFlasher.stageAndInspectImage(
                context = getApplication(),
                uri = uri,
                partitions = parts,
                activeSlot = info.activeSlot
            )
            if (res.isSuccess) {
                val inspection = res.getOrThrow()
                val suggested = PartitionFlasher.resolveSuggestedPartition(
                    inspection = inspection,
                    partitions = parts,
                    activeSlot = info.activeSlot
                )
                _flashState.value = _flashState.value.copy(
                    isBusy = false,
                    busyStep = "",
                    deviceInfo = info,
                    partitions = parts,
                    stagedInspection = inspection,
                    selectedPartition = suggested
                )
            } else {
                _flashState.value = _flashState.value.copy(
                    isBusy = false,
                    busyStep = "",
                    deviceInfo = info,
                    partitions = parts,
                    statusMessage = res.exceptionOrNull()?.message ?: "镜像准备失败"
                )
            }
        }
    }

    fun selectTargetPartition(partition: PartitionInfo) {
        _flashState.value = _flashState.value.copy(selectedPartition = partition)
    }

    fun switchSelectedPartitionSlot(targetSlot: String) {
        val current = _flashState.value.selectedPartition ?: return
        val match = _flashState.value.partitions.firstOrNull {
            it.baseName == current.baseName && it.slot == targetSlot
        } ?: return
        _flashState.value = _flashState.value.copy(selectedPartition = match)
    }

    fun setAutoBackup(enabled: Boolean) {
        _flashState.value = _flashState.value.copy(autoBackupBeforeFlash = enabled)
    }

    fun requestFlashConfirm() {
        if (_flashState.value.stagedInspection != null && _flashState.value.selectedPartition != null) {
            _flashState.value = _flashState.value.copy(showFlashConfirmDialog = true)
        }
    }

    fun dismissFlashConfirmDialog() {
        _flashState.value = _flashState.value.copy(showFlashConfirmDialog = false)
    }

    fun clearStagedImage() {
        val path = _flashState.value.stagedInspection?.staged?.filePath
        if (!path.isNullOrEmpty()) {
            runCatching { File(path).delete() }
        }
        _flashState.value = _flashState.value.copy(
            stagedInspection = null,
            selectedPartition = null,
            showFlashConfirmDialog = false
        )
    }

    fun confirmAndFlash() {
        val part = _flashState.value.selectedPartition ?: return
        val staged = _flashState.value.stagedInspection?.staged ?: return
        val autoBackup = _flashState.value.autoBackupBeforeFlash

        _flashState.value = _flashState.value.copy(
            isBusy = true,
            busyStep = "准备刷入 ${part.name}...",
            stagedInspection = null,
            selectedPartition = null,
            showFlashConfirmDialog = false
        )

        viewModelScope.launch(Dispatchers.IO) {
            val result = PartitionFlasher.flashImage(
                store = store,
                partition = part,
                staged = staged,
                autoBackup = autoBackup,
                onStep = { step ->
                    _flashState.value = _flashState.value.copy(busyStep = step)
                }
            )
            val msg = when (result) {
                is FlashOpResult.Success -> "${result.message}\nSHA-256: ${result.sha256.take(16)}..."
                is FlashOpResult.Failure -> result.error
            }
            _flashState.value = _flashState.value.copy(
                isBusy = false,
                busyStep = "",
                backups = store.loadBackups(),
                statusMessage = msg
            )
        }
    }

    fun backupSinglePartition(partition: PartitionInfo) {
        if (_flashState.value.isBusy) return
        _flashState.value = _flashState.value.copy(isBusy = true, busyStep = "正在备份 ${partition.name}...")
        viewModelScope.launch(Dispatchers.IO) {
            val res = PartitionFlasher.backupPartition(store, partition)
            val msg = if (res.isSuccess) {
                val entry = res.getOrThrow()
                "备份完成: ${entry.fileName}\nSHA-256: ${entry.sha256.take(16)}..."
            } else {
                res.exceptionOrNull()?.message ?: "备份失败"
            }
            _flashState.value = _flashState.value.copy(
                isBusy = false,
                busyStep = "",
                backups = store.loadBackups(),
                statusMessage = msg
            )
        }
    }

    fun restoreBackup(backup: BackupEntry) {
        if (_flashState.value.isBusy) return
        _flashState.value = _flashState.value.copy(isBusy = true, busyStep = "正在还原 ${backup.partitionName}...")
        viewModelScope.launch(Dispatchers.IO) {
            val res = PartitionFlasher.restoreBackup(store, backup) { step ->
                _flashState.value = _flashState.value.copy(busyStep = step)
            }
            val msg = when (res) {
                is FlashOpResult.Success -> res.message
                is FlashOpResult.Failure -> res.error
            }
            _flashState.value = _flashState.value.copy(
                isBusy = false,
                busyStep = "",
                statusMessage = msg
            )
        }
    }

    fun prepareExportBackup(backup: BackupEntry) {
        pendingExportBackup = backup
    }

    fun writePendingBackupToUri(uri: Uri) {
        val backup = pendingExportBackup ?: return
        pendingExportBackup = null
        viewModelScope.launch(Dispatchers.IO) {
            val res = PartitionFlasher.exportBackupToUri(getApplication(), store, backup, uri)
            _flashState.value = _flashState.value.copy(
                statusMessage = if (res.isSuccess) "备份已导出: ${backup.fileName}" else "导出失败: ${res.exceptionOrNull()?.message}"
            )
        }
    }

    fun deleteBackup(backup: BackupEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            PartitionFlasher.deleteBackup(store, backup)
            _flashState.value = _flashState.value.copy(backups = store.loadBackups())
        }
    }

    fun clearFlashMessage() {
        _flashState.value = _flashState.value.copy(statusMessage = null)
    }

    fun rebootDevice(mode: RebootMode) {
        viewModelScope.launch(Dispatchers.IO) {
            PartitionFlasher.reboot(mode)
        }
    }

    fun refreshInstalledApps(force: Boolean = false) {
        if (_isLoadingApps.value) return
        if (!force && _installedApps.value.isNotEmpty()) return
        _isLoadingApps.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val apps = runCatching {
                AppGuardRepository.loadInstalledApps(getApplication())
            }.getOrDefault(emptyList())
            val validPkgSet = apps.mapTo(HashSet(apps.size)) { it.packageName }
            _installedApps.value = apps
            _selectedFreezePackages.value = _selectedFreezePackages.value.filterTo(HashSet()) {
                it in validPkgSet && !GuardContract.isProtectedCorePackage(it)
            }
            _isLoadingApps.value = false
        }
    }

    private fun updateGuardConfig(transform: (GuardConfig) -> GuardConfig) {
        val next = transform(_guardConfig.value)
        _guardConfig.value = next
        PulseXposedBridge.saveConfig(next)
    }

    fun setAutostartEnabled(enabled: Boolean) {
        updateGuardConfig { it.copy(autostartEnabled = enabled) }
    }

    fun setAssociatedStartEnabled(enabled: Boolean) {
        updateGuardConfig { it.copy(associatedStartEnabled = enabled) }
    }

    fun toggleAssociatedStartPackage(packageName: String, restrict: Boolean) {
        if (restrict && GuardContract.isProtectedCorePackage(packageName)) return
        updateGuardConfig { cfg ->
            val updated = if (restrict) {
                cfg.associatedStartPackages + packageName
            } else {
                cfg.associatedStartPackages - packageName
            }
            cfg.copy(associatedStartPackages = updated)
        }
    }

    fun toggleAutostartPackage(packageName: String, restrict: Boolean) {
        if (restrict && GuardContract.isProtectedCorePackage(packageName)) return
        updateGuardConfig { cfg ->
            val updated = if (restrict) {
                cfg.autostartPackages + packageName
            } else {
                cfg.autostartPackages - packageName
            }
            cfg.copy(autostartPackages = updated)
        }
    }

    fun setTaskCleanupEnabled(enabled: Boolean) {
        updateGuardConfig { it.copy(taskCleanupEnabled = enabled) }
    }

    fun toggleTaskCleanupPackage(packageName: String, killOnSwipe: Boolean) {
        if (killOnSwipe && GuardContract.isProtectedCorePackage(packageName)) return
        updateGuardConfig { cfg ->
            val updated = if (killOnSwipe) {
                cfg.taskCleanupPackages + packageName
            } else {
                cfg.taskCleanupPackages - packageName
            }
            cfg.copy(taskCleanupPackages = updated)
        }
    }

    fun setAutoRefreezeEnabled(enabled: Boolean) {
        updateGuardConfig { it.copy(autoRefreezeEnabled = enabled) }
    }

    fun setVerboseGuardLog(enabled: Boolean) {
        updateGuardConfig { it.copy(verboseGuardLog = enabled) }
    }

    fun exemptGuardPackages(packages: Collection<String>) {
        val toRemove = packages.map { it.trim() }.filterTo(HashSet()) { it.isNotEmpty() }
        if (toRemove.isEmpty()) return
        updateGuardConfig { cfg ->
            cfg.copy(
                autostartPackages = cfg.autostartPackages - toRemove,
                associatedStartPackages = cfg.associatedStartPackages - toRemove,
                taskCleanupPackages = cfg.taskCleanupPackages - toRemove
            )
        }
        _guardMessage.value = "已豁免 ${toRemove.size} 个系统组件或 Xposed 模块"
    }

    fun toggleAutoRefreezePackage(packageName: String, enabled: Boolean) {
        if (enabled && GuardContract.isProtectedCorePackage(packageName)) return
        updateGuardConfig { cfg ->
            val updated = if (enabled) {
                cfg.autoRefreezePackages + packageName
            } else {
                cfg.autoRefreezePackages - packageName
            }
            cfg.copy(autoRefreezePackages = updated)
        }
    }

    fun toggleFreezeSelection(packageName: String) {
        if (GuardContract.isProtectedCorePackage(packageName)) return
        val current = _selectedFreezePackages.value
        _selectedFreezePackages.value = if (packageName in current) {
            current - packageName
        } else {
            current + packageName
        }
    }

    fun clearFreezeSelection() {
        _selectedFreezePackages.value = emptySet()
    }

    fun freezePackages(packages: Collection<String>) {
        val targets = packages.filterNot { GuardContract.isProtectedCorePackage(it) }
        if (targets.isEmpty() || _guardBusy.value) return
        _guardBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val result = AppGuardRepository.freezePackages(getApplication(), targets)
            val refreshed = runCatching {
                AppGuardRepository.loadInstalledApps(getApplication())
            }.getOrNull()
            if (refreshed != null) {
                _installedApps.value = refreshed
            }
            if (_guardConfig.value.autoRefreezeEnabled) {
                val frozenNow = (refreshed ?: _installedApps.value)
                    .filter { it.packageName in targets && it.isFrozen }
                    .map { it.packageName }
                if (frozenNow.isNotEmpty()) {
                    updateGuardConfig { cfg ->
                        cfg.copy(autoRefreezePackages = cfg.autoRefreezePackages + frozenNow)
                    }
                }
            }
            _selectedFreezePackages.value = _selectedFreezePackages.value - targets.toSet()
            _guardMessage.value = result.detail
            _guardBusy.value = false
        }
    }

    fun unfreezePackages(packages: Collection<String>) {
        val targets = packages.filterNot { GuardContract.isProtectedCorePackage(it) }
        if (targets.isEmpty() || _guardBusy.value) return
        _guardBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val result = AppGuardRepository.unfreezePackages(getApplication(), targets)
            val refreshed = runCatching {
                AppGuardRepository.loadInstalledApps(getApplication())
            }.getOrNull()
            if (refreshed != null) {
                _installedApps.value = refreshed
            }
            val unfrozenNow = (refreshed ?: _installedApps.value)
                .filter { it.packageName in targets && !it.isFrozen }
                .map { it.packageName }
                .toSet()
            if (unfrozenNow.isNotEmpty()) {
                updateGuardConfig { cfg ->
                    cfg.copy(autoRefreezePackages = cfg.autoRefreezePackages - unfrozenNow)
                }
            }
            _selectedFreezePackages.value = _selectedFreezePackages.value - targets.toSet()
            _guardMessage.value = result.detail
            _guardBusy.value = false
        }
    }

    fun unfreezeAndLaunchApp(packageName: String) {
        if (_guardBusy.value) return
        _guardBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            if (_guardConfig.value.autoRefreezeEnabled &&
                !GuardContract.isProtectedCorePackage(packageName)
            ) {
                updateGuardConfig { cfg ->
                    cfg.copy(autoRefreezePackages = cfg.autoRefreezePackages + packageName)
                }
            }
            val res = AppGuardRepository.unfreezeAndLaunch(getApplication(), packageName)
            runCatching {
                AppGuardRepository.loadInstalledApps(getApplication())
            }.getOrNull()?.let { _installedApps.value = it }

            if (res.isFailure) {
                _guardMessage.value = res.exceptionOrNull()?.message ?: "解冻并启动失败"
            }
            _guardBusy.value = false
        }
    }

    fun requestSystemScope() {
        PulseXposedBridge.requestSystemScope { _, msg ->
            _guardMessage.value = msg
        }
    }

    fun hotReloadXposed() {
        if (_guardBusy.value) return
        _guardBusy.value = true
        PulseXposedBridge.hotReloadSystemServer { _, msg ->
            _guardBusy.value = false
            _guardMessage.value = msg
        }
    }

    fun clearGuardMessage() {
        _guardMessage.value = null
    }

    override fun onCleared() {
        detachMonitorClient()
        if (!_flashState.value.isBusy) {
            val path = _flashState.value.stagedInspection?.staged?.filePath
            if (!path.isNullOrEmpty()) {
                runCatching { File(path).delete() }
            }
        }
        super.onCleared()
    }
}
