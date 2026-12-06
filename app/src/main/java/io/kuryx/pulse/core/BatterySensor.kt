package io.kuryx.pulse.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlin.math.abs

class BatterySensor(context: Context) {

    private val appContext = context.applicationContext
    private val batteryManager =
        appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

    @Volatile
    private var voltageMv: Int = 3900

    @Volatile
    private var tempTenthsC: Int = 0

    @Volatile
    private var batteryPercent: Int = 0

    @Volatile
    private var isCharging: Boolean = false

    @Volatile
    private var seenMicroAmpScale: Boolean = false

    fun seedFromStickyBroadcast() {
        val sticky = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        if (sticky != null) {
            updateFromBatteryIntent(sticky)
        } else {
            val bm = batteryManager ?: return
            val cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (cap in 0..100) {
                batteryPercent = cap
            }
            isCharging = bm.isCharging
        }
    }

    fun updateFromBatteryIntent(intent: Intent) {
        val rawV = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
        if (rawV > 0) {
            voltageMv = if (rawV > 100_000) rawV / 1000 else rawV
        }
        val rawT = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
        if (rawT > 0) {
            tempTenthsC = rawT
        }
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level >= 0 && scale > 0) {
            batteryPercent = ((level * 100) / scale).coerceIn(0, 100)
        }
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING,
            BatteryManager.BATTERY_STATUS_FULL -> isCharging = true
            BatteryManager.BATTERY_STATUS_DISCHARGING,
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> isCharging = false
            else -> {
                val bm = batteryManager
                if (bm != null) isCharging = bm.isCharging
            }
        }
    }

    fun currentVoltageMv(): Int = voltageMv

    fun currentBatteryPercent(): Int = batteryPercent

    fun isCurrentlyCharging(): Boolean = isCharging

    fun readChargeCounterUah(): Long {
        val bm = batteryManager ?: return -1L
        val cc = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        return if (cc == Long.MIN_VALUE || cc <= 0L) -1L else cc
    }

    fun readSample(
        calibration: CalibrationConfig,
        foregroundPkg: String,
        foregroundLabel: String,
        nowMs: Long = System.currentTimeMillis()
    ): TelemetrySample {
        val bm = batteryManager
        var rawCur = bm?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: Long.MIN_VALUE
        if (rawCur == Long.MIN_VALUE || rawCur == 0L) {
            rawCur = bm?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE) ?: 0L
        }
        if (rawCur == Long.MIN_VALUE) {
            rawCur = 0L
        }
        if (abs(rawCur) >= 20_000L) {
            seenMicroAmpScale = true
        }

        val rawVolUv = voltageMv.toLong().coerceAtLeast(0L) * 1000L
        val statusStr = if (isCharging) "Charging" else "Discharging"
        val power = HardwareProbe.computePower(
            rawCurrent = rawCur,
            rawVoltage = rawVolUv,
            statusRaw = statusStr,
            calibration = calibration,
            seenMicroAmpHint = seenMicroAmpScale
        )
        val batTempC = if (tempTenthsC > 0) tempTenthsC / 10.0 else 0.0

        return TelemetrySample(
            timestampMs = nowMs,
            powerW = power.powerW,
            currentMa = power.currentMa,
            voltageV = power.voltageV,
            batteryPercent = batteryPercent,
            isCharging = power.isCharging,
            batteryTempC = batTempC,
            socTempC = 0.0,
            fps = 0.0,
            jankFrames = 0,
            foregroundPkg = foregroundPkg,
            foregroundLabel = foregroundLabel,
            rawCurrent = rawCur,
            rawVoltage = rawVolUv
        )
    }
}
