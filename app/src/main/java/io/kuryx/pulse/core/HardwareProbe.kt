package io.kuryx.pulse.core

import kotlin.math.abs

object HardwareProbe {

    private val drmFpsRegex = Regex("""fps:\s*([0-9]+(?:\.[0-9]+)?)""")
    private val windowFocusRegex = Regex("""\s([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/""")
    private val whitespaceRegex = Regex("""\s+""")
    private val digitsRegex = Regex("""([0-9]+)""")

    data class CpuStatSnapshot(
        val totalActive: Long,
        val totalAll: Long,
        val perCore: Map<Int, Pair<Long, Long>>
    )

    data class ProcMemSnapshot(
        val pid: Int = 0,
        val procRssMb: Double = 0.0,
        val procThreads: Int = 0,
        val sysMemTotalMb: Double = 0.0,
        val sysMemAvailMb: Double = 0.0
    )

    data class RawThreadStat(
        val tid: Int,
        val name: String,
        val ticks: Long,
        val cpuCore: Int
    )

    data class ThreadStatSnapshot(
        val pid: Int,
        val elapsedMs: Long,
        val threads: Map<Int, RawThreadStat>
    )

    data class KfasTickData(
        val enabled: Boolean = false,
        val active: Boolean = false,
        val rendering: Boolean = false,
        val mode: String = "",
        val targetFps: Int = 0,
        val curFps: Double = 0.0,
        val perf: Int = 0,
        val bottleneck: String = "",
        val critBusyPct: Int = 0,
        val frameUs: Int = 0,
        val execUs: Int = 0,
        val delayUs: Int = 0,
        val dqWaitUs: Int = 0,
        val droppedTotal: Int = 0,
        val preRescuesTotal: Int = 0,
        val rescuesTotal: Int = 0,
        val gpuValid: Boolean = false,
        val gpuBusyPct: Double = 0.0,
        val gpuFreqMhz: Int = 0
    )

