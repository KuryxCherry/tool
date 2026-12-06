package io.kuryx.pulse.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

class TelemetryStore(context: Context) {

    private val prefs = context.getSharedPreferences("pulse_prefs", Context.MODE_PRIVATE)
    private val filesDir = context.filesDir.apply { mkdirs() }
    private val sessionsDir = File(filesDir, "sessions").apply { mkdirs() }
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

                val overlay = OverlayConfig(
                    enabled = ovObj?.optBoolean("enabled", false) ?: false,
                    compactMode = ovObj?.optBoolean("compactMode", true) ?: true,
                    locked = ovObj?.optBoolean("locked", false) ?: false,
                    alpha = (ovObj?.optDouble("alpha", 0.88) ?: 0.88).toFloat().coerceIn(0.35f, 1.0f),
                    textScale = (ovObj?.optDouble("textScale", 1.0) ?: 1.0).toFloat().coerceIn(0.8f, 1.4f),
                    posX = ovObj?.optInt("posX", 48) ?: 48,
                    posY = ovObj?.optInt("posY", 180) ?: 180
                )

                MonitorConfig(
                    dailyEnabled = obj.optBoolean("dailyEnabled", false),
                    dailyIntervalMs = obj.optLong("dailyIntervalMs", 3000L).coerceIn(3000L, 10000L),
                    startDailyOnBoot = obj.optBoolean("startDailyOnBoot", false),
                    showPowerInNotification = obj.optBoolean("showPowerInNotification", false),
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
            dailyIntervalMs = 3000L,
            startDailyOnBoot = false,
            showPowerInNotification = false,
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
                put("compactMode", config.overlayConfig.compactMode)
                put("locked", config.overlayConfig.locked)
                put("alpha", config.overlayConfig.alpha.coerceIn(0.35f, 1.0f).toDouble())
                put("textScale", config.overlayConfig.textScale.coerceIn(0.8f, 1.4f).toDouble())
                put("posX", config.overlayConfig.posX)
                put("posY", config.overlayConfig.posY)
            }
            val root = JSONObject().apply {
                put("dailyEnabled", config.dailyEnabled)
                put("dailyIntervalMs", config.dailyIntervalMs.coerceIn(3000L, 10000L))
                put("startDailyOnBoot", config.startDailyOnBoot)
                put("showPowerInNotification", config.showPowerInNotification)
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
        return OverlayConfig(
            enabled = false,
            compactMode = prefs.getBoolean("ov_compact", true),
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
            val obj = JSONObject(dailySummaryFile.readText())
            val ptsArr = obj.optJSONArray("recentPowerPoints") ?: JSONArray()
            val points = ArrayList<Double>(ptsArr.length())
            for (i in 0 until ptsArr.length()) {
                points.add(ptsArr.optDouble(i, 0.0))
            }
            DailyPowerSummary(
                trackingSinceMs = obj.optLong("trackingSinceMs", 0L),
                lastUnplugMs = obj.optLong("lastUnplugMs", 0L),
                lastUnplugPercent = obj.optInt("lastUnplugPercent", 0),
                screenOnSeconds = obj.optDouble("screenOnSeconds", 0.0),
                screenOnEnergyMwh = obj.optDouble("screenOnEnergyMwh", 0.0),
                screenOnSampleCount = obj.optInt("screenOnSampleCount", 0),
                screenOnPeakPowerW = obj.optDouble("screenOnPeakPowerW", 0.0),
                screenOffSeconds = obj.optDouble("screenOffSeconds", 0.0),
                screenOffEnergyMwh = obj.optDouble("screenOffEnergyMwh", 0.0),
                screenOffMah = obj.optDouble("screenOffMah", 0.0),
                maxBatteryTempC = obj.optDouble("maxBatteryTempC", 0.0),
                recentPowerPoints = points.takeLast(90)
            )
        }.getOrDefault(DailyPowerSummary())
    }

