package io.kuryx.pulse.core

enum class CurrentUnitMode(val label: String) {
    AUTO("自动"),
    MICRO_AMP("uA"),
    MILLI_AMP("mA")
}

enum class FpsSourceType(val label: String) {
    DRM_NODE("内核 DRM 节点"),
    TIMESTATS("SurfaceFlinger TimeStats"),
    UNAVAILABLE("不可用")
}

enum class RebootMode(val label: String, val arg: String) {
    SYSTEM("重启系统", ""),
    BOOTLOADER("重启到 Bootloader", "bootloader"),
    RECOVERY("重启到 Recovery", "recovery")
}

enum class HudViewMode(val label: String) {
    COMPACT("精简胶囊"),
    STANDARD("硬件扩展"),
    DETAILED("详细面板");

    fun next(): HudViewMode = when (this) {
        COMPACT -> STANDARD
        STANDARD -> DETAILED
        DETAILED -> COMPACT
    }
}

data class CalibrationConfig(
    val currentUnitMode: CurrentUnitMode = CurrentUnitMode.AUTO,
    val cellMultiplier: Int = 1,
    val invertCurrentSign: Boolean = false,
    val sampleIntervalMs: Long = 1000L
)

data class OverlayConfig(
    val enabled: Boolean = false,
    val compactMode: Boolean = true,
    val viewMode: HudViewMode = if (compactMode) HudViewMode.COMPACT else HudViewMode.STANDARD,
    val locked: Boolean = false,
    val alpha: Float = 0.88f,
    val textScale: Float = 1.0f,
    val posX: Int = 48,
    val posY: Int = 180
)

data class MonitorConfig(
    val dailyEnabled: Boolean = false,
    val dailyIntervalMs: Long = 5000L,
    val startDailyOnBoot: Boolean = true,
    val keepAliveEnabled: Boolean = true,
    val showPowerInNotification: Boolean = true,
    val notifIntervalMs: Long = 10000L,
    val autoResetAfterCharge: Boolean = true,
    val gameIntervalMs: Long = 1000L,
    val calibration: CalibrationConfig = CalibrationConfig(),
    val overlayConfig: OverlayConfig = OverlayConfig()
)

data class CpuClusterInfo(
    val policyName: String,
    val relatedCpus: List<Int>,
    val cpuinfoMaxMhz: Int,
    val curFreqPath: String,
    val maxFreqPath: String
) {
    val shortLabel: String
        get() = when {
            relatedCpus.isEmpty() -> policyName
            relatedCpus.size == 1 -> "C${relatedCpus.first()}"
            relatedCpus.last() - relatedCpus.first() + 1 == relatedCpus.size ->
                "C${relatedCpus.first()}-${relatedCpus.last()}"
            else -> "C${relatedCpus.joinToString(",")}"
        }
}

data class HardwareCapabilities(
    val hasRoot: Boolean = false,
    val fpsSource: FpsSourceType = FpsSourceType.UNAVAILABLE,
    val drmFpsPath: String = "",
    val thermalPath: String = "",
    val thermalLabel: String = "",
    val gpuThermalPath: String = "",
    val gpuThermalLabel: String = "",
    val skinThermalPath: String = "",
    val skinThermalLabel: String = "",
    val currentPath: String = "/sys/class/power_supply/battery/current_now",
    val voltagePath: String = "/sys/class/power_supply/battery/voltage_now",
    val statusPath: String = "/sys/class/power_supply/battery/status",
    val capacityPath: String = "/sys/class/power_supply/battery/capacity",
    val tempPath: String = "/sys/class/power_supply/battery/temp",
    val cpuClusters: List<CpuClusterInfo> = emptyList(),
    val gpuFreqPath: String = "",
    val gpuBusyPath: String = "",
    val kfasDir: String = "",
    val pageSizeKb: Int = 4,
    val clkTck: Int = 100
)

data class HotThreadSample(
    val tid: Int,
    val name: String,
    val cpuPct: Double,
    val cpuCore: Int
)

data class ThreadBenchmarkSummary(
    val name: String,
    val sampleCount: Int,
    val avgCpuPct: Double,
    val peakCpuPct: Double,
    val primaryCore: Int,
    val clusterDist: String,
    val highLoadRatioPct: Double
)

