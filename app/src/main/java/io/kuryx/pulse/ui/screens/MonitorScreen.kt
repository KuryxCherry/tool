@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.kuryx.pulse.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kuryx.pulse.ui.PulseViewModel
import io.kuryx.pulse.ui.components.DualMetricSparkline
import io.kuryx.pulse.ui.components.ExpressiveMetricTile
import java.util.Locale
import kotlin.math.abs

@Composable
fun MonitorScreen(
    viewModel: PulseViewModel,
    hasOverlayPermission: Boolean,
    onRequestOverlayPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isMonitoring by viewModel.isMonitoring.collectAsStateWithLifecycle()
    val sample by viewModel.latestSample.collectAsStateWithLifecycle()
    val history by viewModel.historySamples.collectAsStateWithLifecycle()
    val recState by viewModel.recordingState.collectAsStateWithLifecycle()
    val calibration by viewModel.calibration.collectAsStateWithLifecycle()
    val overlayCfg by viewModel.overlayConfig.collectAsStateWithLifecycle()
    val caps by viewModel.capabilities.collectAsStateWithLifecycle()
    val selectedPresetSec by viewModel.selectedTimedSec.collectAsStateWithLifecycle()

    val toggleColors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer
    )

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isMonitoring) "实时监测运行中" else "Root 管道已休眠",
                                    style = MaterialTheme.typography.titleMediumEmphasized,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = if (isMonitoring) {
                                        "当前前台: ${sample.foregroundLabel.ifBlank { "桌面 / 系统" }}"
                                    } else {
                                        "无常驻守护进程，点击下方启动按需采样"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            AssistChip(
                                onClick = { viewModel.probeOnce() },
                                label = { Text("${sample.batteryPercent}%") },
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
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Column {
                                Text(
                                    text = "整机瞬时功耗",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                                )
                                Text(
                                    text = String.format(Locale.US, "%.2f W", sample.powerW),
                                    style = MaterialTheme.typography.displayMediumEmphasized.merge(
                                        TextStyle(fontFeatureSettings = "tnum")
                                    ),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "实时帧率",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                                )
                                Text(
                                    text = if (sample.fps > 0.0) {
                                        String.format(Locale.US, "%.1f FPS", sample.fps)
                                    } else {
                                        "-- FPS"
                                    },
                                    style = MaterialTheme.typography.headlineLargeEmphasized.merge(
                                        TextStyle(fontFeatureSettings = "tnum")
                                    ),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%.0f mA · %.2f V · %s",
                                    abs(sample.currentMa),
                                    sample.voltageV,
                                    if (sample.isCharging) "充电中" else "放电计入功耗"
                                ),
                                style = MaterialTheme.typography.labelMedium.merge(
                                    TextStyle(fontFeatureSettings = "tnum")
                                ),
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "电池 %.1f°C · SoC %.1f°C",
                                    sample.batteryTempC,
                                    sample.socTempC
                                ),
                                style = MaterialTheme.typography.labelMedium.merge(
                                    TextStyle(fontFeatureSettings = "tnum")
                                ),
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }

            if (!hasOverlayPermission) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "需要悬浮窗权限",
                                    style = MaterialTheme.typography.titleSmallEmphasized,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Text(
                                    text = "用于在游戏中悬浮显示帧率与功耗状态",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            FilledTonalButton(onClick = onRequestOverlayPermission) {
                                Text("去授权")
                            }
                        }
                    }
                }
            }

            item {
                AnimatedVisibility(visible = recState.isRecording) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "正在录制: ${recState.targetLabel}",
                                        style = MaterialTheme.typography.titleMediumEmphasized,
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
                                }
                                FilledTonalButton(onClick = { viewModel.stopRecording() }) {
                                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("结束保存")
                                }
                            }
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
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ExpressiveMetricTile(
                        title = "电芯电流 / 电压",
                        value = String.format(Locale.US, "%.0f mA", abs(sample.currentMa)),
                        subtitle = String.format(Locale.US, "%.3f V · 倍率 %dx", sample.voltageV, calibration.cellMultiplier),
                        accentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    ExpressiveMetricTile(
                        title = "热状态",
                        value = String.format(Locale.US, "%.1f °C", sample.batteryTempC),
                        subtitle = if (sample.socTempC > 0.0) {
                            String.format(Locale.US, "SoC %.1f °C", sample.socTempC)
                        } else {
                            "未检测到 SoC 节点"
                        },
                        accentColor = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    DualMetricSparkline(
                        powerPoints = history.map { it.powerW },
                        fpsPoints = history.map { it.fps },
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }

            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "定时帧率测试时长",
                            style = MaterialTheme.typography.titleSmallEmphasized
                        )
                        val presets = listOf(0 to "手动", 180 to "3m", 300 to "5m", 600 to "10m", 900 to "15m")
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

                        Spacer(modifier = Modifier.height(2.dp))

                        Text(
                            text = "采样周期",
                            style = MaterialTheme.typography.titleSmallEmphasized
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
                                    checked = calibration.sampleIntervalMs == ms,
                                    onCheckedChange = {
                                        viewModel.updateCalibration { it.copy(sampleIntervalMs = ms) }
                                    },
                                    shapes = shapes,
                                    colors = toggleColors,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(label, maxLines = 1)
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "帧率来源: ${caps.fpsSource.label}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "原始节点: cur=${sample.rawCurrent} / vol=${sample.rawVoltage}",
                                    style = MaterialTheme.typography.labelSmall.merge(
                                        TextStyle(fontFeatureSettings = "tnum")
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { viewModel.probeOnce() }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "探测节点")
                            }
                        }
                    }
                }
            }
        }

        HorizontalFloatingToolbar(
            expanded = true,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp),
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(),
            floatingActionButton = {
                FloatingToolbarDefaults.VibrantFloatingActionButton(
                    onClick = {
                        if (isMonitoring) viewModel.stopMonitor() else viewModel.startMonitor()
                    }
                ) {
                    Icon(
                        imageVector = if (isMonitoring) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = if (isMonitoring) "停止监测" else "启动监测"
                    )
                }
            }
        ) {
            IconButton(
                onClick = {
                    if (!hasOverlayPermission) {
                        onRequestOverlayPermission()
                    } else {
                        viewModel.toggleOverlay(!overlayCfg.enabled)
                    }
                }
            ) {
                Icon(
                    imageVector = if (overlayCfg.enabled) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                    contentDescription = "切换悬浮窗"
                )
            }
            IconButton(
                onClick = {
                    if (recState.isRecording) viewModel.stopRecording() else viewModel.startRecording()
                }
            ) {
                Icon(
                    imageVector = if (recState.isRecording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                    tint = if (recState.isRecording) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    contentDescription = if (recState.isRecording) "结束录制" else "开始录制"
                )
            }
            IconButton(
                onClick = {
                    viewModel.updateOverlayConfig { it.copy(compactMode = !it.compactMode) }
                }
            ) {
                Icon(
                    imageVector = Icons.Rounded.Layers,
                    contentDescription = "切换紧凑/详细悬浮窗"
                )
            }
        }
    }
}
