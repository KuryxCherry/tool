package io.kuryx.pulse.core

import kotlin.math.abs

object HardwareProbe {

    private val drmFpsRegex = Regex("""fps:\s*([0-9]+(?:\.[0-9]+)?)""")
    private val windowFocusRegex = Regex("""\s([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/""")

    fun probeCapabilities(): HardwareCapabilities {
        val script = """
            id -u
            for p in /sys/class/power_supply/battery/current_now /sys/class/power_supply/battery/voltage_now /sys/class/power_supply/battery/status /sys/class/power_supply/battery/capacity /sys/class/power_supply/battery/temp; do
              [ -r "${'$'}p" ] && echo "BAT=${'$'}p"
            done
            for f in /sys/class/drm/sde-crtc-*/measured_fps /sys/class/graphics/fb0/measured_fps; do
              if [ -r "${'$'}f" ]; then
                read V < "${'$'}f" 2>/dev/null || true
                case "${'$'}V" in
                  *fps:*)
                    echo "DRM=${'$'}f|${'$'}V"
                    ;;
                esac
              fi
            done
            for z in /sys/class/thermal/thermal_zone*; do
              [ -r "${'$'}z/type" ] && [ -r "${'$'}z/temp" ] || continue
              read T < "${'$'}z/type" 2>/dev/null || continue
              case "${'$'}T" in
                cpu-0-0|soc|soc_max|xo-therm|skin|tsens_tz_sensor0|mtktscpu)
                  read TV < "${'$'}z/temp" 2>/dev/null || true
                  [ -n "${'$'}TV" ] && echo "THERM=${'$'}z/temp|${'$'}T"
                  ;;
              esac
            done
            dumpsys SurfaceFlinger --timestats -dump 2>/dev/null | head -n 5 | grep -q 'SurfaceFlinger TimeStats' && echo "TS=1" || true
        """.trimIndent()

        val result = RootPipe.runOnce(script, timeoutMs = 8_000L)
        if (!result.isSuccess && result.stdout.isBlank()) {
            return HardwareCapabilities(hasRoot = false)
        }

        val lines = result.stdout.lines()
        val hasRoot = lines.firstOrNull()?.trim() == "0"
        if (!hasRoot) {
            return HardwareCapabilities(hasRoot = false)
        }

        var currentPath = ""
        var voltagePath = ""
        var statusPath = ""
        var capacityPath = ""
        var tempPath = ""
        var activeDrmPath = ""
        var fallbackDrmPath = ""
        var bestThermalPath = ""
        var bestThermalLabel = ""
        var bestThermalPriority = Int.MAX_VALUE
        var timestatsAvailable = false

        for (line in lines) {
            when {
                line.startsWith("BAT=") -> {
                    val path = line.removePrefix("BAT=").trim()
                    when {
                        path.endsWith("/current_now") -> currentPath = path
                        path.endsWith("/voltage_now") -> voltagePath = path
                        path.endsWith("/status") -> statusPath = path
                        path.endsWith("/capacity") -> capacityPath = path
                        path.endsWith("/temp") -> tempPath = path
                    }
                }
                line.startsWith("DRM=") -> {
                    val parts = line.removePrefix("DRM=").split("|", limit = 2)
                    val path = parts.getOrElse(0) { "" }.trim()
                    val value = parts.getOrElse(1) { "" }
                    if (fallbackDrmPath.isEmpty()) fallbackDrmPath = path
                    val fpsVal = parseDrmFps(value)
                    if (activeDrmPath.isEmpty() && fpsVal > 0.0) {
                        activeDrmPath = path
                    }
                }
                line.startsWith("THERM=") -> {
                    val parts = line.removePrefix("THERM=").split("|", limit = 2)
                    val path = parts.getOrElse(0) { "" }.trim()
                    val label = parts.getOrElse(1) { "" }.trim()
                    val priority = thermalPriority(label)
                    if (priority < bestThermalPriority) {
                        bestThermalPriority = priority
                        bestThermalPath = path
                        bestThermalLabel = label
                    }
                }
                line == "TS=1" -> timestatsAvailable = true
            }
        }

        val chosenDrm = activeDrmPath.ifEmpty { fallbackDrmPath }
        val fpsSource = when {
            chosenDrm.isNotEmpty() -> FpsSourceType.DRM_NODE
            timestatsAvailable -> FpsSourceType.TIMESTATS
            else -> FpsSourceType.UNAVAILABLE
        }

        return HardwareCapabilities(
            hasRoot = true,
            fpsSource = fpsSource,
            drmFpsPath = chosenDrm,
            thermalPath = bestThermalPath,
            thermalLabel = bestThermalLabel,
            currentPath = currentPath,
            voltagePath = voltagePath,
            statusPath = statusPath,
            capacityPath = capacityPath,
            tempPath = tempPath
        )
    }

