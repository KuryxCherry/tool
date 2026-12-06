package io.kuryx.pulse.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.kuryx.pulse.core.TelemetryStore
import io.kuryx.pulse.guard.PulseXposedBridge

class DailyActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_STOP_DAILY_FROM_NOTIF = "io.kuryx.pulse.ACTION_STOP_DAILY_FROM_NOTIF"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_STOP_DAILY_FROM_NOTIF) return
        PulseXposedBridge.init(context.applicationContext)
        PulseXposedBridge.setDailyKeepAlive(false)
        val store = TelemetryStore(context.applicationContext)
        val cfg = store.loadMonitorConfig()
        if (cfg.dailyEnabled) {
            store.saveMonitorConfig(cfg.copy(dailyEnabled = false))
        }
        runCatching { MonitorService.stopDailyMonitor(context.applicationContext) }
    }
}
