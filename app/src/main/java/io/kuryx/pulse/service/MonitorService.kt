package io.kuryx.pulse.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.kuryx.pulse.MainActivity
import io.kuryx.pulse.R
import io.kuryx.pulse.core.ActiveRecordingState
import io.kuryx.pulse.core.AppPowerStat
import io.kuryx.pulse.core.BenchmarkSample
import io.kuryx.pulse.core.BenchmarkSession
import io.kuryx.pulse.core.ForegroundTracker
import io.kuryx.pulse.core.FpsSourceType
import io.kuryx.pulse.core.HardwareCapabilities
import io.kuryx.pulse.core.HardwareProbe
import io.kuryx.pulse.core.OverlayConfig
import io.kuryx.pulse.core.RootPipe
import io.kuryx.pulse.core.StealthStatus
import io.kuryx.pulse.core.TelemetryHub
import io.kuryx.pulse.core.TelemetrySample
import io.kuryx.pulse.core.TelemetryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.ceil

class MonitorService : Service() {

    companion object {
        const val ACTION_START_MONITOR = "io.kuryx.pulse.ACTION_START_MONITOR"
        const val ACTION_STOP_MONITOR = "io.kuryx.pulse.ACTION_STOP_MONITOR"
        const val ACTION_TOGGLE_OVERLAY = "io.kuryx.pulse.ACTION_TOGGLE_OVERLAY"
        const val ACTION_START_RECORDING = "io.kuryx.pulse.ACTION_START_RECORDING"
        const val ACTION_STOP_RECORDING = "io.kuryx.pulse.ACTION_STOP_RECORDING"
        const val ACTION_UPDATE_CONFIG = "io.kuryx.pulse.ACTION_UPDATE_CONFIG"
        const val EXTRA_DURATION_SEC = "duration_sec"

        private const val CHANNEL_ID = "pulse_monitor_channel"
        private const val NOTIFICATION_ID = 1001

        fun startMonitor(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_START_MONITOR
            }
            context.startForegroundService(intent)
        }