    fun saveDailySummary(summary: DailyPowerSummary) {
        runCatching {
            val ptsArr = JSONArray()
            summary.recentPowerPoints.takeLast(90).forEach { ptsArr.put(it) }
            val obj = JSONObject().apply {
                put("trackingSinceMs", summary.trackingSinceMs)
                put("lastUnplugMs", summary.lastUnplugMs)
                put("lastUnplugPercent", summary.lastUnplugPercent)
                put("screenOnSeconds", summary.screenOnSeconds)
                put("screenOnEnergyMwh", summary.screenOnEnergyMwh)
                put("screenOnSampleCount", summary.screenOnSampleCount)
                put("screenOnPeakPowerW", summary.screenOnPeakPowerW)
                put("screenOffSeconds", summary.screenOffSeconds)
                put("screenOffEnergyMwh", summary.screenOffEnergyMwh)
                put("screenOffMah", summary.screenOffMah)
                put("maxBatteryTempC", summary.maxBatteryTempC)
                put("recentPowerPoints", ptsArr)
            }
            atomicWriteText(dailySummaryFile, obj.toString())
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
            val map = LinkedHashMap<String, AppPowerStat>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val pkg = obj.getString("packageName")
                map[pkg] = AppPowerStat(
                    packageName = pkg,
                    label = obj.optString("label", pkg),
                    totalSeconds = obj.optDouble("totalSeconds", 0.0),
                    sampleCount = obj.optInt("sampleCount", 0),
                    avgPowerW = obj.optDouble("avgPowerW", 0.0),
                    peakPowerW = obj.optDouble("peakPowerW", 0.0),
                    energyMwh = obj.optDouble("energyMwh", 0.0),
                    avgFps = obj.optDouble("avgFps", 0.0),
                    lastSeenMs = obj.optLong("lastSeenMs", 0L)
                )
            }
            map
        }.getOrDefault(emptyMap())
    }

    fun saveAppStats(stats: Map<String, AppPowerStat>) {
        runCatching {
            val arr = JSONArray()
            stats.values.forEach { s ->
                arr.put(JSONObject().apply {
                    put("packageName", s.packageName)
                    put("label", s.label)
                    put("totalSeconds", s.totalSeconds)
                    put("sampleCount", s.sampleCount)
                    put("avgPowerW", s.avgPowerW)
                    put("peakPowerW", s.peakPowerW)
                    put("energyMwh", s.energyMwh)
                    put("avgFps", s.avgFps)
                    put("lastSeenMs", s.lastSeenMs)
                })
            }
            atomicWriteText(appStatsFile, arr.toString())
        }
    }

    fun clearAppStats() {
        runCatching {
            appStatsFile.delete()
            File(filesDir, "${appStatsFile.name}.tmp").delete()
        }
    }

    fun saveSession(session: BenchmarkSession) {
        val file = File(sessionsDir, "${session.id}.json")
        val obj = JSONObject().apply {
            put("id", session.id)
            put("targetPkg", session.targetPkg)
            put("targetLabel", session.targetLabel)
            put("startedAtMs", session.startedAtMs)
            put("durationSec", session.durationSec)
            put("avgFps", session.avgFps)
            put("low1PctFps", session.low1PctFps)
            put("minFps", session.minFps)
            put("maxFps", session.maxFps)
            put("dropRatioPct", session.dropRatioPct)
            put("avgPowerW", session.avgPowerW)
            put("peakPowerW", session.peakPowerW)
            put("fpsPerWatt", session.fpsPerWatt)
            put("peakBatteryTempC", session.peakBatteryTempC)
            put("peakSocTempC", session.peakSocTempC)
            val arr = JSONArray()
            session.samples.forEach { sample ->
                arr.put(JSONObject().apply {
                    put("e", sample.elapsedSec.toDouble())
                    put("p", sample.powerW)
                    put("f", sample.fps)
                    put("c", sample.currentMa)
                    put("v", sample.voltageV)
                    put("bt", sample.batteryTempC)
                    put("st", sample.socTempC)
                    put("pkg", sample.foregroundPkg)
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
                            elapsedSec = s.optDouble("e", 0.0).toFloat(),
                            powerW = s.optDouble("p", 0.0),
                            fps = s.optDouble("f", 0.0),
                            currentMa = s.optDouble("c", 0.0),
                            voltageV = s.optDouble("v", 0.0),
                            batteryTempC = s.optDouble("bt", 0.0),
                            socTempC = s.optDouble("st", 0.0),
                            foregroundPkg = s.optString("pkg", "")
                        )
                    )
                }
                BenchmarkSession(
                    id = obj.getString("id"),
                    targetPkg = obj.optString("targetPkg", ""),
                    targetLabel = obj.optString("targetLabel", ""),
                    startedAtMs = obj.optLong("startedAtMs", 0L),
                    durationSec = obj.optLong("durationSec", 0L),
                    avgFps = obj.optDouble("avgFps", 0.0),
                    low1PctFps = obj.optDouble("low1PctFps", 0.0),
                    minFps = obj.optDouble("minFps", 0.0),
                    maxFps = obj.optDouble("maxFps", 0.0),
                    dropRatioPct = obj.optDouble("dropRatioPct", 0.0),
                    avgPowerW = obj.optDouble("avgPowerW", 0.0),
                    peakPowerW = obj.optDouble("peakPowerW", 0.0),
                    fpsPerWatt = obj.optDouble("fpsPerWatt", 0.0),
                    peakBatteryTempC = obj.optDouble("peakBatteryTempC", 0.0),
                    peakSocTempC = obj.optDouble("peakSocTempC", 0.0),
                    samples = samples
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
        sb.append("# target=").append(session.targetLabel).append(" (").append(session.targetPkg).append(")\n")
        sb.append("# duration_s=").append(session.durationSec)
            .append(", avg_fps=").append(fmt(session.avgFps, 2))
            .append(", low_1pct_fps=").append(fmt(session.low1PctFps, 2))
            .append(", avg_power_w=").append(fmt(session.avgPowerW, 3))
            .append(", fps_per_watt=").append(fmt(session.fpsPerWatt, 2))
            .append('\n')
        sb.append("elapsed_s,package,fps,power_w,current_ma,voltage_v,batt_temp_c,soc_temp_c\n")
        session.samples.forEach { s ->
            sb.append(fmt(s.elapsedSec.toDouble(), 1)).append(',')
                .append(s.foregroundPkg.replace(',', '_')).append(',')
                .append(fmt(s.fps, 2)).append(',')
                .append(fmt(s.powerW, 3)).append(',')
                .append(fmt(s.currentMa, 1)).append(',')
                .append(fmt(s.voltageV, 3)).append(',')
                .append(fmt(s.batteryTempC, 1)).append(',')
                .append(fmt(s.socTempC, 1)).append('\n')
        }
        return sb.toString()
    }

    fun appStatsToCsv(stats: List<AppPowerStat>): String {
        val sb = StringBuilder()
        sb.append("package,label,avg_power_w,peak_power_w,energy_mwh,active_sec,avg_fps\n")
        stats.forEach { s ->
            sb.append(s.packageName.replace(',', '_')).append(',')
                .append(s.label.replace(',', ' ')).append(',')
                .append(fmt(s.avgPowerW, 3)).append(',')
                .append(fmt(s.peakPowerW, 3)).append(',')
                .append(fmt(s.energyMwh, 2)).append(',')
                .append(fmt(s.totalSeconds, 1)).append(',')
                .append(fmt(s.avgFps, 1)).append('\n')
        }
        return sb.toString()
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
