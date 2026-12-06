package io.kuryx.pulse.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import io.kuryx.pulse.core.KeepAliveHelper
import io.kuryx.pulse.core.TelemetryStore

class DailyBootReceiver : BroadcastReceiver() {

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_HTC_QUICKBOOT = "com.htc.intent.action.QUICKBOOT_POWERON"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val supported = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == ACTION_QUICKBOOT_POWERON ||
            action == ACTION_HTC_QUICKBOOT
        if (!supported) return

        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (um != null && !um.isUserUnlocked) return

        val cfg = TelemetryStore(context).loadMonitorConfig()
        val shouldStart = if (action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            cfg.dailyEnabled
        } else {
            cfg.dailyEnabled && cfg.startDailyOnBoot
        }
        if (!shouldStart) return

        val startedDirect = runCatching {
            MonitorService.reviveDailyMonitor(context)
            true
        }.getOrDefault(false)

        if (!startedDirect) {
            val pendingResult = goAsync()
            Thread {
                try {
                    KeepAliveHelper.startMonitorViaRoot(MonitorService.ACTION_REVIVE_DAILY)
                } finally {
                    runCatching { pendingResult.finish() }
                }
            }.apply {
                isDaemon = true
                start()
            }
        }
    }
}
