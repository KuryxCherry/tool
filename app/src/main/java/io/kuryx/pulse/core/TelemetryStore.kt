package io.kuryx.pulse.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

class TelemetryStore(context: Context) {

    private val prefs = context.getSharedPreferences("pulse_prefs", Context.MODE_PRIVATE)
    private val sessionsDir = File(context.filesDir, "sessions").apply { mkdirs() }
    private val backupsDir = File(context.filesDir, "backups").apply { mkdirs() }
    private val appStatsFile = File(context.filesDir, "app_power_stats.json")
    private val backupsManifestFile = File(backupsDir, "manifest.json")

    fun loadCalibration(): CalibrationConfig {
        val modeName = prefs.getString("cal_unit", CurrentUnitMode.AUTO.name) ?: CurrentUnitMode.AUTO.name
        val mode = runCatching { CurrentUnitMode.valueOf(modeName) }.getOrDefault(CurrentUnitMode.AUTO)
        return CalibrationConfig(
            currentUnitMode = mode,
            cellMultiplier = prefs.getInt("cal_cells", 1).coerceIn(1, 2),
            invertCurrentSign = prefs.getBoolean("cal_invert", false),
            sampleIntervalMs = prefs.getLong("cal_interval", 1000L).coerceIn(500L, 5000L)
        )
    }

    fun saveCalibration(config: CalibrationConfig) {
        prefs.edit()
            .putString("cal_unit", config.currentUnitMode.name)
            .putInt("cal_cells", config.cellMultiplier.coerceIn(1, 2))
            .putBoolean("cal_invert", config.invertCurrentSign)
            .putLong("cal_interval", config.sampleIntervalMs.coerceIn(500L, 5000L))
            .apply()
    }

    fun loadOverlayConfig(): OverlayConfig {
        return OverlayConfig(
            enabled = prefs.getBoolean("ov_enabled", true),
            compactMode = prefs.getBoolean("ov_compact", true),
            locked = prefs.getBoolean("ov_locked", false),
            alpha = prefs.getFloat("ov_alpha", 0.88f).coerceIn(0.35f, 1.0f),
            textScale = prefs.getFloat("ov_scale", 1.0f).coerceIn(0.8f, 1.4f),
            posX = prefs.getInt("ov_x", 48),
            posY = prefs.getInt("ov_y", 180)
        )
    }

    fun saveOverlayConfig(config: OverlayConfig) {
        prefs.edit()
            .putBoolean("ov_enabled", config.enabled)
            .putBoolean("ov_compact", config.compactMode)
            .putBoolean("ov_locked", config.locked)
            .putFloat("ov_alpha", config.alpha)
            .putFloat("ov_scale", config.textScale)
            .putInt("ov_x", config.posX)
            .putInt("ov_y", config.posY)
            .apply()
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
            appStatsFile.writeText(arr.toString())
        }
    }

    fun clearAppStats() {
        runCatching { appStatsFile.delete() }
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
        file.writeText(obj.toString())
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
            backupsManifestFile.writeText(arr.toString())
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

    private fun fmt(v: Double, decimals: Int): String =
        String.format(Locale.US, "%.${decimals}f", v)
}
