package io.kuryx.pulse.core

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import java.util.concurrent.ConcurrentHashMap

class ForegroundTracker(private val context: Context) {

    private val usageStatsManager =
        context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
    private val appOpsManager =
        context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
    private val packageManager = context.packageManager

    private val labelCache = ConcurrentHashMap<String, String>()

    @Volatile
    private var lastKnownPkg: String = ""

    @Volatile
    private var lastQueryMs: Long = 0L

    fun hasUsageStatsPermission(): Boolean {
        val ops = appOpsManager ?: return false
        val mode = ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun resolveForegroundFromUsageStats(lookbackMs: Long = 30_000L): String? {
        if (!hasUsageStatsPermission()) return null
        val usm = usageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val prevQuery = lastQueryMs
        val startMs = if (prevQuery <= 0L || (now - prevQuery) > 60_000L) {
            (now - lookbackMs).coerceAtLeast(0L)
        } else {
            (prevQuery - 500L).coerceAtLeast(0L)
        }
        lastQueryMs = now
        val events = usm.queryEvents(startMs, now) ?: return lastKnownPkg.ifEmpty { null }
        val event = UsageEvents.Event()
        var latestPkg = ""
        var latestTs = 0L

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED && event.timeStamp >= latestTs) {
                val pkg = event.packageName ?: continue
                if (pkg != "com.android.systemui") {
                    latestPkg = pkg
                    latestTs = event.timeStamp
                }
            }
        }
        if (latestPkg.isNotEmpty()) {
            lastKnownPkg = latestPkg
        }
        return lastKnownPkg.ifEmpty { null }
    }

    fun updateFallbackPackage(pkg: String) {
        if (pkg.isNotEmpty() && pkg != "com.android.systemui") {
            lastKnownPkg = pkg
        }
    }

    fun currentPackage(): String = lastKnownPkg

    fun resolveAppLabel(packageName: String): String {
        if (packageName.isBlank()) return "未知应用"
        labelCache[packageName]?.let { return it }
        val label = try {
            val info = packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            packageManager.getApplicationLabel(info).toString().ifBlank { shortPackageName(packageName) }
        } catch (_: Throwable) {
            try {
                @Suppress("DEPRECATION")
                val info = packageManager.getApplicationInfo(packageName, 0)
                packageManager.getApplicationLabel(info).toString().ifBlank { shortPackageName(packageName) }
            } catch (_: Throwable) {
                shortPackageName(packageName)
            }
        }
        labelCache[packageName] = label
        return label
    }

    private fun shortPackageName(pkg: String): String {
        val parts = pkg.split('.')
        return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else pkg
    }
}
