package io.kuryx.pulse.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.kuryx.pulse.core.AppPowerStat
import io.kuryx.pulse.core.BackupEntry
import io.kuryx.pulse.core.BenchmarkSession
import io.kuryx.pulse.core.CalibrationConfig
import io.kuryx.pulse.core.DeviceFlashInfo
import io.kuryx.pulse.core.FlashOpResult
import io.kuryx.pulse.core.ForegroundTracker
import io.kuryx.pulse.core.HardwareProbe
import io.kuryx.pulse.core.OverlayConfig
import io.kuryx.pulse.core.PartitionFlasher
import io.kuryx.pulse.core.PartitionInfo
import io.kuryx.pulse.core.RebootMode
import io.kuryx.pulse.core.StagedImage
import io.kuryx.pulse.core.TelemetryHub
import io.kuryx.pulse.core.TelemetryStore
import io.kuryx.pulse.guard.AppGuardRepository
import io.kuryx.pulse.guard.GuardConfig
import io.kuryx.pulse.guard.GuardContract
import io.kuryx.pulse.guard.ManagedAppInfo
import io.kuryx.pulse.guard.PulseXposedBridge
import io.kuryx.pulse.service.MonitorService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class FlashUiState(
    val isScanning: Boolean = false,
    val isBusy: Boolean = false,
    val busyStep: String = "",
    val deviceInfo: DeviceFlashInfo = DeviceFlashInfo(),
    val partitions: List<PartitionInfo> = emptyList(),
    val backups: List<BackupEntry> = emptyList(),
    val showAllPartitions: Boolean = false,
    val showInactiveSlot: Boolean = false,
    val pendingPartition: PartitionInfo? = null,
    val pendingStaged: StagedImage? = null,
    val autoBackupBeforeFlash: Boolean = true,
    val statusMessage: String? = null
)

class PulseViewModel(application: Application) : AndroidViewModel(application) {

    private val store = TelemetryStore(application)
    private val tracker = ForegroundTracker(application)

    val isMonitoring = TelemetryHub.isMonitoring
    val capabilities = TelemetryHub.capabilities
    val latestSample = TelemetryHub.latestSample
    val historySamples = TelemetryHub.historySamples
    val appStats = TelemetryHub.appStats
    val sessions = TelemetryHub.sessions
    val recordingState = TelemetryHub.recordingState
    val calibration = TelemetryHub.calibration
    val overlayConfig = TelemetryHub.overlayConfig
    val stealthStatus = TelemetryHub.stealthStatus

    private val _selectedTimedSec = MutableStateFlow(300)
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

    private var pendingCsvContent: String? = null
    private var pendingExportBackup: BackupEntry? = null
    private var partitionForImagePick: PartitionInfo? = null

    fun refreshUsagePermissionState() {
        TelemetryHub.updateStealthStatus(
            TelemetryHub.stealthStatus.value.copy(
                usingUsageStats = tracker.hasUsageStatsPermission()
            )
        )
    }

    fun probeOnce() {
        viewModelScope.launch(Dispatchers.IO) {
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

    fun startMonitor() {
        MonitorService.startMonitor(getApplication())
    }

    fun stopMonitor() {
        MonitorService.stopMonitor(getApplication())
    }

    fun toggleOverlay(show: Boolean) {
        val next = overlayConfig.value.copy(enabled = show)
        store.saveOverlayConfig(next)
        TelemetryHub.updateOverlayConfig(next)
        if (isMonitoring.value) {
            MonitorService.toggleOverlay(getApplication(), show)
        }
    }

    fun setTimedDurationPreset(seconds: Int) {
        _selectedTimedSec.value = seconds
    }

    fun startRecording() {
        MonitorService.startRecording(getApplication(), _selectedTimedSec.value)
    }

    fun stopRecording() {
        MonitorService.stopRecording(getApplication())
    }

    fun updateCalibration(transform: (CalibrationConfig) -> CalibrationConfig) {
        val next = transform(calibration.value)
        store.saveCalibration(next)
        TelemetryHub.updateCalibration(next)
    }

    fun updateOverlayConfig(transform: (OverlayConfig) -> OverlayConfig) {
        val next = transform(overlayConfig.value)
        store.saveOverlayConfig(next)
        TelemetryHub.updateOverlayConfig(next)
        if (isMonitoring.value) {
            MonitorService.updateConfig(getApplication())
        }
    }

    fun clearAppStats() {
        store.clearAppStats()
        TelemetryHub.updateAppStats(emptyList())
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
            _flashState.value = _flashState.value.copy(
                isScanning = false,
                deviceInfo = info,
                partitions = parts,
                backups = backups,
                statusMessage = if (parts.isEmpty()) "未检测到分区或尚未授予 Root 权限" else null
            )
        }
    }

    fun setShowAllPartitions(showAll: Boolean) {
        _flashState.value = _flashState.value.copy(showAllPartitions = showAll)
    }

    fun setShowInactiveSlot(inactive: Boolean) {
        _flashState.value = _flashState.value.copy(showInactiveSlot = inactive)
    }

    fun setAutoBackup(enabled: Boolean) {
        _flashState.value = _flashState.value.copy(autoBackupBeforeFlash = enabled)
    }

    fun beginImagePickFor(partition: PartitionInfo) {
        partitionForImagePick = partition
    }

    fun onImagePicked(uri: Uri?) {
        val partition = partitionForImagePick ?: return
        partitionForImagePick = null
        if (uri == null) return

        _flashState.value = _flashState.value.copy(isBusy = true, busyStep = "正在校验镜像文件并计算 SHA-256...")
        viewModelScope.launch(Dispatchers.IO) {
            val res = PartitionFlasher.stageAndInspectImage(getApplication(), uri, partition)
            if (res.isSuccess) {
                _flashState.value = _flashState.value.copy(
                    isBusy = false,
                    busyStep = "",
                    pendingPartition = partition,
                    pendingStaged = res.getOrNull()
                )
            } else {
                _flashState.value = _flashState.value.copy(
                    isBusy = false,
                    busyStep = "",
                    statusMessage = res.exceptionOrNull()?.message ?: "镜像准备失败"
                )
            }
        }
    }

    fun dismissFlashConfirm() {
        val staged = _flashState.value.pendingStaged
        if (staged != null) {
            runCatching { java.io.File(staged.filePath).delete() }
        }
        _flashState.value = _flashState.value.copy(pendingPartition = null, pendingStaged = null)
    }

    fun confirmAndFlash() {
        val part = _flashState.value.pendingPartition ?: return
        val staged = _flashState.value.pendingStaged ?: return
        val autoBackup = _flashState.value.autoBackupBeforeFlash

        _flashState.value = _flashState.value.copy(
            isBusy = true,
            busyStep = "准备刷入 ${part.name}...",
            pendingPartition = null,
            pendingStaged = null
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
}