data class FrameTimeBucket(
    val label: String,
    val count: Int,
    val ratioPct: Double
)

data class FrameHitchEvent(
    val elapsedSec: Float,
    val fps: Double,
    val frameTimeMs: Double,
    val powerW: Double,
    val socTempC: Double,
    val cpuThrottled: Boolean,
    val gpuFreqMhz: Int,
    val procRssMb: Double,
    val topThread: String
)

data class TelemetrySample(
    val timestampMs: Long = 0L,
    val powerW: Double = 0.0,
    val currentMa: Double = 0.0,
    val voltageV: Double = 0.0,
    val batteryPercent: Int = 0,
    val isCharging: Boolean = false,
    val batteryTempC: Double = 0.0,
    val socTempC: Double = 0.0,
    val gpuTempC: Double = 0.0,
    val skinTempC: Double = 0.0,
    val fps: Double = 0.0,
    val frameTimeMs: Double = 0.0,
    val jankFrames: Int = 0,
    val foregroundPkg: String = "",
    val foregroundLabel: String = "",
    val rawCurrent: Long = 0L,
    val rawVoltage: Long = 0L,
    val cpuLoadPct: Double = 0.0,
    val cpuFreqMhz: List<Int> = emptyList(),
    val cpuCapMhz: List<Int> = emptyList(),
    val cpuClusterLoadPct: List<Double> = emptyList(),
    val gpuFreqMhz: Int = 0,
    val gpuLoadPct: Double = 0.0,
    val procPid: Int = 0,
    val procRssMb: Double = 0.0,
    val procThreads: Int = 0,
    val sysMemTotalMb: Double = 0.0,
    val sysMemAvailMb: Double = 0.0,
    val topThreads: List<HotThreadSample> = emptyList(),
    val schedActive: Boolean = false,
    val schedMode: String = "",
    val schedTargetFps: Int = 0,
    val schedPerf: Int = 0,
    val schedBottleneck: String = "",
    val schedCritBusyPct: Int = 0,
    val schedFrameUs: Int = 0,
    val schedExecUs: Int = 0,
    val schedDelayUs: Int = 0,
    val schedDqWaitUs: Int = 0,
    val schedDroppedTotal: Int = 0,
    val schedRescuesTotal: Int = 0,
    val schedPreRescuesTotal: Int = 0
)

data class AppPowerStat(
    val packageName: String,
    val label: String,
    val totalSeconds: Double,
    val sampleCount: Int,
    val avgPowerW: Double,
    val peakPowerW: Double,
    val energyMwh: Double,
    val avgFps: Double,
    val lastSeenMs: Long,
    val chargeMah: Double = 0.0
) {
    val effectiveChargeMah: Double
        get() = if (chargeMah > 0.0) chargeMah else if (energyMwh > 0.0) energyMwh / 3.85 else 0.0
}

data class DailyPowerSummary(
    val trackingSinceMs: Long = 0L,
    val lastUnplugMs: Long = 0L,
    val lastUnplugPercent: Int = 0,
    val startBatteryPercent: Int = 0,
    val endBatteryPercent: Int = 0,
    val chargingDetectedAtMs: Long = 0L,
    val chargingStartPercent: Int = 0,
    val screenOnSeconds: Double = 0.0,
    val screenOnEnergyMwh: Double = 0.0,
    val screenOnSampleCount: Int = 0,
    val screenOnPeakPowerW: Double = 0.0,
    val screenOffSeconds: Double = 0.0,
    val screenOffEnergyMwh: Double = 0.0,
    val screenOffMah: Double = 0.0,
    val maxBatteryTempC: Double = 0.0,
    val recentPowerPoints: List<Double> = emptyList(),
    val screenOnMah: Double = 0.0
) {
    val screenOnAvgPowerW: Double
        get() = if (screenOnSeconds > 0.1) (screenOnEnergyMwh * 3.6) / screenOnSeconds else 0.0

    val screenOffAvgPowerW: Double
        get() = if (screenOffSeconds > 1.0) (screenOffEnergyMwh * 3.6) / screenOffSeconds else 0.0

    val screenOffAvgCurrentMa: Double
        get() = if (screenOffSeconds > 1.0) (screenOffMah * 3600.0) / screenOffSeconds else 0.0

    val totalEnergyMwh: Double
        get() = screenOnEnergyMwh + screenOffEnergyMwh

    val effectiveScreenOnMah: Double
        get() = if (screenOnMah > 0.0) screenOnMah else if (screenOnEnergyMwh > 0.0) screenOnEnergyMwh / 3.85 else 0.0

    val effectiveScreenOffMah: Double
        get() = if (screenOffMah > 0.0) screenOffMah else if (screenOffEnergyMwh > 0.0) screenOffEnergyMwh / 3.85 else 0.0

    val totalChargeMah: Double
        get() = effectiveScreenOnMah + effectiveScreenOffMah
}

