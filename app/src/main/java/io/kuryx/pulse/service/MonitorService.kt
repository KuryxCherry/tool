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
import io.kuryx.pulse.core.ClusterBenchmarkSummary
import io.kuryx.pulse.core.DailyHistoryRecord
import io.kuryx.pulse.core.DailyPowerSummary
import io.kuryx.pulse.core.ForegroundTracker
import io.kuryx.pulse.core.FpsSourceType
import io.kuryx.pulse.core.FrameHitchEvent
import io.kuryx.pulse.core.FrameTimeBucket
import io.kuryx.pulse.core.HardwareCapabilities
import io.kuryx.pulse.core.HardwareProbe
import io.kuryx.pulse.core.HotThreadSample
import io.kuryx.pulse.core.HudViewMode
import io.kuryx.pulse.core.KeepAliveHelper
import io.kuryx.pulse.core.MonitorConfig
import io.kuryx.pulse.core.RootPipe
import io.kuryx.pulse.core.TelemetrySample
import io.kuryx.pulse.core.TelemetryStore
import io.kuryx.pulse.core.ThreadBenchmarkSummary
import io.kuryx.pulse.core.formatMah
import kotlinx.coroutines.CancellationException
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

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
        const val ACTION_ARCHIVE_DAILY_STATS = "io.kuryx.pulse.ACTION_ARCHIVE_DAILY_STATS"
        const val ACTION_REVIVE_DAILY = "io.kuryx.pulse.ACTION_REVIVE_DAILY"
        const val EXTRA_DURATION_SEC = "duration_sec"

        private const val CHANNEL_ID = "pulse_monitor_channel"
        private const val NOTIFICATION_ID = 1001
        private const val FLUSH_INTERVAL_MS = 120_000L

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

        fun archiveDailyStats(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_ARCHIVE_DAILY_STATS
            }
            context.startService(intent)
        }

        fun reviveDailyMonitor(context: Context) {
            val intent = Intent(context, MonitorService::class.java).apply {
                action = ACTION_REVIVE_DAILY
            }
            context.startForegroundService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val diskExecutor = Executors.newSingleThreadExecutor()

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
    private var lastNotifKey = ""
    private var isForegroundPromoted = false

    @Volatile
    private var rootHardenedOnce = false

    private var standbyAnchorElapsedMs = 0L
    private var standbyAnchorChargeUah = -1L
    private var standbyAnchorVoltageMv = 3900

    private var screenOnChargeAnchorUah = -1L
    private var screenOnChargeAnchorElapsedMs = 0L
    private val screenOnWindowAppWeights = LinkedHashMap<String, Double>()

    private val recordingLock = Any()
    private var recActive = false
    private var recStartMs = 0L
    private var recStartChargeUah = -1L
    private var recPlannedSec = 0
    private var recIntervalMs = 1000L
    private var recTargetPkg = ""
    private var recTargetLabel = ""
    private var recEnvSnapshot = ""
    private val recSamples = ArrayList<BenchmarkSample>()
    private var currentRecordingState = ActiveRecordingState()

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> {
                    isScreenOn = true
                    settleStandbyAnchorIfActive()
                    resetScreenOnChargeAnchor(seedFromCurrent = dailyEnabled && !isCharging)
                    reconcileLoops()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenOn = false
                    settleScreenOnChargeAnchor()
                    reconcileLoops()
                    if (dailyEnabled && !isCharging) {
                        startStandbyAnchorIfNeeded()
                        flushDirtyData(force = true)
                    }
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val prevCharging = isCharging
                    val prevPct = batterySensor.currentBatteryPercent()
                    batterySensor.updateFromBatteryIntent(intent)
                    val nowCharging = batterySensor.isCurrentlyCharging()
                    val nowPct = batterySensor.currentBatteryPercent()
                    isCharging = nowCharging
                    if (prevCharging != nowCharging) {
                        handleChargingTransition(nowCharging)
                    } else if (dailyEnabled && nowCharging) {
                        if (monitorConfig.autoResetAfterCharge &&
                            dailySummary.chargingDetectedAtMs == 0L &&
                            hasArchivableDailyData()
                        ) {
                            val pct = batterySensor.currentBatteryPercent()
                            dailySummary = dailySummary.copy(
                                chargingDetectedAtMs = System.currentTimeMillis(),
                                chargingStartPercent = pct,
                                endBatteryPercent = if (dailySummary.endBatteryPercent > 0) {
                                    dailySummary.endBatteryPercent
                                } else {
                                    pct
                                }
                            )
                            summaryDirty = true
                        }
                        if (isScreenOn && prevPct != nowPct) {
                            refreshModeNotification(force = false)
                        }
                    }
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    if (!isCharging) {
                        isCharging = true
                        handleChargingTransition(true)
                    }
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    if (isCharging) {
                        isCharging = false
                        handleChargingTransition(false)
                    }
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

        maybeAutoArchiveAfterCharge()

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
                enqueueDiskTask {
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
        if (!isForegroundPromoted) {
            promoteForeground(buildNotification("Pulse 功耗监测", "正在就绪..."))
        }

        if (intent == null) {
            monitorConfig = store.loadMonitorConfig()
            dailyEnabled = monitorConfig.dailyEnabled
            gameOverlayActive = false
            maybeAutoArchiveAfterCharge()
            if (dailyEnabled && monitorConfig.keepAliveEnabled) {
                ensureRootKeepAliveOnce()
            }
            reconcileLoops()
            return if (dailyEnabled) START_STICKY else START_NOT_STICKY
        }

        when (intent.action) {
            ACTION_START_DAILY -> {
                monitorConfig = store.loadMonitorConfig().copy(dailyEnabled = true)
                dailyEnabled = true
                val cfgSnapshot = monitorConfig
                enqueueDiskTask { store.saveMonitorConfig(cfgSnapshot) }
                if (monitorConfig.keepAliveEnabled) {
                    ensureRootKeepAliveOnce()
                }
                if (!maybeAutoArchiveAfterCharge() && dailySummary.trackingSinceMs == 0L) {
                    val pct = batterySensor.currentBatteryPercent()
                    val nowMs = System.currentTimeMillis()
                    dailySummary = dailySummary.copy(
                        trackingSinceMs = nowMs,
                        lastUnplugMs = if (!isCharging) nowMs else 0L,
                        lastUnplugPercent = if (!isCharging) pct else 0,
                        startBatteryPercent = pct,
                        endBatteryPercent = pct
                    )
                    summaryDirty = true
                }
                resetScreenOnChargeAnchor(seedFromCurrent = isScreenOn && !isCharging)
                reconcileLoops()
            }
            ACTION_REVIVE_DAILY -> {
                monitorConfig = store.loadMonitorConfig()
                dailyEnabled = monitorConfig.dailyEnabled
                if (!dailyEnabled && !gameOverlayActive) {
                    reconcileLoops()
                    return START_NOT_STICKY
                }
                if (monitorConfig.keepAliveEnabled) {
                    ensureRootKeepAliveOnce()
                }
                if (!maybeAutoArchiveAfterCharge() && dailySummary.trackingSinceMs == 0L) {
                    val pct = batterySensor.currentBatteryPercent()
                    val nowMs = System.currentTimeMillis()
                    dailySummary = dailySummary.copy(
                        trackingSinceMs = nowMs,
                        lastUnplugMs = if (!isCharging) nowMs else 0L,
                        lastUnplugPercent = if (!isCharging) pct else 0,
                        startBatteryPercent = pct,
                        endBatteryPercent = pct
                    )
                    summaryDirty = true
                }
                resetScreenOnChargeAnchor(seedFromCurrent = isScreenOn && !isCharging)
                reconcileLoops()
            }
            ACTION_STOP_DAILY -> {
                settleScreenOnChargeAnchor()
                settleStandbyAnchorIfActive()
                monitorConfig = store.loadMonitorConfig().copy(dailyEnabled = false)
                dailyEnabled = false
                val cfgSnapshot = monitorConfig
                enqueueDiskTask { store.saveMonitorConfig(cfgSnapshot) }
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
                resetCurrentDailyCycle()
            }
            ACTION_ARCHIVE_DAILY_STATS -> {
                archiveAndResetDailyCycle("手动归档")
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

    private fun hasArchivableDailyData(
        summary: DailyPowerSummary = dailySummary,
        statsCount: Int = appStatsMap.size
    ): Boolean {
        return summary.screenOnSeconds >= 5.0 ||
            summary.screenOffSeconds >= 10.0 ||
            summary.totalEnergyMwh >= 0.5 ||
            summary.totalChargeMah >= 0.2 ||
            statsCount > 0
    }

    private fun maybeAutoArchiveAfterCharge(): Boolean {
        val chgAt = dailySummary.chargingDetectedAtMs
        if (chgAt <= 0L) return false
        if (!monitorConfig.autoResetAfterCharge) {
            dailySummary = dailySummary.copy(chargingDetectedAtMs = 0L, chargingStartPercent = 0)
            summaryDirty = true
            return false
        }
        if (!dailyEnabled || isCharging) return false

        val chargedMs = System.currentTimeMillis() - chgAt
        val curPct = batterySensor.currentBatteryPercent()
        val gainedPct = curPct - dailySummary.chargingStartPercent
        return if ((chargedMs >= 5_000L || gainedPct >= 1 || curPct >= 95) && hasArchivableDailyData()) {
            archiveAndResetDailyCycle("充电自动归档")
            true
        } else {
            dailySummary = dailySummary.copy(chargingDetectedAtMs = 0L, chargingStartPercent = 0)
            summaryDirty = true
            false
        }
    }

    private fun resetCurrentDailyCycle() {
        appStatsMap.clear()
        standbyAnchorElapsedMs = 0L
        standbyAnchorChargeUah = -1L
        resetScreenOnChargeAnchor(seedFromCurrent = dailyEnabled && isScreenOn && !isCharging)
        val nowMs = System.currentTimeMillis()
        val curPct = batterySensor.currentBatteryPercent()
        dailySummary = DailyPowerSummary(
            trackingSinceMs = if (dailyEnabled) nowMs else 0L,
            lastUnplugMs = if (dailyEnabled && !isCharging) nowMs else 0L,
            lastUnplugPercent = if (dailyEnabled && !isCharging) curPct else 0,
            startBatteryPercent = if (dailyEnabled) curPct else 0,
            endBatteryPercent = if (dailyEnabled) curPct else 0
        )
        appStatsDirty = false
        summaryDirty = false
        val summarySnapshot = dailySummary
        enqueueDiskTask {
            store.clearAppStats()
            store.saveDailySummary(summarySnapshot)
            serviceHandler.post {
                notifyClientsSimple(MonitorIpc.MSG_DATA_UPDATED)
                broadcastSnapshotToClients()
            }
        }
        if (dailyEnabled && !isScreenOn && !isCharging) {
            startStandbyAnchorIfNeeded()
        }
        if (!dailyEnabled && !gameOverlayActive) {
            reconcileLoops()
        } else {
            refreshModeNotification(force = true)
        }
    }

    private fun archiveAndResetDailyCycle(triggerReason: String) {
        settleScreenOnChargeAnchor()
        settleStandbyAnchorIfActive()
        val nowMs = System.currentTimeMillis()
        val curPct = batterySensor.currentBatteryPercent()
        val prevSummary = dailySummary
        val prevStats = appStatsMap.values.sortedByDescending { it.effectiveChargeMah }
        val shouldArchive = hasArchivableDailyData(prevSummary, prevStats.size)

        appStatsMap.clear()
        standbyAnchorElapsedMs = 0L
        standbyAnchorChargeUah = -1L
        resetScreenOnChargeAnchor(seedFromCurrent = dailyEnabled && isScreenOn && !isCharging)
        dailySummary = DailyPowerSummary(
            trackingSinceMs = if (dailyEnabled) nowMs else 0L,
            lastUnplugMs = if (dailyEnabled && !isCharging) nowMs else 0L,
            lastUnplugPercent = if (dailyEnabled && !isCharging) curPct else 0,
            startBatteryPercent = if (dailyEnabled) curPct else 0,
            endBatteryPercent = if (dailyEnabled) curPct else 0
        )
        appStatsDirty = false
        summaryDirty = false
        val freshSummary = dailySummary

        enqueueDiskTask {
            if (shouldArchive) {
                val startAt = when {
                    prevSummary.trackingSinceMs > 0L -> prevSummary.trackingSinceMs
                    prevSummary.lastUnplugMs > 0L -> prevSummary.lastUnplugMs
                    else -> nowMs
                }
                val endAt = if (prevSummary.chargingDetectedAtMs > 0L) prevSummary.chargingDetectedAtMs else nowMs
                val startPct = when {
                    prevSummary.startBatteryPercent > 0 -> prevSummary.startBatteryPercent
                    prevSummary.lastUnplugPercent > 0 -> prevSummary.lastUnplugPercent
                    else -> curPct
                }
                val endPct = when {
                    prevSummary.endBatteryPercent > 0 -> prevSummary.endBatteryPercent
                    prevSummary.chargingStartPercent > 0 -> prevSummary.chargingStartPercent
                    else -> curPct
                }
                val record = DailyHistoryRecord(
                    id = "${endAt}_${UUID.randomUUID().toString().take(8)}",
                    startedAtMs = startAt,
                    endedAtMs = endAt,
                    startBatteryPercent = startPct,
                    endBatteryPercent = endPct,
                    triggerReason = triggerReason,
                    summary = prevSummary.copy(chargingDetectedAtMs = 0L, chargingStartPercent = 0),
                    appStats = prevStats
                )
                store.saveDailyHistoryRecord(record)
            }
            store.clearAppStats()
            store.saveDailySummary(freshSummary)
            serviceHandler.post {
                notifyClientsSimple(MonitorIpc.MSG_DATA_UPDATED)
                broadcastSnapshotToClients()
            }
        }

        if (dailyEnabled && !isScreenOn && !isCharging) {
            startStandbyAnchorIfNeeded()
        }
        refreshModeNotification(force = true)
    }

    private fun handleChargingTransition(nowCharging: Boolean) {
        if (nowCharging) {
            settleScreenOnChargeAnchor()
            settleStandbyAnchorIfActive()
            if (dailyEnabled && monitorConfig.autoResetAfterCharge && hasArchivableDailyData()) {
                val nowMs = System.currentTimeMillis()
                val pct = batterySensor.currentBatteryPercent()
                dailySummary = dailySummary.copy(
                    chargingDetectedAtMs = if (dailySummary.chargingDetectedAtMs > 0L) {
                        dailySummary.chargingDetectedAtMs
                    } else {
                        nowMs
                    },
                    chargingStartPercent = if (dailySummary.chargingDetectedAtMs > 0L) {
                        dailySummary.chargingStartPercent
                    } else {
                        pct
                    },
                    endBatteryPercent = if (dailySummary.endBatteryPercent > 0) {
                        dailySummary.endBatteryPercent
                    } else {
                        pct
                    }
                )
                summaryDirty = true
            }
            flushDirtyData(force = true)
        } else {
            val archived = maybeAutoArchiveAfterCharge()
            if (!archived && dailyEnabled) {
                val nowMs = System.currentTimeMillis()
                val pct = batterySensor.currentBatteryPercent()
                dailySummary = dailySummary.copy(
                    lastUnplugMs = nowMs,
                    lastUnplugPercent = pct,
                    startBatteryPercent = if (dailySummary.startBatteryPercent == 0) pct else dailySummary.startBatteryPercent,
                    endBatteryPercent = if (pct > 0) pct else dailySummary.endBatteryPercent
                )
                summaryDirty = true
                if (!isScreenOn) {
                    startStandbyAnchorIfNeeded()
                } else {
                    resetScreenOnChargeAnchor(seedFromCurrent = true)
                }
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
            isForegroundPromoted = false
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
                val intervalMs = monitorConfig.dailyIntervalMs.coerceIn(3000L, 15000L)
                try {
                    val nowElapsedMs = SystemClock.elapsedRealtime()
                    val nowMs = System.currentTimeMillis()
                    val dtSec = if (prevElapsedMs > 0L) {
                        ((nowElapsedMs - prevElapsedMs) / 1000.0).coerceIn(0.5, 25.0)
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

                    if (monitorConfig.showPowerInNotification && isScreenOn) {
                        refreshModeNotification(force = false)
                    }

                    flushDirtyData(force = false)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Keep daily monitoring loop alive on transient IPC or sensor exceptions.
                }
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
            var prevCpuStat: HardwareProbe.CpuStatSnapshot? = null
            var prevThreadStat: HardwareProbe.ThreadStatSnapshot? = null
            var lastThreadSampleElapsedMs = 0L
            var lastTopThreads: List<HotThreadSample> = emptyList()

            while (isActive && gameOverlayActive && (isScreenOn || recActive)) {
                val intervalMs = monitorConfig.gameIntervalMs.coerceIn(500L, 2000L)
                try {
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
                    val preFgPkg = if (hasUsage) {
                        tracker.resolveForegroundFromUsageStats() ?: tracker.currentPackage()
                    } else {
                        tracker.currentPackage()
                    }
                    val wantsThreads = recActive || monitorConfig.overlayConfig.viewMode == HudViewMode.DETAILED
                    if (!wantsThreads) {
                        prevThreadStat = null
                        lastThreadSampleElapsedMs = 0L
                        lastTopThreads = emptyList()
                    }
                    val collectThreads = wantsThreads &&
                        (lastThreadSampleElapsedMs == 0L || (nowElapsedMs - lastThreadSampleElapsedMs) >= 900L)

                    val activeShell = shell
                    var threadsSampledFresh = false
                    val sample = if (activeShell != null) {
                        val lines = withContext(Dispatchers.IO) {
                            activeShell.readSample(
                                needForegroundFallback = needFocusFallback,
                                targetPkg = preFgPkg,
                                collectThreads = collectThreads
                            )
                        }
                        if (lines.isEmpty()) {
                            closeSamplingShellAsync()
                            shell = null
                            prevCpuStat = null
                            prevThreadStat = null
                            lastThreadSampleElapsedMs = 0L
                            lastTopThreads = emptyList()
                            readFallbackBatterySample(nowMs)
                        } else {
                            val parsed = parseRootSample(
                                lines = lines,
                                caps = caps,
                                hasUsage = hasUsage,
                                preResolvedPkg = preFgPkg,
                                dtSec = dtSec.coerceAtLeast(0.5),
                                nowMs = nowMs,
                                nowElapsedMs = nowElapsedMs,
                                prevCpuStat = prevCpuStat,
                                collectThreads = collectThreads,
                                prevThreadStat = prevThreadStat,
                                cachedThreadElapsedMs = lastThreadSampleElapsedMs,
                                cachedTopThreads = lastTopThreads
                            )
                            prevCpuStat = parsed.cpuStat
                            prevThreadStat = parsed.threadStat
                            lastThreadSampleElapsedMs = parsed.threadSampleElapsedMs
                            lastTopThreads = parsed.sample.topThreads
                            threadsSampledFresh = parsed.threadsSampledFresh
                            parsed.sample
                        }
                    } else {
                        readFallbackBatterySample(nowMs)
                    }

                    latestSample = sample

                    if (dailyEnabled && dtSec > 0.0) {
                        accumulateDailyAndAppPower(sample, dtSec, countScreenOn = isScreenOn)
                    }

                    val recState = recordTick(sample, nowMs, includeThreads = threadsSampledFresh)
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

                    refreshModeNotification(force = false)
                    flushDirtyData(force = false)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Keep game monitoring loop alive on transient exceptions.
                }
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

    private data class ParsedRootTick(
        val sample: TelemetrySample,
        val cpuStat: HardwareProbe.CpuStatSnapshot?,
        val threadStat: HardwareProbe.ThreadStatSnapshot?,
        val threadSampleElapsedMs: Long,
        val threadsSampledFresh: Boolean
    )

    private fun parseRootSample(
        lines: List<String>,
        caps: HardwareCapabilities,
        hasUsage: Boolean,
        preResolvedPkg: String,
        dtSec: Double,
        nowMs: Long,
        nowElapsedMs: Long,
        prevCpuStat: HardwareProbe.CpuStatSnapshot?,
        collectThreads: Boolean,
        prevThreadStat: HardwareProbe.ThreadStatSnapshot?,
        cachedThreadElapsedMs: Long,
        cachedTopThreads: List<HotThreadSample>
    ): ParsedRootTick {
        var rawCur = 0L
        var rawVol = 0L
        var statusRaw = ""
        var cap = 0
        var rawBatTemp = ""
        var rawSocTemp = ""
        var rawGpuTemp = ""
        var rawSkinTemp = ""
        var drmRaw = ""
        var rawGpuFreq = ""
        var rawGpuBusy = ""

        val sysfsLine = lines.firstOrNull { it.startsWith("SYSFS|") }
        if (sysfsLine != null) {
            val parts = sysfsLine.split("|")
            rawCur = parts.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L
            rawVol = parts.getOrNull(2)?.trim()?.toLongOrNull() ?: 0L
            statusRaw = parts.getOrNull(3)?.trim().orEmpty()
            cap = parts.getOrNull(4)?.trim()?.toIntOrNull() ?: 0
            rawBatTemp = parts.getOrNull(5).orEmpty()
            rawSocTemp = parts.getOrNull(6).orEmpty()
            rawGpuTemp = parts.getOrNull(7).orEmpty()
            rawSkinTemp = parts.getOrNull(8).orEmpty()
            drmRaw = parts.getOrNull(9).orEmpty()
            rawGpuFreq = parts.getOrNull(10).orEmpty()
            rawGpuBusy = parts.getOrNull(11).orEmpty()
        }

        val cpuFreqs = ArrayList<Int>(caps.cpuClusters.size)
        val cpuCaps = ArrayList<Int>(caps.cpuClusters.size)
        val cpufLine = lines.firstOrNull { it.startsWith("CPUF|") }
        if (cpufLine != null) {
            val items = cpufLine.removePrefix("CPUF|").split(";")
            items.forEach { item ->
                if (item.isNotEmpty()) {
                    val pair = item.split(":")
                    cpuFreqs.add(HardwareProbe.parseFreqMhz(pair.getOrElse(0) { "" }))
                    cpuCaps.add(HardwareProbe.parseFreqMhz(pair.getOrElse(1) { "" }))
                }
            }
        }

        val currCpuStat = HardwareProbe.parseProcStatLines(lines)
        val (cpuLoadPct, clusterLoadPcts) = HardwareProbe.computeCpuUtilization(
            prev = prevCpuStat,
            curr = currCpuStat,
            clusters = caps.cpuClusters
        )

        var gpuFreqMhz = HardwareProbe.parseFreqMhz(rawGpuFreq)
        var gpuLoadPct = HardwareProbe.parseGpuBusyPct(rawGpuBusy)
        val kfas = HardwareProbe.parseKfasStatusLines(lines)
        if (kfas != null && kfas.gpuValid) {
            if (gpuFreqMhz <= 0 && kfas.gpuFreqMhz > 0) {
                gpuFreqMhz = kfas.gpuFreqMhz
            }
            if (gpuLoadPct <= 0.0 && kfas.gpuBusyPct > 0.0) {
                gpuLoadPct = kfas.gpuBusyPct
            }
        }

        val power = HardwareProbe.computePower(
            rawCurrent = rawCur,
            rawVoltage = rawVol,
            statusRaw = statusRaw,
            calibration = monitorConfig.calibration
        )
        val batTempC = HardwareProbe.parseThermalCelsius(rawBatTemp)
        val socTempC = HardwareProbe.parseThermalCelsius(rawSocTemp)
        val gpuTempC = HardwareProbe.parseThermalCelsius(rawGpuTemp)
        val skinTempC = HardwareProbe.parseThermalCelsius(rawSkinTemp)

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
            preResolvedPkg
        } else {
            val focused = HardwareProbe.parseWindowFocus(lines)
            if (focused.isNotEmpty()) tracker.updateFallbackPackage(focused)
            tracker.currentPackage()
        }
        val fgLabel = if (fgPkg.isNotEmpty()) tracker.resolveAppLabel(fgPkg) else "桌面 / 系统"

        val frameTimeMs = when {
            kfas != null && kfas.active && kfas.frameUs > 0 ->
                (kfas.frameUs / 1000.0).coerceIn(1.0, 1000.0)
            fps > 0.0 -> (1000.0 / fps).coerceIn(1.0, 1000.0)
            else -> 0.0
        }

        val procMem = HardwareProbe.parseProcMemLine(lines, caps.pageSizeKb)
        var nextThreadStat = prevThreadStat
        var nextThreadElapsedMs = cachedThreadElapsedMs
        var nextTopThreads = cachedTopThreads
        var threadsSampledFresh = false

        if (collectThreads && procMem.pid > 0) {
            val currThreadStat = HardwareProbe.parseThreadStatLines(lines, procMem.pid, nowElapsedMs)
            if (currThreadStat != null) {
                val fresh = HardwareProbe.computeTopHotThreads(
                    prev = prevThreadStat,
                    curr = currThreadStat,
                    clkTck = caps.clkTck,
                    limit = 5
                )
                nextThreadStat = currThreadStat
                nextThreadElapsedMs = nowElapsedMs
                nextTopThreads = fresh
                threadsSampledFresh = fresh.isNotEmpty()
            } else if (prevThreadStat != null && prevThreadStat.pid != procMem.pid) {
                nextThreadStat = null
                nextThreadElapsedMs = 0L
                nextTopThreads = emptyList()
            }
        } else if (procMem.pid <= 0 || (prevThreadStat != null && prevThreadStat.pid != procMem.pid)) {
            if (prevThreadStat != null && prevThreadStat.pid != procMem.pid) {
                nextThreadStat = null
                nextThreadElapsedMs = 0L
            }
            nextTopThreads = emptyList()
        } else if (cachedThreadElapsedMs <= 0L || (nowElapsedMs - cachedThreadElapsedMs) >= 3500L) {
            nextTopThreads = emptyList()
        }

        val sample = TelemetrySample(
            timestampMs = nowMs,
            powerW = power.powerW,
            currentMa = power.currentMa,
            voltageV = power.voltageV,
            batteryPercent = cap,
            isCharging = power.isCharging,
            batteryTempC = batTempC,
            socTempC = socTempC,
            gpuTempC = gpuTempC,
            skinTempC = skinTempC,
            fps = fps,
            frameTimeMs = frameTimeMs,
            jankFrames = jank,
            foregroundPkg = fgPkg,
            foregroundLabel = fgLabel,
            rawCurrent = rawCur,
            rawVoltage = rawVol,
            cpuLoadPct = cpuLoadPct,
            cpuFreqMhz = cpuFreqs,
            cpuCapMhz = cpuCaps,
            cpuClusterLoadPct = clusterLoadPcts,
            gpuFreqMhz = gpuFreqMhz,
            gpuLoadPct = gpuLoadPct,
            procPid = procMem.pid,
            procRssMb = procMem.procRssMb,
            procThreads = procMem.procThreads,
            sysMemTotalMb = procMem.sysMemTotalMb,
            sysMemAvailMb = procMem.sysMemAvailMb,
            topThreads = nextTopThreads,
            schedActive = kfas?.active ?: false,
            schedMode = kfas?.mode.orEmpty(),
            schedTargetFps = kfas?.targetFps ?: 0,
            schedPerf = kfas?.perf ?: 0,
            schedBottleneck = kfas?.bottleneck.orEmpty(),
            schedCritBusyPct = kfas?.critBusyPct ?: 0,
            schedFrameUs = kfas?.frameUs ?: 0,
            schedExecUs = kfas?.execUs ?: 0,
            schedDelayUs = kfas?.delayUs ?: 0,
            schedDqWaitUs = kfas?.dqWaitUs ?: 0,
            schedDroppedTotal = kfas?.droppedTotal ?: 0,
            schedRescuesTotal = kfas?.rescuesTotal ?: 0,
            schedPreRescuesTotal = kfas?.preRescuesTotal ?: 0
        )
        return ParsedRootTick(
            sample = sample,
            cpuStat = currCpuStat,
            threadStat = nextThreadStat,
            threadSampleElapsedMs = nextThreadElapsedMs,
            threadsSampledFresh = threadsSampledFresh
        )
    }

    private fun resetScreenOnChargeAnchor(seedFromCurrent: Boolean) {
        screenOnWindowAppWeights.clear()
        if (seedFromCurrent && !isCharging) {
            val uah = batterySensor.readChargeCounterUah()
            if (uah > 0L) {
                screenOnChargeAnchorUah = uah
                screenOnChargeAnchorElapsedMs = SystemClock.elapsedRealtime()
                return
            }
        }
        screenOnChargeAnchorUah = -1L
        screenOnChargeAnchorElapsedMs = 0L
    }

    private fun distributeHardwareMahToApps(deltaMah: Double) {
        if (deltaMah <= 0.0 || screenOnWindowAppWeights.isEmpty()) {
            screenOnWindowAppWeights.clear()
            return
        }
        val totalW = screenOnWindowAppWeights.values.sum()
        if (totalW > 0.0) {
            for ((pkg, w) in screenOnWindowAppWeights) {
                val stat = appStatsMap[pkg] ?: continue
                val share = deltaMah * (w / totalW)
                appStatsMap[pkg] = stat.copy(chargeMah = stat.chargeMah + share)
                appStatsDirty = true
            }
        }
        screenOnWindowAppWeights.clear()
    }

    private fun settleScreenOnChargeAnchor(currentUahOverride: Long = -1L) {
        if (screenOnChargeAnchorUah <= 0L) {
            screenOnWindowAppWeights.clear()
            return
        }
        val curUah = if (currentUahOverride > 0L) currentUahOverride else batterySensor.readChargeCounterUah()
        if (curUah > 0L && curUah < screenOnChargeAnchorUah) {
            val dtAnchorSec = ((SystemClock.elapsedRealtime() - screenOnChargeAnchorElapsedMs) / 1000.0)
                .coerceAtLeast(1.0)
            val candMah = (screenOnChargeAnchorUah - curUah) / 1000.0
            if (candMah <= dtAnchorSec * 5.0) {
                dailySummary = dailySummary.copy(screenOnMah = dailySummary.screenOnMah + candMah)
                summaryDirty = true
                distributeHardwareMahToApps(candMah)
            }
        }
        screenOnWindowAppWeights.clear()
        screenOnChargeAnchorUah = -1L
        screenOnChargeAnchorElapsedMs = 0L
    }

    private fun accumulateDailyAndAppPower(
        sample: TelemetrySample,
        dtSec: Double,
        countScreenOn: Boolean
    ) {
        if (sample.isCharging || sample.powerW <= 0.01 || dtSec <= 0.0 || dtSec > 30.0) return
        val deltaMwh = (sample.powerW * 1000.0) * (dtSec / 3600.0)
        val polledDeltaMah = abs(sample.currentMa) * (dtSec / 3600.0)
        val curUah = if (countScreenOn) batterySensor.readChargeCounterUah() else -1L
        val useHwCoulomb = countScreenOn && curUah > 0L

        val pkg = sample.foregroundPkg
        if (pkg.isNotBlank()) {
            val prev = appStatsMap[pkg]
            val appDeltaMah = if (!useHwCoulomb) polledDeltaMah else 0.0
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
                    lastSeenMs = sample.timestampMs,
                    chargeMah = appDeltaMah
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
                    lastSeenMs = sample.timestampMs,
                    chargeMah = prev.chargeMah + appDeltaMah
                )
            }
            appStatsMap[pkg] = next
            appStatsDirty = true
        }

        if (countScreenOn) {
            var deltaOnMah = 0.0
            if (useHwCoulomb) {
                if (pkg.isNotBlank()) {
                    val weight = abs(sample.currentMa).coerceAtLeast(1.0) * dtSec
                    screenOnWindowAppWeights[pkg] = (screenOnWindowAppWeights[pkg] ?: 0.0) + weight
                }
                if (screenOnChargeAnchorUah <= 0L) {
                    screenOnChargeAnchorUah = curUah
                    screenOnChargeAnchorElapsedMs = SystemClock.elapsedRealtime()
                } else if (curUah < screenOnChargeAnchorUah) {
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val dtAnchorSec = ((nowElapsed - screenOnChargeAnchorElapsedMs) / 1000.0).coerceAtLeast(1.0)
                    val candMah = (screenOnChargeAnchorUah - curUah) / 1000.0
                    if (candMah <= dtAnchorSec * 5.0) {
                        deltaOnMah = candMah
                        screenOnChargeAnchorUah = curUah
                        screenOnChargeAnchorElapsedMs = nowElapsed
                        distributeHardwareMahToApps(candMah)
                    } else {
                        screenOnChargeAnchorUah = curUah
                        screenOnChargeAnchorElapsedMs = nowElapsed
                        screenOnWindowAppWeights.clear()
                    }
                } else if (curUah > screenOnChargeAnchorUah + 50_000L) {
                    screenOnChargeAnchorUah = curUah
                    screenOnChargeAnchorElapsedMs = SystemClock.elapsedRealtime()
                    screenOnWindowAppWeights.clear()
                }
            } else {
                deltaOnMah = polledDeltaMah
            }

            val baseSince = if (dailySummary.trackingSinceMs == 0L) sample.timestampMs else dailySummary.trackingSinceMs
            val startPct = if (dailySummary.startBatteryPercent == 0 && sample.batteryPercent > 0) {
                sample.batteryPercent
            } else {
                dailySummary.startBatteryPercent
            }
            val endPct = if (sample.batteryPercent > 0) sample.batteryPercent else dailySummary.endBatteryPercent
            val pts = if (dailySummary.recentPowerPoints.size >= 90) {
                dailySummary.recentPowerPoints.drop(1) + sample.powerW
            } else {
                dailySummary.recentPowerPoints + sample.powerW
            }
            dailySummary = dailySummary.copy(
                trackingSinceMs = baseSince,
                startBatteryPercent = startPct,
                endBatteryPercent = endPct,
                screenOnSeconds = dailySummary.screenOnSeconds + dtSec,
                screenOnEnergyMwh = dailySummary.screenOnEnergyMwh + deltaMwh,
                screenOnMah = dailySummary.screenOnMah + deltaOnMah,
                screenOnSampleCount = dailySummary.screenOnSampleCount + 1,
                screenOnPeakPowerW = maxOf(dailySummary.screenOnPeakPowerW, sample.powerW),
                maxBatteryTempC = maxOf(dailySummary.maxBatteryTempC, sample.batteryTempC),
                recentPowerPoints = pts
            )
            summaryDirty = true
        }
    }

    private fun startStandbyAnchorIfNeeded() {
        if (!dailyEnabled || isScreenOn || isCharging || standbyAnchorElapsedMs > 0L) return
        standbyAnchorElapsedMs = SystemClock.elapsedRealtime()
        standbyAnchorChargeUah = batterySensor.readChargeCounterUah()
        standbyAnchorVoltageMv = batterySensor.currentVoltageMv().coerceIn(2800, 4800)
        if (dailySummary.trackingSinceMs == 0L) {
            val pct = batterySensor.currentBatteryPercent()
            dailySummary = dailySummary.copy(
                trackingSinceMs = System.currentTimeMillis(),
                startBatteryPercent = if (dailySummary.startBatteryPercent == 0) pct else dailySummary.startBatteryPercent,
                endBatteryPercent = if (pct > 0) pct else dailySummary.endBatteryPercent
            )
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

        val curPct = batterySensor.currentBatteryPercent()
        dailySummary = dailySummary.copy(
            endBatteryPercent = if (curPct > 0) curPct else dailySummary.endBatteryPercent,
            screenOffSeconds = dailySummary.screenOffSeconds + dtSec,
            screenOffMah = dailySummary.screenOffMah + deltaMah,
            screenOffEnergyMwh = dailySummary.screenOffEnergyMwh + deltaMwh
        )
        summaryDirty = true
    }

    private var prevRecKfasDrop = -1
    private var prevRecKfasRescue = -1
    private var prevRecKfasPreRescue = -1
    private var recLastSchedMode = ""

    private fun beginRecording(durationSec: Int) {
        val pkg = latestSample.foregroundPkg.ifBlank { "system" }
        val label = latestSample.foregroundLabel.ifBlank { "当前前台" }
        val intervalMs = monitorConfig.gameIntervalMs.coerceIn(500L, 2000L)
        val seedSample = latestSample
        val state = synchronized(recordingLock) {
            recActive = true
            recStartMs = System.currentTimeMillis()
            recStartChargeUah = if (!isCharging) batterySensor.readChargeCounterUah() else -1L
            recPlannedSec = durationSec.coerceAtLeast(0)
            recIntervalMs = intervalMs
            recTargetPkg = pkg
            recTargetLabel = label
            recEnvSnapshot = ""
            recLastSchedMode = if (seedSample.schedActive) seedSample.schedMode else ""
            prevRecKfasDrop = if (seedSample.schedActive) seedSample.schedDroppedTotal else -1
            prevRecKfasRescue = if (seedSample.schedActive) seedSample.schedRescuesTotal else -1
            prevRecKfasPreRescue = if (seedSample.schedActive) seedSample.schedPreRescuesTotal else -1
            recSamples.clear()
            if (seedSample.timestampMs > 0L) {
                recSamples.add(
                    buildBenchmarkSample(
                        elapsedSec = 0f,
                        sample = seedSample,
                        droppedDelta = 0,
                        rescuesDelta = 0,
                        preRescuesDelta = 0,
                        includeThreads = seedSample.topThreads.isNotEmpty()
                    )
                )
            }
            ActiveRecordingState(
                isRecording = true,
                targetPkg = pkg,
                targetLabel = label,
                plannedDurationSec = recPlannedSec,
                sampleCount = recSamples.size,
                currentAvgFps = if (seedSample.fps > 0.0) seedSample.fps else 0.0,
                currentAvgPowerW = seedSample.powerW
            )
        }
        currentRecordingState = state
        hudView.updateSample(latestSample, state)
        refreshModeNotification(force = true)
        broadcastSnapshotToClients()

        val caps = capabilities
        if (caps?.hasRoot == true) {
            val kfasDir = caps.kfasDir
            val startAt = recStartMs
            serviceScope.launch(Dispatchers.IO) {
                val env = HardwareProbe.captureEnvSnapshot(kfasDir)
                if (env.isNotEmpty()) {
                    synchronized(recordingLock) {
                        if (recActive && recStartMs == startAt) {
                            recEnvSnapshot = env
                        }
                    }
                }
            }
        }
    }

    private fun buildBenchmarkSample(
        elapsedSec: Float,
        sample: TelemetrySample,
        droppedDelta: Int,
        rescuesDelta: Int,
        preRescuesDelta: Int,
        includeThreads: Boolean
    ): BenchmarkSample {
        val includeSched = sample.schedActive || sample.schedFrameUs > 0
        return BenchmarkSample(
            elapsedSec = elapsedSec,
            powerW = sample.powerW,
            fps = sample.fps,
            currentMa = sample.currentMa,
            voltageV = sample.voltageV,
            batteryTempC = sample.batteryTempC,
            socTempC = sample.socTempC,
            foregroundPkg = sample.foregroundPkg,
            jankFrames = sample.jankFrames,
            frameTimeMs = sample.frameTimeMs,
            gpuTempC = sample.gpuTempC,
            skinTempC = sample.skinTempC,
            cpuLoadPct = sample.cpuLoadPct,
            cpuFreqMhz = sample.cpuFreqMhz,
            cpuCapMhz = sample.cpuCapMhz,
            cpuClusterLoadPct = sample.cpuClusterLoadPct,
            gpuFreqMhz = sample.gpuFreqMhz,
            gpuLoadPct = sample.gpuLoadPct,
            procRssMb = sample.procRssMb,
            procThreads = sample.procThreads,
            sysMemAvailMb = sample.sysMemAvailMb,
            topThreads = if (includeThreads) sample.topThreads.take(3) else emptyList(),
            schedPerf = if (includeSched) sample.schedPerf else 0,
            schedBottleneck = if (includeSched) sample.schedBottleneck else "",
            schedCritBusyPct = if (includeSched) sample.schedCritBusyPct else 0,
            schedFrameUs = if (includeSched) sample.schedFrameUs else 0,
            schedExecUs = if (includeSched) sample.schedExecUs else 0,
            schedDelayUs = if (includeSched) sample.schedDelayUs else 0,
            schedDqWaitUs = if (includeSched) sample.schedDqWaitUs else 0,
            schedDroppedDelta = droppedDelta,
            schedRescuesDelta = rescuesDelta,
            schedPreRescuesDelta = preRescuesDelta
        )
    }

    private fun recordTick(
        sample: TelemetrySample,
        nowMs: Long,
        includeThreads: Boolean = false
    ): ActiveRecordingState {
        val state = synchronized(recordingLock) {
            if (!recActive) return@synchronized ActiveRecordingState()
            if (recTargetPkg == "system" && sample.foregroundPkg.isNotBlank() && sample.foregroundPkg != packageName) {
                recTargetPkg = sample.foregroundPkg
                recTargetLabel = sample.foregroundLabel
            }
            var droppedDelta = 0
            var rescuesDelta = 0
            var preRescuesDelta = 0
            if (sample.schedActive) {
                if (sample.schedMode.isNotEmpty()) {
                    recLastSchedMode = sample.schedMode
                }
                if (prevRecKfasDrop >= 0 && sample.schedDroppedTotal >= prevRecKfasDrop) {
                    droppedDelta = sample.schedDroppedTotal - prevRecKfasDrop
                }
                if (prevRecKfasRescue >= 0 && sample.schedRescuesTotal >= prevRecKfasRescue) {
                    rescuesDelta = sample.schedRescuesTotal - prevRecKfasRescue
                }
                if (prevRecKfasPreRescue >= 0 && sample.schedPreRescuesTotal >= prevRecKfasPreRescue) {
                    preRescuesDelta = sample.schedPreRescuesTotal - prevRecKfasPreRescue
                }
                prevRecKfasDrop = sample.schedDroppedTotal
                prevRecKfasRescue = sample.schedRescuesTotal
                prevRecKfasPreRescue = sample.schedPreRescuesTotal
            }
            val elapsed = ((nowMs - recStartMs) / 1000.0).toFloat()
            recSamples.add(
                buildBenchmarkSample(
                    elapsedSec = elapsed,
                    sample = sample,
                    droppedDelta = droppedDelta,
                    rescuesDelta = rescuesDelta,
                    preRescuesDelta = preRescuesDelta,
                    includeThreads = includeThreads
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
            val envSnap = recEnvSnapshot
            val schedMode = recLastSchedMode
            val intervalMs = recIntervalMs
            val startChargeUah = recStartChargeUah
            recSamples.clear()
            recEnvSnapshot = ""
            recLastSchedMode = ""
            recStartChargeUah = -1L
            prevRecKfasDrop = -1
            prevRecKfasRescue = -1
            prevRecKfasPreRescue = -1

            val durationSec = ((System.currentTimeMillis() - recStartMs) / 1000L).coerceAtLeast(1L)
            val fpsList = samplesCopy.map { it.fps }.filter { it > 0.0 }.sorted()
            val avgFps = if (fpsList.isNotEmpty()) fpsList.average() else 0.0
            val low1Count = if (fpsList.isNotEmpty()) ceil(fpsList.size * 0.01).toInt().coerceAtLeast(1) else 0
            val low5Count = if (fpsList.isNotEmpty()) ceil(fpsList.size * 0.05).toInt().coerceAtLeast(1) else 0
            val low1PctFps = if (low1Count > 0) fpsList.take(low1Count).average() else 0.0
            val low5PctFps = if (low5Count > 0) fpsList.take(low5Count).average() else 0.0
            val minFps = fpsList.firstOrNull() ?: 0.0
            val maxFps = fpsList.lastOrNull() ?: 0.0
            val fpsStdDev = computeStdDev(fpsList, avgFps)
            val dropThreshold = if (avgFps > 0.0) avgFps * 0.85 else 0.0
            val severeThreshold = if (avgFps > 0.0) avgFps * 0.70 else 0.0
            val dropRatio = if (fpsList.isNotEmpty()) {
                fpsList.count { it < dropThreshold }.toDouble() * 100.0 / fpsList.size
            } else {
                0.0
            }
            val severeDropRatio = if (fpsList.isNotEmpty()) {
                fpsList.count { it < severeThreshold }.toDouble() * 100.0 / fpsList.size
            } else {
                0.0
            }
            val totalJank = samplesCopy.sumOf { it.jankFrames }

            val powerList = samplesCopy.map { it.powerW }
            val avgPowerW = powerList.average()
            val peakPowerW = powerList.maxOrNull() ?: 0.0
            val powerStdDevW = computeStdDev(powerList, avgPowerW)
            val fpsPerWatt = if (avgPowerW > 0.05) avgFps / avgPowerW else 0.0

            var totalEnergyMwh = 0.0
            var integratedMah = 0.0
            if (samplesCopy.size == 1) {
                val singleHrs = (intervalMs / 1000.0) / 3600.0
                totalEnergyMwh = samplesCopy[0].powerW * 1000.0 * singleHrs
                integratedMah = abs(samplesCopy[0].currentMa) * singleHrs
            } else {
                for (i in 1 until samplesCopy.size) {
                    val dt = (samplesCopy[i].elapsedSec - samplesCopy[i - 1].elapsedSec).toDouble().coerceIn(0.1, 10.0)
                    val dtHrs = dt / 3600.0
                    val avgPairW = (samplesCopy[i].powerW + samplesCopy[i - 1].powerW) * 0.5
                    val avgPairMa = (abs(samplesCopy[i].currentMa) + abs(samplesCopy[i - 1].currentMa)) * 0.5
                    totalEnergyMwh += avgPairW * 1000.0 * dtHrs
                    integratedMah += avgPairMa * dtHrs
                }
            }
            val endChargeUah = if (!isCharging) batterySensor.readChargeCounterUah() else -1L
            val totalChargeMah = if (!isCharging &&
                startChargeUah > 0L &&
                endChargeUah > 0L &&
                startChargeUah > endChargeUah &&
                durationSec >= 10L
            ) {
                val candHwMah = (startChargeUah - endChargeUah) / 1000.0
                if (candHwMah >= 2.0 &&
                    candHwMah <= durationSec * 5.0 &&
                    (integratedMah <= 5.0 || candHwMah in (integratedMah * 0.4)..(integratedMah * 2.5))
                ) {
                    candHwMah
                } else {
                    integratedMah
                }
            } else {
                integratedMah
            }

            val batTemps = samplesCopy.map { it.batteryTempC }.filter { it > 0.0 }
            val socTemps = samplesCopy.map { it.socTempC }.filter { it > 0.0 }
            val gpuTemps = samplesCopy.map { it.gpuTempC }.filter { it > 0.0 }
            val skinTemps = samplesCopy.map { it.skinTempC }.filter { it > 0.0 }

            val avgBat = if (batTemps.isNotEmpty()) batTemps.average() else 0.0
            val peakBat = batTemps.maxOrNull() ?: 0.0
            val avgSoc = if (socTemps.isNotEmpty()) socTemps.average() else 0.0
            val peakSoc = socTemps.maxOrNull() ?: 0.0
            val avgGpuT = if (gpuTemps.isNotEmpty()) gpuTemps.average() else 0.0
            val peakGpuT = gpuTemps.maxOrNull() ?: 0.0
            val peakSkinT = skinTemps.maxOrNull() ?: 0.0

            val cpuLoads = samplesCopy.map { it.cpuLoadPct }.filter { it > 0.0 }
            val avgCpuLoad = if (cpuLoads.isNotEmpty()) cpuLoads.average() else 0.0

            val capsMeta = capabilities?.cpuClusters ?: emptyList()
            val clusterCount = maxOf(capsMeta.size, samplesCopy.maxOfOrNull { it.cpuFreqMhz.size } ?: 0)
            val clusterSummaries = ArrayList<ClusterBenchmarkSummary>(clusterCount)
            for (i in 0 until clusterCount) {
                val meta = capsMeta.getOrNull(i)
                val freqs = samplesCopy.mapNotNull { it.cpuFreqMhz.getOrNull(i)?.takeIf { f -> f > 0 } }
                val capVals = samplesCopy.mapNotNull { it.cpuCapMhz.getOrNull(i)?.takeIf { c -> c > 0 } }
                val clLoads = samplesCopy.mapNotNull {
                    if (i < it.cpuClusterLoadPct.size) it.cpuClusterLoadPct[i] else null
                }
                val hwMax = meta?.cpuinfoMaxMhz?.takeIf { it > 0 }
                    ?: capVals.maxOrNull()
                    ?: freqs.maxOrNull()
                    ?: 0
                val avgF = if (freqs.isNotEmpty()) freqs.average() else 0.0
                val maxF = freqs.maxOrNull() ?: 0
                val minF = freqs.minOrNull() ?: 0
                val avgCap = if (capVals.isNotEmpty()) capVals.average() else hwMax.toDouble()
                val throttleRatio = if (capVals.isNotEmpty() && hwMax > 0) {
                    val threshold = (hwMax * 0.98).toInt()
                    capVals.count { it < threshold } * 100.0 / capVals.size
                } else {
                    0.0
                }
                val avgL = if (clLoads.isNotEmpty()) clLoads.average() else 0.0
                clusterSummaries.add(
                    ClusterBenchmarkSummary(
                        policyName = meta?.policyName ?: "policy$i",
                        label = meta?.shortLabel ?: "C$i",
                        hardwareMaxMhz = hwMax,
                        avgFreqMhz = avgF,
                        maxFreqMhz = maxF,
                        minFreqMhz = minF,
                        avgCapMhz = avgCap,
                        throttleRatioPct = throttleRatio,
                        avgLoadPct = avgL
                    )
                )
            }

            val gpuFreqs = samplesCopy.map { it.gpuFreqMhz }.filter { it > 0 }
            val avgGpuFreq = if (gpuFreqs.isNotEmpty()) gpuFreqs.average() else 0.0
            val peakGpuFreq = gpuFreqs.maxOrNull() ?: 0
            val hasGpuSamples = gpuFreqs.isNotEmpty() || samplesCopy.any { it.gpuLoadPct > 0.0 }
            val avgGpuLoad = if (hasGpuSamples) samplesCopy.map { it.gpuLoadPct }.average() else 0.0
            val peakGpuLoad = if (hasGpuSamples) samplesCopy.maxOfOrNull { it.gpuLoadPct } ?: 0.0 else 0.0

            val schedSamples = samplesCopy.filter {
                it.schedBottleneck.isNotEmpty() || it.schedFrameUs > 0 || it.schedPerf > 0
            }
            val hasSched = schedSamples.isNotEmpty()
            val avgPerf = if (hasSched) schedSamples.map { it.schedPerf }.average() else 0.0
            val avgFrameUs = if (hasSched) schedSamples.map { it.schedFrameUs }.average() else 0.0
            val avgExecUs = if (hasSched) schedSamples.map { it.schedExecUs }.average() else 0.0
            val avgDelayUs = if (hasSched) schedSamples.map { it.schedDelayUs }.average() else 0.0
            val avgDqUs = if (hasSched) schedSamples.map { it.schedDqWaitUs }.average() else 0.0
            val droppedTotal = schedSamples.sumOf { it.schedDroppedDelta }
            val rescuesTotal = schedSamples.sumOf { it.schedRescuesDelta }
            val preRescuesTotal = schedSamples.sumOf { it.schedPreRescuesDelta }
            val bnDist = if (hasSched) {
                val bnNonEmpty = schedSamples.map { it.schedBottleneck }.filter { it.isNotEmpty() }
                if (bnNonEmpty.isNotEmpty()) {
                    bnNonEmpty.groupingBy { it }
                        .eachCount()
                        .entries
                        .sortedByDescending { it.value }
                        .joinToString(" · ") { (bn, cnt) ->
                            val pct = cnt * 100.0 / bnNonEmpty.size
                            String.format(Locale.US, "%s %.0f%%", bn, pct)
                        }
                } else {
                    ""
                }
            } else {
                ""
            }

            val topPkg = samplesCopy
                .map { it.foregroundPkg }
                .filter { it.isNotBlank() && it != packageName }
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                ?: recTargetPkg
            val topLabel = if (topPkg == "system") "综合测试" else tracker.resolveAppLabel(topPkg)
            val targetSamples = samplesCopy.filter { it.foregroundPkg == topPkg }.ifEmpty { samplesCopy }

            val frameTimes = samplesCopy.map { s ->
                when {
                    s.frameTimeMs > 0.0 -> s.frameTimeMs
                    s.fps > 0.0 -> (1000.0 / s.fps).coerceIn(1.0, 1000.0)
                    else -> 0.0
                }
            }
            val ftSorted = frameTimes.filter { it > 0.0 }.sorted()
            val avgFt = if (ftSorted.isNotEmpty()) ftSorted.average() else 0.0
            val p50Ft = computePercentile(ftSorted, 0.50)
            val p90Ft = computePercentile(ftSorted, 0.90)
            val p95Ft = computePercentile(ftSorted, 0.95)
            val p99Ft = computePercentile(ftSorted, 0.99)
            val maxFt = ftSorted.lastOrNull() ?: 0.0
            val ftStdDev = computeStdDev(ftSorted, avgFt)

            val ftBuckets = if (ftSorted.isNotEmpty()) {
                val b0 = ftSorted.count { it <= 8.5 }
                val b1 = ftSorted.count { it > 8.5 && it <= 12.0 }
                val b2 = ftSorted.count { it > 12.0 && it <= 17.5 }
                val b3 = ftSorted.count { it > 17.5 && it <= 25.0 }
                val b4 = ftSorted.count { it > 25.0 && it <= 34.0 }
                val b5 = ftSorted.count { it > 34.0 }
                val totalFt = ftSorted.size.toDouble()
                listOf(
                    FrameTimeBucket("≤8.5ms", b0, b0 * 100.0 / totalFt),
                    FrameTimeBucket("8.5~12ms", b1, b1 * 100.0 / totalFt),
                    FrameTimeBucket("12~17.5ms", b2, b2 * 100.0 / totalFt),
                    FrameTimeBucket("17.5~25ms", b3, b3 * 100.0 / totalFt),
                    FrameTimeBucket("25~34ms", b4, b4 * 100.0 / totalFt),
                    FrameTimeBucket(">34ms", b5, b5 * 100.0 / totalFt)
                )
            } else {
                emptyList()
            }

            var stutterCount = 0
            var severeStutterCount = 0
            val rawHitchIndices = ArrayList<Int>()
            samplesCopy.forEachIndexed { idx, s ->
                val ft = frameTimes[idx]
                if (ft > 0.0) {
                    val isDrop = (avgFps > 0.0 && s.fps > 0.0 && s.fps < dropThreshold) ||
                        (p50Ft > 0.0 && ft > maxOf(p50Ft * 1.40, 20.0)) ||
                        s.jankFrames > 0 ||
                        s.schedDroppedDelta > 0
                    val isSevere = (avgFps > 0.0 && s.fps > 0.0 && s.fps < severeThreshold) ||
                        (p50Ft > 0.0 && ft > maxOf(p50Ft * 1.75, 33.4))
                    if (isDrop) {
                        stutterCount++
                        rawHitchIndices.add(idx)
                    }
                    if (isSevere) {
                        severeStutterCount++
                    }
                }
            }

            val mergedHitchReps = ArrayList<Int>()
            if (rawHitchIndices.isNotEmpty()) {
                var groupBestIdx = rawHitchIndices[0]
                var lastIdx = rawHitchIndices[0]
                for (k in 1 until rawHitchIndices.size) {
                    val curIdx = rawHitchIndices[k]
                    if (curIdx - lastIdx <= 2) {
                        val curFt = frameTimes[curIdx]
                        val bestFt = frameTimes[groupBestIdx]
                        if (curFt > bestFt || (curFt == bestFt && samplesCopy[curIdx].fps < samplesCopy[groupBestIdx].fps)) {
                            groupBestIdx = curIdx
                        }
                    } else {
                        mergedHitchReps.add(groupBestIdx)
                        groupBestIdx = curIdx
                    }
                    lastIdx = curIdx
                }
                mergedHitchReps.add(groupBestIdx)
            }

            val hitchEvents = mergedHitchReps
                .sortedByDescending { frameTimes[it] }
                .take(8)
                .sorted()
                .map { idx ->
                    val s = samplesCopy[idx]
                    val throttled = clusterSummaries.indices.any { ci ->
                        val hwMax = clusterSummaries[ci].hardwareMaxMhz
                        val cap = s.cpuCapMhz.getOrElse(ci) { 0 }
                        hwMax > 0 && cap in 1 until (hwMax * 0.98).toInt()
                    }
                    val threadHit = s.topThreads.firstOrNull()
                        ?: samplesCopy.getOrNull(idx - 1)?.topThreads?.firstOrNull()
                        ?: samplesCopy.getOrNull(idx + 1)?.topThreads?.firstOrNull()
                    val topThreadStr = if (threadHit != null) {
                        "${threadHit.name} ${threadHit.cpuPct.roundToInt()}%@C${threadHit.cpuCore}"
                    } else {
                        ""
                    }
                    FrameHitchEvent(
                        elapsedSec = s.elapsedSec,
                        fps = s.fps,
                        frameTimeMs = frameTimes[idx],
                        powerW = s.powerW,
                        socTempC = s.socTempC,
                        cpuThrottled = throttled,
                        gpuFreqMhz = s.gpuFreqMhz,
                        procRssMb = s.procRssMb,
                        topThread = topThreadStr
                    )
                }

            val rssList = targetSamples.map { it.procRssMb }.filter { it > 0.0 }
            val avgRssMb = if (rssList.isNotEmpty()) rssList.average() else 0.0
            val peakRssMb = rssList.maxOrNull() ?: 0.0
            val minRssMb = rssList.minOrNull() ?: 0.0
            val rssDeltaMb = if (rssList.size >= 2) rssList.last() - rssList.first() else 0.0
            val procThreadCounts = targetSamples.map { it.procThreads }.filter { it > 0 }
            val avgProcThreads = if (procThreadCounts.isNotEmpty()) procThreadCounts.average() else 0.0
            val sysAvailList = samplesCopy.map { it.sysMemAvailMb }.filter { it > 0.0 }
            val minSysAvailMb = sysAvailList.minOrNull() ?: 0.0

            val threadTicks = targetSamples.filter { it.topThreads.isNotEmpty() }
            val totalThreadTicks = threadTicks.size
            val hotThreads = if (totalThreadTicks > 0) {
                class ThreadAgg {
                    var sumPct = 0.0
                    var peakPct = 0.0
                    var count = 0
                    var highLoadCount = 0
                    val coreCounts = LinkedHashMap<Int, Int>()
                    val clusterCounts = LinkedHashMap<String, Int>()
                }

                val aggMap = LinkedHashMap<String, ThreadAgg>()
                for (tick in threadTicks) {
                    val perTickUnique = LinkedHashMap<String, HotThreadSample>()
                    for (t in tick.topThreads) {
                        val existing = perTickUnique[t.name]
                        if (existing == null || t.cpuPct > existing.cpuPct) {
                            perTickUnique[t.name] = t
                        }
                    }
                    for ((name, t) in perTickUnique) {
                        val agg = aggMap.getOrPut(name) { ThreadAgg() }
                        agg.sumPct += t.cpuPct
                        if (t.cpuPct > agg.peakPct) agg.peakPct = t.cpuPct
                        agg.count += 1
                        if (t.cpuPct >= 80.0) agg.highLoadCount += 1
                        agg.coreCounts[t.cpuCore] = (agg.coreCounts[t.cpuCore] ?: 0) + 1
                        val cl = HardwareProbe.resolveCoreClusterLabel(t.cpuCore, capsMeta)
                        agg.clusterCounts[cl] = (agg.clusterCounts[cl] ?: 0) + 1
                    }
                }

                aggMap.entries.map { (name, agg) ->
                    val primaryCore = agg.coreCounts.maxByOrNull { it.value }?.key ?: 0
                    val clusterDist = agg.clusterCounts.entries
                        .sortedByDescending { it.value }
                        .take(3)
                        .joinToString(" · ") { (cl, cnt) ->
                            val pct = cnt * 100.0 / agg.count.coerceAtLeast(1)
                            String.format(Locale.US, "%s %.0f%%", cl, pct)
                        }
                    ThreadBenchmarkSummary(
                        name = name,
                        sampleCount = agg.count,
                        avgCpuPct = agg.sumPct / totalThreadTicks,
                        peakCpuPct = agg.peakPct,
                        primaryCore = primaryCore,
                        clusterDist = clusterDist,
                        highLoadRatioPct = agg.highLoadCount * 100.0 / totalThreadTicks
                    )
                }
                    .sortedByDescending { it.avgCpuPct }
                    .take(8)
            } else {
                emptyList()
            }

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
                samples = samplesCopy,
                sampleIntervalMs = intervalMs,
                low5PctFps = low5PctFps,
                fpsStdDev = fpsStdDev,
                severeDropRatioPct = severeDropRatio,
                totalJankFrames = totalJank,
                avgFrameTimeMs = avgFt,
                p50FrameTimeMs = p50Ft,
                p90FrameTimeMs = p90Ft,
                p95FrameTimeMs = p95Ft,
                p99FrameTimeMs = p99Ft,
                maxFrameTimeMs = maxFt,
                frameTimeStdDevMs = ftStdDev,
                frameTimeBuckets = ftBuckets,
                stutterCount = stutterCount,
                severeStutterCount = severeStutterCount,
                hitchEvents = hitchEvents,
                powerStdDevW = powerStdDevW,
                totalEnergyMwh = totalEnergyMwh,
                totalChargeMah = totalChargeMah,
                avgBatteryTempC = avgBat,
                avgSocTempC = avgSoc,
                avgGpuTempC = avgGpuT,
                peakGpuTempC = peakGpuT,
                peakSkinTempC = peakSkinT,
                avgCpuLoadPct = avgCpuLoad,
                clusterSummaries = clusterSummaries,
                avgGpuFreqMhz = avgGpuFreq,
                peakGpuFreqMhz = peakGpuFreq,
                avgGpuLoadPct = avgGpuLoad,
                peakGpuLoadPct = peakGpuLoad,
                avgProcRssMb = avgRssMb,
                peakProcRssMb = peakRssMb,
                minProcRssMb = minRssMb,
                rssDeltaMb = rssDeltaMb,
                avgProcThreads = avgProcThreads,
                minSysMemAvailMb = minSysAvailMb,
                hotThreads = hotThreads,
                hasSchedulerTelemetry = hasSched,
                schedulerMode = schedMode,
                avgSchedPerf = avgPerf,
                avgSchedFrameUs = avgFrameUs,
                avgSchedExecUs = avgExecUs,
                avgSchedDelayUs = avgDelayUs,
                avgSchedDqWaitUs = avgDqUs,
                schedDroppedTotal = droppedTotal,
                schedRescuesTotal = rescuesTotal,
                schedPreRescuesTotal = preRescuesTotal,
                schedBottleneckDist = bnDist,
                envSnapshot = envSnap
            )
        }

        currentRecordingState = ActiveRecordingState()
        if (session != null) {
            if (hudView.isAttached) {
                hudView.showSavedFeedback(session.avgFps, session.avgPowerW)
            }
            enqueueDiskTask {
                store.saveSession(session)
                serviceHandler.post {
                    notifyClientsSimple(MonitorIpc.MSG_DATA_UPDATED)
                }
            }
        }
        refreshModeNotification(force = true)
        broadcastSnapshotToClients()
    }

    private fun computePercentile(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val idx = (ceil(sorted.size * p).toInt() - 1).coerceIn(0, sorted.size - 1)
        return sorted[idx]
    }

    private fun computeStdDev(values: List<Double>, mean: Double): Double {
        if (values.size < 2) return 0.0
        var sumSq = 0.0
        for (v in values) {
            val d = v - mean
            sumSq += d * d
        }
        return sqrt(sumSq / values.size)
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

        enqueueDiskTask {
            if (statsSnapshot != null) store.saveAppStats(statsSnapshot)
            if (summarySnapshot != null) store.saveDailySummary(summarySnapshot)
            serviceHandler.post {
                notifyClientsSimple(MonitorIpc.MSG_DATA_UPDATED)
            }
        }
    }

    private fun enqueueDiskTask(block: () -> Unit) {
        if (!diskExecutor.isShutdown) {
            runCatching { diskExecutor.execute(block) }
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
        val nowElapsed = SystemClock.elapsedRealtime()
        val effectiveNotifMs = monitorConfig.notifIntervalMs
            .coerceIn(5_000L, 30_000L)
            .coerceAtLeast(monitorConfig.dailyIntervalMs)
        val minIntervalMs = if (gameOverlayActive) {
            effectiveNotifMs.coerceAtMost(5_000L)
        } else {
            effectiveNotifMs
        }
        if (!force && lastNotifElapsedMs > 0L && (nowElapsed - lastNotifElapsedMs) < minIntervalMs) {
            return
        }

        val modeKey: String
        val title: String
        val body: String
        when {
            gameOverlayActive && currentRecordingState.isRecording -> {
                modeKey = "game_rec"
                val fpsLabel = if (latestSample.fps > 0.0) {
                    String.format(Locale.US, "%.1f FPS", latestSample.fps)
                } else {
                    "-- FPS"
                }
                title = String.format(
                    Locale.US,
                    "游戏记录中 · %s · 当前 %.2f W · 均 %.2f W",
                    fpsLabel,
                    latestSample.powerW,
                    currentRecordingState.currentAvgPowerW
                )
                body = "${currentRecordingState.targetLabel} · 已录制 ${currentRecordingState.elapsedSec}s"
            }
            gameOverlayActive -> {
                modeKey = "game_hud"
                val fpsLabel = if (latestSample.fps > 0.0) {
                    String.format(Locale.US, "%.1f FPS", latestSample.fps)
                } else {
                    "-- FPS"
                }
                title = String.format(Locale.US, "游戏悬浮窗 · %s · 当前 %.2f W", fpsLabel, latestSample.powerW)
                body = "轻点悬浮窗开始或结束记录，点击 × 关闭"
            }
            dailyEnabled && isCharging -> {
                modeKey = "daily_chg"
                val pct = batterySensor.currentBatteryPercent()
                title = String.format(Locale.US, "充电中 · 电量 %d%% · 日用待命", pct)
                body = if (monitorConfig.autoResetAfterCharge && dailySummary.chargingDetectedAtMs > 0L) {
                    "拔掉电源后自动归档上轮并开始新记录"
                } else {
                    "充电期间暂停放电功耗统计"
                }
            }
            dailyEnabled && !isScreenOn -> {
                modeKey = "daily_off"
                val avgText = if (dailySummary.screenOnSeconds >= 1.0) {
                    String.format(Locale.US, "%.2f W", dailySummary.screenOnAvgPowerW)
                } else {
                    "-- W"
                }
                title = "息屏待机监测中 · 亮屏均功 $avgText"
                body = "息屏零唤醒统计 · 亮屏后恢复刷新"
            }
            dailyEnabled && monitorConfig.showPowerInNotification -> {
                modeKey = "daily_on"
                val avgText = if (dailySummary.screenOnSeconds >= 1.0) {
                    String.format(Locale.US, "%.2f W", dailySummary.screenOnAvgPowerW)
                } else {
                    "-- W"
                }
                title = String.format(Locale.US, "当前 %.2f W · 均功 %s", latestSample.powerW, avgText)
                val fgName = latestSample.foregroundLabel.ifBlank { "桌面 / 系统" }
                body = String.format(
                    Locale.US,
                    "耗电 %s · %.1f°C · %s",
                    formatMah(dailySummary.totalChargeMah),
                    latestSample.batteryTempC,
                    fgName
                )
            }
            dailyEnabled -> {
                modeKey = "daily_silent"
                title = "日用功耗静默记录中"
                body = "后台记录亮屏与待机功耗"
            }
            else -> {
                modeKey = "stopped"
                title = "Pulse 监测已暂停"
                body = "即将停止服务"
            }
        }

        val key = "$modeKey|$title|$body"
        if (key == lastNotifKey) return
        lastNotifKey = key
        lastNotifElapsedMs = nowElapsed
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(title, body))
    }

    private fun ensureRootKeepAliveOnce() {
        if (rootHardenedOnce) return
        rootHardenedOnce = true
        serviceScope.launch(Dispatchers.IO) {
            KeepAliveHelper.hardenWithRoot(packageName)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (dailyEnabled) {
            flushDirtyData(force = true)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isForegroundPromoted = false
        runCatching { unregisterReceiver(systemReceiver) }
        finalizeRecording()
        settleScreenOnChargeAnchor()
        settleStandbyAnchorIfActive()
        dailyJob?.cancel()
        gameJob?.cancel()
        val shell = samplingShell
        samplingShell = null
        if (shell != null) {
            Thread { runCatching { shell.close() } }.start()
        }
        val statsToFlush = if (appStatsDirty) LinkedHashMap(appStatsMap) else null
        val summaryToFlush = if (summaryDirty) dailySummary else null
        appStatsDirty = false
        summaryDirty = false
        if (statsToFlush != null || summaryToFlush != null) {
            enqueueDiskTask {
                if (statsToFlush != null) store.saveAppStats(statsToFlush)
                if (summaryToFlush != null) store.saveDailySummary(summaryToFlush)
            }
        }
        diskExecutor.shutdown()
        runCatching { diskExecutor.awaitTermination(1_500L, TimeUnit.MILLISECONDS) }
        hudView.hide()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteForeground(notification: Notification) {
        isForegroundPromoted = true
        lastNotifKey = ""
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
            val stopDailyIntent = PendingIntent.getBroadcast(
                this,
                3,
                Intent(this, DailyActionReceiver::class.java).apply {
                    action = DailyActionReceiver.ACTION_STOP_DAILY_FROM_NOTIF
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止日用监测", stopDailyIntent)
        }
        return builder.build()
    }
}
