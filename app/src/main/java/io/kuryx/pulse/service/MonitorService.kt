package io.kuryx.pulse.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.kuryx.pulse.MainActivity
import io.kuryx.pulse.R
import io.kuryx.pulse.core.ActiveRecordingState
import io.kuryx.pulse.core.AppPowerStat
import io.kuryx.pulse.core.BatterySensor
import io.kuryx.pulse.core.BenchmarkSample
import io.kuryx.pulse.core.BenchmarkSession
import io.kuryx.pulse.core.DailyPowerSummary
import io.kuryx.pulse.core.ForegroundTracker
import io.kuryx.pulse.core.FpsSourceType
import io.kuryx.pulse.core.HardwareCapabilities
import io.kuryx.pulse.core.HardwareProbe
import io.kuryx.pulse.core.MonitorConfig
import io.kuryx.pulse.core.RootPipe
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
        const val ACTION_START_DAILY = "io.kuryx.pulse.ACTION_START_DAILY"
        const val ACTION_STOP_DAILY = "io.kuryx.pulse.ACTION_STOP_DAILY"
        const val ACTION_START_GAME_HUD = "io.kuryx.pulse.ACTION_START_GAME_HUD"
        const val ACTION_STOP_GAME_HUD = "io.kuryx.pulse.ACTION_STOP_GAME_HUD"
        const val ACTION_TOGGLE_GAME_RECORDING = "io.kuryx.pulse.ACTION_TOGGLE_GAME_RECORDING"
        const val ACTION_START_RECORDING = "io.kuryx.pulse.ACTION_START_RECORDING"
        const val ACTION_STOP_RECORDING = "io.kuryx.pulse.ACTION_STOP_RECORDING"
        const val ACTION_RELOAD_CONFIG = "io.kuryx.pulse.ACTION_RELOAD_CONFIG"
        const val ACTION_CLEAR_DAILY_STATS = "io.kuryx.pulse.ACTION_CLEAR_DAILY_STATS"
        const val EXTRA_DURATION_SEC = "duration_sec"

        private const val CHANNEL_ID = "pulse_monitor_channel"
        private const val NOTIFICATION_ID = 1001
        private const val FLUSH_INTERVAL_MS = 120_000L
        private const val NOTIF_REFRESH_INTERVAL_MS = 30_000L

        fun startDailyMonitor(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_START_DAILY
            }
            context.startForegroundService(intent)
        }

        fun stopDailyMonitor(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_STOP_DAILY
            }
            context.startService(intent)
        }

        fun startGameHud(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_START_GAME_HUD
            }
            context.startForegroundService(intent)
        }

        fun stopGameHud(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_STOP_GAME_HUD
            }
            context.startService(intent)
        }

        fun startRecording(context: Context, durationSec: Int = 0) {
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

        fun reloadConfig(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_RELOAD_CONFIG
            }
            context.startService(intent)
        }

        fun clearDailyStats(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_CLEAR_DAILY_STATS
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var store: TelemetryStore
    private lateinit var tracker: ForegroundTracker
    private lateinit var batterySensor: BatterySensor
    private lateinit var hudView: FloatingHudView
    private var powerManager: PowerManager? = null

    private val clients = LinkedHashSet<Messenger>()
    private val serviceHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                MonitorIpc.MSG_REGISTER_CLIENT -> {
                    val reply = msg.replyTo ?: return
                    clients.add(reply)
                    sendSnapshotToClient(reply)
                }
                MonitorIpc.MSG_UNREGISTER_CLIENT -> {
                    val reply = msg.replyTo ?: return
                    clients.remove(reply)
                }
                MonitorIpc.MSG_REQUEST_FLUSH -> {
                    flushDirtyData(force = true)
                }
            }
        }
    }
    private val serviceMessenger = Messenger(serviceHandler)

    private var monitorConfig = MonitorConfig()
    private var dailyEnabled = false
    private var gameOverlayActive = false
    private var isScreenOn = true
    private var isCharging = false

    private var dailyJob: Job? = null
    private var gameJob: Job? = null
    private var capabilities: HardwareCapabilities? = null
    private var samplingShell: RootPipe.SamplingShell? = null

    private var latestSample = TelemetrySample()
    private val appStatsMap = LinkedHashMap<String, AppPowerStat>()
    private var dailySummary = DailyPowerSummary()
    private var appStatsDirty = false
    private var summaryDirty = false
    private var lastFlushElapsedMs = 0L
    private var lastNotifElapsedMs = 0L

    private var standbyAnchorElapsedMs = 0L
    private var standbyAnchorChargeUah = -1L
    private var standbyAnchorVoltageMv = 3900

    private val recordingLock = Any()
    private var recActive = false
    private var recStartMs = 0L
    private var recPlannedSec = 0
    private var recTargetPkg = ""
    private var recTargetLabel = ""
    private val recSamples = ArrayList<BenchmarkSample>()
    private var currentRecordingState = ActiveRecordingState()

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> {
                    isScreenOn = true
                    settleStandbyAnchorIfActive()
                    reconcileLoops()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenOn = false
                    reconcileLoops()
                    if (dailyEnabled && !isCharging) {
                        startStandbyAnchorIfNeeded()
                        flushDirtyData(force = true)
                    }
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val prevCharging = isCharging
                    batterySensor.updateFromBatteryIntent(intent)
                    val nowCharging = batterySensor.isCurrentlyCharging()
                    isCharging = nowCharging
                    if (prevCharging != nowCharging) {
                        handleChargingTransition(nowCharging)
                    }
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    isCharging = true
                    handleChargingTransition(true)
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    isCharging = false
                    handleChargingTransition(false)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = TelemetryStore(this)
        tracker = ForegroundTracker(this)
        batterySensor = BatterySensor(this)
        powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager

        isScreenOn = powerManager?.isInteractive != false
        batterySensor.seedFromStickyBroadcast()
        isCharging = batterySensor.isCurrentlyCharging()

        monitorConfig = store.loadMonitorConfig()
        dailyEnabled = monitorConfig.dailyEnabled
        appStatsMap.putAll(store.loadAppStats())
        dailySummary = store.loadDailySummary()

        hudView = FloatingHudView(
            context = this,
            onTapToggleRecord = {
                if (recActive) {
                    finalizeRecording()
                } else {
                    beginRecording(0)
                }
            },
            onCloseHud = {
                stopGameHudMode()
            },
            onConfigChanged = { updatedOverlay ->
                monitorConfig = monitorConfig.copy(overlayConfig = updatedOverlay)
                val cfgSnapshot = monitorConfig
                serviceScope.launch(Dispatchers.IO) {
                    store.saveMonitorConfig(cfgSnapshot)
                }
                notifyClientsSimple(MonitorIpc.MSG_CONFIG_UPDATED)
            }
        )

        ensureNotificationChannel()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(this, systemReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onBind(intent: Intent?): IBinder = serviceMessenger.binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promoteForeground(buildNotification("Pulse 功耗监测", "正在就绪..."))

        if (intent == null) {
            monitorConfig = store.loadMonitorConfig()
            dailyEnabled = monitorConfig.dailyEnabled
            gameOverlayActive = false
            reconcileLoops()
            return if (dailyEnabled) START_STICKY else START_NOT_STICKY
        }

        when (intent.action) {
            ACTION_START_DAILY -> {
                monitorConfig = store.loadMonitorConfig().copy(dailyEnabled = true)
                dailyEnabled = true
                serviceScope.launch(Dispatchers.IO) { store.saveMonitorConfig(monitorConfig) }
                if (dailySummary.trackingSinceMs == 0L) {
                    dailySummary = dailySummary.copy(
                        trackingSinceMs = System.currentTimeMillis(),
                        lastUnplugMs = if (!isCharging) System.currentTimeMillis() else 0L,
                        lastUnplugPercent = if (!isCharging) batterySensor.currentBatteryPercent() else 0
                    )
                    summaryDirty = true
                }
                reconcileLoops()
            }
            ACTION_STOP_DAILY -> {
                settleStandbyAnchorIfActive()
                monitorConfig = store.loadMonitorConfig().copy(dailyEnabled = false)
                dailyEnabled = false
                store.saveMonitorConfig(monitorConfig)
                reconcileLoops()
            }
            ACTION_START_GAME_HUD -> {
                monitorConfig = store.loadMonitorConfig()
                gameOverlayActive = true
                reconcileLoops()
            }
            ACTION_STOP_GAME_HUD -> {
                stopGameHudMode()
            }
            ACTION_TOGGLE_GAME_RECORDING -> {
                if (recActive) {
                    finalizeRecording()
                } else {
                    monitorConfig = store.loadMonitorConfig()
                    gameOverlayActive = true
                    reconcileLoops()
                    beginRecording(0)
                }
            }
            ACTION_START_RECORDING -> {
                val duration = intent.getIntExtra(EXTRA_DURATION_SEC, 0)
                monitorConfig = store.loadMonitorConfig()
                gameOverlayActive = true
                reconcileLoops()
                beginRecording(duration)
            }
            ACTION_STOP_RECORDING -> {
                finalizeRecording()
                reconcileLoops()
            }
            ACTION_RELOAD_CONFIG -> {
                monitorConfig = store.loadMonitorConfig()
                dailyEnabled = monitorConfig.dailyEnabled
                if (gameOverlayActive) {
                    hudView.applyConfig(monitorConfig.overlayConfig)
                }
                reconcileLoops()
            }
            ACTION_CLEAR_DAILY_STATS -> {
                appStatsMap.clear()
                standbyAnchorElapsedMs = 0L
                standbyAnchorChargeUah = -1L
                val nowMs = System.currentTimeMillis()
                dailySummary = DailyPowerSummary(
                    trackingSinceMs = if (dailyEnabled) nowMs else 0L,
                    lastUnplugMs = if (dailyEnabled && !isCharging) nowMs else 0L,
                    lastUnplugPercent = if (dailyEnabled && !isCharging) batterySensor.currentBatteryPercent() else 0
                )
                appStatsDirty = false
                summaryDirty = false
                serviceScope.launch(Dispatchers.IO) {
                    store.clearAppStats()
                    store.saveDailySummary(dailySummary)
                    withContext(Dispatchers.Main.immediate) {
                        notifyClientsSimple(MonitorIpc.MSG_DATA_UPDATED)
                        broadcastSnapshotToClients()
                    }
                }
                if (dailyEnabled && !isScreenOn && !isCharging) {
                    startStandbyAnchorIfNeeded()
                }
                if (!dailyEnabled && !gameOverlayActive) {
                    reconcileLoops()
                }
            }
            else -> {
                reconcileLoops()
            }
        }

        return if (dailyEnabled) START_STICKY else START_NOT_STICKY
    }

    private fun stopGameHudMode() {
        finalizeRecording()
        gameOverlayActive = false
        hudView.hide()
        closeSamplingShellAsync()
        reconcileLoops()
    }

    private fun handleChargingTransition(nowCharging: Boolean) {
        if (nowCharging) {
            settleStandbyAnchorIfActive()
            flushDirtyData(force = true)
        } else if (dailyEnabled) {
            dailySummary = dailySummary.copy(
                lastUnplugMs = System.currentTimeMillis(),
                lastUnplugPercent = batterySensor.currentBatteryPercent()
            )
            summaryDirty = true
            if (!isScreenOn) {
                startStandbyAnchorIfNeeded()
            }
        }
        reconcileLoops()
        broadcastSnapshotToClients()
    }

    private fun reconcileLoops() {
        if (!dailyEnabled && !gameOverlayActive) {
            settleStandbyAnchorIfActive()
            dailyJob?.cancel()
            dailyJob = null
            gameJob?.cancel()
            gameJob = null
            closeSamplingShellAsync()
            hudView.hide()
            flushDirtyData(force = true)
            broadcastSnapshotToClients()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        if (gameOverlayActive) {
            dailyJob?.cancel()
            dailyJob = null

            if (hudView.canDrawOverlay() && !hudView.isAttached) {
                hudView.show(monitorConfig.overlayConfig)
            } else if (hudView.isAttached) {
                hudView.applyConfig(monitorConfig.overlayConfig)
            }

            if (isScreenOn || recActive) {
                startGameSamplingLoopIfNeeded()
            } else {
                gameJob?.cancel()
                gameJob = null
            }
            refreshModeNotification(force = true)
            broadcastSnapshotToClients()
            return
        }

        // Daily resident mode only: zero Root, zero su, zero FPS polling.
        gameJob?.cancel()
        gameJob = null
        hudView.hide()
        closeSamplingShellAsync()

        if (isCharging || !isScreenOn) {
            dailyJob?.cancel()
            dailyJob = null
            if (!isScreenOn && !isCharging) {
                startStandbyAnchorIfNeeded()
            }
        } else {
            settleStandbyAnchorIfActive()
            startDailySamplingLoopIfNeeded()
        }

        refreshModeNotification(force = true)
        broadcastSnapshotToClients()
    }

    private fun startDailySamplingLoopIfNeeded() {
        if (dailyJob?.isActive == true) return
        dailyJob = serviceScope.launch {
            var prevElapsedMs = 0L
            while (isActive && dailyEnabled && !gameOverlayActive && isScreenOn && !isCharging) {
                val intervalMs = monitorConfig.dailyIntervalMs.coerceIn(3000L, 10000L)
                val nowElapsedMs = SystemClock.elapsedRealtime()
                val nowMs = System.currentTimeMillis()
                val dtSec = if (prevElapsedMs > 0L) {
                    ((nowElapsedMs - prevElapsedMs) / 1000.0).coerceIn(0.5, 15.0)
                } else {
                    0.0
                }
                prevElapsedMs = nowElapsedMs

                val fgPkg = if (tracker.hasUsageStatsPermission()) {
                    tracker.resolveForegroundFromUsageStats().orEmpty()
                } else {
                    ""
                }
                val fgLabel = if (fgPkg.isNotEmpty()) tracker.resolveAppLabel(fgPkg) else "桌面 / 系统"
                val sample = batterySensor.readSample(
                    calibration = monitorConfig.calibration,
                    foregroundPkg = fgPkg,
                    foregroundLabel = fgLabel,
                    nowMs = nowMs
                )
                latestSample = sample

                if (dtSec > 0.0) {
                    accumulateDailyAndAppPower(sample, dtSec, countScreenOn = true)
                }

                if (clients.isNotEmpty()) {
                    broadcastSnapshotToClients()
                }

                if (monitorConfig.showPowerInNotification &&
                    (nowElapsedMs - lastNotifElapsedMs) >= NOTIF_REFRESH_INTERVAL_MS
                ) {
                    lastNotifElapsedMs = nowElapsedMs
                    refreshModeNotification(force = true)
                }

                flushDirtyData(force = false)
                delay(intervalMs)
            }
        }
    }

    private fun startGameSamplingLoopIfNeeded() {
        if (gameJob?.isActive == true) return
        gameJob = serviceScope.launch {
            val caps = capabilities ?: withContext(Dispatchers.IO) {
                HardwareProbe.probeCapabilities()
            }.also { capabilities = it }

            var shell = samplingShell
            if (shell == null && caps.hasRoot) {
                val useTimestats = caps.fpsSource == FpsSourceType.TIMESTATS
                shell = withContext(Dispatchers.IO) {
                    RootPipe.openSamplingShell(caps, enableTimestats = useTimestats)
                }
                samplingShell = shell
                broadcastSnapshotToClients()
            }

            var prevElapsedMs = SystemClock.elapsedRealtime()
            var tickCount = 0

            while (isActive && gameOverlayActive && (isScreenOn || recActive)) {
                val intervalMs = monitorConfig.gameIntervalMs.coerceIn(500L, 2000L)
                val nowElapsedMs = SystemClock.elapsedRealtime()
                val dtSec = if (tickCount == 0) {
                    0.0
                } else {
                    ((nowElapsedMs - prevElapsedMs) / 1000.0).coerceIn(0.2, 5.0)
                }
                prevElapsedMs = nowElapsedMs
                tickCount++

                val nowMs = System.currentTimeMillis()
                val hasUsage = tracker.hasUsageStatsPermission()
                val needFocusFallback = shell != null && !hasUsage && (tickCount % 2 == 1)

                val activeShell = shell
                val sample = if (activeShell != null) {
                    val lines = withContext(Dispatchers.IO) {
                        activeShell.readSample(needFocusFallback)
                    }
                    if (lines.isEmpty()) {
                        closeSamplingShellAsync()
                        shell = null
                        readFallbackBatterySample(nowMs)
                    } else {
                        parseRootSample(lines, caps, hasUsage, dtSec.coerceAtLeast(0.5), nowMs)
                    }
                } else {
                    readFallbackBatterySample(nowMs)
                }

                latestSample = sample

                if (dailyEnabled && dtSec > 0.0) {
                    accumulateDailyAndAppPower(sample, dtSec, countScreenOn = isScreenOn)
                }

                val recState = recordTick(sample, nowMs)
                hudView.updateSample(sample, recState)

                if (clients.isNotEmpty()) {
                    broadcastSnapshotToClients()
                }

                if (recState.isRecording &&
                    recState.plannedDurationSec > 0 &&
                    recState.elapsedSec >= recState.plannedDurationSec
                ) {
                    finalizeRecording()
                }

                if (tickCount % 4 == 0) {
                    refreshModeNotification(force = true)
                }
                flushDirtyData(force = false)
                delay(intervalMs)
            }
        }
    }

    private fun readFallbackBatterySample(nowMs: Long): TelemetrySample {
        val fgPkg = if (tracker.hasUsageStatsPermission()) {
            tracker.resolveForegroundFromUsageStats().orEmpty()
        } else {
            tracker.currentPackage()
        }
        val fgLabel = if (fgPkg.isNotEmpty()) tracker.resolveAppLabel(fgPkg) else "桌面 / 系统"
        return batterySensor.readSample(
            calibration = monitorConfig.calibration,
            foregroundPkg = fgPkg,
            foregroundLabel = fgLabel,
            nowMs = nowMs
        )
    }

    private fun parseRootSample(
        lines: List<String>,
        caps: HardwareCapabilities,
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

        val power = HardwareProbe.computePower(
            rawCurrent = rawCur,
            rawVoltage = rawVol,
            statusRaw = statusRaw,
            calibration = monitorConfig.calibration
        )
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

    private fun accumulateDailyAndAppPower(
        sample: TelemetrySample,
        dtSec: Double,
        countScreenOn: Boolean
    ) {
        if (sample.isCharging || sample.powerW <= 0.01 || dtSec <= 0.0 || dtSec > 30.0) return
        val deltaMwh = (sample.powerW * 1000.0) * (dtSec / 3600.0)

        if (countScreenOn) {
            val baseSince = if (dailySummary.trackingSinceMs == 0L) sample.timestampMs else dailySummary.trackingSinceMs
            val pts = if (dailySummary.recentPowerPoints.size >= 90) {
                dailySummary.recentPowerPoints.drop(1) + sample.powerW
            } else {
                dailySummary.recentPowerPoints + sample.powerW
            }
            dailySummary = dailySummary.copy(
                trackingSinceMs = baseSince,
                screenOnSeconds = dailySummary.screenOnSeconds + dtSec,
                screenOnEnergyMwh = dailySummary.screenOnEnergyMwh + deltaMwh,
                screenOnSampleCount = dailySummary.screenOnSampleCount + 1,
                screenOnPeakPowerW = maxOf(dailySummary.screenOnPeakPowerW, sample.powerW),
                maxBatteryTempC = maxOf(dailySummary.maxBatteryTempC, sample.batteryTempC),
                recentPowerPoints = pts
            )
            summaryDirty = true
        }

        val pkg = sample.foregroundPkg
        if (pkg.isBlank()) return
        val prev = appStatsMap[pkg]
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
        appStatsDirty = true
    }

    private fun startStandbyAnchorIfNeeded() {
        if (!dailyEnabled || isScreenOn || isCharging || standbyAnchorElapsedMs > 0L) return
        standbyAnchorElapsedMs = SystemClock.elapsedRealtime()
        standbyAnchorChargeUah = batterySensor.readChargeCounterUah()
        standbyAnchorVoltageMv = batterySensor.currentVoltageMv().coerceIn(2800, 4800)
        if (dailySummary.trackingSinceMs == 0L) {
            dailySummary = dailySummary.copy(trackingSinceMs = System.currentTimeMillis())
            summaryDirty = true
        }
    }

    private fun settleStandbyAnchorIfActive() {
        val startElapsed = standbyAnchorElapsedMs
        if (startElapsed <= 0L) return
        val anchorUah = standbyAnchorChargeUah
        val anchorMv = standbyAnchorVoltageMv
        standbyAnchorElapsedMs = 0L
        standbyAnchorChargeUah = -1L

        val dtSec = (SystemClock.elapsedRealtime() - startElapsed) / 1000.0
        if (dtSec < 5.0) return

        val curUah = batterySensor.readChargeCounterUah()
        var deltaMah = 0.0
        var deltaMwh = 0.0
        if (anchorUah > 0L && curUah > 0L && anchorUah >= curUah) {
            val candMah = (anchorUah - curUah) / 1000.0
            if (candMah >= 0.0 && candMah <= dtSec * 2.5) {
                deltaMah = candMah
                val curMv = batterySensor.currentVoltageMv().coerceIn(2800, 4800)
                val avgVolts = ((anchorMv + curMv) / 2.0) / 1000.0
                val mult = monitorConfig.calibration.cellMultiplier.coerceIn(1, 2)
                deltaMwh = deltaMah * avgVolts * mult
            }
        }

        dailySummary = dailySummary.copy(
            screenOffSeconds = dailySummary.screenOffSeconds + dtSec,
            screenOffMah = dailySummary.screenOffMah + deltaMah,
            screenOffEnergyMwh = dailySummary.screenOffEnergyMwh + deltaMwh
        )
        summaryDirty = true
    }

    private fun beginRecording(durationSec: Int) {
        val pkg = latestSample.foregroundPkg.ifBlank { "system" }
        val label = latestSample.foregroundLabel.ifBlank { "当前前台" }
        val state = synchronized(recordingLock) {
            recActive = true
            recStartMs = System.currentTimeMillis()
            recPlannedSec = durationSec.coerceAtLeast(0)
            recTargetPkg = pkg
            recTargetLabel = label
            recSamples.clear()
            ActiveRecordingState(
                isRecording = true,
                targetPkg = pkg,
                targetLabel = label,
                plannedDurationSec = recPlannedSec
            )
        }
        currentRecordingState = state
        hudView.updateSample(latestSample, state)
        refreshModeNotification(force = true)
        broadcastSnapshotToClients()
    }

    private fun recordTick(sample: TelemetrySample, nowMs: Long): ActiveRecordingState {
        val state = synchronized(recordingLock) {
            if (!recActive) return@synchronized ActiveRecordingState()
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
            ActiveRecordingState(
                isRecording = true,
                targetPkg = recTargetPkg,
                targetLabel = recTargetLabel,
                plannedDurationSec = recPlannedSec,
                elapsedSec = elapsed.toInt(),
                sampleCount = recSamples.size,
                currentAvgFps = avgFps,
                currentAvgPowerW = avgW
            )
        }
        currentRecordingState = state
        return state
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

        currentRecordingState = ActiveRecordingState()
        if (session != null) {
            if (hudView.isAttached) {
                hudView.showSavedFeedback(session.avgFps, session.avgPowerW)
            }
            serviceScope.launch(Dispatchers.IO) {
                store.saveSession(session)
                withContext(Dispatchers.Main.immediate) {
                    notifyClientsSimple(MonitorIpc.MSG_DATA_UPDATED)
                }
            }
        }
        refreshModeNotification(force = true)
        broadcastSnapshotToClients()
    }

    private fun flushDirtyData(force: Boolean) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!appStatsDirty && !summaryDirty) return
        if (!force && (nowElapsed - lastFlushElapsedMs) < FLUSH_INTERVAL_MS) return

        lastFlushElapsedMs = nowElapsed
        val statsSnapshot = if (appStatsDirty) LinkedHashMap(appStatsMap) else null
        val summarySnapshot = if (summaryDirty) dailySummary else null
        appStatsDirty = false
        summaryDirty = false

        serviceScope.launch(Dispatchers.IO) {
            if (statsSnapshot != null) store.saveAppStats(statsSnapshot)
            if (summarySnapshot != null) store.saveDailySummary(summarySnapshot)
            withContext(Dispatchers.Main.immediate) {
                notifyClientsSimple(MonitorIpc.MSG_DATA_UPDATED)
            }
        }
    }

    private fun closeSamplingShellAsync() {
        val shellToClose = samplingShell ?: return
        samplingShell = null
        serviceScope.launch(Dispatchers.IO) {
            runCatching { shellToClose.close() }
        }
    }

    private fun buildCurrentSnapshot(): MonitorIpc.MonitorSnapshot {
        return MonitorIpc.MonitorSnapshot(
            dailyEnabled = dailyEnabled,
            gameOverlayActive = gameOverlayActive,
            rootShellActive = samplingShell != null,
            fpsSourceLabel = capabilities?.fpsSource?.label ?: FpsSourceType.UNAVAILABLE.label,
            usingUsageStats = tracker.hasUsageStatsPermission(),
            sample = latestSample,
            recordingState = currentRecordingState,
            dailySummary = dailySummary
        )
    }

    private fun sendSnapshotToClient(client: Messenger) {
        val msg = Message.obtain(null, MonitorIpc.MSG_SNAPSHOT).apply {
            data = MonitorIpc.encodeSnapshot(buildCurrentSnapshot())
        }
        runCatching { client.send(msg) }.onFailure { clients.remove(client) }
    }

    private fun broadcastSnapshotToClients() {
        if (clients.isEmpty()) return
        val bundle = MonitorIpc.encodeSnapshot(buildCurrentSnapshot())
        for (client in clients.toList()) {
            val msg = Message.obtain(null, MonitorIpc.MSG_SNAPSHOT).apply {
                data = bundle
            }
            runCatching { client.send(msg) }.onFailure { clients.remove(client) }
        }
    }

    private fun notifyClientsSimple(what: Int) {
        if (clients.isEmpty()) return
        for (client in clients.toList()) {
            val msg = Message.obtain(null, what)
            runCatching { client.send(msg) }.onFailure { clients.remove(client) }
        }
    }

    private fun refreshModeNotification(force: Boolean) {
        if (!force) return
        val title: String
        val body: String
        when {
            gameOverlayActive && currentRecordingState.isRecording -> {
                val fpsLabel = if (latestSample.fps > 0.0) {
                    String.format(Locale.US, "%.1f FPS", latestSample.fps)
                } else {
                    "-- FPS"
                }
                title = String.format(Locale.US, "游戏记录中 · %s · %.2f W", fpsLabel, latestSample.powerW)
                body = "${currentRecordingState.targetLabel} · 已录制 ${currentRecordingState.elapsedSec}s"
            }
            gameOverlayActive -> {
                title = "游戏功耗悬浮窗运行中"
                body = "轻点悬浮窗开始或结束记录，点击 × 关闭悬浮窗"
            }
            dailyEnabled && monitorConfig.showPowerInNotification && isScreenOn && !isCharging -> {
                title = String.format(
                    Locale.US,
                    "日用监测 · %.2f W · %.1f°C",
                    latestSample.powerW,
                    latestSample.batteryTempC
                )
                body = "前台: ${latestSample.foregroundLabel.ifBlank { "桌面 / 系统" }}"
            }
            dailyEnabled -> {
                title = "日用功耗静默记录中"
                body = "独立低占用通道 · 零 Root · 息屏零唤醒"
            }
            else -> {
                title = "Pulse 监测已暂停"
                body = "即将停止服务"
            }
        }
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(title, body))
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(systemReceiver) }
        finalizeRecording()
        settleStandbyAnchorIfActive()
        dailyJob?.cancel()
        gameJob?.cancel()
        val shell = samplingShell
        samplingShell = null
        if (shell != null) {
            Thread { runCatching { shell.close() } }.start()
        }
        runCatching {
            if (appStatsDirty) store.saveAppStats(LinkedHashMap(appStatsMap))
            if (summaryDirty) store.saveDailySummary(dailySummary)
        }
        hudView.hide()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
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
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)

        if (gameOverlayActive) {
            val stopGameIntent = PendingIntent.getService(
                this,
                2,
                Intent(this, MonitorService::class.java).apply { action = ACTION_STOP_GAME_HUD },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "关闭悬浮窗", stopGameIntent)
        } else if (dailyEnabled) {
            val stopDailyIntent = PendingIntent.getService(
                this,
                3,
                Intent(this, MonitorService::class.java).apply { action = ACTION_STOP_DAILY },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止日用监测", stopDailyIntent)
        }
        return builder.build()
    }
}
