package io.kuryx.pulse.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.kuryx.pulse.core.TelemetryStore

class DailyBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val cfg = TelemetryStore(context).loadMonitorConfig()
        if (cfg.dailyEnabled && cfg.startDailyOnBoot) {
            runCatching { MonitorService.startDailyMonitor(context) }
        }
    }
}
