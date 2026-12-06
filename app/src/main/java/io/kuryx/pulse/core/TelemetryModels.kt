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

data class CalibrationConfig(
    val currentUnitMode: CurrentUnitMode = CurrentUnitMode.AUTO,
    val cellMultiplier: Int = 1,
    val invertCurrentSign: Boolean = false,
    val sampleIntervalMs: Long = 1000L
)

data class OverlayConfig(
    val enabled: Boolean = false,
    val compactMode: Boolean = true,
    val locked: Boolean = false,
    val alpha: Float = 0.88f,
    val textScale: Float = 1.0f,
    val posX: Int = 48,
    val posY: Int = 180
)

data class MonitorConfig(
    val dailyEnabled: Boolean = false,
    val dailyIntervalMs: Long = 3000L,
    val startDailyOnBoot: Boolean = false,
    val showPowerInNotification: Boolean = false,
    val gameIntervalMs: Long = 1000L,
    val calibration: CalibrationConfig = CalibrationConfig(),
    val overlayConfig: OverlayConfig = OverlayConfig()
)

data class HardwareCapabilities(
    val hasRoot: Boolean = false,
    val fpsSource: FpsSourceType = FpsSourceType.UNAVAILABLE,
    val drmFpsPath: String = "",
    val thermalPath: String = "",
    val thermalLabel: String = "",
    val currentPath: String = "/sys/class/power_supply/battery/current_now",
    val voltagePath: String = "/sys/class/power_supply/battery/voltage_now",
    val statusPath: String = "/sys/class/power_supply/battery/status",
    val capacityPath: String = "/sys/class/power_supply/battery/capacity",
    val tempPath: String = "/sys/class/power_supply/battery/temp"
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
    val fps: Double = 0.0,
    val jankFrames: Int = 0,
    val foregroundPkg: String = "",
    val foregroundLabel: String = "",
    val rawCurrent: Long = 0L,
    val rawVoltage: Long = 0L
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
    val lastSeenMs: Long
)

data class DailyPowerSummary(
    val trackingSinceMs: Long = 0L,
    val lastUnplugMs: Long = 0L,
    val lastUnplugPercent: Int = 0,
    val screenOnSeconds: Double = 0.0,
    val screenOnEnergyMwh: Double = 0.0,
    val screenOnSampleCount: Int = 0,
    val screenOnPeakPowerW: Double = 0.0,
    val screenOffSeconds: Double = 0.0,
    val screenOffEnergyMwh: Double = 0.0,
    val screenOffMah: Double = 0.0,
    val maxBatteryTempC: Double = 0.0,
    val recentPowerPoints: List<Double> = emptyList()
) {
    val screenOnAvgPowerW: Double
        get() = if (screenOnSeconds > 0.1) (screenOnEnergyMwh * 3.6) / screenOnSeconds else 0.0

    val screenOffAvgPowerW: Double
        get() = if (screenOffSeconds > 1.0) (screenOffEnergyMwh * 3.6) / screenOffSeconds else 0.0

    val screenOffAvgCurrentMa: Double
        get() = if (screenOffSeconds > 1.0) (screenOffMah * 3600.0) / screenOffSeconds else 0.0

    val totalEnergyMwh: Double
        get() = screenOnEnergyMwh + screenOffEnergyMwh
}

data class BenchmarkSample(
    val elapsedSec: Float,
    val powerW: Double,
    val fps: Double,
    val currentMa: Double,
    val voltageV: Double,
    val batteryTempC: Double,
    val socTempC: Double,
    val foregroundPkg: String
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
    val samples: List<BenchmarkSample>
)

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
