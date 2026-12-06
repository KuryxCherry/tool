package io.kuryx.pulse.core

import android.content.Context
import android.os.PowerManager
import io.kuryx.pulse.guard.GuardContract

data class KeepAliveStatus(
    val ignoringBatteryOpt: Boolean = false,
    val hasUsageStats: Boolean = false,
    val rootHardened: Boolean = false
)

object KeepAliveHelper {

    fun checkStatus(context: Context): KeepAliveStatus {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoring = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        val usage = ForegroundTracker(context).hasUsageStatsPermission()
        return KeepAliveStatus(
            ignoringBatteryOpt = ignoring,
            hasUsageStats = usage,
            rootHardened = ignoring && usage
        )
    }

    fun hardenWithRoot(packageName: String = GuardContract.SELF_PACKAGE): Pair<Boolean, String> {
        if (!GuardContract.isValidPackageName(packageName)) {
            return false to "包名无效"
        }
        val script = """
            id -u
            PKG=${RootPipe.shellQuote(packageName)}
            dumpsys deviceidle whitelist +"${'$'}PKG" >/dev/null 2>&1 || true
            cmd appops set "${'$'}PKG" RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true
            cmd appops set "${'$'}PKG" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true
            cmd appops set "${'$'}PKG" START_FOREGROUND allow >/dev/null 2>&1 || true
            cmd appops set "${'$'}PKG" GET_USAGE_STATS allow >/dev/null 2>&1 || true
            am set-standby-bucket "${'$'}PKG" active >/dev/null 2>&1 || true
            dumpsys deviceidle whitelist | grep -q ",${'$'}PKG," && echo "WL=1" || echo "WL=0"
        """.trimIndent()

        val result = RootPipe.runOnce(script, timeoutMs = 8_000L)
        val lines = result.stdout.lines()
        if (lines.firstOrNull()?.trim() != "0") {
            return false to "未获取 Root 权限，保活加固失败"
        }
        val whitelisted = lines.any { it.trim() == "WL=1" }
        return if (whitelisted) {
            true to "已通过 Root 写入 Doze 白名单、后台与前台服务白名单及 active 活跃槽"
        } else {
            true to "已执行 Root 权限放行与活跃槽设置"
        }
    }

    fun startMonitorViaRoot(action: String): Boolean {
        val quotedAction = RootPipe.shellQuote(action)
        val res = RootPipe.runOnce(
            "am start-foreground-service -n io.kuryx.pulse/.service.MonitorService -a $quotedAction",
            timeoutMs = 6_000L
        )
        return res.isSuccess
    }
}