        fun stopMonitor(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_STOP_MONITOR
            }
            context.startService(intent)
        }

        fun toggleOverlay(context: Context, show: Boolean) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_TOGGLE_OVERLAY
                putExtra("show", show)
            }
            context.startService(intent)
        }

        fun startRecording(context: Context, durationSec: Int) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_START_RECORDING
                putExtra(EXTRA_DURATION_SEC, durationSec)
            }
            context.startForegroundService(intent)
        }

        fun stopRecording(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_STOP_RECORDING
            }
            context.startService(intent)
        }

        fun updateConfig(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_UPDATE_CONFIG
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var store: TelemetryStore
    private lateinit var tracker: ForegroundTracker
    private lateinit var hudView: FloatingHudView
    private var monitorJob: Job? = null
    private var samplingShell: RootPipe.SamplingShell? = null

    private val appStatsMap = LinkedHashMap<String, AppPowerStat>()
    private var statsDirtyTicks = 0

    // Active recording state protected by single-writer IO/main synchronization
    private val recordingLock = Any()
    private var recActive = false
    private var recStartMs = 0L
    private var recPlannedSec = 0
    private var recTargetPkg = ""
    private var recTargetLabel = ""
    private val recSamples = ArrayList<BenchmarkSample>()

    override fun onCreate() {
        super.onCreate()
        store = TelemetryStore(this)
        tracker = ForegroundTracker(this)
        appStatsMap.putAll(store.loadAppStats())
        TelemetryHub.updateAppStats(appStatsMap.values.toList())
        TelemetryHub.updateSessions(store.loadSessions())

        hudView = FloatingHudView(
            context = this,
            onTapToggleRecord = {
                if (TelemetryHub.recordingState.value.isRecording) {
                    finalizeRecording()
                } else {
                    beginRecording(0)
                }
            },
            onConfigChanged = { updated ->
                store.saveOverlayConfig(updated)
                TelemetryHub.updateOverlayConfig(updated)
            }
        )

        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification("正在初始化监测通道...", ""))

        when (intent?.action) {
            ACTION_STOP_MONITOR -> {
                stopAllAndExit()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_OVERLAY -> {
                val show = intent.getBooleanExtra("show", !hudView.isAttached)
                val updated = TelemetryHub.overlayConfig.value.copy(enabled = show)
                store.saveOverlayConfig(updated)
                TelemetryHub.updateOverlayConfig(updated)
                if (show) hudView.show(updated) else hudView.hide()
                syncStealthStatus()
            }
            ACTION_START_RECORDING -> {
                val duration = intent.getIntExtra(EXTRA_DURATION_SEC, 0)
                ensureMonitoringLoop()
                beginRecording(duration)
            }
            ACTION_STOP_RECORDING -> {
                finalizeRecording()
            }
            ACTION_UPDATE_CONFIG -> {
                val cfg = TelemetryHub.overlayConfig.value
                if (cfg.enabled && TelemetryHub.isMonitoring.value) {
                    hudView.show(cfg)
                } else if (!cfg.enabled) {
                    hudView.hide()
                }
                syncStealthStatus()
            }
            else -> {
                ensureMonitoringLoop()
                val cfg = TelemetryHub.overlayConfig.value
                if (cfg.enabled) {
                    hudView.show(cfg)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureMonitoringLoop() {
        if (monitorJob?.isActive == true) return
        TelemetryHub.updateMonitoring(true)
        TelemetryHub.clearHistory()

        monitorJob = serviceScope.launch {
            val caps = withContext(Dispatchers.IO) { HardwareProbe.probeCapabilities() }
            TelemetryHub.updateCapabilities(caps)

            if (!caps.hasRoot) {
                updateNotification("未获取 Root 权限", "请授予 su 权限后重试")
                stopAllAndExit()
                return@launch
            }

            val useTimestats = caps.fpsSource == FpsSourceType.TIMESTATS
            val shell = withContext(Dispatchers.IO) {
                RootPipe.openSamplingShell(caps, enableTimestats = useTimestats)
            }
            if (shell == null) {
                updateNotification("Root 管道启动失败", "请检查 su 授权状态")
                stopAllAndExit()
                return@launch
            }
            samplingShell = shell
            syncStealthStatus(caps)

            val ovCfg = TelemetryHub.overlayConfig.value
            if (ovCfg.enabled && hudView.canDrawOverlay()) {
                hudView.show(ovCfg)
            }
            syncStealthStatus(caps)

            var lastSampleMs = System.currentTimeMillis()
            var tickIndex = 0

            while (isActive) {
                val cal = TelemetryHub.calibration.value
                val intervalMs = cal.sampleIntervalMs.coerceIn(500L, 5000L)
                val hasUsage = tracker.hasUsageStatsPermission()
                val needFocusFallback = !hasUsage && (tickIndex % 2 == 0)

                val lines = withContext(Dispatchers.IO) {
                    shell.readSample(needFocusFallback)
                }
                if (lines.isEmpty()) {
                    break
                }

                val nowMs = System.currentTimeMillis()
                val dtSec = ((nowMs - lastSampleMs).coerceAtLeast(100L)) / 1000.0
                lastSampleMs = nowMs
                tickIndex++

                val sample = parseSample(lines, caps, cal, hasUsage, dtSec, nowMs)
                TelemetryHub.pushSample(sample)
                accumulateAppPower(sample, dtSec)

                val recState = recordTick(sample, nowMs)
                hudView.updateSample(sample, recState)

                if (tickIndex % 2 == 0) {
                    val fpsLabel = if (sample.fps > 0.0) String.format(Locale.US, "%.1f FPS", sample.fps) else "-- FPS"
                    val title = String.format(Locale.US, "%.2f W · %s · %.1f°C", sample.powerW, fpsLabel, sample.batteryTempC)
                    val sub = if (recState.isRecording) {
                        "正在录制 ${recState.targetLabel} (${recState.elapsedSec}s)"
                    } else {
                        "前台: ${sample.foregroundLabel}"
                    }
                    updateNotification(title, sub)
                }

                if (recState.isRecording && recState.plannedDurationSec > 0 && recState.elapsedSec >= recState.plannedDurationSec) {
                    finalizeRecording()
                }

                delay(intervalMs)
            }
        }
    }

    private fun parseSample(
        lines: List<String>,
        caps: HardwareCapabilities,
        cal: io.kuryx.pulse.core.CalibrationConfig,
        hasUsage: Boolean,
        dtSec: Double,
        nowMs: Long
    ): TelemetrySample {
        var rawCur = 0L
        var rawVol = 0L
        var statusRaw = ""
        var cap = 0
        var rawBatTemp = ""
        var rawSocTemp = ""
        var drmRaw = ""

        val sysfsLine = lines.firstOrNull { it.startsWith("SYSFS|") }
        if (sysfsLine != null) {
            val parts = sysfsLine.split("|")
            rawCur = parts.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L
            rawVol = parts.getOrNull(2)?.trim()?.toLongOrNull() ?: 0L
            statusRaw = parts.getOrNull(3)?.trim().orEmpty()
            cap = parts.getOrNull(4)?.trim()?.toIntOrNull() ?: 0
            rawBatTemp = parts.getOrNull(5).orEmpty()
            rawSocTemp = parts.getOrNull(6).orEmpty()
            drmRaw = parts.getOrNull(7).orEmpty()
        }

        val power = HardwareProbe.computePower(rawCur, rawVol, statusRaw, cal)
        val batTempC = HardwareProbe.parseThermalCelsius(rawBatTemp)
        val socTempC = HardwareProbe.parseThermalCelsius(rawSocTemp)

        var fps = 0.0
        var jank = 0
        when (caps.fpsSource) {
            FpsSourceType.DRM_NODE -> fps = HardwareProbe.parseDrmFps(drmRaw)
            FpsSourceType.TIMESTATS -> {
                val parsed = HardwareProbe.parseTimestats(lines, dtSec)
                fps = parsed.first
                jank = parsed.second
            }
            FpsSourceType.UNAVAILABLE -> fps = 0.0
        }

        val fgPkg = if (hasUsage) {
            tracker.resolveForegroundFromUsageStats() ?: tracker.currentPackage()
        } else {
            val focused = HardwareProbe.parseWindowFocus(lines)
            if (focused.isNotEmpty()) tracker.updateFallbackPackage(focused)
            tracker.currentPackage()
        }
        val fgLabel = if (fgPkg.isNotEmpty()) tracker.resolveAppLabel(fgPkg) else "桌面 / 系统"

        return TelemetrySample(
            timestampMs = nowMs,
            powerW = power.powerW,
            currentMa = power.currentMa,
            voltageV = power.voltageV,
            batteryPercent = cap,
            isCharging = power.isCharging,
            batteryTempC = batTempC,
            socTempC = socTempC,
            fps = fps,
            jankFrames = jank,
            foregroundPkg = fgPkg,
            foregroundLabel = fgLabel,
            rawCurrent = rawCur,
            rawVoltage = rawVol
        )
    }

    private fun accumulateAppPower(sample: TelemetrySample, dtSec: Double) {
        if (sample.isCharging || sample.powerW <= 0.01 || sample.foregroundPkg.isBlank()) return
        val pkg = sample.foregroundPkg
        val prev = appStatsMap[pkg]
        val deltaMwh = (sample.powerW * 1000.0) * (dtSec / 3600.0)
        val next = if (prev == null) {
            AppPowerStat(
                packageName = pkg,
                label = sample.foregroundLabel,
                totalSeconds = dtSec,
                sampleCount = 1,
                avgPowerW = sample.powerW,
                peakPowerW = sample.powerW,
                energyMwh = deltaMwh,
                avgFps = sample.fps,
                lastSeenMs = sample.timestampMs
            )
        } else {
            val n = prev.sampleCount + 1
            val newAvgW = ((prev.avgPowerW * prev.sampleCount) + sample.powerW) / n
            val newAvgFps = if (sample.fps > 0.0) {
                ((prev.avgFps * prev.sampleCount) + sample.fps) / n
            } else {
                prev.avgFps
            }
            prev.copy(
                label = sample.foregroundLabel,
                totalSeconds = prev.totalSeconds + dtSec,
                sampleCount = n,
                avgPowerW = newAvgW,
                peakPowerW = maxOf(prev.peakPowerW, sample.powerW),
                energyMwh = prev.energyMwh + deltaMwh,
                avgFps = newAvgFps,
                lastSeenMs = sample.timestampMs
            )
        }
        appStatsMap[pkg] = next
        TelemetryHub.updateAppStats(appStatsMap.values.toList())

        statsDirtyTicks++
        if (statsDirtyTicks >= 10) {
            statsDirtyTicks = 0
            val snapshot = LinkedHashMap(appStatsMap)
            serviceScope.launch(Dispatchers.IO) {
                store.saveAppStats(snapshot)
            }
        }
    }

    private fun beginRecording(durationSec: Int) {
        val latest = TelemetryHub.latestSample.value
        val pkg = latest.foregroundPkg.ifBlank { "system" }
        val label = latest.foregroundLabel.ifBlank { "当前前台" }
        synchronized(recordingLock) {
            recActive = true
            recStartMs = System.currentTimeMillis()
            recPlannedSec = durationSec.coerceAtLeast(0)
            recTargetPkg = pkg
            recTargetLabel = label
            recSamples.clear()
        }
        TelemetryHub.updateRecordingState(
            ActiveRecordingState(
                isRecording = true,
                targetPkg = pkg,
                targetLabel = label,
                plannedDurationSec = durationSec.coerceAtLeast(0)
            )
        )
    }

    private fun recordTick(sample: TelemetrySample, nowMs: Long): ActiveRecordingState {
        synchronized(recordingLock) {
            if (!recActive) return ActiveRecordingState()
            if (recTargetPkg == "system" && sample.foregroundPkg.isNotBlank() && sample.foregroundPkg != packageName) {
                recTargetPkg = sample.foregroundPkg
                recTargetLabel = sample.foregroundLabel
            }
            val elapsed = ((nowMs - recStartMs) / 1000.0).toFloat()
            recSamples.add(
                BenchmarkSample(
                    elapsedSec = elapsed,
                    powerW = sample.powerW,
                    fps = sample.fps,
                    currentMa = sample.currentMa,
                    voltageV = sample.voltageV,
                    batteryTempC = sample.batteryTempC,
                    socTempC = sample.socTempC,
                    foregroundPkg = sample.foregroundPkg
                )
            )
            val validFps = recSamples.map { it.fps }.filter { it > 0.0 }
            val avgFps = if (validFps.isNotEmpty()) validFps.average() else 0.0
            val avgW = recSamples.map { it.powerW }.average()
            val state = ActiveRecordingState(
                isRecording = true,
                targetPkg = recTargetPkg,
                targetLabel = recTargetLabel,
                plannedDurationSec = recPlannedSec,
                elapsedSec = elapsed.toInt(),
                sampleCount = recSamples.size,
                currentAvgFps = avgFps,
                currentAvgPowerW = avgW
            )
            TelemetryHub.updateRecordingState(state)
            return state
        }
    }

    private fun finalizeRecording() {
        val session: BenchmarkSession? = synchronized(recordingLock) {
            if (!recActive) return@synchronized null
            recActive = false
            if (recSamples.isEmpty()) return@synchronized null

            val samplesCopy = recSamples.toList()
            recSamples.clear()
            val durationSec = ((System.currentTimeMillis() - recStartMs) / 1000L).coerceAtLeast(1L)
            val fpsList = samplesCopy.map { it.fps }.filter { it > 0.0 }.sorted()
            val avgFps = if (fpsList.isNotEmpty()) fpsList.average() else 0.0
            val lowCount = if (fpsList.isNotEmpty()) ceil(fpsList.size * 0.01).toInt().coerceAtLeast(1) else 0
            val low1PctFps = if (lowCount > 0) fpsList.take(lowCount).average() else 0.0
            val minFps = fpsList.firstOrNull() ?: 0.0
            val maxFps = fpsList.lastOrNull() ?: 0.0
            val dropThreshold = if (avgFps > 0.0) avgFps * 0.85 else 0.0
            val dropRatio = if (fpsList.isNotEmpty()) {
                fpsList.count { it < dropThreshold }.toDouble() * 100.0 / fpsList.size
            } else {
                0.0
            }

            val avgPowerW = samplesCopy.map { it.powerW }.average()
            val peakPowerW = samplesCopy.maxOfOrNull { it.powerW } ?: 0.0
            val fpsPerWatt = if (avgPowerW > 0.05) avgFps / avgPowerW else 0.0
            val peakBat = samplesCopy.maxOfOrNull { it.batteryTempC } ?: 0.0
            val peakSoc = samplesCopy.maxOfOrNull { it.socTempC } ?: 0.0

            // Prefer most frequent non-self package during recording
            val topPkg = samplesCopy
                .map { it.foregroundPkg }
                .filter { it.isNotBlank() && it != packageName }
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                ?: recTargetPkg
            val topLabel = if (topPkg == "system") "综合测试" else tracker.resolveAppLabel(topPkg)

            BenchmarkSession(
                id = UUID.randomUUID().toString().take(12),
                targetPkg = topPkg,
                targetLabel = topLabel,
                startedAtMs = recStartMs,
                durationSec = durationSec,
                avgFps = avgFps,
                low1PctFps = low1PctFps,
                minFps = minFps,
                maxFps = maxFps,
                dropRatioPct = dropRatio,
                avgPowerW = avgPowerW,
                peakPowerW = peakPowerW,
                fpsPerWatt = fpsPerWatt,
                peakBatteryTempC = peakBat,
                peakSocTempC = peakSoc,
                samples = samplesCopy
            )
        }

        TelemetryHub.updateRecordingState(ActiveRecordingState())
        if (session != null) {
            serviceScope.launch(Dispatchers.IO) {
                store.saveSession(session)
                TelemetryHub.updateSessions(store.loadSessions())
            }
        }
    }

    private fun stopAllAndExit() {
        finalizeRecording()
        monitorJob?.cancel()
        monitorJob = null

        val shellToClose = samplingShell
        samplingShell = null
        serviceScope.launch(Dispatchers.IO) {
            runCatching { shellToClose?.close() }
            store.saveAppStats(LinkedHashMap(appStatsMap))
        }

        hudView.hide()
        TelemetryHub.updateMonitoring(false)
        syncStealthStatus()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        finalizeRecording()
        monitorJob?.cancel()
        val shell = samplingShell
        samplingShell = null
        if (shell != null) {
            Thread { runCatching { shell.close() } }.start()
        }
        runCatching { store.saveAppStats(LinkedHashMap(appStatsMap)) }
        hudView.hide()
        TelemetryHub.updateMonitoring(false)
        syncStealthStatus()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun syncStealthStatus(caps: HardwareCapabilities = TelemetryHub.capabilities.value) {
        TelemetryHub.updateStealthStatus(
            StealthStatus(
                rootWorkerRunning = samplingShell != null && TelemetryHub.isMonitoring.value,
                overlayVisible = hudView.isAttached,
                usingUsageStats = tracker.hasUsageStatsPermission(),
                fpsSourceLabel = caps.fpsSource.label
            )
        )
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notify_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notify_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, MonitorService::class.java).apply { action = ACTION_STOP_MONITOR },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(title)
            .setContentText(text.ifEmpty { "Pulse 正在按需采集功耗与帧率" })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止监测", stopIntent)
            .build()
    }

    private fun updateNotification(title: String, text: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(title, text))
    }
}
