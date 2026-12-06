package io.kuryx.pulse.core

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID
import java.util.concurrent.TimeUnit

data class CommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
) {
    val isSuccess: Boolean get() = exitCode == 0
}

object RootPipe {

    private val partitionNameRegex = Regex("^[a-zA-Z0-9_-]{1,64}$")
    private val threadStatAwk =
        """{i=match(${'$'}0,/\)[^)]*${'$'}/);if(i==0)next;l=substr(${'$'}0,1,i-1);p=index(l,"(");if(p<3)next;t=substr(l,1,p-2);c=substr(l,p+1);gsub(/\|/,"_",c);r=substr(${'$'}0,i+2);n=split(r,a," ");if(n>=37){k=a[12]+a[13];if(k>0)print "TH|" t "|" c "|" k "|" a[37]}}"""

    fun isValidPartitionName(name: String): Boolean = partitionNameRegex.matches(name)

    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun runOnce(command: String, timeoutMs: Long = 30_000L): CommandResult {
        var process: Process? = null
        return try {
            process = ProcessBuilder("su")
                .redirectErrorStream(false)
                .start()

            BufferedWriter(OutputStreamWriter(process.outputStream)).use { writer ->
                writer.write(command)
                writer.newLine()
                writer.write("exit")
                writer.newLine()
                writer.flush()
            }

            val stdoutBuilder = StringBuilder()
            val stderrBuilder = StringBuilder()

            val outThread = Thread {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String? = reader.readLine()
                    while (line != null) {
                        if (stdoutBuilder.isNotEmpty()) stdoutBuilder.append('\n')
                        stdoutBuilder.append(line)
                        line = reader.readLine()
                    }
                }
            }
            val errThread = Thread {
                BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                    var line: String? = reader.readLine()
                    while (line != null) {
                        if (stderrBuilder.isNotEmpty()) stderrBuilder.append('\n')
                        stderrBuilder.append(line)
                        line = reader.readLine()
                    }
                }
            }
            outThread.start()
            errThread.start()

            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                outThread.join(1_000L)
                errThread.join(1_000L)
                CommandResult(-1, stdoutBuilder.toString(), "Command timeout after ${timeoutMs}ms")
            } else {
                outThread.join(1_500L)
                errThread.join(1_500L)
                CommandResult(process.exitValue(), stdoutBuilder.toString(), stderrBuilder.toString())
            }
        } catch (t: Throwable) {
            CommandResult(-1, "", t.message ?: "Failed to invoke su")
        } finally {
            runCatching { process?.destroy() }
        }
    }

    fun openSamplingShell(
        capabilities: HardwareCapabilities,
        enableTimestats: Boolean
    ): SamplingShell? {
        return try {
            val shell = SamplingShell(capabilities, enableTimestats)
            if (shell.ping()) shell else {
                shell.close()
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    class SamplingShell internal constructor(
        private val caps: HardwareCapabilities,
        private val useTimestats: Boolean
    ) : Closeable {

        private val process: Process = ProcessBuilder("su")
            .redirectErrorStream(true)
            .start()
        private val writer = BufferedWriter(OutputStreamWriter(process.outputStream))
        private val reader = BufferedReader(InputStreamReader(process.inputStream))

        @Volatile
        private var closed = false

        init {
            sendRaw("PULSE_LAST_PKG=''; PULSE_LAST_PID=''")
            if (useTimestats) {
                sendRaw("dumpsys SurfaceFlinger --timestats -enable >/dev/null 2>&1 || true")
            }
        }

        internal fun ping(): Boolean {
            val token = "__PING_${UUID.randomUUID().toString().replace("-", "")}__"
            sendRaw("echo $token")
            while (true) {
                val line = reader.readLine() ?: return false
                if (line == token) return true
            }
        }

        fun readSample(
            needForegroundFallback: Boolean,
            targetPkg: String = "",
            collectThreads: Boolean = false
        ): List<String> {
            if (closed) return emptyList()
            val marker = "__END_${System.nanoTime()}__"
            val sb = StringBuilder()

            // Pure mksh built-in `read` produces zero child process forks for sysfs/proc nodes.
            sb.append("CUR=''; VOL=''; ST=''; CAP=''; TMP=''; SOC=''; GPUT=''; SKINT=''; DRM=''; GFREQ=''; GBUSY='';\n")
            if (caps.currentPath.isNotEmpty()) {
                sb.append("read -r CUR < ").append(shellQuote(caps.currentPath)).append(" 2>/dev/null || true\n")
            }
            if (caps.voltagePath.isNotEmpty()) {
                sb.append("read -r VOL < ").append(shellQuote(caps.voltagePath)).append(" 2>/dev/null || true\n")
            }
            if (caps.statusPath.isNotEmpty()) {
                sb.append("read -r ST < ").append(shellQuote(caps.statusPath)).append(" 2>/dev/null || true\n")
            }
            if (caps.capacityPath.isNotEmpty()) {
                sb.append("read -r CAP < ").append(shellQuote(caps.capacityPath)).append(" 2>/dev/null || true\n")
            }
            if (caps.tempPath.isNotEmpty()) {
                sb.append("read -r TMP < ").append(shellQuote(caps.tempPath)).append(" 2>/dev/null || true\n")
            }
            if (caps.thermalPath.isNotEmpty()) {
                sb.append("read -r SOC < ").append(shellQuote(caps.thermalPath)).append(" 2>/dev/null || true\n")
            }
            if (caps.gpuThermalPath.isNotEmpty()) {
                sb.append("read -r GPUT < ").append(shellQuote(caps.gpuThermalPath)).append(" 2>/dev/null || true\n")
            }
            if (caps.skinThermalPath.isNotEmpty()) {
                sb.append("read -r SKINT < ").append(shellQuote(caps.skinThermalPath)).append(" 2>/dev/null || true\n")
            }
            if (caps.drmFpsPath.isNotEmpty()) {
                sb.append("read -r DRM < ").append(shellQuote(caps.drmFpsPath)).append(" 2>/dev/null || true\n")
            }
            if (caps.gpuFreqPath.isNotEmpty()) {
                sb.append("read -r GFREQ < ").append(shellQuote(caps.gpuFreqPath)).append(" 2>/dev/null || true\n")
            }
            if (caps.gpuBusyPath.isNotEmpty()) {
                sb.append("read -r GBUSY < ").append(shellQuote(caps.gpuBusyPath)).append(" 2>/dev/null || true\n")
            }
            sb.append("echo \"SYSFS|\$CUR|\$VOL|\$ST|\$CAP|\$TMP|\$SOC|\$GPUT|\$SKINT|\$DRM|\$GFREQ|\$GBUSY\"\n")

            if (caps.cpuClusters.isNotEmpty()) {
                val initVars = StringBuilder()
                val outPairs = ArrayList<String>(caps.cpuClusters.size)
                caps.cpuClusters.forEachIndexed { idx, _ ->
                    initVars.append("CF").append(idx).append("=''; CM").append(idx).append("=''; ")
                    outPairs.add("\$CF$idx:\$CM$idx")
                }
                sb.append(initVars).append('\n')
                caps.cpuClusters.forEachIndexed { idx, cluster ->
                    if (cluster.curFreqPath.isNotEmpty()) {
                        sb.append("read -r CF").append(idx).append(" < ").append(shellQuote(cluster.curFreqPath)).append(" 2>/dev/null || true\n")
                    }
                    if (cluster.maxFreqPath.isNotEmpty()) {
                        sb.append("read -r CM").append(idx).append(" < ").append(shellQuote(cluster.maxFreqPath)).append(" 2>/dev/null || true\n")
                    }
                }
                sb.append("echo \"CPUF|").append(outPairs.joinToString(";")).append("\"\n")
            }

            sb.append("while read -r SLINE; do case \"\$SLINE\" in cpu*) echo \"STAT|\$SLINE\" ;; *) break ;; esac; done < /proc/stat 2>/dev/null || true\n")

            sb.append("KF_PID=''\n")
            if (caps.kfasDir.isNotEmpty()) {
                val statusPath = "${caps.kfasDir}/status"
                sb.append("while IFS= read -r KLINE; do echo \"KFAS|\$KLINE\"; case \"\$KLINE\" in pid=*) _KP=\"\${KLINE#pid=}\"; _KP=\"\${_KP%% *}\"; [ \"\$_KP\" != \"0\" ] && KF_PID=\"\$_KP\" ;; esac; done < ")
                    .append(shellQuote(statusPath))
                    .append(" 2>/dev/null || true\n")
            }

            sb.append("REQ_PKG=").append(shellQuote(targetPkg)).append('\n')
            sb.append("TPID=''\n")
            sb.append("if [ -n \"\$REQ_PKG\" ]; then\n")
            sb.append("  if [ \"\$REQ_PKG\" = \"\$PULSE_LAST_PKG\" ] && [ -n \"\$PULSE_LAST_PID\" ] && [ -r \"/proc/\$PULSE_LAST_PID/cmdline\" ]; then\n")
            sb.append("    read -r _CMD < \"/proc/\$PULSE_LAST_PID/cmdline\" 2>/dev/null || true\n")
            sb.append("    [ \"\$_CMD\" = \"\$REQ_PKG\" ] && TPID=\"\$PULSE_LAST_PID\"\n")
            sb.append("  fi\n")
            sb.append("  if [ -z \"\$TPID\" ]; then\n")
            sb.append("    for _P in \$(pidof \"\$REQ_PKG\" 2>/dev/null); do\n")
            sb.append("      read -r _CMD < \"/proc/\$_P/cmdline\" 2>/dev/null || true\n")
            sb.append("      if [ \"\$_CMD\" = \"\$REQ_PKG\" ]; then TPID=\"\$_P\"; break; fi\n")
            sb.append("      [ -z \"\$TPID\" ] && TPID=\"\$_P\"\n")
            sb.append("    done\n")
            sb.append("    [ -n \"\$TPID\" ] && PULSE_LAST_PKG=\"\$REQ_PKG\" && PULSE_LAST_PID=\"\$TPID\"\n")
            sb.append("  fi\n")
            sb.append("fi\n")
            sb.append("[ -z \"\$TPID\" ] && [ -n \"\$KF_PID\" ] && [ \"\$KF_PID\" != \"0\" ] && TPID=\"\$KF_PID\"\n")
            sb.append("MT=''; MA=''\n")
            sb.append("while read -r MK MV _; do case \"\$MK\" in MemTotal:) MT=\"\$MV\" ;; MemAvailable:) MA=\"\$MV\"; break ;; esac; done < /proc/meminfo 2>/dev/null || true\n")
            sb.append("PSTAT=''\n")
            sb.append("if [ -n \"\$TPID\" ] && [ -r \"/proc/\$TPID/stat\" ]; then read -r PSTAT < \"/proc/\$TPID/stat\" 2>/dev/null || true; fi\n")
            sb.append("echo \"MEM|\$TPID|\$MT|\$MA|\$PSTAT\"\n")
            if (collectThreads) {
                sb.append("if [ -n \"\$TPID\" ] && [ -d \"/proc/\$TPID/task\" ]; then\n")
                sb.append("  cat /proc/\$TPID/task/*/stat 2>/dev/null | awk ").append(shellQuote(threadStatAwk)).append(" || true\n")
                sb.append("fi\n")
            }

            if (useTimestats) {
                sb.append("dumpsys SurfaceFlinger --timestats -dump -clear 2>/dev/null | grep -E '^(totalFrames|jankyFrames|statsStart|statsEnd|displayRefreshRate|renderRate) =' || true\n")
            }
            if (needForegroundFallback) {
                sb.append("dumpsys window displays 2>/dev/null | grep -E 'mCurrentFocus=|mFocusedApp=' | head -n 2 || true\n")
            }
            sb.append("echo ").append(marker)

            synchronized(this) {
                if (closed) return emptyList()
                sendRaw(sb.toString())
                val lines = ArrayList<String>(48)
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line == marker) break
                    lines.add(line)
                }
                return lines
            }
        }

        private fun sendRaw(cmd: String) {
            writer.write(cmd)
            writer.newLine()
            writer.flush()
        }

        override fun close() {
            if (closed) return
            closed = true
            runCatching {
                synchronized(this) {
                    if (useTimestats) {
                        sendRaw("dumpsys SurfaceFlinger --timestats -disable >/dev/null 2>&1 || true")
                    }
                    sendRaw("exit")
                }
            }
            runCatching { writer.close() }
            runCatching { reader.close() }
            runCatching {
                if (!process.waitFor(1_200L, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                }
            }
        }
    }
}