    private fun thermalPriority(label: String): Int = when (label) {
        "cpu-0-0" -> 1
        "soc", "soc_max", "mtktscpu" -> 2
        "tsens_tz_sensor0" -> 3
        "xo-therm" -> 4
        "skin" -> 5
        else -> 10
    }

    fun parseDrmFps(raw: String): Double {
        val match = drmFpsRegex.find(raw) ?: return 0.0
        return match.groupValues.getOrNull(1)?.toDoubleOrNull() ?: 0.0
    }

    fun parseThermalCelsius(raw: String): Double {
        val v = raw.trim().toDoubleOrNull() ?: return 0.0
        return when {
            v > 1_000.0 -> v / 1_000.0
            v > 200.0 -> v / 10.0
            else -> v
        }
    }

    fun parseWindowFocus(lines: List<String>): String {
        for (line in lines) {
            if (!line.contains("mCurrentFocus=") && !line.contains("mFocusedApp=")) continue
            val match = windowFocusRegex.find(line) ?: continue
            val pkg = match.groupValues.getOrNull(1).orEmpty()
            if (pkg.isNotEmpty() && pkg != "StatusBar" && pkg != "NotificationShade") {
                return pkg
            }
        }
        return ""
    }

    fun parseTimestats(lines: List<String>, fallbackDtSec: Double): Pair<Double, Int> {
        var totalFrames = 0
        var jankyFrames = 0
        var statsStart = 0L
        var statsEnd = 0L

        for (line in lines) {
            val trimmed = line.trim()
            when {
                trimmed.startsWith("totalFrames =") -> {
                    totalFrames = trimmed.substringAfter("=").trim().toIntOrNull() ?: 0
                }
                trimmed.startsWith("jankyFrames =") -> {
                    jankyFrames = trimmed.substringAfter("=").trim().toIntOrNull() ?: 0
                }
                trimmed.startsWith("statsStart =") -> {
                    statsStart = trimmed.substringAfter("=").trim().toLongOrNull() ?: 0L
                }
                trimmed.startsWith("statsEnd =") -> {
                    statsEnd = trimmed.substringAfter("=").trim().toLongOrNull() ?: 0L
                }
            }
        }

        val elapsedSec = if (statsEnd > statsStart) {
            (statsEnd - statsStart).toDouble().coerceAtLeast(0.2)
        } else {
            fallbackDtSec.coerceAtLeast(0.2)
        }
        val fps = if (totalFrames > 0) (totalFrames.toDouble() / elapsedSec) else 0.0
        return fps to jankyFrames
    }

    data class PowerComputation(
        val powerW: Double,
        val currentMa: Double,
        val voltageV: Double,
        val isCharging: Boolean
    )

    fun computePower(
        rawCurrent: Long,
        rawVoltage: Long,
        statusRaw: String,
        calibration: CalibrationConfig,
        seenMicroAmpHint: Boolean = false
    ): PowerComputation {
        val volts = when {
            rawVoltage > 100_000L -> rawVoltage / 1_000_000.0
            rawVoltage > 100L -> rawVoltage / 1_000.0
            else -> rawVoltage.toDouble()
        }

        val useMicroAmps = when (calibration.currentUnitMode) {
            CurrentUnitMode.MICRO_AMP -> true
            CurrentUnitMode.MILLI_AMP -> false
            CurrentUnitMode.AUTO -> abs(rawCurrent) >= 10_000L || rawVoltage > 100_000L || seenMicroAmpHint
        }

        val signedRaw = if (calibration.invertCurrentSign) -rawCurrent else rawCurrent
        val currentMa = if (useMicroAmps) signedRaw / 1_000.0 else signedRaw.toDouble()
        val ampsAbs = abs(currentMa) / 1_000.0
        val multiplier = calibration.cellMultiplier.coerceIn(1, 2)
        val powerW = ampsAbs * volts * multiplier

        val isCharging = statusRaw.trim().equals("Charging", ignoreCase = true) ||
            statusRaw.trim().equals("Full", ignoreCase = true)

        return PowerComputation(
            powerW = powerW,
            currentMa = currentMa,
            voltageV = volts,
            isCharging = isCharging
        )
    }
}