    fun probeCapabilities(): HardwareCapabilities {
        val script = """
            id -u
            for p in /sys/class/power_supply/battery/current_now /sys/class/power_supply/battery/voltage_now /sys/class/power_supply/battery/status /sys/class/power_supply/battery/capacity /sys/class/power_supply/battery/temp; do
              [ -r "${'$'}p" ] && echo "BAT=${'$'}p"
            done
            for f in /sys/class/drm/sde-crtc-*/measured_fps /sys/class/graphics/fb0/measured_fps; do
              if [ -r "${'$'}f" ]; then
                read -r V < "${'$'}f" 2>/dev/null || true
                case "${'$'}V" in
                  *fps:*)
                    echo "DRM=${'$'}f|${'$'}V"
                    ;;
                esac
              fi
            done
            for z in /sys/class/thermal/thermal_zone*; do
              [ -r "${'$'}z/type" ] && [ -r "${'$'}z/temp" ] || continue
              read -r T < "${'$'}z/type" 2>/dev/null || continue
              case "${'$'}T" in
                cpu-0-0|cpuss-0|soc|soc_max|mtktscpu|tsens_tz_sensor0|gpuss-0|gpuss-1|gpu|gpu-0|mtktsgpu|skin|skin-msm-therm|shell_front|shell_back|quiet_therm|xo-therm|board_temp)
                  read -r TV < "${'$'}z/temp" 2>/dev/null || true
                  [ -n "${'$'}TV" ] && echo "THERM=${'$'}z/temp|${'$'}T"
                  ;;
              esac
            done
            for p in /sys/devices/system/cpu/cpufreq/policy*; do
              [ -d "${'$'}p" ] || continue
              PNAME="${'$'}{p##*/}"
              RCPUS=''; CMAX=''; CURF=''; MAXF=''
              [ -r "${'$'}p/related_cpus" ] && read -r RCPUS < "${'$'}p/related_cpus" 2>/dev/null || true
              [ -r "${'$'}p/cpuinfo_max_freq" ] && read -r CMAX < "${'$'}p/cpuinfo_max_freq" 2>/dev/null || true
              [ -r "${'$'}p/scaling_cur_freq" ] && CURF="${'$'}p/scaling_cur_freq"
              [ -r "${'$'}p/scaling_max_freq" ] && MAXF="${'$'}p/scaling_max_freq"
              [ -n "${'$'}CURF" ] && echo "POLICY=${'$'}PNAME|${'$'}RCPUS|${'$'}CMAX|${'$'}CURF|${'$'}MAXF"
            done
            for g in /sys/class/kgsl/kgsl-3d0/gpuclk /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq /sys/class/devfreq/*gpu*/cur_freq /sys/class/misc/mali0/device/devfreq/*/cur_freq; do
              if [ -r "${'$'}g" ]; then
                echo "GPUF=${'$'}g"
                break
              fi
            done
            for b in /sys/class/kgsl/kgsl-3d0/gpubusy /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage /sys/class/misc/mali0/device/utilization; do
              if [ -r "${'$'}b" ]; then
                echo "GPUB=${'$'}b"
                break
              fi
            done
            [ -r /sys/kernel/kfas/status ] && echo "KFAS=/sys/kernel/kfas"
            dumpsys SurfaceFlinger --timestats -dump 2>/dev/null | head -n 5 | grep -q 'SurfaceFlinger TimeStats' && echo "TS=1" || true
            PG=${'$'}(getconf PAGESIZE 2>/dev/null || echo 4096)
            CK=${'$'}(getconf CLK_TCK 2>/dev/null || echo 100)
            echo "SYSCONF=${'$'}PG|${'$'}CK"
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

        var bestSocPath = ""
        var bestSocLabel = ""
        var bestSocPriority = Int.MAX_VALUE

        var bestGpuPath = ""
        var bestGpuLabel = ""
        var bestGpuPriority = Int.MAX_VALUE

        var bestSkinPath = ""
        var bestSkinLabel = ""
        var bestSkinPriority = Int.MAX_VALUE

        val clusters = ArrayList<CpuClusterInfo>()
        var gpuFreqPath = ""
        var gpuBusyPath = ""
        var kfasDir = ""
        var timestatsAvailable = false
        var pageSizeKb = 4
        var clkTck = 100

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

                    val socPri = socThermalPriority(label)
                    if (socPri < bestSocPriority) {
                        bestSocPriority = socPri
                        bestSocPath = path
                        bestSocLabel = label
                    }
                    val gpuPri = gpuThermalPriority(label)
                    if (gpuPri < bestGpuPriority) {
                        bestGpuPriority = gpuPri
                        bestGpuPath = path
                        bestGpuLabel = label
                    }
                    val skinPri = skinThermalPriority(label)
                    if (skinPri < bestSkinPriority) {
                        bestSkinPriority = skinPri
                        bestSkinPath = path
                        bestSkinLabel = label
                    }
                }
                line.startsWith("POLICY=") -> {
                    val parts = line.removePrefix("POLICY=").split("|")
                    val policyName = parts.getOrElse(0) { "" }.trim()
                    val cpus = parts.getOrElse(1) { "" }
                        .trim()
                        .split(whitespaceRegex)
                        .mapNotNull { it.toIntOrNull() }
                        .sorted()
                    val maxMhz = parseFreqMhz(parts.getOrElse(2) { "" })
                    val curPath = parts.getOrElse(3) { "" }.trim()
                    val maxPath = parts.getOrElse(4) { "" }.trim()
                    if (policyName.isNotEmpty() && curPath.isNotEmpty()) {
                        clusters.add(
                            CpuClusterInfo(
                                policyName = policyName,
                                relatedCpus = cpus,
                                cpuinfoMaxMhz = maxMhz,
                                curFreqPath = curPath,
                                maxFreqPath = maxPath
                            )
                        )
                    }
                }
                line.startsWith("GPUF=") && gpuFreqPath.isEmpty() -> {
                    gpuFreqPath = line.removePrefix("GPUF=").trim()
                }
                line.startsWith("GPUB=") && gpuBusyPath.isEmpty() -> {
                    gpuBusyPath = line.removePrefix("GPUB=").trim()
                }
                line.startsWith("KFAS=") -> {
                    kfasDir = line.removePrefix("KFAS=").trim()
                }
                line == "TS=1" -> timestatsAvailable = true
                line.startsWith("SYSCONF=") -> {
                    val parts = line.removePrefix("SYSCONF=").split("|")
                    val pgBytes = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 4096
                    val ck = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 100
                    pageSizeKb = ((pgBytes / 1024).takeIf { it > 0 } ?: 4).coerceIn(4, 64)
                    clkTck = (ck.takeIf { it > 0 } ?: 100).coerceIn(50, 1000)
                }
            }
        }

        val sortedClusters = clusters.sortedBy {
            it.relatedCpus.firstOrNull()
                ?: it.policyName.removePrefix("policy").toIntOrNull()
                ?: Int.MAX_VALUE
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
            thermalPath = bestSocPath.ifEmpty { bestSkinPath },
            thermalLabel = if (bestSocPath.isNotEmpty()) bestSocLabel else bestSkinLabel,
            gpuThermalPath = bestGpuPath,
            gpuThermalLabel = bestGpuLabel,
            skinThermalPath = bestSkinPath,
            skinThermalLabel = bestSkinLabel,
            currentPath = currentPath,
            voltagePath = voltagePath,
            statusPath = statusPath,
            capacityPath = capacityPath,
            tempPath = tempPath,
            cpuClusters = sortedClusters,
            gpuFreqPath = gpuFreqPath,
            gpuBusyPath = gpuBusyPath,
            kfasDir = kfasDir,
            pageSizeKb = pageSizeKb,
            clkTck = clkTck
        )
    }

    private fun socThermalPriority(label: String): Int = when (label) {
        "cpu-0-0" -> 1
        "cpuss-0" -> 2
        "soc", "soc_max", "mtktscpu" -> 3
        "tsens_tz_sensor0" -> 4
        else -> Int.MAX_VALUE
    }

    private fun gpuThermalPriority(label: String): Int = when (label) {
        "gpuss-0" -> 1
        "gpu", "gpu-0" -> 2
        "gpuss-1", "mtktsgpu" -> 3
        else -> Int.MAX_VALUE
    }

    private fun skinThermalPriority(label: String): Int = when (label) {
        "skin", "skin-msm-therm" -> 1
        "shell_front", "shell_back" -> 2
        "quiet_therm" -> 3
        "xo-therm", "board_temp" -> 4
        else -> Int.MAX_VALUE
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

    fun parseFreqMhz(raw: String): Int {
        val v = raw.trim().toLongOrNull() ?: return 0
        if (v <= 0L) return 0
        return when {
            v > 1_000_000L -> (v / 1_000_000L).toInt()
            v > 10_000L -> (v / 1_000L).toInt()
            else -> v.toInt()
        }
    }

    fun parseGpuBusyPct(raw: String): Double {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return 0.0
        val tokens = trimmed.split(whitespaceRegex)
        if (tokens.size >= 2) {
            val busy = tokens[0].toLongOrNull()
            val total = tokens[1].toLongOrNull()
            if (busy != null && total != null && total > 0L) {
                return (busy * 100.0 / total).coerceIn(0.0, 100.0)
            }
        }
        val num = digitsRegex.find(trimmed)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return 0.0
        return num.coerceIn(0.0, 100.0)
    }

    fun parseProcStatLines(lines: List<String>): CpuStatSnapshot? {
        var totalActive = 0L
        var totalAll = 0L
        var hasTotal = false
        val perCore = LinkedHashMap<Int, Pair<Long, Long>>()

        for (rawLine in lines) {
            if (!rawLine.startsWith("STAT|")) continue
            val payload = rawLine.removePrefix("STAT|").trim()
            val parts = payload.split(whitespaceRegex)
            if (parts.size < 5) continue
            val label = parts[0]
            if (!label.startsWith("cpu")) continue

            val user = parts.getOrNull(1)?.toLongOrNull() ?: 0L
            val nice = parts.getOrNull(2)?.toLongOrNull() ?: 0L
            val system = parts.getOrNull(3)?.toLongOrNull() ?: 0L
            val idle = parts.getOrNull(4)?.toLongOrNull() ?: 0L
            val iowait = parts.getOrNull(5)?.toLongOrNull() ?: 0L
            val irq = parts.getOrNull(6)?.toLongOrNull() ?: 0L
            val softirq = parts.getOrNull(7)?.toLongOrNull() ?: 0L
            val steal = parts.getOrNull(8)?.toLongOrNull() ?: 0L

            val active = user + nice + system + irq + softirq + steal
            val all = active + idle + iowait

            if (label == "cpu") {
                totalActive = active
                totalAll = all
                hasTotal = true
            } else {
                val coreId = label.removePrefix("cpu").toIntOrNull() ?: continue
                perCore[coreId] = active to all
            }
        }
        return if (hasTotal) CpuStatSnapshot(totalActive, totalAll, perCore) else null
    }

    fun computeCpuUtilization(
        prev: CpuStatSnapshot?,
        curr: CpuStatSnapshot?,
        clusters: List<CpuClusterInfo>
    ): Pair<Double, List<Double>> {
        if (prev == null || curr == null) {
            return 0.0 to List(clusters.size) { 0.0 }
        }
        val dTotal = (curr.totalAll - prev.totalAll).coerceAtLeast(0L)
        val dActive = (curr.totalActive - prev.totalActive).coerceAtLeast(0L)
        val totalPct = if (dTotal > 0L) (dActive * 100.0 / dTotal).coerceIn(0.0, 100.0) else 0.0

        val clusterPcts = clusters.map { cluster ->
            var cActive = 0L
            var cTotal = 0L
            for (coreId in cluster.relatedCpus) {
                val p = prev.perCore[coreId] ?: continue
                val c = curr.perCore[coreId] ?: continue
                val dt = (c.second - p.second).coerceAtLeast(0L)
                val da = (c.first - p.first).coerceAtLeast(0L)
                cActive += da
                cTotal += dt
            }
            if (cTotal > 0L) (cActive * 100.0 / cTotal).coerceIn(0.0, 100.0) else 0.0
        }
        return totalPct to clusterPcts
    }

    fun parseProcMemLine(lines: List<String>, pageSizeKb: Int = 4): ProcMemSnapshot {
        val memLine = lines.firstOrNull { it.startsWith("MEM|") } ?: return ProcMemSnapshot()
        val parts = memLine.split("|", limit = 5)
        val pid = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
        val memTotalKb = parts.getOrNull(2)?.trim()?.toLongOrNull() ?: 0L
        val memAvailKb = parts.getOrNull(3)?.trim()?.toLongOrNull() ?: 0L
        val pstat = parts.getOrNull(4).orEmpty()

        var threads = 0
        var rssMb = 0.0
        if (pstat.isNotEmpty()) {
            val rp = pstat.lastIndexOf(')')
            if (rp > 0 && rp + 2 < pstat.length) {
                val rest = pstat.substring(rp + 2).trim().split(whitespaceRegex)
                threads = rest.getOrNull(17)?.toIntOrNull() ?: 0
                val rssPages = rest.getOrNull(21)?.toLongOrNull() ?: 0L
                if (rssPages > 0L) {
                    rssMb = (rssPages * pageSizeKb.coerceAtLeast(4)) / 1024.0
                }
            }
        }

        return ProcMemSnapshot(
            pid = pid,
            procRssMb = rssMb,
            procThreads = threads,
            sysMemTotalMb = memTotalKb / 1024.0,
            sysMemAvailMb = memAvailKb / 1024.0
        )
    }

    fun parseThreadStatLines(
        lines: List<String>,
        pid: Int,
        elapsedMs: Long
    ): ThreadStatSnapshot? {
        if (pid <= 0) return null
        val map = LinkedHashMap<Int, RawThreadStat>()
        for (raw in lines) {
            if (!raw.startsWith("TH|")) continue
            val parts = raw.split("|", limit = 5)
            val tid = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: continue
            val name = parts.getOrNull(2)?.trim().orEmpty()
            val ticks = parts.getOrNull(3)?.trim()?.toLongOrNull() ?: continue
            val cpuCore = parts.getOrNull(4)?.trim()?.toIntOrNull() ?: -1
            if (cpuCore >= 0) {
                map[tid] = RawThreadStat(
                    tid = tid,
                    name = name,
                    ticks = ticks,
                    cpuCore = cpuCore
                )
            }
        }
        return if (map.isEmpty()) null else ThreadStatSnapshot(pid = pid, elapsedMs = elapsedMs, threads = map)
    }

    fun computeTopHotThreads(
        prev: ThreadStatSnapshot?,
        curr: ThreadStatSnapshot?,
        clkTck: Int = 100,
        limit: Int = 5
    ): List<HotThreadSample> {
        if (prev == null || curr == null || prev.pid != curr.pid || curr.pid <= 0) {
            return emptyList()
        }
        val dtSec = (curr.elapsedMs - prev.elapsedMs) / 1000.0
        if (dtSec < 0.15 || dtSec > 15.0) return emptyList()

        val denom = clkTck.coerceIn(50, 1000).toDouble() * dtSec
        val hot = ArrayList<HotThreadSample>()
        for ((tid, c) in curr.threads) {
            val p = prev.threads[tid] ?: continue
            val dTicks = (c.ticks - p.ticks).coerceAtLeast(0L)
            if (dTicks <= 0L) continue
            val cpuPct = (dTicks * 100.0 / denom).coerceIn(0.0, 100.0)
            if (cpuPct >= 0.5) {
                hot.add(
                    HotThreadSample(
                        tid = tid,
                        name = c.name.ifBlank { "tid-$tid" },
                        cpuPct = cpuPct,
                        cpuCore = c.cpuCore
                    )
                )
            }
        }
        return hot.sortedByDescending { it.cpuPct }.take(limit)
    }

    fun resolveCoreClusterLabel(cpuCore: Int, clusters: List<CpuClusterInfo>): String {
        return clusters.firstOrNull { cpuCore in it.relatedCpus }?.shortLabel ?: "C$cpuCore"
    }

    fun parseKfasStatusLines(lines: List<String>): KfasTickData? {
        val kfasLines = lines.filter { it.startsWith("KFAS|") }
        if (kfasLines.isEmpty()) return null

        var enabled = false
        var active = false
        var rendering = false
        var mode = ""
        var targetFps = 0
        var curFps = 0.0
        var perf = 0
        var bottleneck = ""
        var critBusyPct = 0
        var frameUs = 0
        var execUs = 0
        var delayUs = 0
        var dqWaitUs = 0
        var droppedTotal = 0
        var preRescuesTotal = 0
        var rescuesTotal = 0
        var gpuValid = false
        var gpuBusyPct = 0.0
        var gpuFreqMhz = 0

        for (rawLine in kfasLines) {
            val line = rawLine.removePrefix("KFAS|").trim()
            if (line.isEmpty()) continue
            val tokens = line.split(whitespaceRegex)
            val prefix = tokens.firstOrNull().orEmpty()

            when {
                prefix.startsWith("version=") -> {
                    for (tok in tokens) {
                        val k = tok.substringBefore('=')
                        val v = tok.substringAfter('=', "")
                        when (k) {
                            "enabled" -> enabled = v == "1"
                            "active" -> active = v == "1"
                            "rendering" -> rendering = v == "1"
                            "mode" -> mode = v
                        }
                    }
                }
                prefix.startsWith("pid=") -> {
                    for (tok in tokens) {
                        val k = tok.substringBefore('=')
                        val v = tok.substringAfter('=', "")
                        when (k) {
                            "target_fps" -> targetFps = v.toIntOrNull() ?: 0
                            "cur_fps" -> curFps = v.toDoubleOrNull() ?: 0.0
                            "perf" -> perf = v.substringBefore('/').toIntOrNull() ?: 0
                            "bn" -> bottleneck = v
                            "crit_busy" -> critBusyPct = v.removeSuffix("%").toIntOrNull() ?: 0
                        }
                    }
                }
                prefix == "ema_us:" -> {
                    for (tok in tokens.drop(1)) {
                        val k = tok.substringBefore('=')
                        val v = tok.substringAfter('=', "")
                        when (k) {
                            "frame" -> frameUs = v.toIntOrNull() ?: 0
                            "exec" -> execUs = v.toIntOrNull() ?: 0
                            "delay" -> delayUs = v.toIntOrNull() ?: 0
                            "dq_wait" -> dqWaitUs = v.toIntOrNull() ?: 0
                            "dropped" -> droppedTotal = v.toIntOrNull() ?: 0
                            "pre_rescues" -> preRescuesTotal = v.toIntOrNull() ?: 0
                            "rescues" -> rescuesTotal = v.toIntOrNull() ?: 0
                        }
                    }
                }
                prefix == "gpu:" -> {
                    for (tok in tokens.drop(1)) {
                        val k = tok.substringBefore('=')
                        val v = tok.substringAfter('=', "")
                        when (k) {
                            "valid" -> gpuValid = v == "1"
                            "busy" -> gpuBusyPct = v.removeSuffix("%").toDoubleOrNull() ?: 0.0
                            "freq" -> gpuFreqMhz = v.substringBefore('/').toIntOrNull() ?: 0
                        }
                    }
                }
            }
        }

        return KfasTickData(
            enabled = enabled,
            active = active,
            rendering = rendering,
            mode = mode,
            targetFps = targetFps,
            curFps = curFps,
            perf = perf,
            bottleneck = bottleneck,
            critBusyPct = critBusyPct,
            frameUs = frameUs,
            execUs = execUs,
            delayUs = delayUs,
            dqWaitUs = dqWaitUs,
            droppedTotal = droppedTotal,
            preRescuesTotal = preRescuesTotal,
            rescuesTotal = rescuesTotal,
            gpuValid = gpuValid,
            gpuBusyPct = gpuBusyPct,
            gpuFreqMhz = gpuFreqMhz
        )
    }

    fun captureEnvSnapshot(kfasDir: String): String {
        val sb = StringBuilder()
        sb.append("KRN=$(uname -r 2>/dev/null || true)\n")
        sb.append("GOV0=''; read -r GOV0 < /sys/devices/system/cpu/cpufreq/policy0/scaling_governor 2>/dev/null || true\n")
        sb.append("echo \"KRN=${'$'}KRN|GOV0=${'$'}GOV0\"\n")
        if (kfasDir.isNotEmpty()) {
            val qDir = RootPipe.shellQuote(kfasDir)
            sb.append("for k in enable mode placement_enable contain_workers unpause_big dcvs_enable vip_comms; do\n")
            sb.append("  V=''; [ -r ").append(qDir).append("/${'$'}k ] && read -r V < ").append(qDir).append("/${'$'}k 2>/dev/null || true\n")
            sb.append("  echo \"KF_${'$'}k=${'$'}V\"\n")
            sb.append("done\n")
            sb.append("BG=''; [ -r /proc/sys/walt/sched_bg_prio_filter ] && read -r BG < /proc/sys/walt/sched_bg_prio_filter 2>/dev/null || true\n")
            sb.append("echo \"BG_FILTER=${'$'}BG\"\n")
            sb.append("if [ -r ").append(qDir).append("/tuning ]; then\n")
            sb.append("  while IFS= read -r TL; do echo \"TUNE|${'$'}TL\"; done < ").append(qDir).append("/tuning 2>/dev/null || true\n")
            sb.append("fi\n")
        }

        val res = RootPipe.runOnce(sb.toString(), timeoutMs = 4_000L)
        if (!res.isSuccess && res.stdout.isBlank()) return ""

        var kernel = ""
        var gov = ""
        val kfasPairs = ArrayList<String>()
        var activeMode = ""
        var bgFilter = ""
        val tuneLines = ArrayList<String>()

        for (line in res.stdout.lines()) {
            when {
                line.startsWith("KRN=") -> {
                    val parts = line.split("|")
                    kernel = parts.getOrElse(0) { "" }.removePrefix("KRN=").trim()
                    gov = parts.getOrElse(1) { "" }.removePrefix("GOV0=").trim()
                }
                line.startsWith("KF_") -> {
                    val key = line.removePrefix("KF_").substringBefore('=')
                    val value = line.substringAfter('=', "").trim()
                    if (key == "mode") activeMode = value
                    if (value.isNotEmpty()) kfasPairs.add("$key=$value")
                }
                line.startsWith("BG_FILTER=") -> {
                    bgFilter = line.removePrefix("BG_FILTER=").trim()
                }
                line.startsWith("TUNE|") -> {
                    tuneLines.add(line.removePrefix("TUNE|").trim())
                }
            }
        }

        val summaryParts = ArrayList<String>()
        if (kernel.isNotEmpty()) summaryParts.add("kernel=$kernel")
        if (gov.isNotEmpty()) summaryParts.add("gov=$gov")
        if (kfasPairs.isNotEmpty()) summaryParts.add("kfas[${kfasPairs.joinToString(" ")}]")
        if (bgFilter.isNotEmpty()) summaryParts.add("bg_prio_filter=$bgFilter")
        if (activeMode.isNotEmpty()) {
            val matchedTune = tuneLines.firstOrNull { it.startsWith("$activeMode:") }
            if (!matchedTune.isNullOrEmpty()) {
                summaryParts.add(matchedTune)
            }
        }
        return summaryParts.joinToString(" | ")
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
