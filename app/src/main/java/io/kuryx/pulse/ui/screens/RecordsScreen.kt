@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.kuryx.pulse.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kuryx.pulse.core.AppPowerStat
import io.kuryx.pulse.core.BenchmarkSession
import io.kuryx.pulse.core.DailyHistoryRecord
import io.kuryx.pulse.core.DailyPowerSummary
import io.kuryx.pulse.core.formatMah
import io.kuryx.pulse.ui.PulseViewModel
import io.kuryx.pulse.ui.components.AppIconCache
import io.kuryx.pulse.ui.components.ChartSeries
import io.kuryx.pulse.ui.components.DualMetricSparkline
import io.kuryx.pulse.ui.components.FrameTimeDistributionBar
import io.kuryx.pulse.ui.components.MultiSeriesChart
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
    val dailySummary by viewModel.dailySummary.collectAsStateWithLifecycle()
    val dailyHistory by viewModel.dailyHistory.collectAsStateWithLifecycle()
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
                Text("本轮日用 (${appStats.size})", maxLines = 1)
            }
            ToggleButton(
                checked = subTab == 1,
                onCheckedChange = { subTab = 1 },
                shapes = ButtonGroupDefaults.connectedMiddleButtonShapes(),
                colors = toggleColors,
                modifier = Modifier.weight(1f)
            ) {
                Text("历史 (${dailyHistory.size})", maxLines = 1)
            }
            ToggleButton(
                checked = subTab == 2,
                onCheckedChange = { subTab = 2 },
                shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                colors = toggleColors,
                modifier = Modifier.weight(1f)
            ) {
                Text("游戏 (${sessions.size})", maxLines = 1)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        when (subTab) {
            0 -> {
                val hasAnyDailyData = appStats.isNotEmpty() || dailySummary.totalEnergyMwh > 0.0 ||
                    dailySummary.totalChargeMah > 0.0 ||
                    dailySummary.screenOnSeconds > 0.0 || dailySummary.screenOffSeconds > 0.0
                val maxCharge = appStats.maxOfOrNull { it.effectiveChargeMah }?.coerceAtLeast(0.5) ?: 0.5

                LazyColumn(
                    contentPadding = PaddingValues(top = 2.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        DailySummaryOverviewCard(
                            summary = dailySummary,
                            canClear = hasAnyDailyData,
                            canExport = appStats.isNotEmpty(),
                            onArchive = { viewModel.archiveAndResetDaily() },
                            onClear = { viewModel.clearAppStats() },
                            onExportCsv = {
                                viewModel.prepareAppStatsCsv(appStats)
                                onExportCsv("pulse_daily_power_${System.currentTimeMillis()}.csv")
                            }
                        )
                    }

                    if (appStats.isEmpty()) {
                        item {
                            EmptyPlaceholder(
                                title = "暂无本轮分应用功耗归因",
                                body = "开启「日用功耗常驻监测」并授予使用情况访问权限后，放电期间将按前台应用自动统计平均瓦数、峰值功耗与总耗电量。"
                            )
                        }
                    } else {
                        items(appStats, key = { it.packageName }) { item ->
                            AppPowerStatCard(item = item, maxChargeMah = maxCharge)
                        }
                    }
                }
            }
            1 -> {
                if (dailyHistory.isEmpty()) {
                    EmptyPlaceholder(
                        title = "暂无日用历史归档",
                        body = "开启日用常驻监测并启用「充电后自动归档并重置」后，每次插电充完拔掉电源时，上一轮日用功耗汇总与软件榜单会自动归档到此处；也可以在「本轮日用」中手动归档。"
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(top = 2.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "共 ${dailyHistory.size} 轮日用归档",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(onClick = { viewModel.clearDailyHistory() }) {
                                    Text("清空历史")
                                }
                            }
                        }
                        items(dailyHistory, key = { it.id }) { record ->
                            DailyHistoryCard(
                                record = record,
                                onExportCsv = {
                                    viewModel.prepareDailyHistoryCsv(record)
                                    onExportCsv("pulse_history_${record.id}.csv")
                                },
                                onDelete = { viewModel.deleteDailyHistoryRecord(record.id) }
                            )
                        }
                    }
                }
            }
            else -> {
                if (sessions.isEmpty()) {
                    EmptyPlaceholder(
                        title = "暂无游戏记录",
                        body = "在监测页开启游戏悬浮窗并轻点开始记录，再次轻点结束保存后，即可查看帧率波动、CPU/GPU 频载、温升与调度细节。"
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(sessions, key = { it.id }) { session ->
                            BenchmarkSessionCard(
                                session = session,
                                tuningSummaryProvider = { viewModel.buildSessionTuningSummary(session) },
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
}

@Composable
private fun DailySummaryOverviewCard(
    summary: DailyPowerSummary,
    canClear: Boolean,
    canExport: Boolean,
    onArchive: () -> Unit,
    onClear: () -> Unit,
    onExportCsv: () -> Unit
) {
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
                        text = "本轮日用功耗汇总",
                        style = MaterialTheme.typography.titleMediumEmphasized
                    )
                    if (summary.trackingSinceMs > 0L) {
                        val battText = if (summary.startBatteryPercent > 0) {
                            val endPct = if (summary.endBatteryPercent > 0) {
                                summary.endBatteryPercent
                            } else {
                                summary.startBatteryPercent
                            }
                            " · 电量 ${summary.startBatteryPercent}% → $endPct%"
                        } else {
                            ""
                        }
                        Text(
                            text = "${dateFmt.format(Date(summary.trackingSinceMs))} 起$battText",
                            style = MaterialTheme.typography.labelSmall.merge(
                                TextStyle(fontFeatureSettings = "tnum")
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = "总耗电 ${formatMah(summary.totalChargeMah)}",
                    style = MaterialTheme.typography.titleSmallEmphasized.merge(
                        TextStyle(fontFeatureSettings = "tnum")
                    ),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SessionStatPill(
                    label = "亮屏均功",
                    value = String.format(Locale.US, "%.2f W", summary.screenOnAvgPowerW),
                    modifier = Modifier.weight(1f)
                )
                SessionStatPill(
                    label = "亮屏时长",
                    value = formatRecordDuration(summary.screenOnSeconds),
                    modifier = Modifier.weight(1f)
                )
                SessionStatPill(
                    label = "息屏待机",
                    value = if (summary.screenOffSeconds > 1.0) {
                        String.format(Locale.US, "%.0f mA", summary.screenOffAvgCurrentMa)
                    } else {
                        "--"
                    },
                    modifier = Modifier.weight(1f)
                )
                SessionStatPill(
                    label = "息屏时长",
                    value = formatRecordDuration(summary.screenOffSeconds),
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = String.format(
                    Locale.US,
                    "亮屏 %s · 息屏 %s · 最高 %.1f°C · 充电后自动归档",
                    formatMah(summary.effectiveScreenOnMah),
                    formatMah(summary.effectiveScreenOffMah),
                    summary.maxBatteryTempC
                ),
                style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onClear, enabled = canClear) {
                    Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("清空")
                }
                Spacer(modifier = Modifier.width(4.dp))
                OutlinedButton(onClick = onArchive, enabled = canClear) {
                    Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("归档本轮")
                }
                Spacer(modifier = Modifier.width(6.dp))
                FilledTonalButton(onClick = onExportCsv, enabled = canExport) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("导出 CSV")
                }
            }
        }
    }
}

@Composable
private fun DailyHistoryCard(
    record: DailyHistoryRecord,
    onExportCsv: () -> Unit,
    onDelete: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val fullFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    val summary = record.summary
    val diff = record.endBatteryPercent - record.startBatteryPercent
    val diffLabel = when {
        record.startBatteryPercent <= 0 -> ""
        diff < 0 -> " (${diff}%)"
        diff > 0 -> " (+${diff}%)"
        else -> " (0%)"
    }
    val battRange = if (record.startBatteryPercent > 0) {
        "电量 ${record.startBatteryPercent}% → ${record.endBatteryPercent}%$diffLabel"
    } else {
        "电量变化未记录"
    }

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
                        text = "${fullFmt.format(Date(record.startedAtMs))} ~ ${fullFmt.format(Date(record.endedAtMs))}",
                        style = MaterialTheme.typography.titleMediumEmphasized.merge(
                            TextStyle(fontFeatureSettings = "tnum")
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$battRange · ${record.triggerReason} · ${record.appStats.size} 应用",
                        style = MaterialTheme.typography.labelSmall.merge(
                            TextStyle(fontFeatureSettings = "tnum")
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "展开详情"
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SessionStatPill(
                    label = "亮屏均功",
                    value = String.format(Locale.US, "%.2f W", summary.screenOnAvgPowerW),
                    modifier = Modifier.weight(1f)
                )
                SessionStatPill(
                    label = "亮屏时长",
                    value = formatRecordDuration(summary.screenOnSeconds),
                    modifier = Modifier.weight(1f)
                )
                SessionStatPill(
                    label = "息屏待机",
                    value = if (summary.screenOffSeconds > 1.0) {
                        String.format(Locale.US, "%.0f mA", summary.screenOffAvgCurrentMa)
                    } else {
                        "--"
                    },
                    modifier = Modifier.weight(1f)
                )
                SessionStatPill(
                    label = "总耗电",
                    value = formatMah(summary.totalChargeMah),
                    modifier = Modifier.weight(1f)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (summary.recentPowerPoints.size >= 2) {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLowest
                        ) {
                            DualMetricSparkline(
                                powerPoints = summary.recentPowerPoints,
                                fpsPoints = emptyList(),
                                heightDp = 100,
                                showFps = false,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    if (record.appStats.isNotEmpty()) {
                        val maxAppCharge = record.appStats.maxOfOrNull { it.effectiveChargeMah }?.coerceAtLeast(0.5) ?: 0.5
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            record.appStats.take(10).forEach { app ->
                                Surface(
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainerLowest
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            AppPackageIcon(packageName = app.packageName)
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = app.label,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = String.format(
                                                        Locale.US,
                                                        "峰值 %.2f W · 耗电 %s · %s",
                                                        app.peakPowerW,
                                                        formatMah(app.effectiveChargeMah),
                                                        formatRecordDuration(app.totalSeconds)
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall.merge(
                                                        TextStyle(fontFeatureSettings = "tnum")
                                                    ),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                text = String.format(Locale.US, "%.2f W", app.avgPowerW),
                                                style = MaterialTheme.typography.titleSmallEmphasized.merge(
                                                    TextStyle(fontFeatureSettings = "tnum")
                                                ),
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { (app.effectiveChargeMah / maxAppCharge).toFloat().coerceIn(0.03f, 1f) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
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
                FilledTonalButton(onClick = onExportCsv, enabled = record.appStats.isNotEmpty()) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("导出 CSV")
                }
            }
        }
    }
}

@Composable
private fun AppPowerStatCard(item: AppPowerStat, maxChargeMah: Double) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppPackageIcon(packageName = item.packageName)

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

                Text(
                    text = String.format(Locale.US, "%.2f W", item.avgPowerW),
                    style = MaterialTheme.typography.titleLargeEmphasized.merge(
                        TextStyle(fontFeatureSettings = "tnum")
                    ),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            LinearProgressIndicator(
                progress = { (item.effectiveChargeMah / maxChargeMah).toFloat().coerceIn(0.03f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = String.format(Locale.US, "峰值 %.2f W · 耗电 %s", item.peakPowerW, formatMah(item.effectiveChargeMah)),
                    style = MaterialTheme.typography.labelMedium.merge(TextStyle(fontFeatureSettings = "tnum")),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = formatRecordDuration(item.totalSeconds),
                    style = MaterialTheme.typography.labelMedium.merge(TextStyle(fontFeatureSettings = "tnum")),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AppPackageIcon(packageName: String) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(
        initialValue = AppIconCache.getCached(packageName),
        key1 = packageName
    ) {
        if (value == null) {
            value = AppIconCache.loadIcon(context, packageName)
        }
    }

    val img = bitmap
    if (img != null) {
        Image(
            bitmap = img,
            contentDescription = null,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Android,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun BenchmarkSessionCard(
    session: BenchmarkSession,
    tuningSummaryProvider: () -> String,
    onExportCsv: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var metricTab by remember { mutableIntStateOf(0) }
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    val toggleColors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer
    )

    val metricViews = remember(session.hasSchedulerTelemetry) {
        buildList {
            add(0 to "帧功")
            add(1 to "线程")
            add(2 to "CPU")
            add(3 to "内存")
            add(4 to "GPU")
            add(5 to "温度")
            if (session.hasSchedulerTelemetry) add(6 to "调度")
        }
    }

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
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppPackageIcon(packageName = session.targetPkg)
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = session.targetLabel,
                            style = MaterialTheme.typography.titleMediumEmphasized,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (session.hasSchedulerTelemetry && session.schedulerMode.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = session.schedulerMode,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = "${dateFmt.format(Date(session.startedAtMs))} · ${session.durationSec}s · ${session.samples.size} 样本 (${session.sampleIntervalMs}ms)",
                        style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "展开参数详情"
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SessionStatPill("均帧", String.format(Locale.US, "%.1f", session.avgFps), Modifier.weight(1f))
                SessionStatPill("1% Low", String.format(Locale.US, "%.1f", session.low1PctFps), Modifier.weight(1f))
                SessionStatPill("均功", String.format(Locale.US, "%.2f W", session.avgPowerW), Modifier.weight(1f))
                SessionStatPill("能效", String.format(Locale.US, "%.1f F/W", session.fpsPerWatt), Modifier.weight(1f))
            }

            val gpuDesc = if (session.avgGpuFreqMhz > 0.0) {
                String.format(Locale.US, " · GPU %.0fM/%.0f%%", session.avgGpuFreqMhz, session.avgGpuLoadPct)
            } else {
                ""
            }
            val gpuTempDesc = if (session.peakGpuTempC > 0.0) {
                String.format(Locale.US, "/GPU %.1f°C", session.peakGpuTempC)
            } else {
                ""
            }
            val p95Desc = if (session.p95FrameTimeMs > 0.0) {
                String.format(Locale.US, " · P95 %.1fms", session.p95FrameTimeMs)
            } else {
                ""
            }
            val rssDesc = if (session.peakProcRssMb > 0.0) {
                String.format(Locale.US, " · RSS %.0fM", session.peakProcRssMb)
            } else {
                ""
            }
            Text(
                text = String.format(
                    Locale.US,
                    "5%%Low %.1f · σ %.2f · 掉帧 %.1f%% · 峰值 %.2f W · SoC %.1f°C%s%s%s%s",
                    session.low5PctFps,
                    session.fpsStdDev,
                    session.dropRatioPct,
                    session.peakPowerW,
                    session.peakSocTempC,
                    gpuTempDesc,
                    gpuDesc,
                    p95Desc,
                    rssDesc
                ),
                style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val hottest = session.hotThreads.firstOrNull()
            if (hottest != null) {
                Text(
                    text = String.format(
                        Locale.US,
                        "最热线程: %s 均 %.0f%% / 峰 %.0f%% · 主核 C%d (%s)",
                        hottest.name,
                        hottest.avgCpuPct,
                        hottest.peakCpuPct,
                        hottest.primaryCore,
                        hottest.clusterDist
                    ),
                    style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        metricViews.forEachIndexed { idx, (tabId, label) ->
                            val shapes = when (idx) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                metricViews.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            }
                            ToggleButton(
                                checked = metricTab == tabId,
                                onCheckedChange = { metricTab = tabId },
                                shapes = shapes,
                                colors = toggleColors
                            ) {
                                Text(label, maxLines = 1)
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            when (metricTab) {
                                0 -> {
                                    DualMetricSparkline(
                                        powerPoints = session.samples.map { it.powerW },
                                        fpsPoints = session.samples.map { it.fps },
                                        heightDp = 128
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        SessionStatPill(
                                            "5% Low",
                                            String.format(Locale.US, "%.1f", session.low5PctFps),
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "帧率范围",
                                            String.format(Locale.US, "%.0f~%.0f", session.minFps, session.maxFps),
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "帧率 σ",
                                            String.format(Locale.US, "%.2f", session.fpsStdDev),
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "严重掉帧",
                                            String.format(Locale.US, "%.1f%%", session.severeDropRatioPct),
                                            Modifier.weight(1f)
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        SessionStatPill(
                                            "功耗 σ",
                                            String.format(Locale.US, "%.2f W", session.powerStdDevW),
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "峰值功耗",
                                            String.format(Locale.US, "%.2f W", session.peakPowerW),
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "总耗电",
                                            formatMah(session.effectiveChargeMah),
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "Jank",
                                            "${session.totalJankFrames}",
                                            Modifier.weight(1f)
                                        )
                                    }
                                    if (session.avgFrameTimeMs > 0.0) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                        Text(
                                            text = String.format(
                                                Locale.US,
                                                "帧时间分布 · 均 %.1fms · 峰 %.1fms · σ %.2f · 毛刺 %d (严重 %d)",
                                                session.avgFrameTimeMs,
                                                session.maxFrameTimeMs,
                                                session.frameTimeStdDevMs,
                                                session.stutterCount,
                                                session.severeStutterCount
                                            ),
                                            style = MaterialTheme.typography.labelMedium.merge(
                                                TextStyle(fontFeatureSettings = "tnum")
                                            ),
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            SessionStatPill("P50", String.format(Locale.US, "%.1fms", session.p50FrameTimeMs), Modifier.weight(1f))
                                            SessionStatPill("P90", String.format(Locale.US, "%.1fms", session.p90FrameTimeMs), Modifier.weight(1f))
                                            SessionStatPill("P95", String.format(Locale.US, "%.1fms", session.p95FrameTimeMs), Modifier.weight(1f))
                                            SessionStatPill("P99", String.format(Locale.US, "%.1fms", session.p99FrameTimeMs), Modifier.weight(1f))
                                        }
                                        if (session.frameTimeBuckets.isNotEmpty()) {
                                            FrameTimeDistributionBar(buckets = session.frameTimeBuckets)
                                        }
                                    }
                                    if (session.hitchEvents.isNotEmpty()) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                        Text(
                                            text = "掉帧毛刺时间对齐 (Top ${session.hitchEvents.size})",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        session.hitchEvents.forEach { h ->
                                            val throttleTag = if (h.cpuThrottled) " · CPU限频" else ""
                                            val gpuTag = if (h.gpuFreqMhz > 0) " · GPU ${h.gpuFreqMhz}M" else ""
                                            val rssTag = if (h.procRssMb > 0.0) String.format(Locale.US, " · RSS %.0fM", h.procRssMb) else ""
                                            val thTag = if (h.topThread.isNotEmpty()) " · ${h.topThread}" else ""
                                            Text(
                                                text = String.format(
                                                    Locale.US,
                                                    "%.0fs · %.1f FPS (%.1fms) · %.1fW · SoC %.0f°C%s%s%s%s",
                                                    h.elapsedSec,
                                                    h.fps,
                                                    h.frameTimeMs,
                                                    h.powerW,
                                                    h.socTempC,
                                                    throttleTag,
                                                    gpuTag,
                                                    rssTag,
                                                    thTag
                                                ),
                                                style = MaterialTheme.typography.labelSmall.merge(
                                                    TextStyle(fontFeatureSettings = "tnum")
                                                ),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                1 -> {
                                    if (session.hotThreads.isNotEmpty()) {
                                        Text(
                                            text = if (session.avgProcThreads > 0.0) {
                                                String.format(Locale.US, "Top 热点线程与核驻留 · 平均 %.0f 线程", session.avgProcThreads)
                                            } else {
                                                "Top 热点线程与核心驻留"
                                            },
                                            style = MaterialTheme.typography.labelMedium.merge(
                                                TextStyle(fontFeatureSettings = "tnum")
                                            ),
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        session.hotThreads.forEach { t ->
                                            Surface(
                                                modifier = Modifier.fillMaxWidth(),
                                                shape = MaterialTheme.shapes.medium,
                                                color = MaterialTheme.colorScheme.surfaceContainerLow
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = t.name,
                                                            style = MaterialTheme.typography.labelLarge,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text(
                                                            text = String.format(
                                                                Locale.US,
                                                                "均 %.1f%% · 峰 %.1f%% · C%d",
                                                                t.avgCpuPct,
                                                                t.peakCpuPct,
                                                                t.primaryCore
                                                            ),
                                                            style = MaterialTheme.typography.labelSmall.merge(
                                                                TextStyle(fontFeatureSettings = "tnum")
                                                            ),
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                    }
                                                    LinearProgressIndicator(
                                                        progress = { (t.avgCpuPct / 100.0).toFloat().coerceIn(0.03f, 1f) },
                                                        modifier = Modifier.fillMaxWidth()
                                                    )
                                                    Text(
                                                        text = String.format(
                                                            Locale.US,
                                                            "集群分布 %s · ≥80%%高载 %.0f%% · 命中 %d 次",
                                                            t.clusterDist.ifBlank { "C${t.primaryCore}" },
                                                            t.highLoadRatioPct,
                                                            t.sampleCount
                                                        ),
                                                        style = MaterialTheme.typography.labelSmall.merge(
                                                            TextStyle(fontFeatureSettings = "tnum")
                                                        ),
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        Text(
                                            text = "本次录制未采集到前台热点线程数据",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                2 -> {
                                    val clusterCount = maxOf(
                                        session.clusterSummaries.size,
                                        session.samples.maxOfOrNull { it.cpuFreqMhz.size } ?: 0
                                    )
                                    val clusterColors = listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.tertiary,
                                        MaterialTheme.colorScheme.secondary,
                                        Color(0xFFE57373)
                                    )
                                    if (clusterCount > 0 && session.samples.any { it.cpuFreqMhz.isNotEmpty() }) {
                                        val series = (0 until clusterCount).map { idx ->
                                            val label = session.clusterSummaries.getOrNull(idx)?.label ?: "C$idx"
                                            ChartSeries(
                                                label = label,
                                                points = session.samples.map { s ->
                                                    s.cpuFreqMhz.getOrElse(idx) { 0 }.toDouble()
                                                },
                                                color = clusterColors[idx % clusterColors.size],
                                                unit = "M"
                                            )
                                        }
                                        MultiSeriesChart(
                                            series = series,
                                            heightDp = 128,
                                            sharedScale = true,
                                            minScaleFloor = 500.0,
                                            showZeroBaseline = true
                                        )
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                        Text(
                                            text = String.format(Locale.US, "整机 CPU 平均负载 %.1f%%", session.avgCpuLoadPct),
                                            style = MaterialTheme.typography.labelMedium.merge(
                                                TextStyle(fontFeatureSettings = "tnum")
                                            ),
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        session.clusterSummaries.forEach { cs ->
                                            Text(
                                                text = String.format(
                                                    Locale.US,
                                                    "%s · 均 %.0f MHz · 峰 %d/%d MHz · 限频 %.1f%% · 负载 %.1f%%",
                                                    cs.label,
                                                    cs.avgFreqMhz,
                                                    cs.maxFreqMhz,
                                                    cs.hardwareMaxMhz,
                                                    cs.throttleRatioPct,
                                                    cs.avgLoadPct
                                                ),
                                                style = MaterialTheme.typography.labelSmall.merge(
                                                    TextStyle(fontFeatureSettings = "tnum")
                                                ),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = "本次录制未采集到 CPU 集群频点与负载波动数据",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                3 -> {
                                    if (session.samples.any { it.procRssMb > 0.0 || it.sysMemAvailMb > 0.0 }) {
                                        val memSeries = buildList {
                                            if (session.samples.any { it.procRssMb > 0.0 }) {
                                                add(
                                                    ChartSeries(
                                                        label = "进程RSS",
                                                        points = session.samples.map { it.procRssMb },
                                                        color = MaterialTheme.colorScheme.primary,
                                                        unit = "M"
                                                    )
                                                )
                                            }
                                            if (session.samples.any { it.sysMemAvailMb > 0.0 }) {
                                                add(
                                                    ChartSeries(
                                                        label = "系统可用",
                                                        points = session.samples.map { it.sysMemAvailMb },
                                                        color = MaterialTheme.colorScheme.tertiary,
                                                        unit = "M"
                                                    )
                                                )
                                            }
                                        }
                                        MultiSeriesChart(
                                            series = memSeries,
                                            heightDp = 128,
                                            sharedScale = false,
                                            minScaleFloor = 128.0,
                                            showZeroBaseline = false
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            SessionStatPill(
                                                "平均 RSS",
                                                String.format(Locale.US, "%.0f M", session.avgProcRssMb),
                                                Modifier.weight(1f)
                                            )
                                            SessionStatPill(
                                                "峰值 RSS",
                                                String.format(Locale.US, "%.0f M", session.peakProcRssMb),
                                                Modifier.weight(1f)
                                            )
                                            SessionStatPill(
                                                "RSS 变化",
                                                String.format(Locale.US, "%+.0f M", session.rssDeltaMb),
                                                Modifier.weight(1f)
                                            )
                                            SessionStatPill(
                                                "最低可用",
                                                if (session.minSysMemAvailMb > 0.0) {
                                                    String.format(Locale.US, "%.1f G", session.minSysMemAvailMb / 1024.0)
                                                } else {
                                                    "--"
                                                },
                                                Modifier.weight(1f)
                                            )
                                        }
                                        if (session.avgProcThreads > 0.0) {
                                            Text(
                                                text = String.format(
                                                    Locale.US,
                                                    "RSS 区间 %.0f ~ %.0f MB · 平均活跃线程数 %.0f",
                                                    session.minProcRssMb,
                                                    session.peakProcRssMb,
                                                    session.avgProcThreads
                                                ),
                                                style = MaterialTheme.typography.labelSmall.merge(
                                                    TextStyle(fontFeatureSettings = "tnum")
                                                ),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = "本次录制未采集到进程内存 RSS 与系统可用内存数据",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                4 -> {
                                    if (session.samples.any { it.gpuFreqMhz > 0 || it.gpuLoadPct > 0.0 }) {
                                        MultiSeriesChart(
                                            series = listOf(
                                                ChartSeries(
                                                    label = "GPU频率",
                                                    points = session.samples.map { it.gpuFreqMhz.toDouble() },
                                                    color = MaterialTheme.colorScheme.primary,
                                                    unit = "M"
                                                ),
                                                ChartSeries(
                                                    label = "GPU负载",
                                                    points = session.samples.map { it.gpuLoadPct },
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                    unit = "%"
                                                )
                                            ),
                                            heightDp = 128,
                                            sharedScale = false,
                                            minScaleFloor = 50.0,
                                            showZeroBaseline = true
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            SessionStatPill(
                                                "GPU 均频",
                                                String.format(Locale.US, "%.0f M", session.avgGpuFreqMhz),
                                                Modifier.weight(1f)
                                            )
                                            SessionStatPill(
                                                "GPU 峰值",
                                                "${session.peakGpuFreqMhz} M",
                                                Modifier.weight(1f)
                                            )
                                            SessionStatPill(
                                                "平均负载",
                                                String.format(Locale.US, "%.1f%%", session.avgGpuLoadPct),
                                                Modifier.weight(1f)
                                            )
                                            SessionStatPill(
                                                "峰值负载",
                                                String.format(Locale.US, "%.1f%%", session.peakGpuLoadPct),
                                                Modifier.weight(1f)
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = "本次录制未采集到 GPU 频载数据",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                5 -> {
                                    val tempSeries = buildList {
                                        if (session.samples.any { it.batteryTempC > 0.0 }) {
                                            add(
                                                ChartSeries(
                                                    label = "电池",
                                                    points = session.samples.map { it.batteryTempC },
                                                    color = MaterialTheme.colorScheme.primary,
                                                    unit = "°C"
                                                )
                                            )
                                        }
                                        if (session.samples.any { it.socTempC > 0.0 }) {
                                            add(
                                                ChartSeries(
                                                    label = "SoC",
                                                    points = session.samples.map { it.socTempC },
                                                    color = Color(0xFFEF5350),
                                                    unit = "°C"
                                                )
                                            )
                                        }
                                        if (session.samples.any { it.gpuTempC > 0.0 }) {
                                            add(
                                                ChartSeries(
                                                    label = "GPU",
                                                    points = session.samples.map { it.gpuTempC },
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                    unit = "°C"
                                                )
                                            )
                                        }
                                        if (session.samples.any { it.skinTempC > 0.0 }) {
                                            add(
                                                ChartSeries(
                                                    label = "壳温",
                                                    points = session.samples.map { it.skinTempC },
                                                    color = MaterialTheme.colorScheme.secondary,
                                                    unit = "°C"
                                                )
                                            )
                                        }
                                    }
                                    if (tempSeries.isNotEmpty()) {
                                        MultiSeriesChart(
                                            series = tempSeries,
                                            heightDp = 128,
                                            sharedScale = true,
                                            minScaleFloor = 5.0,
                                            showZeroBaseline = false
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        SessionStatPill(
                                            "电池均/峰",
                                            String.format(Locale.US, "%.1f/%.1f", session.avgBatteryTempC, session.peakBatteryTempC),
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "SoC 均/峰",
                                            String.format(Locale.US, "%.1f/%.1f", session.avgSocTempC, session.peakSocTempC),
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "GPU 均/峰",
                                            if (session.peakGpuTempC > 0.0) {
                                                String.format(Locale.US, "%.1f/%.1f", session.avgGpuTempC, session.peakGpuTempC)
                                            } else {
                                                "--"
                                            },
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "壳温峰值",
                                            if (session.peakSkinTempC > 0.0) {
                                                String.format(Locale.US, "%.1f°C", session.peakSkinTempC)
                                            } else {
                                                "--"
                                            },
                                            Modifier.weight(1f)
                                        )
                                    }
                                }
                                else -> {
                                    MultiSeriesChart(
                                        series = listOf(
                                            ChartSeries(
                                                label = "Frame",
                                                points = session.samples.map { it.schedFrameUs.toDouble() },
                                                color = MaterialTheme.colorScheme.primary,
                                                unit = "us"
                                            ),
                                            ChartSeries(
                                                label = "Exec",
                                                points = session.samples.map { it.schedExecUs.toDouble() },
                                                color = MaterialTheme.colorScheme.tertiary,
                                                unit = "us"
                                            ),
                                            ChartSeries(
                                                label = "Delay",
                                                points = session.samples.map { it.schedDelayUs.toDouble() },
                                                color = Color(0xFFEF5350),
                                                unit = "us"
                                            )
                                        ),
                                        heightDp = 128,
                                        sharedScale = true,
                                        minScaleFloor = 1000.0,
                                        showZeroBaseline = true
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        SessionStatPill(
                                            "均 Perf",
                                            String.format(Locale.US, "%.0f", session.avgSchedPerf),
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "Frame/Exec",
                                            String.format(Locale.US, "%.0f/%.0f", session.avgSchedFrameUs, session.avgSchedExecUs),
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "Delay/DQ",
                                            String.format(Locale.US, "%.0f/%.0f", session.avgSchedDelayUs, session.avgSchedDqWaitUs),
                                            Modifier.weight(1f)
                                        )
                                        SessionStatPill(
                                            "丢/预/救",
                                            "${session.schedDroppedTotal}/${session.schedPreRescuesTotal}/${session.schedRescuesTotal}",
                                            Modifier.weight(1f)
                                        )
                                    }
                                    if (session.schedBottleneckDist.isNotEmpty()) {
                                        Text(
                                            text = "瓶颈分布: ${session.schedBottleneckDist}",
                                            style = MaterialTheme.typography.labelSmall.merge(
                                                TextStyle(fontFeatureSettings = "tnum")
                                            ),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (session.envSnapshot.isNotEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLowest
                        ) {
                            Text(
                                text = "环境快照: ${session.envSnapshot}",
                                style = MaterialTheme.typography.labelSmall.merge(
                                    TextStyle(fontFeatureSettings = "tnum")
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = {
                        val summaryText = tuningSummaryProvider()
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Pulse Summary", summaryText))
                        Toast.makeText(context, "已复制调参摘要", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("复制摘要")
                }
                Spacer(modifier = Modifier.width(4.dp))
                TextButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("删除")
                }
                Spacer(modifier = Modifier.width(4.dp))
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
private fun SessionStatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLowest
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmallEmphasized.merge(
                    TextStyle(fontFeatureSettings = "tnum")
                ),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun EmptyPlaceholder(title: String, body: String) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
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

private fun formatRecordDuration(totalSeconds: Double): String {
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
