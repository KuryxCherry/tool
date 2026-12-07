package io.kuryx.pulse.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TelemetryStore(context: Context) {

    private val prefs = context.getSharedPreferences("pulse_prefs", Context.MODE_PRIVATE)
    private val filesDir = context.filesDir.apply { mkdirs() }
    private val sessionsDir = File(filesDir, "sessions").apply { mkdirs() }
    private val dailyHistoryDir = File(filesDir, "daily_history").apply { mkdirs() }
    private val backupsDir = File(filesDir, "backups").apply { mkdirs() }
    private val monitorConfigFile = File(filesDir, "monitor_config.json")
    private val dailySummaryFile = File(filesDir, "daily_summary.json")
    private val appStatsFile = File(filesDir, "app_power_stats.json")
    private val backupsManifestFile = File(backupsDir, "manifest.json")

    fun loadMonitorConfig(): MonitorConfig {
        if (monitorConfigFile.exists()) {
            val parsed = runCatching {
                val obj = JSONObject(monitorConfigFile.readText())
                val calObj = obj.optJSONObject("calibration")
                val ovObj = obj.optJSONObject("overlayConfig")

                val unitName = calObj?.optString("currentUnitMode", CurrentUnitMode.AUTO.name)
                    ?: CurrentUnitMode.AUTO.name
                val unitMode = runCatching { CurrentUnitMode.valueOf(unitName) }
                    .getOrDefault(CurrentUnitMode.AUTO)

                val gameInterval = obj.optLong("gameIntervalMs", 1000L).coerceIn(500L, 2000L)
                val calibration = CalibrationConfig(
                    currentUnitMode = unitMode,
                    cellMultiplier = (calObj?.optInt("cellMultiplier", 1) ?: 1).coerceIn(1, 2),
                    invertCurrentSign = calObj?.optBoolean("invertCurrentSign", false) ?: false,
                    sampleIntervalMs = (calObj?.optLong("sampleIntervalMs", gameInterval) ?: gameInterval)
                        .coerceIn(500L, 5000L)
                )

                val compact = ovObj?.optBoolean("compactMode", true) ?: true
                val viewModeName = ovObj?.optString("viewMode", "").orEmpty()
                val viewMode = runCatching {
                    if (viewModeName.isNotEmpty()) HudViewMode.valueOf(viewModeName) else null
                }.getOrNull() ?: if (compact) HudViewMode.COMPACT else HudViewMode.STANDARD

                val overlay = OverlayConfig(
                    enabled = ovObj?.optBoolean("enabled", false) ?: false,
                    compactMode = viewMode == HudViewMode.COMPACT,
                    viewMode = viewMode,
                    locked = ovObj?.optBoolean("locked", false) ?: false,
                    alpha = (ovObj?.optDouble("alpha", 0.88) ?: 0.88).toFloat().coerceIn(0.35f, 1.0f),
                    textScale = (ovObj?.optDouble("textScale", 1.0) ?: 1.0).toFloat().coerceIn(0.8f, 1.4f),
                    posX = ovObj?.optInt("posX", 48) ?: 48,
                    posY = ovObj?.optInt("posY", 180) ?: 180
                )

                MonitorConfig(
                    dailyEnabled = obj.optBoolean("dailyEnabled", false),
                    dailyIntervalMs = obj.optLong("dailyIntervalMs", 5000L).coerceIn(3000L, 15000L),
                    startDailyOnBoot = obj.optBoolean("startDailyOnBoot", true),
                    keepAliveEnabled = obj.optBoolean("keepAliveEnabled", true),
                    showPowerInNotification = obj.optBoolean("showPowerInNotification", true),
                    notifIntervalMs = obj.optLong("notifIntervalMs", 10000L).coerceIn(5000L, 30000L),
                    autoResetAfterCharge = obj.optBoolean("autoResetAfterCharge", true),
                    gameIntervalMs = gameInterval,
                    calibration = calibration,
                    overlayConfig = overlay
                )
            }.getOrNull()
            if (parsed != null) return parsed
        }

        val legacyCal = loadLegacyCalibration()
        val legacyOverlay = loadLegacyOverlayConfig()
        val migrated = MonitorConfig(
            dailyEnabled = false,
            dailyIntervalMs = 5000L,
            startDailyOnBoot = true,
            keepAliveEnabled = true,
            showPowerInNotification = true,
            notifIntervalMs = 10000L,
            autoResetAfterCharge = true,
            gameIntervalMs = legacyCal.sampleIntervalMs.coerceIn(500L, 2000L),
            calibration = legacyCal,
            overlayConfig = legacyOverlay.copy(enabled = false)
        )
        saveMonitorConfig(migrated)
        return migrated
    }

    fun saveMonitorConfig(config: MonitorConfig) {
        runCatching {
            val calObj = JSONObject().apply {
                put("currentUnitMode", config.calibration.currentUnitMode.name)
                put("cellMultiplier", config.calibration.cellMultiplier.coerceIn(1, 2))
                put("invertCurrentSign", config.calibration.invertCurrentSign)
                put("sampleIntervalMs", config.calibration.sampleIntervalMs.coerceIn(500L, 5000L))
            }
            val ovObj = JSONObject().apply {
                put("enabled", config.overlayConfig.enabled)
                put("compactMode", config.overlayConfig.viewMode == HudViewMode.COMPACT)
                put("viewMode", config.overlayConfig.viewMode.name)
                put("locked", config.overlayConfig.locked)
                put("alpha", safeDouble(config.overlayConfig.alpha.coerceIn(0.35f, 1.0f).toDouble()))
                put("textScale", safeDouble(config.overlayConfig.textScale.coerceIn(0.8f, 1.4f).toDouble()))
                put("posX", config.overlayConfig.posX)
                put("posY", config.overlayConfig.posY)
            }
            val root = JSONObject().apply {
                put("dailyEnabled", config.dailyEnabled)
                put("dailyIntervalMs", config.dailyIntervalMs.coerceIn(3000L, 15000L))
                put("startDailyOnBoot", config.startDailyOnBoot)
                put("keepAliveEnabled", config.keepAliveEnabled)
                put("showPowerInNotification", config.showPowerInNotification)
                put("notifIntervalMs", config.notifIntervalMs.coerceIn(5000L, 30000L))
                put("autoResetAfterCharge", config.autoResetAfterCharge)
                put("gameIntervalMs", config.gameIntervalMs.coerceIn(500L, 2000L))
                put("calibration", calObj)
                put("overlayConfig", ovObj)
            }
            atomicWriteText(monitorConfigFile, root.toString())
        }
    }

    fun loadCalibration(): CalibrationConfig = loadMonitorConfig().calibration

    fun saveCalibration(config: CalibrationConfig) {
        val cur = loadMonitorConfig()
        saveMonitorConfig(cur.copy(calibration = config))
    }

    fun loadOverlayConfig(): OverlayConfig = loadMonitorConfig().overlayConfig

    fun saveOverlayConfig(config: OverlayConfig) {
        val cur = loadMonitorConfig()
        saveMonitorConfig(cur.copy(overlayConfig = config))
    }

    private fun loadLegacyCalibration(): CalibrationConfig {
        val modeName = prefs.getString("cal_unit", CurrentUnitMode.AUTO.name) ?: CurrentUnitMode.AUTO.name
        val mode = runCatching { CurrentUnitMode.valueOf(modeName) }.getOrDefault(CurrentUnitMode.AUTO)
        return CalibrationConfig(
            currentUnitMode = mode,
            cellMultiplier = prefs.getInt("cal_cells", 1).coerceIn(1, 2),
            invertCurrentSign = prefs.getBoolean("cal_invert", false),
            sampleIntervalMs = prefs.getLong("cal_interval", 1000L).coerceIn(500L, 5000L)
        )
    }

    private fun loadLegacyOverlayConfig(): OverlayConfig {
        val compact = prefs.getBoolean("ov_compact", true)
        val viewMode = if (compact) HudViewMode.COMPACT else HudViewMode.STANDARD
        return OverlayConfig(
            enabled = false,
            compactMode = compact,
            viewMode = viewMode,
            locked = prefs.getBoolean("ov_locked", false),
            alpha = prefs.getFloat("ov_alpha", 0.88f).coerceIn(0.35f, 1.0f),
            textScale = prefs.getFloat("ov_scale", 1.0f).coerceIn(0.8f, 1.4f),
            posX = prefs.getInt("ov_x", 48),
            posY = prefs.getInt("ov_y", 180)
        )
    }

    fun loadDailySummary(): DailyPowerSummary {
        if (!dailySummaryFile.exists()) return DailyPowerSummary()
        return runCatching {
            parseSummaryJson(JSONObject(dailySummaryFile.readText()))
        }.getOrDefault(DailyPowerSummary())
    }

    fun saveDailySummary(summary: DailyPowerSummary) {
        runCatching {
            atomicWriteText(dailySummaryFile, summaryToJson(summary).toString())
        }
    }

    fun clearDailySummary() {
        runCatching {
            dailySummaryFile.delete()
            File(filesDir, "${dailySummaryFile.name}.tmp").delete()
        }
    }

    fun loadAppStats(): Map<String, AppPowerStat> {
        if (!appStatsFile.exists()) return emptyMap()
        return runCatching {
            val arr = JSONArray(appStatsFile.readText())
            val map = LinkedHashMap<String, AppPowerStat>(arr.length())
            parseAppStatsJsonArray(arr).forEach { stat ->
                map[stat.packageName] = stat
            }
            map
        }.getOrDefault(emptyMap())
    }

    fun saveAppStats(stats: Map<String, AppPowerStat>) {
        runCatching {
            atomicWriteText(appStatsFile, appStatsToJsonArray(stats.values).toString())
        }
    }

    fun clearAppStats() {
        runCatching {
            appStatsFile.delete()
            File(filesDir, "${appStatsFile.name}.tmp").delete()
        }
    }

    fun saveDailyHistoryRecord(record: DailyHistoryRecord) {
        runCatching {
            val obj = JSONObject().apply {
                put("id", record.id)
                put("startedAtMs", record.startedAtMs)
                put("endedAtMs", record.endedAtMs)
                put("startBatteryPercent", record.startBatteryPercent)
                put("endBatteryPercent", record.endBatteryPercent)
                put("triggerReason", record.triggerReason)
                put("summary", summaryToJson(record.summary))
                put("appStats", appStatsToJsonArray(record.appStats))
            }
            val file = File(dailyHistoryDir, "${record.id}.json")
            atomicWriteText(file, obj.toString())
            pruneOldDailyHistory(maxRecords = 90)
        }
    }

    fun loadDailyHistory(): List<DailyHistoryRecord> {
        val files = dailyHistoryDir.listFiles { f -> f.extension == "json" } ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching {
                val obj = JSONObject(file.readText())
                val summaryObj = obj.optJSONObject("summary") ?: JSONObject()
                val appsArr = obj.optJSONArray("appStats") ?: JSONArray()
                DailyHistoryRecord(
                    id = obj.getString("id"),
                    startedAtMs = obj.optLong("startedAtMs", 0L),
                    endedAtMs = obj.optLong("endedAtMs", 0L),
                    startBatteryPercent = obj.optInt("startBatteryPercent", 0),
                    endBatteryPercent = obj.optInt("endBatteryPercent", 0),
                    triggerReason = obj.optString("triggerReason", "充电自动归档"),
                    summary = parseSummaryJson(summaryObj),
                    appStats = parseAppStatsJsonArray(appsArr).sortedByDescending { it.effectiveChargeMah }
                )
            }.getOrNull()
        }.sortedByDescending { it.endedAtMs }
    }

    fun deleteDailyHistoryRecord(id: String) {
        runCatching { File(dailyHistoryDir, "$id.json").delete() }
    }

    fun clearDailyHistory() {
        runCatching {
            dailyHistoryDir.listFiles { f -> f.extension == "json" }?.forEach { it.delete() }
        }
    }

    private fun pruneOldDailyHistory(maxRecords: Int) {
        val files = dailyHistoryDir.listFiles { f -> f.extension == "json" } ?: return
        if (files.size <= maxRecords) return
        val ordered = files.map { file ->
            val endedAt = runCatching {
                JSONObject(file.readText()).optLong("endedAtMs", file.lastModified())
            }.getOrDefault(file.lastModified())
            file to endedAt
        }.sortedByDescending { it.second }
        ordered.drop(maxRecords).forEach { (file, _) ->
            runCatching { file.delete() }
        }
    }

    private fun summaryToJson(summary: DailyPowerSummary): JSONObject {
        val ptsArr = JSONArray()
        summary.recentPowerPoints.takeLast(90).forEach { ptsArr.put(safeDouble(it)) }
        return JSONObject().apply {
            put("trackingSinceMs", summary.trackingSinceMs)
            put("lastUnplugMs", summary.lastUnplugMs)
            put("lastUnplugPercent", summary.lastUnplugPercent)
            put("startBatteryPercent", summary.startBatteryPercent)
            put("endBatteryPercent", summary.endBatteryPercent)
            put("chargingDetectedAtMs", summary.chargingDetectedAtMs)
            put("chargingStartPercent", summary.chargingStartPercent)
            put("screenOnSeconds", safeDouble(summary.screenOnSeconds))
            put("screenOnEnergyMwh", safeDouble(summary.screenOnEnergyMwh))
            put("screenOnMah", safeDouble(summary.screenOnMah))
            put("screenOnSampleCount", summary.screenOnSampleCount)
            put("screenOnPeakPowerW", safeDouble(summary.screenOnPeakPowerW))
            put("screenOffSeconds", safeDouble(summary.screenOffSeconds))
            put("screenOffEnergyMwh", safeDouble(summary.screenOffEnergyMwh))
            put("screenOffMah", safeDouble(summary.screenOffMah))
            put("maxBatteryTempC", safeDouble(summary.maxBatteryTempC))
            put("recentPowerPoints", ptsArr)
        }
    }

    private fun parseSummaryJson(obj: JSONObject): DailyPowerSummary {
        val ptsArr = obj.optJSONArray("recentPowerPoints") ?: JSONArray()
        val points = ArrayList<Double>(ptsArr.length())
        for (i in 0 until ptsArr.length()) {
            val v = ptsArr.optDouble(i, 0.0)
            points.add(if (v.isFinite()) v else 0.0)
        }
        return DailyPowerSummary(
            trackingSinceMs = obj.optLong("trackingSinceMs", 0L),
            lastUnplugMs = obj.optLong("lastUnplugMs", 0L),
            lastUnplugPercent = obj.optInt("lastUnplugPercent", 0),
            startBatteryPercent = obj.optInt("startBatteryPercent", 0),
            endBatteryPercent = obj.optInt("endBatteryPercent", 0),
            chargingDetectedAtMs = obj.optLong("chargingDetectedAtMs", 0L),
            chargingStartPercent = obj.optInt("chargingStartPercent", 0),
            screenOnSeconds = safeReadDouble(obj, "screenOnSeconds"),
            screenOnEnergyMwh = safeReadDouble(obj, "screenOnEnergyMwh"),
            screenOnMah = safeReadDouble(obj, "screenOnMah"),
            screenOnSampleCount = obj.optInt("screenOnSampleCount", 0),
            screenOnPeakPowerW = safeReadDouble(obj, "screenOnPeakPowerW"),
            screenOffSeconds = safeReadDouble(obj, "screenOffSeconds"),
            screenOffEnergyMwh = safeReadDouble(obj, "screenOffEnergyMwh"),
            screenOffMah = safeReadDouble(obj, "screenOffMah"),
            maxBatteryTempC = safeReadDouble(obj, "maxBatteryTempC"),
            recentPowerPoints = points.takeLast(90)
        )
    }

    private fun appStatsToJsonArray(stats: Collection<AppPowerStat>): JSONArray {
        val arr = JSONArray()
        stats.forEach { s ->
            arr.put(JSONObject().apply {
                put("packageName", s.packageName)
                put("label", s.label)
                put("totalSeconds", safeDouble(s.totalSeconds))
                put("sampleCount", s.sampleCount)
                put("avgPowerW", safeDouble(s.avgPowerW))
                put("peakPowerW", safeDouble(s.peakPowerW))
                put("energyMwh", safeDouble(s.energyMwh))
                put("chargeMah", safeDouble(s.chargeMah))
                put("avgFps", safeDouble(s.avgFps))
                put("lastSeenMs", s.lastSeenMs)
            })
        }
        return arr
    }

    private fun parseAppStatsJsonArray(arr: JSONArray): List<AppPowerStat> {
        val list = ArrayList<AppPowerStat>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val pkg = obj.getString("packageName")
            list.add(
                AppPowerStat(
                    packageName = pkg,
                    label = obj.optString("label", pkg),
                    totalSeconds = safeReadDouble(obj, "totalSeconds"),
                    sampleCount = obj.optInt("sampleCount", 0),
                    avgPowerW = safeReadDouble(obj, "avgPowerW"),
                    peakPowerW = safeReadDouble(obj, "peakPowerW"),
                    energyMwh = safeReadDouble(obj, "energyMwh"),
                    chargeMah = safeReadDouble(obj, "chargeMah"),
                    avgFps = safeReadDouble(obj, "avgFps"),
                    lastSeenMs = obj.optLong("lastSeenMs", 0L)
                )
            )
        }
        return list
    }

    fun saveSession(session: BenchmarkSession) {
        val file = File(sessionsDir, "${session.id}.json")
        val obj = JSONObject().apply {
            put("id", session.id)
            put("targetPkg", session.targetPkg)
            put("targetLabel", session.targetLabel)
            put("startedAtMs", session.startedAtMs)
            put("durationSec", session.durationSec)
            put("sampleIntervalMs", session.sampleIntervalMs)
            put("avgFps", safeDouble(session.avgFps))
            put("low1PctFps", safeDouble(session.low1PctFps))
            put("low5PctFps", safeDouble(session.low5PctFps))
            put("minFps", safeDouble(session.minFps))
            put("maxFps", safeDouble(session.maxFps))
            put("fpsStdDev", safeDouble(session.fpsStdDev))
            put("dropRatioPct", safeDouble(session.dropRatioPct))
            put("severeDropRatioPct", safeDouble(session.severeDropRatioPct))
            put("totalJankFrames", session.totalJankFrames)
            put("avgFrameTimeMs", safeDouble(session.avgFrameTimeMs))
            put("p50FrameTimeMs", safeDouble(session.p50FrameTimeMs))
            put("p90FrameTimeMs", safeDouble(session.p90FrameTimeMs))
            put("p95FrameTimeMs", safeDouble(session.p95FrameTimeMs))
            put("p99FrameTimeMs", safeDouble(session.p99FrameTimeMs))
            put("maxFrameTimeMs", safeDouble(session.maxFrameTimeMs))
            put("frameTimeStdDevMs", safeDouble(session.frameTimeStdDevMs))
            put("stutterCount", session.stutterCount)
            put("severeStutterCount", session.severeStutterCount)
            put("avgPowerW", safeDouble(session.avgPowerW))
            put("peakPowerW", safeDouble(session.peakPowerW))
            put("powerStdDevW", safeDouble(session.powerStdDevW))
            put("totalEnergyMwh", safeDouble(session.totalEnergyMwh))
            put("totalChargeMah", safeDouble(session.totalChargeMah))
            put("fpsPerWatt", safeDouble(session.fpsPerWatt))
            put("avgBatteryTempC", safeDouble(session.avgBatteryTempC))
            put("peakBatteryTempC", safeDouble(session.peakBatteryTempC))
            put("avgSocTempC", safeDouble(session.avgSocTempC))
            put("peakSocTempC", safeDouble(session.peakSocTempC))
            put("avgGpuTempC", safeDouble(session.avgGpuTempC))
            put("peakGpuTempC", safeDouble(session.peakGpuTempC))
            put("peakSkinTempC", safeDouble(session.peakSkinTempC))
            put("avgCpuLoadPct", safeDouble(session.avgCpuLoadPct))
            put("avgGpuFreqMhz", safeDouble(session.avgGpuFreqMhz))
            put("peakGpuFreqMhz", session.peakGpuFreqMhz)
            put("avgGpuLoadPct", safeDouble(session.avgGpuLoadPct))
            put("peakGpuLoadPct", safeDouble(session.peakGpuLoadPct))
            put("avgProcRssMb", safeDouble(session.avgProcRssMb))
            put("peakProcRssMb", safeDouble(session.peakProcRssMb))
            put("minProcRssMb", safeDouble(session.minProcRssMb))
            put("rssDeltaMb", safeDouble(session.rssDeltaMb))
            put("avgProcThreads", safeDouble(session.avgProcThreads))
            put("minSysMemAvailMb", safeDouble(session.minSysMemAvailMb))
            put("hasSchedulerTelemetry", session.hasSchedulerTelemetry)
            put("schedulerMode", session.schedulerMode)
            put("avgSchedPerf", safeDouble(session.avgSchedPerf))
            put("avgSchedFrameUs", safeDouble(session.avgSchedFrameUs))
            put("avgSchedExecUs", safeDouble(session.avgSchedExecUs))
            put("avgSchedDelayUs", safeDouble(session.avgSchedDelayUs))
            put("avgSchedDqWaitUs", safeDouble(session.avgSchedDqWaitUs))
            put("schedDroppedTotal", session.schedDroppedTotal)
            put("schedRescuesTotal", session.schedRescuesTotal)
            put("schedPreRescuesTotal", session.schedPreRescuesTotal)
            put("schedBottleneckDist", session.schedBottleneckDist)
            put("envSnapshot", session.envSnapshot)

            val bucketArr = JSONArray()
            session.frameTimeBuckets.forEach { b ->
                bucketArr.put(JSONObject().apply {
                    put("label", b.label)
                    put("count", b.count)
                    put("ratioPct", safeDouble(b.ratioPct))
                })
            }
            put("frameTimeBuckets", bucketArr)

            val hitchArr = JSONArray()
            session.hitchEvents.forEach { h ->
                hitchArr.put(JSONObject().apply {
                    put("e", safeDouble(h.elapsedSec.toDouble()))
                    put("f", safeDouble(h.fps))
                    put("ft", safeDouble(h.frameTimeMs))
                    put("p", safeDouble(h.powerW))
                    put("st", safeDouble(h.socTempC))
                    put("th", h.cpuThrottled)
                    put("gf", h.gpuFreqMhz)
                    put("rss", safeDouble(h.procRssMb))
                    put("tt", h.topThread)
                })
            }
            put("hitchEvents", hitchArr)

            val threadSummaryArr = JSONArray()
            session.hotThreads.forEach { t ->
                threadSummaryArr.put(JSONObject().apply {
                    put("name", t.name)
                    put("sampleCount", t.sampleCount)
                    put("avgCpuPct", safeDouble(t.avgCpuPct))
                    put("peakCpuPct", safeDouble(t.peakCpuPct))
                    put("primaryCore", t.primaryCore)
                    put("clusterDist", t.clusterDist)
                    put("highLoadRatioPct", safeDouble(t.highLoadRatioPct))
                })
            }
            put("hotThreads", threadSummaryArr)

            val clusterArr = JSONArray()
            session.clusterSummaries.forEach { cs ->
                clusterArr.put(JSONObject().apply {
                    put("policyName", cs.policyName)
                    put("label", cs.label)
                    put("hardwareMaxMhz", cs.hardwareMaxMhz)
                    put("avgFreqMhz", safeDouble(cs.avgFreqMhz))
                    put("maxFreqMhz", cs.maxFreqMhz)
                    put("minFreqMhz", cs.minFreqMhz)
                    put("avgCapMhz", safeDouble(cs.avgCapMhz))
                    put("throttleRatioPct", safeDouble(cs.throttleRatioPct))
                    put("avgLoadPct", safeDouble(cs.avgLoadPct))
                })
            }
            put("clusterSummaries", clusterArr)

            val arr = JSONArray()
            session.samples.forEach { sample ->
                arr.put(JSONObject().apply {
                    put("e", safeDouble(sample.elapsedSec.toDouble()))
                    put("p", safeDouble(sample.powerW))
                    put("f", safeDouble(sample.fps))
                    put("c", safeDouble(sample.currentMa))
                    put("v", safeDouble(sample.voltageV))
                    put("bt", safeDouble(sample.batteryTempC))
                    put("st", safeDouble(sample.socTempC))
                    put("pkg", sample.foregroundPkg)
                    if (sample.jankFrames > 0) put("jk", sample.jankFrames)
                    if (sample.frameTimeMs > 0.0) put("ft", safeDouble(sample.frameTimeMs))
                    if (sample.gpuTempC > 0.0) put("gt", safeDouble(sample.gpuTempC))
                    if (sample.skinTempC > 0.0) put("skt", safeDouble(sample.skinTempC))
                    if (sample.cpuLoadPct > 0.0) put("cl", safeDouble(sample.cpuLoadPct))
                    if (sample.cpuFreqMhz.isNotEmpty()) {
                        put("cf", JSONArray().apply { sample.cpuFreqMhz.forEach { put(it) } })
                    }
                    if (sample.cpuCapMhz.isNotEmpty()) {
                        put("cc", JSONArray().apply { sample.cpuCapMhz.forEach { put(it) } })
                    }
                    if (sample.cpuClusterLoadPct.isNotEmpty()) {
                        put("ccl", JSONArray().apply { sample.cpuClusterLoadPct.forEach { put(safeDouble(it)) } })
                    }
                    if (sample.gpuFreqMhz > 0) put("gf", sample.gpuFreqMhz)
                    if (sample.gpuLoadPct > 0.0) put("gl", safeDouble(sample.gpuLoadPct))
                    if (sample.procRssMb > 0.0) put("rss", safeDouble(sample.procRssMb))
                    if (sample.procThreads > 0) put("thc", sample.procThreads)
                    if (sample.sysMemAvailMb > 0.0) put("sma", safeDouble(sample.sysMemAvailMb))
                    if (sample.topThreads.isNotEmpty()) {
                        val thArr = JSONArray()
                        sample.topThreads.forEach { t ->
                            thArr.put(JSONObject().apply {
                                put("i", t.tid)
                                put("n", t.name)
                                put("p", safeDouble(t.cpuPct))
                                put("c", t.cpuCore)
                            })
                        }
                        put("th", thArr)
                    }
                    if (sample.schedBottleneck.isNotEmpty() || sample.schedFrameUs > 0 || sample.schedPerf > 0) {
                        put("sp", sample.schedPerf)
                        put("sbn", sample.schedBottleneck)
                        put("scb", sample.schedCritBusyPct)
                        put("sfu", sample.schedFrameUs)
                        put("seu", sample.schedExecUs)
                        put("sdu", sample.schedDelayUs)
                        put("sdq", sample.schedDqWaitUs)
                        if (sample.schedDroppedDelta > 0) put("sdd", sample.schedDroppedDelta)
                        if (sample.schedRescuesDelta > 0) put("srd", sample.schedRescuesDelta)
                        if (sample.schedPreRescuesDelta > 0) put("spr", sample.schedPreRescuesDelta)
                    }
                })
            }
            put("samples", arr)
        }
        atomicWriteText(file, obj.toString())
    }

    fun loadSessions(): List<BenchmarkSession> {
        val files = sessionsDir.listFiles { f -> f.extension == "json" } ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching {
                val obj = JSONObject(file.readText())
                val arr = obj.optJSONArray("samples") ?: JSONArray()
                val samples = ArrayList<BenchmarkSample>(arr.length())
                for (i in 0 until arr.length()) {
                    val s = arr.getJSONObject(i)
                    samples.add(
                        BenchmarkSample(
                            elapsedSec = safeReadDouble(s, "e").toFloat(),
                            powerW = safeReadDouble(s, "p"),
                            fps = safeReadDouble(s, "f"),
                            currentMa = safeReadDouble(s, "c"),
                            voltageV = safeReadDouble(s, "v"),
                            batteryTempC = safeReadDouble(s, "bt"),
                            socTempC = safeReadDouble(s, "st"),
                            foregroundPkg = s.optString("pkg", ""),
                            jankFrames = s.optInt("jk", 0),
                            frameTimeMs = safeReadDouble(s, "ft"),
                            gpuTempC = safeReadDouble(s, "gt"),
                            skinTempC = safeReadDouble(s, "skt"),
                            cpuLoadPct = safeReadDouble(s, "cl"),
                            cpuFreqMhz = readIntList(s.optJSONArray("cf")),
                            cpuCapMhz = readIntList(s.optJSONArray("cc")),
                            cpuClusterLoadPct = readDoubleList(s.optJSONArray("ccl")),
                            gpuFreqMhz = s.optInt("gf", 0),
                            gpuLoadPct = safeReadDouble(s, "gl"),
                            procRssMb = safeReadDouble(s, "rss"),
                            procThreads = s.optInt("thc", 0),
                            sysMemAvailMb = safeReadDouble(s, "sma"),
                            topThreads = readHotThreads(s.optJSONArray("th")),
                            schedPerf = s.optInt("sp", 0),
                            schedBottleneck = s.optString("sbn", ""),
                            schedCritBusyPct = s.optInt("scb", 0),
                            schedFrameUs = s.optInt("sfu", 0),
                            schedExecUs = s.optInt("seu", 0),
                            schedDelayUs = s.optInt("sdu", 0),
                            schedDqWaitUs = s.optInt("sdq", 0),
                            schedDroppedDelta = s.optInt("sdd", 0),
                            schedRescuesDelta = s.optInt("srd", 0),
                            schedPreRescuesDelta = s.optInt("spr", 0)
                        )
                    )
                }

                val clusterArr = obj.optJSONArray("clusterSummaries") ?: JSONArray()
                val clusterSummaries = ArrayList<ClusterBenchmarkSummary>(clusterArr.length())
                for (i in 0 until clusterArr.length()) {
                    val c = clusterArr.getJSONObject(i)
                    clusterSummaries.add(
                        ClusterBenchmarkSummary(
                            policyName = c.optString("policyName", "policy$i"),
                            label = c.optString("label", "C$i"),
                            hardwareMaxMhz = c.optInt("hardwareMaxMhz", 0),
                            avgFreqMhz = safeReadDouble(c, "avgFreqMhz"),
                            maxFreqMhz = c.optInt("maxFreqMhz", 0),
                            minFreqMhz = c.optInt("minFreqMhz", 0),
                            avgCapMhz = safeReadDouble(c, "avgCapMhz"),
                            throttleRatioPct = safeReadDouble(c, "throttleRatioPct"),
                            avgLoadPct = safeReadDouble(c, "avgLoadPct")
                        )
                    )
                }

                val bucketArr = obj.optJSONArray("frameTimeBuckets") ?: JSONArray()
                val frameTimeBuckets = ArrayList<FrameTimeBucket>(bucketArr.length())
                for (i in 0 until bucketArr.length()) {
                    val b = bucketArr.getJSONObject(i)
                    frameTimeBuckets.add(
                        FrameTimeBucket(
                            label = b.optString("label", ""),
                            count = b.optInt("count", 0),
                            ratioPct = safeReadDouble(b, "ratioPct")
                        )
                    )
                }

                val hitchArr = obj.optJSONArray("hitchEvents") ?: JSONArray()
                val hitchEvents = ArrayList<FrameHitchEvent>(hitchArr.length())
                for (i in 0 until hitchArr.length()) {
                    val h = hitchArr.getJSONObject(i)
                    hitchEvents.add(
                        FrameHitchEvent(
                            elapsedSec = safeReadDouble(h, "e").toFloat(),
                            fps = safeReadDouble(h, "f"),
                            frameTimeMs = safeReadDouble(h, "ft"),
                            powerW = safeReadDouble(h, "p"),
                            socTempC = safeReadDouble(h, "st"),
                            cpuThrottled = h.optBoolean("th", false),
                            gpuFreqMhz = h.optInt("gf", 0),
                            procRssMb = safeReadDouble(h, "rss"),
                            topThread = h.optString("tt", "")
                        )
                    )
                }

                val hotThreadArr = obj.optJSONArray("hotThreads") ?: JSONArray()
                val hotThreads = ArrayList<ThreadBenchmarkSummary>(hotThreadArr.length())
                for (i in 0 until hotThreadArr.length()) {
                    val t = hotThreadArr.getJSONObject(i)
                    hotThreads.add(
                        ThreadBenchmarkSummary(
                            name = t.optString("name", ""),
                            sampleCount = t.optInt("sampleCount", 0),
                            avgCpuPct = safeReadDouble(t, "avgCpuPct"),
                            peakCpuPct = safeReadDouble(t, "peakCpuPct"),
                            primaryCore = t.optInt("primaryCore", 0),
                            clusterDist = t.optString("clusterDist", ""),
                            highLoadRatioPct = safeReadDouble(t, "highLoadRatioPct")
                        )
                    )
                }

                BenchmarkSession(
                    id = obj.getString("id"),
                    targetPkg = obj.optString("targetPkg", ""),
                    targetLabel = obj.optString("targetLabel", ""),
                    startedAtMs = obj.optLong("startedAtMs", 0L),
                    durationSec = obj.optLong("durationSec", 0L),
                    avgFps = safeReadDouble(obj, "avgFps"),
                    low1PctFps = safeReadDouble(obj, "low1PctFps"),
                    minFps = safeReadDouble(obj, "minFps"),
                    maxFps = safeReadDouble(obj, "maxFps"),
                    dropRatioPct = safeReadDouble(obj, "dropRatioPct"),
                    avgPowerW = safeReadDouble(obj, "avgPowerW"),
                    peakPowerW = safeReadDouble(obj, "peakPowerW"),
                    fpsPerWatt = safeReadDouble(obj, "fpsPerWatt"),
                    peakBatteryTempC = safeReadDouble(obj, "peakBatteryTempC"),
                    peakSocTempC = safeReadDouble(obj, "peakSocTempC"),
                    samples = samples,
                    sampleIntervalMs = obj.optLong("sampleIntervalMs", 1000L),
                    low5PctFps = safeReadDouble(obj, "low5PctFps"),
                    fpsStdDev = safeReadDouble(obj, "fpsStdDev"),
                    severeDropRatioPct = safeReadDouble(obj, "severeDropRatioPct"),
                    totalJankFrames = obj.optInt("totalJankFrames", 0),
                    avgFrameTimeMs = safeReadDouble(obj, "avgFrameTimeMs"),
                    p50FrameTimeMs = safeReadDouble(obj, "p50FrameTimeMs"),
                    p90FrameTimeMs = safeReadDouble(obj, "p90FrameTimeMs"),
                    p95FrameTimeMs = safeReadDouble(obj, "p95FrameTimeMs"),
                    p99FrameTimeMs = safeReadDouble(obj, "p99FrameTimeMs"),
                    maxFrameTimeMs = safeReadDouble(obj, "maxFrameTimeMs"),
                    frameTimeStdDevMs = safeReadDouble(obj, "frameTimeStdDevMs"),
                    frameTimeBuckets = frameTimeBuckets,
                    stutterCount = obj.optInt("stutterCount", 0),
                    severeStutterCount = obj.optInt("severeStutterCount", 0),
                    hitchEvents = hitchEvents,
                    powerStdDevW = safeReadDouble(obj, "powerStdDevW"),
                    totalEnergyMwh = safeReadDouble(obj, "totalEnergyMwh"),
                    totalChargeMah = safeReadDouble(obj, "totalChargeMah"),
                    avgBatteryTempC = safeReadDouble(obj, "avgBatteryTempC"),
                    avgSocTempC = safeReadDouble(obj, "avgSocTempC"),
                    avgGpuTempC = safeReadDouble(obj, "avgGpuTempC"),
                    peakGpuTempC = safeReadDouble(obj, "peakGpuTempC"),
                    peakSkinTempC = safeReadDouble(obj, "peakSkinTempC"),
                    avgCpuLoadPct = safeReadDouble(obj, "avgCpuLoadPct"),
                    clusterSummaries = clusterSummaries,
                    avgGpuFreqMhz = safeReadDouble(obj, "avgGpuFreqMhz"),
                    peakGpuFreqMhz = obj.optInt("peakGpuFreqMhz", 0),
                    avgGpuLoadPct = safeReadDouble(obj, "avgGpuLoadPct"),
                    peakGpuLoadPct = safeReadDouble(obj, "peakGpuLoadPct"),
                    avgProcRssMb = safeReadDouble(obj, "avgProcRssMb"),
                    peakProcRssMb = safeReadDouble(obj, "peakProcRssMb"),
                    minProcRssMb = safeReadDouble(obj, "minProcRssMb"),
                    rssDeltaMb = safeReadDouble(obj, "rssDeltaMb"),
                    avgProcThreads = safeReadDouble(obj, "avgProcThreads"),
                    minSysMemAvailMb = safeReadDouble(obj, "minSysMemAvailMb"),
                    hotThreads = hotThreads,
                    hasSchedulerTelemetry = obj.optBoolean("hasSchedulerTelemetry", false),
                    schedulerMode = obj.optString("schedulerMode", ""),
                    avgSchedPerf = safeReadDouble(obj, "avgSchedPerf"),
                    avgSchedFrameUs = safeReadDouble(obj, "avgSchedFrameUs"),
                    avgSchedExecUs = safeReadDouble(obj, "avgSchedExecUs"),
                    avgSchedDelayUs = safeReadDouble(obj, "avgSchedDelayUs"),
                    avgSchedDqWaitUs = safeReadDouble(obj, "avgSchedDqWaitUs"),
                    schedDroppedTotal = obj.optInt("schedDroppedTotal", 0),
                    schedRescuesTotal = obj.optInt("schedRescuesTotal", 0),
                    schedPreRescuesTotal = obj.optInt("schedPreRescuesTotal", 0),
                    schedBottleneckDist = obj.optString("schedBottleneckDist", ""),
                    envSnapshot = obj.optString("envSnapshot", "")
                )
            }.getOrNull()
        }.sortedByDescending { it.startedAtMs }
    }

    fun deleteSession(id: String) {
        runCatching { File(sessionsDir, "$id.json").delete() }
    }

    fun getBackupsDir(): File = backupsDir

    fun loadBackups(): List<BackupEntry> {
        if (!backupsManifestFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(backupsManifestFile.readText())
            val list = ArrayList<BackupEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val fileName = obj.getString("fileName")
                if (File(backupsDir, fileName).exists()) {
                    list.add(
                        BackupEntry(
                            id = obj.getString("id"),
                            partitionName = obj.getString("partitionName"),
                            fileName = fileName,
                            sizeBytes = obj.getLong("sizeBytes"),
                            sha256 = obj.getString("sha256"),
                            createdAtMs = obj.getLong("createdAtMs")
                        )
                    )
                }
            }
            list.sortedByDescending { it.createdAtMs }
        }.getOrDefault(emptyList())
    }

    fun saveBackups(entries: List<BackupEntry>) {
        runCatching {
            val arr = JSONArray()
            entries.forEach { e ->
                arr.put(JSONObject().apply {
                    put("id", e.id)
                    put("partitionName", e.partitionName)
                    put("fileName", e.fileName)
                    put("sizeBytes", e.sizeBytes)
                    put("sha256", e.sha256)
                    put("createdAtMs", e.createdAtMs)
                })
            }
            atomicWriteText(backupsManifestFile, arr.toString())
        }
    }

    fun sessionToCsv(session: BenchmarkSession): String {
        val sb = StringBuilder()
        val dtFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        sb.append("# target=").append(session.targetLabel).append(" (").append(session.targetPkg).append(")\n")
        sb.append("# started_at=").append(dtFmt.format(Date(session.startedAtMs)))
            .append(", duration_s=").append(session.durationSec)
            .append(", interval_ms=").append(session.sampleIntervalMs)
            .append(", samples=").append(session.samples.size)
            .append('\n')
        sb.append("# fps_stats: avg=").append(fmt(session.avgFps, 2))
            .append(", low_1pct=").append(fmt(session.low1PctFps, 2))
            .append(", low_5pct=").append(fmt(session.low5PctFps, 2))
            .append(", min=").append(fmt(session.minFps, 2))
            .append(", max=").append(fmt(session.maxFps, 2))
            .append(", std_dev=").append(fmt(session.fpsStdDev, 2))
            .append(", drop_pct=").append(fmt(session.dropRatioPct, 2))
            .append(", severe_drop_pct=").append(fmt(session.severeDropRatioPct, 2))
            .append(", jank_total=").append(session.totalJankFrames)
            .append('\n')
        sb.append("# power_stats: avg_w=").append(fmt(session.avgPowerW, 3))
            .append(", peak_w=").append(fmt(session.peakPowerW, 3))
            .append(", std_dev_w=").append(fmt(session.powerStdDevW, 3))
            .append(", total_mah=").append(fmt(session.effectiveChargeMah, 2))
            .append(", total_mwh=").append(fmt(session.totalEnergyMwh, 2))
            .append(", fps_per_watt=").append(fmt(session.fpsPerWatt, 2))
            .append('\n')
        sb.append("# thermal_stats: batt_avg=").append(fmt(session.avgBatteryTempC, 1))
            .append(", batt_peak=").append(fmt(session.peakBatteryTempC, 1))
            .append(", soc_avg=").append(fmt(session.avgSocTempC, 1))
            .append(", soc_peak=").append(fmt(session.peakSocTempC, 1))
            .append(", gpu_avg=").append(fmt(session.avgGpuTempC, 1))
            .append(", gpu_peak=").append(fmt(session.peakGpuTempC, 1))
            .append(", skin_peak=").append(fmt(session.peakSkinTempC, 1))
            .append('\n')
        session.clusterSummaries.forEach { cs ->
            sb.append("# cpu_cluster_").append(cs.label)
                .append(": avg_mhz=").append(fmt(cs.avgFreqMhz, 0))
                .append(", max_mhz=").append(cs.maxFreqMhz)
                .append(", hw_max_mhz=").append(cs.hardwareMaxMhz)
                .append(", avg_cap_mhz=").append(fmt(cs.avgCapMhz, 0))
                .append(", throttle_pct=").append(fmt(cs.throttleRatioPct, 1))
                .append(", avg_load_pct=").append(fmt(cs.avgLoadPct, 1))
                .append('\n')
        }
        sb.append("# gpu_stats: avg_mhz=").append(fmt(session.avgGpuFreqMhz, 0))
            .append(", peak_mhz=").append(session.peakGpuFreqMhz)
            .append(", avg_load_pct=").append(fmt(session.avgGpuLoadPct, 1))
            .append(", peak_load_pct=").append(fmt(session.peakGpuLoadPct, 1))
            .append('\n')
        if (session.avgFrameTimeMs > 0.0) {
            sb.append("# frametime_stats: avg_ms=").append(fmt(session.avgFrameTimeMs, 2))
                .append(", p50_ms=").append(fmt(session.p50FrameTimeMs, 2))
                .append(", p90_ms=").append(fmt(session.p90FrameTimeMs, 2))
                .append(", p95_ms=").append(fmt(session.p95FrameTimeMs, 2))
                .append(", p99_ms=").append(fmt(session.p99FrameTimeMs, 2))
                .append(", max_ms=").append(fmt(session.maxFrameTimeMs, 2))
                .append(", std_dev_ms=").append(fmt(session.frameTimeStdDevMs, 2))
                .append(", stutter_cnt=").append(session.stutterCount)
                .append(", severe_stutter_cnt=").append(session.severeStutterCount)
                .append('\n')
        }
        if (session.frameTimeBuckets.isNotEmpty()) {
            sb.append("# frametime_dist: ")
                .append(
                    session.frameTimeBuckets.joinToString(" | ") { b ->
                        "${b.label}=${b.count}(${fmt(b.ratioPct, 1)}%)"
                    }
                )
                .append('\n')
        }
        if (session.peakProcRssMb > 0.0 || session.minSysMemAvailMb > 0.0) {
            sb.append("# memory_stats: avg_rss_mb=").append(fmt(session.avgProcRssMb, 1))
                .append(", peak_rss_mb=").append(fmt(session.peakProcRssMb, 1))
                .append(", min_rss_mb=").append(fmt(session.minProcRssMb, 1))
                .append(", rss_delta_mb=").append(fmt(session.rssDeltaMb, 1))
                .append(", avg_threads=").append(fmt(session.avgProcThreads, 1))
                .append(", min_sys_avail_mb=").append(fmt(session.minSysMemAvailMb, 0))
                .append('\n')
        }
        session.hotThreads.forEachIndexed { idx, t ->
            sb.append("# hot_thread_").append(idx + 1).append(": name=").append(t.name)
                .append(", avg_cpu_pct=").append(fmt(t.avgCpuPct, 1))
                .append(", peak_cpu_pct=").append(fmt(t.peakCpuPct, 1))
                .append(", high_load_pct=").append(fmt(t.highLoadRatioPct, 1))
                .append(", primary_core=C").append(t.primaryCore)
                .append(", clusters=").append(t.clusterDist)
                .append('\n')
        }
        session.hitchEvents.forEachIndexed { idx, h ->
            sb.append("# hitch_").append(idx + 1).append(": t=").append(fmt(h.elapsedSec.toDouble(), 1))
                .append("s, fps=").append(fmt(h.fps, 1))
                .append(", ft_ms=").append(fmt(h.frameTimeMs, 1))
                .append(", soc_c=").append(fmt(h.socTempC, 1))
                .append(", throttled=").append(h.cpuThrottled)
                .append(", gpu_mhz=").append(h.gpuFreqMhz)
                .append(", rss_mb=").append(fmt(h.procRssMb, 0))
                .append(", top_thread=").append(h.topThread)
                .append('\n')
        }
        if (session.hasSchedulerTelemetry) {
            sb.append("# scheduler: mode=").append(session.schedulerMode)
                .append(", avg_perf=").append(fmt(session.avgSchedPerf, 0))
                .append(", avg_frame_us=").append(fmt(session.avgSchedFrameUs, 0))
                .append(", avg_exec_us=").append(fmt(session.avgSchedExecUs, 0))
                .append(", avg_delay_us=").append(fmt(session.avgSchedDelayUs, 0))
                .append(", avg_dq_wait_us=").append(fmt(session.avgSchedDqWaitUs, 0))
                .append(", dropped=").append(session.schedDroppedTotal)
                .append(", pre_rescues=").append(session.schedPreRescuesTotal)
                .append(", rescues=").append(session.schedRescuesTotal)
                .append(", bottleneck_dist=").append(session.schedBottleneckDist)
                .append('\n')
        }
        if (session.envSnapshot.isNotEmpty()) {
            sb.append("# env: ").append(session.envSnapshot).append('\n')
        }

        val clusterCount = maxOf(
            session.clusterSummaries.size,
            session.samples.maxOfOrNull { it.cpuFreqMhz.size } ?: 0
        )

        sb.append("elapsed_s,package,fps,jank_frames,power_w,current_ma,voltage_v,batt_temp_c,soc_temp_c,gpu_temp_c,skin_temp_c,cpu_load_pct")
        for (i in 0 until clusterCount) {
            sb.append(",cpu").append(i).append("_mhz")
                .append(",cpu").append(i).append("_cap_mhz")
                .append(",cpu").append(i).append("_load_pct")
        }
        sb.append(",gpu_mhz,gpu_load_pct,frame_time_ms,proc_rss_mb,proc_threads,sys_avail_mb,top_threads")
        if (session.hasSchedulerTelemetry) {
            sb.append(",sched_perf,sched_bn,sched_crit_busy_pct,sched_frame_us,sched_exec_us,sched_delay_us,sched_dq_wait_us,sched_dropped,sched_rescues,sched_pre_rescues")
        }
        sb.append('\n')

        session.samples.forEach { s ->
            sb.append(fmt(s.elapsedSec.toDouble(), 1)).append(',')
                .append(s.foregroundPkg.replace(',', '_')).append(',')
                .append(fmt(s.fps, 2)).append(',')
                .append(s.jankFrames).append(',')
                .append(fmt(s.powerW, 3)).append(',')
                .append(fmt(s.currentMa, 1)).append(',')
                .append(fmt(s.voltageV, 3)).append(',')
                .append(fmt(s.batteryTempC, 1)).append(',')
                .append(fmt(s.socTempC, 1)).append(',')
                .append(fmt(s.gpuTempC, 1)).append(',')
                .append(fmt(s.skinTempC, 1)).append(',')
                .append(fmt(s.cpuLoadPct, 1))
            for (i in 0 until clusterCount) {
                sb.append(',').append(s.cpuFreqMhz.getOrElse(i) { 0 })
                    .append(',').append(s.cpuCapMhz.getOrElse(i) { 0 })
                    .append(',').append(fmt(s.cpuClusterLoadPct.getOrElse(i) { 0.0 }, 1))
            }
            val topThreadStr = s.topThreads.joinToString(";") { t ->
                "${t.name.replace(',', '_')}@C${t.cpuCore}:${fmt(t.cpuPct, 1)}%"
            }
            sb.append(',').append(s.gpuFreqMhz)
                .append(',').append(fmt(s.gpuLoadPct, 1))
                .append(',').append(fmt(s.frameTimeMs, 2))
                .append(',').append(fmt(s.procRssMb, 1))
                .append(',').append(s.procThreads)
                .append(',').append(fmt(s.sysMemAvailMb, 0))
                .append(',').append(topThreadStr)
            if (session.hasSchedulerTelemetry) {
                sb.append(',').append(s.schedPerf)
                    .append(',').append(s.schedBottleneck.replace(',', '_'))
                    .append(',').append(s.schedCritBusyPct)
                    .append(',').append(s.schedFrameUs)
                    .append(',').append(s.schedExecUs)
                    .append(',').append(s.schedDelayUs)
                    .append(',').append(s.schedDqWaitUs)
                    .append(',').append(s.schedDroppedDelta)
                    .append(',').append(s.schedRescuesDelta)
                    .append(',').append(s.schedPreRescuesDelta)
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    fun sessionToTuningSummary(session: BenchmarkSession): String {
        val dtFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val sb = StringBuilder()
        sb.append("Pulse 游戏调参记录摘要\n")
        sb.append("目标: ").append(session.targetLabel).append(" (").append(session.targetPkg).append(")\n")
        sb.append("时间: ").append(dtFmt.format(Date(session.startedAtMs)))
            .append(" · 时长 ").append(session.durationSec).append("s")
            .append(" · 采样 ").append(session.sampleIntervalMs).append("ms")
            .append(" · ").append(session.samples.size).append(" 样本\n")
        sb.append(
            String.format(
                Locale.US,
                "帧率: 均 %.1f FPS · 1%%Low %.1f · 5%%Low %.1f · 范围 %.1f~%.1f · σ %.2f · 掉帧 %.1f%% · 严重 %.1f%% · Jank %d\n",
                session.avgFps,
                session.low1PctFps,
                session.low5PctFps,
                session.minFps,
                session.maxFps,
                session.fpsStdDev,
                session.dropRatioPct,
                session.severeDropRatioPct,
                session.totalJankFrames
            )
        )
        sb.append(
            String.format(
                Locale.US,
                "功耗: 均 %.2f W · 峰 %.2f W · σ %.2f W · 耗电 %s · 能效 %.1f FPS/W\n",
                session.avgPowerW,
                session.peakPowerW,
                session.powerStdDevW,
                formatMah(session.effectiveChargeMah),
                session.fpsPerWatt
            )
        )
        sb.append(
            String.format(
                Locale.US,
                "温度: 电池 均%.1f/峰%.1f°C · SoC 均%.1f/峰%.1f°C · GPU 均%.1f/峰%.1f°C · 壳温峰 %.1f°C\n",
                session.avgBatteryTempC,
                session.peakBatteryTempC,
                session.avgSocTempC,
                session.peakSocTempC,
                session.avgGpuTempC,
                session.peakGpuTempC,
                session.peakSkinTempC
            )
        )
        if (session.clusterSummaries.isNotEmpty()) {
            sb.append(String.format(Locale.US, "CPU 整机均载: %.1f%%\n", session.avgCpuLoadPct))
            session.clusterSummaries.forEach { cs ->
                sb.append(
                    String.format(
                        Locale.US,
                        "  %s: 均 %.0f MHz · 峰 %d/%d MHz · 均上限 %.0f MHz (限频 %.1f%%) · 均载 %.1f%%\n",
                        cs.label,
                        cs.avgFreqMhz,
                        cs.maxFreqMhz,
                        cs.hardwareMaxMhz,
                        cs.avgCapMhz,
                        cs.throttleRatioPct,
                        cs.avgLoadPct
                    )
                )
            }
        }
        if (session.avgGpuFreqMhz > 0.0 || session.peakGpuFreqMhz > 0) {
            sb.append(
                String.format(
                    Locale.US,
                    "GPU: 均 %.0f MHz · 峰 %d MHz · 均载 %.1f%% · 峰载 %.1f%%\n",
                    session.avgGpuFreqMhz,
                    session.peakGpuFreqMhz,
                    session.avgGpuLoadPct,
                    session.peakGpuLoadPct
                )
            )
        }
        if (session.avgFrameTimeMs > 0.0) {
            sb.append(
                String.format(
                    Locale.US,
                    "帧时间: 均 %.1fms · P50 %.1f · P90 %.1f · P95 %.1f · P99 %.1f · 峰 %.1fms · σ %.2f · 毛刺 %d (严重 %d)\n",
                    session.avgFrameTimeMs,
                    session.p50FrameTimeMs,
                    session.p90FrameTimeMs,
                    session.p95FrameTimeMs,
                    session.p99FrameTimeMs,
                    session.maxFrameTimeMs,
                    session.frameTimeStdDevMs,
                    session.stutterCount,
                    session.severeStutterCount
                )
            )
        }
        if (session.peakProcRssMb > 0.0) {
            sb.append(
                String.format(
                    Locale.US,
                    "内存: RSS 均%.0f/峰%.0f MB (变化 %+.0f MB) · 均线程 %.0f · 系统最低可用 %.0f MB\n",
                    session.avgProcRssMb,
                    session.peakProcRssMb,
                    session.rssDeltaMb,
                    session.avgProcThreads,
                    session.minSysMemAvailMb
                )
            )
        }
        if (session.hotThreads.isNotEmpty()) {
            sb.append("热点线程 Top 5:\n")
            session.hotThreads.take(5).forEach { t ->
                sb.append(
                    String.format(
                        Locale.US,
                        "  %s: 均 %.1f%% · 峰 %.1f%% · ≥80%%占比 %.0f%% · 主核 C%d (%s)\n",
                        t.name,
                        t.avgCpuPct,
                        t.peakCpuPct,
                        t.highLoadRatioPct,
                        t.primaryCore,
                        t.clusterDist
                    )
                )
            }
        }
        if (session.hitchEvents.isNotEmpty()) {
            sb.append("毛刺时间对齐 (Top 5):\n")
            session.hitchEvents.sortedByDescending { it.frameTimeMs }.take(5).sortedBy { it.elapsedSec }.forEach { h ->
                val thStr = if (h.cpuThrottled) "限频" else "未限频"
                val threadPart = if (h.topThread.isNotEmpty()) " · ${h.topThread}" else ""
                sb.append(
                    String.format(
                        Locale.US,
                        "  %.0fs: %.1f FPS (%.1fms) · SoC %.1f°C · %s · GPU %dM · RSS %.0fM%s\n",
                        h.elapsedSec,
                        h.fps,
                        h.frameTimeMs,
                        h.socTempC,
                        thStr,
                        h.gpuFreqMhz,
                        h.procRssMb,
                        threadPart
                    )
                )
            }
        }
        if (session.hasSchedulerTelemetry) {
            sb.append(
                String.format(
                    Locale.US,
                    "调度 (%s): 均Perf %.0f · frame %.0f / exec %.0f / delay %.0f / dq %.0f us · 丢帧 %d · 预救 %d · 救帧 %d\n",
                    session.schedulerMode.ifBlank { "default" },
                    session.avgSchedPerf,
                    session.avgSchedFrameUs,
                    session.avgSchedExecUs,
                    session.avgSchedDelayUs,
                    session.avgSchedDqWaitUs,
                    session.schedDroppedTotal,
                    session.schedPreRescuesTotal,
                    session.schedRescuesTotal
                )
            )
            if (session.schedBottleneckDist.isNotEmpty()) {
                sb.append("瓶颈分布: ").append(session.schedBottleneckDist).append('\n')
            }
        }
        if (session.envSnapshot.isNotEmpty()) {
            sb.append("环境参数: ").append(session.envSnapshot).append('\n')
        }
        return sb.toString().trimEnd()
    }

    fun dailyHistoryToCsv(record: DailyHistoryRecord): String {
        val dtFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val s = record.summary
        val sb = StringBuilder()
        sb.append("# cycle_start=").append(dtFmt.format(Date(record.startedAtMs)))
            .append(", cycle_end=").append(dtFmt.format(Date(record.endedAtMs)))
            .append(", reason=").append(record.triggerReason)
            .append('\n')
        sb.append("# battery=").append(record.startBatteryPercent).append("%->")
            .append(record.endBatteryPercent).append("%")
            .append(", total_mah=").append(fmt(s.totalChargeMah, 2))
            .append(", total_mwh=").append(fmt(s.totalEnergyMwh, 2))
            .append(", screen_on_avg_w=").append(fmt(s.screenOnAvgPowerW, 3))
            .append(", screen_on_s=").append(fmt(s.screenOnSeconds, 1))
            .append(", screen_on_mah=").append(fmt(s.effectiveScreenOnMah, 2))
            .append(", screen_on_mwh=").append(fmt(s.screenOnEnergyMwh, 2))
            .append(", screen_off_avg_ma=").append(fmt(s.screenOffAvgCurrentMa, 1))
            .append(", screen_off_s=").append(fmt(s.screenOffSeconds, 1))
            .append(", screen_off_mah=").append(fmt(s.effectiveScreenOffMah, 2))
            .append(", screen_off_mwh=").append(fmt(s.screenOffEnergyMwh, 2))
            .append(", max_batt_temp_c=").append(fmt(s.maxBatteryTempC, 1))
            .append('\n')
        sb.append(appStatsToCsv(record.appStats))
        return sb.toString()
    }

    fun appStatsToCsv(stats: List<AppPowerStat>): String {
        val sb = StringBuilder()
        sb.append("package,label,avg_power_w,peak_power_w,charge_mah,energy_mwh,active_sec,avg_fps\n")
        stats.forEach { s ->
            sb.append(s.packageName.replace(',', '_')).append(',')
                .append(s.label.replace(',', ' ')).append(',')
                .append(fmt(s.avgPowerW, 3)).append(',')
                .append(fmt(s.peakPowerW, 3)).append(',')
                .append(fmt(s.effectiveChargeMah, 2)).append(',')
                .append(fmt(s.energyMwh, 2)).append(',')
                .append(fmt(s.totalSeconds, 1)).append(',')
                .append(fmt(s.avgFps, 1)).append('\n')
        }
        return sb.toString()
    }

    private fun readHotThreads(arr: JSONArray?): List<HotThreadSample> {
        if (arr == null || arr.length() == 0) return emptyList()
        val list = ArrayList<HotThreadSample>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list.add(
                HotThreadSample(
                    tid = o.optInt("i", 0),
                    name = o.optString("n", ""),
                    cpuPct = safeReadDouble(o, "p"),
                    cpuCore = o.optInt("c", 0)
                )
            )
        }
        return list
    }

    private fun readIntList(arr: JSONArray?): List<Int> {
        if (arr == null || arr.length() == 0) return emptyList()
        val list = ArrayList<Int>(arr.length())
        for (i in 0 until arr.length()) {
            list.add(arr.optInt(i, 0))
        }
        return list
    }

    private fun readDoubleList(arr: JSONArray?): List<Double> {
        if (arr == null || arr.length() == 0) return emptyList()
        val list = ArrayList<Double>(arr.length())
        for (i in 0 until arr.length()) {
            val v = arr.optDouble(i, 0.0)
            list.add(if (v.isFinite()) v else 0.0)
        }
        return list
    }

    private fun safeDouble(v: Double): Double = if (v.isFinite()) v else 0.0

    private fun safeReadDouble(obj: JSONObject, key: String): Double {
        val v = obj.optDouble(key, 0.0)
        return if (v.isFinite()) v else 0.0
    }

    private fun atomicWriteText(target: File, content: String) {
        val parent = target.parentFile ?: filesDir
        parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }

    private fun fmt(v: Double, decimals: Int): String =
        String.format(Locale.US, "%.${decimals}f", v)
}
