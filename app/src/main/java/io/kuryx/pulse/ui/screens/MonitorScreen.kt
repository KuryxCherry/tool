@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.kuryx.pulse.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kuryx.pulse.core.HudViewMode
import io.kuryx.pulse.core.formatMah
import io.kuryx.pulse.ui.PulseViewModel
import io.kuryx.pulse.ui.components.DualMetricSparkline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun MonitorScreen(
    viewModel: PulseViewModel,
    hasOverlayPermission: Boolean,
    hasUsagePermission: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onRequestUsagePermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dailyMonitoring by viewModel.dailyMonitoring.collectAsStateWithLifecycle()
    val gameOverlayActive by viewModel.gameOverlayActive.collectAsStateWithLifecycle()
    val monitorConfig by viewModel.monitorConfig.collectAsStateWithLifecycle()
    val dailySummary by viewModel.dailySummary.collectAsStateWithLifecycle()
    val sample by viewModel.latestSample.collectAsStateWithLifecycle()
    val recState by viewModel.recordingState.collectAsStateWithLifecycle()
    val stealth by viewModel.stealthStatus.collectAsStateWithLifecycle()
    val selectedPresetSec by viewModel.selectedTimedSec.collectAsStateWithLifecycle()
    val cycleFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    val toggleColors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            val containerColor = if (dailyMonitoring) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            }
            val contentColor = if (dailyMonitoring) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = containerColor
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "日用功耗常驻监测",
                                style = MaterialTheme.typography.titleMediumEmphasized,
                                color = contentColor
                            )
                            Text(
                                text = if (dailyMonitoring) {
                                    "后台监测运行中 · 息屏自动统计待机"
                                } else {
                                    "开启后后台记录亮屏、待机与软件耗电"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = contentColor.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = dailyMonitoring,
                            onCheckedChange = { viewModel.setDailyMonitorEnabled(it) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column {
                            Text(
                                text = String.format(Locale.US, "%.2f W", sample.powerW),
                                style = MaterialTheme.typography.displaySmallEmphasized.merge(
                                    TextStyle(fontFeatureSettings = "tnum")
                                ),
                                color = contentColor
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%.0f mA · %.2f V · %d%% · %.1f°C",
                                    abs(sample.currentMa),
                                    sample.voltageV,
                                    sample.batteryPercent,
                                    sample.batteryTempC
                                ),
                                style = MaterialTheme.typography.labelMedium.merge(
                                    TextStyle(fontFeatureSettings = "tnum")
                                ),
                                color = contentColor.copy(alpha = 0.82f)
                            )
                        }
                        AssistChip(
                            onClick = { viewModel.refreshBatterySnapshotIfIdle() },
                            label = {
                                Text(
                                    when {
                                        sample.isCharging -> "充电暂停"
                                        dailyMonitoring -> "放电统计中"
                                        else -> "点击刷新"
                                    }
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (sample.isCharging) {
                                        Icons.Rounded.BatteryChargingFull
                                    } else {
                                        Icons.Rounded.Bolt
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DailyMetricCell(
                            title = "亮屏均功",
                            value = String.format(Locale.US, "%.2f W", dailySummary.screenOnAvgPowerW),
                            subtitle = formatDurationShort(dailySummary.screenOnSeconds),
                            modifier = Modifier.weight(1f)
                        )
                        DailyMetricCell(
                            title = "息屏待机",
                            value = if (dailySummary.screenOffSeconds > 1.0) {
                                String.format(Locale.US, "%.0f mA", dailySummary.screenOffAvgCurrentMa)
                            } else {
                                "--"
                            },
                            subtitle = formatDurationShort(dailySummary.screenOffSeconds),
                            modifier = Modifier.weight(1f)
                        )
                        DailyMetricCell(
                            title = "累计耗电",
                            value = formatMah(dailySummary.totalChargeMah),
                            subtitle = String.format(
                                Locale.US,
                                "峰值 %.1f°C",
                                maxOf(dailySummary.maxBatteryTempC, sample.batteryTempC)
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (dailySummary.trackingSinceMs > 0L) {
                        val battRangeText = if (dailySummary.startBatteryPercent > 0) {
                            val curPct = sample.batteryPercent.takeIf { it > 0 } ?: dailySummary.endBatteryPercent
                            " · 电量 ${dailySummary.startBatteryPercent}% → $curPct%"
                        } else {
                            ""
                        }
                        Text(
                            text = "本轮自 ${cycleFmt.format(Date(dailySummary.trackingSinceMs))}$battRangeText",
                            style = MaterialTheme.typography.labelSmall.merge(
                                TextStyle(fontFeatureSettings = "tnum")
                            ),
                            color = contentColor.copy(alpha = 0.8f)
                        )
                    }

                    if (dailySummary.recentPowerPoints.size >= 2) {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                        ) {
                            DualMetricSparkline(
                                powerPoints = dailySummary.recentPowerPoints,
                                fpsPoints = emptyList(),
                                heightDp = 104,
                                showFps = false,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    if (!hasUsagePermission) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "授予「使用情况访问」可免 Root 按软件归因耗电",
                                style = MaterialTheme.typography.labelSmall,
                                color = contentColor.copy(alpha = 0.85f),
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onRequestUsagePermission) {
                                Text("去授权")
                            }
                        }
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "游戏功耗监测",
                                style = MaterialTheme.typography.titleMediumEmphasized
                            )
                            Text(
                                text = "点击开启悬浮窗 → 轻点悬浮窗开始记录 → 再点保存",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { viewModel.probeOnce() }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "探测帧率节点")
                        }
                    }

                    if (!hasOverlayPermission) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "需要先授予悬浮窗权限才能在游戏中展示控制胶囊",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                FilledTonalButton(onClick = onRequestOverlayPermission) {
                                    Text("去授权")
                                }
                            }
                        }
                    } else if (!gameOverlayActive) {
                        Button(
                            onClick = { viewModel.startGameOverlay() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PictureInPictureAlt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("开启游戏悬浮窗")
                        }
                    } else {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (sample.fps > 0.0) {
                                            if (sample.frameTimeMs > 0.0) {
                                                String.format(Locale.US, "%.1f FPS · %.1f ms", sample.fps, sample.frameTimeMs)
                                            } else {
                                                String.format(Locale.US, "%.1f FPS", sample.fps)
                                            }
                                        } else {
                                            "-- FPS"
                                        },
                                        style = MaterialTheme.typography.headlineSmallEmphasized.merge(
                                            TextStyle(fontFeatureSettings = "tnum")
                                        ),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%.2f W · 电池 %.1f°C · SoC %.1f°C",
                                            sample.powerW,
                                            sample.batteryTempC,
                                            sample.socTempC
                                        ),
                                        style = MaterialTheme.typography.labelMedium.merge(
                                            TextStyle(fontFeatureSettings = "tnum")
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "帧率来源: ${stealth.fpsSourceLabel} · 前台: ${sample.foregroundLabel.ifBlank { "桌面 / 系统" }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (sample.cpuFreqMhz.isNotEmpty() || sample.gpuFreqMhz > 0) {
                                    val cpuDesc = if (sample.cpuFreqMhz.isNotEmpty()) {
                                        val freqs = sample.cpuFreqMhz.joinToString("/") { mhz ->
                                            if (mhz > 0) String.format(Locale.US, "%.1fG", mhz / 1000.0) else "-"
                                        }
                                        "CPU $freqs (${String.format(Locale.US, "%.0f%%", sample.cpuLoadPct)})"
                                    } else {
                                        ""
                                    }
                                    val gpuDesc = if (sample.gpuFreqMhz > 0) {
                                        "GPU ${sample.gpuFreqMhz}M ${String.format(Locale.US, "%.0f%%", sample.gpuLoadPct)}"
                                    } else {
                                        ""
                                    }
                                    val gpuT = if (sample.gpuTempC > 0.0) {
                                        String.format(Locale.US, "GPU %.1f°C", sample.gpuTempC)
                                    } else {
                                        ""
                                    }
                                    val schedDesc = if (sample.schedActive) {
                                        "调度 ${sample.schedMode} Perf ${sample.schedPerf} (${sample.schedBottleneck})"
                                    } else {
                                        ""
                                    }
                                    Text(
                                        text = listOf(cpuDesc, gpuDesc, gpuT, schedDesc)
                                            .filter { it.isNotEmpty() }
                                            .joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall.merge(
                                            TextStyle(fontFeatureSettings = "tnum")
                                        ),
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (sample.procRssMb > 0.0 || sample.sysMemAvailMb > 0.0) {
                                    val memDesc = buildList {
                                        if (sample.procRssMb > 0.0) {
                                            add(String.format(Locale.US, "RSS %.0f MB", sample.procRssMb))
                                        }
                                        if (sample.procThreads > 0) {
                                            add("${sample.procThreads} 线程")
                                        }
                                        if (sample.sysMemAvailMb > 0.0) {
                                            add(String.format(Locale.US, "系统可用 %.1f GB", sample.sysMemAvailMb / 1024.0))
                                        }
                                    }.joinToString(" · ")
                                    Text(
                                        text = memDesc,
                                        style = MaterialTheme.typography.labelSmall.merge(
                                            TextStyle(fontFeatureSettings = "tnum")
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (sample.topThreads.isNotEmpty()) {
                                    val hotLine = sample.topThreads.take(3).joinToString(" · ") { t ->
                                        "${t.name} ${t.cpuPct.roundToInt()}%@C${t.cpuCore}"
                                    }
                                    Text(
                                        text = "热点线程: $hotLine",
                                        style = MaterialTheme.typography.labelSmall.merge(
                                            TextStyle(fontFeatureSettings = "tnum")
                                        ),
                                        color = MaterialTheme.colorScheme.tertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (recState.isRecording) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "正在记录: ${recState.targetLabel}",
                                        style = MaterialTheme.typography.titleSmallEmphasized,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val timeDesc = if (recState.plannedDurationSec > 0) {
                                        "${recState.elapsedSec}s / ${recState.plannedDurationSec}s"
                                    } else {
                                        "手动计时 ${recState.elapsedSec}s"
                                    }
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%s · 均帧 %.1f · 均功 %.2f W",
                                            timeDesc,
                                            recState.currentAvgFps,
                                            recState.currentAvgPowerW
                                        ),
                                        style = MaterialTheme.typography.bodySmall.merge(
                                            TextStyle(fontFeatureSettings = "tnum")
                                        ),
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    if (recState.plannedDurationSec > 0) {
                                        val progress = (recState.elapsedSec.toFloat() / recState.plannedDurationSec.coerceAtLeast(1))
                                            .coerceIn(0f, 1f)
                                        LinearWavyProgressIndicator(
                                            progress = { progress },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    } else {
                                        LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (recState.isRecording) viewModel.stopRecording() else viewModel.startRecording()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (recState.isRecording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (recState.isRecording) "结束并保存" else "开始记录")
                            }
                            OutlinedButton(
                                onClick = { viewModel.stopGameOverlay() }
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("关闭悬浮窗")
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Text(
                        text = "记录时长模式",
                        style = MaterialTheme.typography.labelLarge
                    )
                    val presets = listOf(0 to "手动", 180 to "3m", 300 to "5m", 600 to "10m")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        presets.forEachIndexed { idx, (sec, label) ->
                            val shapes = when (idx) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                presets.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            }
                            ToggleButton(
                                checked = selectedPresetSec == sec,
                                onCheckedChange = { viewModel.setTimedDurationPreset(sec) },
                                shapes = shapes,
                                colors = toggleColors,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(label, maxLines = 1)
                            }
                        }
                    }

                    Text(
                        text = "游戏采样周期",
                        style = MaterialTheme.typography.labelLarge
                    )
                    val intervals = listOf(500L to "0.5s", 1000L to "1s", 2000L to "2s")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        intervals.forEachIndexed { idx, (ms, label) ->
                            val shapes = when (idx) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                intervals.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            }
                            ToggleButton(
                                checked = monitorConfig.gameIntervalMs == ms,
                                onCheckedChange = {
                                    viewModel.updateMonitorConfig { cfg -> cfg.copy(gameIntervalMs = ms) }
                                },
                                shapes = shapes,
                                colors = toggleColors,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(label, maxLines = 1)
                            }
                        }
                    }

                    Text(
                        text = "悬浮窗视图模式",
                        style = MaterialTheme.typography.labelLarge
                    )
                    val hudModes = HudViewMode.entries
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        hudModes.forEachIndexed { idx, mode ->
                            val shapes = when (idx) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                hudModes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            }
                            ToggleButton(
                                checked = monitorConfig.overlayConfig.viewMode == mode,
                                onCheckedChange = {
                                    viewModel.updateOverlayConfig {
                                        it.copy(
                                            viewMode = mode,
                                            compactMode = mode == HudViewMode.COMPACT
                                        )
                                    }
                                },
                                shapes = shapes,
                                colors = toggleColors,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(mode.label, maxLines = 1)
                            }
                        }
                    }
                    Text(
                        text = "游戏中长按悬浮窗亦可循环切换视图模式",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("锁定穿透（游戏防误触）", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = monitorConfig.overlayConfig.locked,
                            onCheckedChange = { locked ->
                                viewModel.updateOverlayConfig { it.copy(locked = locked) }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DailyMetricCell(
    title: String,
    value: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMediumEmphasized.merge(
                    TextStyle(fontFeatureSettings = "tnum")
                ),
                maxLines = 1
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.merge(
                    TextStyle(fontFeatureSettings = "tnum")
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

private fun formatDurationShort(totalSeconds: Double): String {
    val sec = totalSeconds.toLong().coerceAtLeast(0L)
    val h = sec / 3600L
    val m = (sec % 3600L) / 60L
    val s = sec % 60L
    return when {
        h > 0L -> "${h}h ${m}m"
        m > 0L -> "${m}m ${s}s"
        else -> "${s}s"
    }
}
