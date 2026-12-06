@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.kuryx.pulse.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kuryx.pulse.core.AppPowerStat
import io.kuryx.pulse.core.BenchmarkSession
import io.kuryx.pulse.ui.PulseViewModel
import io.kuryx.pulse.ui.components.DualMetricSparkline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecordsScreen(
    viewModel: PulseViewModel,
    onExportCsv: (defaultFileName: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val appStats by viewModel.appStats.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    var subTab by rememberSaveable { mutableIntStateOf(0) }

    val toggleColors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
        ) {
            ToggleButton(
                checked = subTab == 0,
                onCheckedChange = { subTab = 0 },
                shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                colors = toggleColors,
                modifier = Modifier.weight(1f)
            ) {
                Text("软件功耗 (${appStats.size})")
            }
            ToggleButton(
                checked = subTab == 1,
                onCheckedChange = { subTab = 1 },
                shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                colors = toggleColors,
                modifier = Modifier.weight(1f)
            ) {
                Text("游戏测试 (${sessions.size})")
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (subTab == 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "放电态按前台包名统计",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        onClick = { viewModel.clearAppStats() },
                        enabled = appStats.isNotEmpty()
                    ) {
                        Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("清空")
                    }
                    FilledTonalButton(
                        onClick = {
                            viewModel.prepareAppStatsCsv(appStats)
                            onExportCsv("pulse_app_power_${System.currentTimeMillis()}.csv")
                        },
                        enabled = appStats.isNotEmpty()
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("导出 CSV")
                    }
                }
            }

            if (appStats.isEmpty()) {
                EmptyPlaceholder(
                    title = "暂无软件功耗统计",
                    body = "开启监测并在未充电状态下使用手机后，将按前台应用自动统计平均瓦数、峰值功耗与总耗电量。"
                )
            } else {
                val maxEnergy = appStats.maxOfOrNull { it.energyMwh }?.coerceAtLeast(1.0) ?: 1.0
                LazyColumn(
                    contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(appStats, key = { it.packageName }) { item ->
                        AppPowerStatCard(item = item, maxEnergyMwh = maxEnergy)
                    }
                }
            }
        } else {
            if (sessions.isEmpty()) {
                EmptyPlaceholder(
                    title = "暂无游戏帧率记录",
                    body = "在监测页选择定时时长并点击录制，或在悬浮窗轻触开启录制，完成后自动生成均帧、1% Low 帧与能效比报告。"
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(sessions, key = { it.id }) { session ->
                        BenchmarkSessionCard(
                            session = session,
                            onExportCsv = {
                                viewModel.prepareSessionCsv(session)
                                val safePkg = session.targetPkg.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                onExportCsv("pulse_${safePkg}_${session.id}.csv")
                            },
                            onDelete = { viewModel.deleteSession(session.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppPowerStatCard(item: AppPowerStat, maxEnergyMwh: Double) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = item.packageName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = String.format(Locale.US, "%.2f W", item.avgPowerW),
                    style = MaterialTheme.typography.titleLargeEmphasized.merge(
                        TextStyle(fontFeatureSettings = "tnum")
                    ),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            LinearProgressIndicator(
                progress = { (item.energyMwh / maxEnergyMwh).toFloat().coerceIn(0.03f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val mins = item.totalSeconds / 60.0
                val durationLabel = if (mins >= 1.0) {
                    String.format(Locale.US, "%.1f min", mins)
                } else {
                    String.format(Locale.US, "%.0f s", item.totalSeconds)
                }
                Text(
                    text = String.format(Locale.US, "峰值 %.2f W · 耗电 %.1f mWh", item.peakPowerW, item.energyMwh),
                    style = MaterialTheme.typography.labelMedium.merge(TextStyle(fontFeatureSettings = "tnum")),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = String.format(Locale.US, "%s · %.1f FPS", durationLabel, item.avgFps),
                    style = MaterialTheme.typography.labelMedium.merge(TextStyle(fontFeatureSettings = "tnum")),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun BenchmarkSessionCard(
    session: BenchmarkSession,
    onExportCsv: () -> Unit,
    onDelete: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = session.targetLabel,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${dateFmt.format(Date(session.startedAtMs))} · 时长 ${session.durationSec}s · ${session.samples.size} 样本",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "展开曲线"
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SessionStatPill("均帧", String.format(Locale.US, "%.1f", session.avgFps))
                SessionStatPill("1% Low", String.format(Locale.US, "%.1f", session.low1PctFps))
                SessionStatPill("均功", String.format(Locale.US, "%.2f W", session.avgPowerW))
                SessionStatPill("能效", String.format(Locale.US, "%.1f F/W", session.fpsPerWatt))
            }

            Text(
                text = String.format(
                    Locale.US,
                    "峰值功耗 %.2f W · 掉帧率 %.1f%% · 温度峰值 电池 %.1f°C / SoC %.1f°C",
                    session.peakPowerW,
                    session.dropRatioPct,
                    session.peakBatteryTempC,
                    session.peakSocTempC
                ),
                style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            AnimatedVisibility(visible = expanded) {
                DualMetricSparkline(
                    powerPoints = session.samples.map { it.powerW },
                    fpsPoints = session.samples.map { it.fps },
                    heightDp = 128
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("删除")
                }
                Spacer(modifier = Modifier.width(6.dp))
                FilledTonalButton(onClick = onExportCsv) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("导出 CSV")
                }
            }
        }
    }
}

@Composable
private fun SessionStatPill(label: String, value: String) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLowest
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmallEmphasized.merge(
                    TextStyle(fontFeatureSettings = "tnum")
                ),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun EmptyPlaceholder(title: String, body: String) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMediumEmphasized)
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
