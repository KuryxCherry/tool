package io.kuryx.pulse

import android.app.Application
import io.kuryx.pulse.core.ForegroundTracker
import io.kuryx.pulse.core.TelemetryHub
import io.kuryx.pulse.core.TelemetryStore
import io.kuryx.pulse.guard.PulseXposedBridge

class PulseApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (getProcessName().endsWith(":monitor")) {
            return
        }

        PulseXposedBridge.init(this)

        val store = TelemetryStore(this)
        val tracker = ForegroundTracker(this)
        val config = store.loadMonitorConfig()
        TelemetryHub.updateMonitorConfig(config)
        TelemetryHub.updateDailyMonitoring(config.dailyEnabled)
        TelemetryHub.updateDailySummary(store.loadDailySummary())
        TelemetryHub.updateDailyHistory(store.loadDailyHistory())
        TelemetryHub.updateAppStats(store.loadAppStats().values.toList())
        TelemetryHub.updateSessions(store.loadSessions())
        TelemetryHub.updateStealthStatus(
            TelemetryHub.stealthStatus.value.copy(
                usingUsageStats = tracker.hasUsageStatsPermission(),
                dailyActive = config.dailyEnabled
            )
        )
    }
}