data class DailyHistoryRecord(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val startBatteryPercent: Int,
    val endBatteryPercent: Int,
    val triggerReason: String = "充电自动归档",
    val summary: DailyPowerSummary,
    val appStats: List<AppPowerStat>
)

data class ClusterBenchmarkSummary(
    val policyName: String,
    val label: String,
    val hardwareMaxMhz: Int,
    val avgFreqMhz: Double,
    val maxFreqMhz: Int,
    val minFreqMhz: Int,
    val avgCapMhz: Double,
    val throttleRatioPct: Double,
    val avgLoadPct: Double
)

data class BenchmarkSample(
    val elapsedSec: Float,
    val powerW: Double,
    val fps: Double,
    val currentMa: Double,
    val voltageV: Double,
    val batteryTempC: Double,
    val socTempC: Double,
    val foregroundPkg: String,
    val jankFrames: Int = 0,
    val frameTimeMs: Double = 0.0,
    val gpuTempC: Double = 0.0,
    val skinTempC: Double = 0.0,
    val cpuLoadPct: Double = 0.0,
    val cpuFreqMhz: List<Int> = emptyList(),
    val cpuCapMhz: List<Int> = emptyList(),
    val cpuClusterLoadPct: List<Double> = emptyList(),
    val gpuFreqMhz: Int = 0,
    val gpuLoadPct: Double = 0.0,
    val procRssMb: Double = 0.0,
    val procThreads: Int = 0,
    val sysMemAvailMb: Double = 0.0,
    val topThreads: List<HotThreadSample> = emptyList(),
    val schedPerf: Int = 0,
    val schedBottleneck: String = "",
    val schedCritBusyPct: Int = 0,
    val schedFrameUs: Int = 0,
    val schedExecUs: Int = 0,
    val schedDelayUs: Int = 0,
    val schedDqWaitUs: Int = 0,
    val schedDroppedDelta: Int = 0,
    val schedRescuesDelta: Int = 0,
    val schedPreRescuesDelta: Int = 0
)

