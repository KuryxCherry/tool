package io.kuryx.pulse.service

import android.os.Bundle
import io.kuryx.pulse.core.ActiveRecordingState
import io.kuryx.pulse.core.DailyPowerSummary
import io.kuryx.pulse.core.FpsSourceType
import io.kuryx.pulse.core.TelemetrySample

object MonitorIpc {
    const val MSG_REGISTER_CLIENT = 1
    const val MSG_UNREGISTER_CLIENT = 2
    const val MSG_REQUEST_FLUSH = 3

    const val MSG_SNAPSHOT = 10
    const val MSG_DATA_UPDATED = 11
    const val MSG_CONFIG_UPDATED = 12

    data class MonitorSnapshot(
        val dailyEnabled: Boolean = false,
        val gameOverlayActive: Boolean = false,
        val rootShellActive: Boolean = false,
        val fpsSourceLabel: String = FpsSourceType.UNAVAILABLE.label,
        val usingUsageStats: Boolean = false,
        val sample: TelemetrySample = TelemetrySample(),
        val recordingState: ActiveRecordingState = ActiveRecordingState(),
        val dailySummary: DailyPowerSummary = DailyPowerSummary()
    )

    fun encodeSnapshot(s: MonitorSnapshot): Bundle {
        return Bundle().apply {
            putBoolean("dailyEnabled", s.dailyEnabled)
            putBoolean("gameOverlayActive", s.gameOverlayActive)
            putBoolean("rootShellActive", s.rootShellActive)
            putString("fpsSourceLabel", s.fpsSourceLabel)
            putBoolean("usingUsageStats", s.usingUsageStats)

            putLong("smp_ts", s.sample.timestampMs)
            putDouble("smp_w", s.sample.powerW)
            putDouble("smp_ma", s.sample.currentMa)
            putDouble("smp_v", s.sample.voltageV)
            putInt("smp_pct", s.sample.batteryPercent)
            putBoolean("smp_chg", s.sample.isCharging)
            putDouble("smp_bt", s.sample.batteryTempC)
            putDouble("smp_st", s.sample.socTempC)
            putDouble("smp_fps", s.sample.fps)
            putInt("smp_jank", s.sample.jankFrames)
            putString("smp_pkg", s.sample.foregroundPkg)
            putString("smp_lbl", s.sample.foregroundLabel)
            putLong("smp_rc", s.sample.rawCurrent)
            putLong("smp_rv", s.sample.rawVoltage)

            putBoolean("rec_active", s.recordingState.isRecording)
            putString("rec_pkg", s.recordingState.targetPkg)
            putString("rec_lbl", s.recordingState.targetLabel)
            putInt("rec_plan", s.recordingState.plannedDurationSec)
            putInt("rec_elapsed", s.recordingState.elapsedSec)
            putInt("rec_cnt", s.recordingState.sampleCount)
            putDouble("rec_fps", s.recordingState.currentAvgFps)
            putDouble("rec_w", s.recordingState.currentAvgPowerW)

            putLong("sum_since", s.dailySummary.trackingSinceMs)
            putLong("sum_unplug_ms", s.dailySummary.lastUnplugMs)
            putInt("sum_unplug_pct", s.dailySummary.lastUnplugPercent)
            putDouble("sum_on_s", s.dailySummary.screenOnSeconds)
            putDouble("sum_on_mwh", s.dailySummary.screenOnEnergyMwh)
            putInt("sum_on_cnt", s.dailySummary.screenOnSampleCount)
            putDouble("sum_on_peak", s.dailySummary.screenOnPeakPowerW)
            putDouble("sum_off_s", s.dailySummary.screenOffSeconds)
            putDouble("sum_off_mwh", s.dailySummary.screenOffEnergyMwh)
            putDouble("sum_off_mah", s.dailySummary.screenOffMah)
            putDouble("sum_max_bt", s.dailySummary.maxBatteryTempC)
            putDoubleArray("sum_pts", s.dailySummary.recentPowerPoints.toDoubleArray())
        }
    }

    fun decodeSnapshot(b: Bundle): MonitorSnapshot {
        return MonitorSnapshot(
            dailyEnabled = b.getBoolean("dailyEnabled", false),
            gameOverlayActive = b.getBoolean("gameOverlayActive", false),
            rootShellActive = b.getBoolean("rootShellActive", false),
            fpsSourceLabel = b.getString("fpsSourceLabel", FpsSourceType.UNAVAILABLE.label),
            usingUsageStats = b.getBoolean("usingUsageStats", false),
            sample = TelemetrySample(
                timestampMs = b.getLong("smp_ts", 0L),
                powerW = b.getDouble("smp_w", 0.0),
                currentMa = b.getDouble("smp_ma", 0.0),
                voltageV = b.getDouble("smp_v", 0.0),
                batteryPercent = b.getInt("smp_pct", 0),
                isCharging = b.getBoolean("smp_chg", false),
                batteryTempC = b.getDouble("smp_bt", 0.0),
                socTempC = b.getDouble("smp_st", 0.0),
                fps = b.getDouble("smp_fps", 0.0),
                jankFrames = b.getInt("smp_jank", 0),
                foregroundPkg = b.getString("smp_pkg", ""),
                foregroundLabel = b.getString("smp_lbl", ""),
                rawCurrent = b.getLong("smp_rc", 0L),
                rawVoltage = b.getLong("smp_rv", 0L)
            ),
            recordingState = ActiveRecordingState(
                isRecording = b.getBoolean("rec_active", false),
                targetPkg = b.getString("rec_pkg", ""),
                targetLabel = b.getString("rec_lbl", ""),
                plannedDurationSec = b.getInt("rec_plan", 0),
                elapsedSec = b.getInt("rec_elapsed", 0),
                sampleCount = b.getInt("rec_cnt", 0),
                currentAvgFps = b.getDouble("rec_fps", 0.0),
                currentAvgPowerW = b.getDouble("rec_w", 0.0)
            ),
            dailySummary = DailyPowerSummary(
                trackingSinceMs = b.getLong("sum_since", 0L),
                lastUnplugMs = b.getLong("sum_unplug_ms", 0L),
                lastUnplugPercent = b.getInt("sum_unplug_pct", 0),
                screenOnSeconds = b.getDouble("sum_on_s", 0.0),
                screenOnEnergyMwh = b.getDouble("sum_on_mwh", 0.0),
                screenOnSampleCount = b.getInt("sum_on_cnt", 0),
                screenOnPeakPowerW = b.getDouble("sum_on_peak", 0.0),
                screenOffSeconds = b.getDouble("sum_off_s", 0.0),
                screenOffEnergyMwh = b.getDouble("sum_off_mwh", 0.0),
                screenOffMah = b.getDouble("sum_off_mah", 0.0),
                maxBatteryTempC = b.getDouble("sum_max_bt", 0.0),
                recentPowerPoints = b.getDoubleArray("sum_pts")?.toList() ?: emptyList()
            )
        )
    }
}