data class BenchmarkSession(
    val id: String,
    val targetPkg: String,
    val targetLabel: String,
    val startedAtMs: Long,
    val durationSec: Long,
    val avgFps: Double,
    val low1PctFps: Double,
    val minFps: Double,
    val maxFps: Double,
    val dropRatioPct: Double,
    val avgPowerW: Double,
    val peakPowerW: Double,
    val fpsPerWatt: Double,
    val peakBatteryTempC: Double,
    val peakSocTempC: Double,
    val samples: List<BenchmarkSample>,
    val sampleIntervalMs: Long = 1000L,
    val low5PctFps: Double = 0.0,
    val fpsStdDev: Double = 0.0,
    val severeDropRatioPct: Double = 0.0,
    val totalJankFrames: Int = 0,
    val avgFrameTimeMs: Double = 0.0,
    val p50FrameTimeMs: Double = 0.0,
    val p90FrameTimeMs: Double = 0.0,
    val p95FrameTimeMs: Double = 0.0,
    val p99FrameTimeMs: Double = 0.0,
    val maxFrameTimeMs: Double = 0.0,
    val frameTimeStdDevMs: Double = 0.0,
    val frameTimeBuckets: List<FrameTimeBucket> = emptyList(),
    val stutterCount: Int = 0,
    val severeStutterCount: Int = 0,
    val hitchEvents: List<FrameHitchEvent> = emptyList(),
    val powerStdDevW: Double = 0.0,
    val totalEnergyMwh: Double = 0.0,
    val totalChargeMah: Double = 0.0,
    val avgBatteryTempC: Double = 0.0,
    val avgSocTempC: Double = 0.0,
    val avgGpuTempC: Double = 0.0,
    val peakGpuTempC: Double = 0.0,
    val peakSkinTempC: Double = 0.0,
    val avgCpuLoadPct: Double = 0.0,
    val clusterSummaries: List<ClusterBenchmarkSummary> = emptyList(),
    val avgGpuFreqMhz: Double = 0.0,
    val peakGpuFreqMhz: Int = 0,
    val avgGpuLoadPct: Double = 0.0,
    val peakGpuLoadPct: Double = 0.0,
    val avgProcRssMb: Double = 0.0,
    val peakProcRssMb: Double = 0.0,
    val minProcRssMb: Double = 0.0,
    val rssDeltaMb: Double = 0.0,
    val avgProcThreads: Double = 0.0,
    val minSysMemAvailMb: Double = 0.0,
    val hotThreads: List<ThreadBenchmarkSummary> = emptyList(),
    val hasSchedulerTelemetry: Boolean = false,
    val schedulerMode: String = "",
    val avgSchedPerf: Double = 0.0,
    val avgSchedFrameUs: Double = 0.0,
    val avgSchedExecUs: Double = 0.0,
    val avgSchedDelayUs: Double = 0.0,
    val avgSchedDqWaitUs: Double = 0.0,
    val schedDroppedTotal: Int = 0,
    val schedRescuesTotal: Int = 0,
    val schedPreRescuesTotal: Int = 0,
    val schedBottleneckDist: String = "",
    val envSnapshot: String = ""
) {
    val effectiveChargeMah: Double
        get() = if (totalChargeMah > 0.0) totalChargeMah else if (totalEnergyMwh > 0.0) totalEnergyMwh / 3.85 else 0.0
}

fun formatMah(mah: Double): String {
    val safe = if (mah.isFinite() && mah > 0.0) mah else 0.0
    return if (safe >= 100.0) {
        String.format(java.util.Locale.US, "%.0f mAh", safe)
    } else {
        String.format(java.util.Locale.US, "%.1f mAh", safe)
    }
}

data class ActiveRecordingState(
    val isRecording: Boolean = false,
    val targetPkg: String = "",
    val targetLabel: String = "",
    val plannedDurationSec: Int = 0,
    val elapsedSec: Int = 0,
    val sampleCount: Int = 0,
    val currentAvgFps: Double = 0.0,
    val currentAvgPowerW: Double = 0.0
)

data class StealthStatus(
    val rootWorkerRunning: Boolean = false,
    val overlayVisible: Boolean = false,
    val usingUsageStats: Boolean = false,
    val fpsSourceLabel: String = FpsSourceType.UNAVAILABLE.label,
    val separateMonitorProcess: Boolean = true,
    val dailyZeroRoot: Boolean = true,
    val dailyActive: Boolean = false,
    val gameOverlayActive: Boolean = false,
    val zeroResidentDaemon: Boolean = true,
    val zeroTmpPayload: Boolean = true,
    val zeroOpenSocket: Boolean = true,
    val zeroAccessibility: Boolean = true
)

data class DeviceFlashInfo(
    val model: String = "",
    val androidRelease: String = "",
    val sdkInt: Int = 0,
    val kernelVersion: String = "",
    val activeSlot: String = "",
    val isAbDevice: Boolean = false
)

data class PartitionInfo(
    val name: String,
    val baseName: String,
    val slot: String,
    val blockPath: String,
    val sizeBytes: Long,
    val isCommonSafe: Boolean
)

data class BackupEntry(
    val id: String,
    val partitionName: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val createdAtMs: Long
)

data class StagedImage(
    val filePath: String,
    val displayName: String,
    val sizeBytes: Long,
    val sha256: String
)

enum class ImageMatchConfidence(val label: String) {
    HEADER_AND_NAME("魔数与文件名双重匹配"),
    HEADER("镜像头魔数识别"),
    FILENAME("文件名匹配"),
    MANUAL("未自动识别，请手动选择")
}

data class ImageInspection(
    val staged: StagedImage,
    val detectedTypeLabel: String,
    val isSparseImage: Boolean,
    val suggestedBaseName: String?,
    val suggestedSlot: String?,
    val confidence: ImageMatchConfidence,
    val candidateBaseNames: List<String> = emptyList()
)
