@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.kuryx.pulse.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kuryx.pulse.core.CurrentUnitMode
import io.kuryx.pulse.ui.PulseViewModel
import java.util.Locale

@Composable
fun SettingsScreen(
    viewModel: PulseViewModel,
    hasOverlayPermission: Boolean,
    hasUsagePermission: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onRequestUsagePermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    val stealth by viewModel.stealthStatus.collectAsStateWithLifecycle()
    val monitorConfig by viewModel.monitorConfig.collectAsStateWithLifecycle()
    val calibration = monitorConfig.calibration
    val overlayCfg = monitorConfig.overlayConfig
    val xposedStatus by viewModel.xposedStatus.collectAsStateWithLifecycle()
    val guardConfig by viewModel.guardConfig.collectAsStateWithLifecycle()
    val guardBusy by viewModel.guardBusy.collectAsStateWithLifecycle()
    val guardMessage by viewModel.guardMessage.collectAsStateWithLifecycle()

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
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "LSPosed 模块状态",
                            style = MaterialTheme.typography.titleMediumEmphasized
                        )
                    }
                    Text(
                        text = if (xposedStatus.active) {
                            "${xposedStatus.frameworkName} ${xposedStatus.frameworkVersion} · API ${xposedStatus.apiVersion}"
                        } else {
                            "尚未激活模块（请于 LSPosed 启用 Pulse 并仅勾选系统框架）"
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = if (xposedStatus.active) {
                            "系统框架作用域：${if (xposedStatus.hasSystemScope) "已勾选 (system)" else "未勾选"}"
                        } else {
                            "未激活时性能监测、刷写与 Root 应用冻结功能仍可正常使用"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (guardMessage != null) {
                        Text(
                            text = guardMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (xposedStatus.active) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!xposedStatus.hasSystemScope) {
                                FilledTonalButton(
                                    onClick = { viewModel.requestSystemScope() },
                                    enabled = !guardBusy
                                ) {
                                    Text("申请系统作用域")
                                }
                            } else if (xposedStatus.supportsHotReload) {
                                FilledTonalButton(
                                    onClick = { viewModel.hotReloadXposed() },
                                    enabled = !guardBusy
                                ) {
                                    Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("热重载系统模块")
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("划卡自动回冻（可选，默认关闭）", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "开启后，在 Pulse 内启动的已追踪应用划卡退出时自动重新冻结",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = guardConfig.autoRefreezeEnabled,
                            onCheckedChange = { viewModel.setAutoRefreezeEnabled(it) }
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "低占用与环境隐蔽自检",
                            style = MaterialTheme.typography.titleLargeEmphasized,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    StealthItemRow(
                        label = "独立轻量监测进程 (:monitor)",
                        detail = "日用采样与游戏悬浮窗运行于独立 :monitor 进程，不加载 Compose 界面、图标缓存与 LSPosed 桥接"
                    )
                    StealthItemRow(
                        label = "日用零 Root · 息屏零唤醒",
                        detail = "日用监测纯走系统 BatteryManager 与息屏硬件库仑计差值，零 su 进程、零 dumpsys"
                    )
                    StealthItemRow(
                        label = "游戏按需 Root 通道",
                        detail = if (stealth.rootWorkerRunning) {
                            "当前游戏悬浮窗活跃，占用单条按需 su 管道；关闭悬浮窗即刻释放"
                        } else {
                            "未开启游戏悬浮窗时零 su 驻留"
                        }
                    )
                    StealthItemRow(
                        label = "单域 LSPosed 注入",
                        detail = "仅声明 system 作用域，不向任何三方或敏感应用进程注入代码"
                    )
                    StealthItemRow(
                        label = "无外部载荷与监听端口",
                        detail = "未向 /data/local/tmp 释放二进制，零 Socket 监听、零 AccessibilityService"
                    )
                    StealthItemRow(
                        label = "帧率与前台识别通道",
                        detail = "${stealth.fpsSourceLabel} · ${if (stealth.usingUsageStats) "使用情况访问（免 Root）" else "仅整机统计（建议授使用情况访问）"}"
                    )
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
                    Text("日用常驻监测设置", style = MaterialTheme.typography.titleMediumEmphasized)

                    Text(
                        text = "日用亮屏采样周期",
                        style = MaterialTheme.typography.labelLarge
                    )
                    val dailyIntervals = listOf(3000L to "3s", 5000L to "5s", 10000L to "10s", 15000L to "15s")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        dailyIntervals.forEachIndexed { idx, (ms, label) ->
                            val shapes = when (idx) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                dailyIntervals.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            }
                            ToggleButton(
                                checked = monitorConfig.dailyIntervalMs == ms,
                                onCheckedChange = {
                                    viewModel.updateMonitorConfig { cfg -> cfg.copy(dailyIntervalMs = ms) }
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
                            Text("通知栏显示当前与平均功耗", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "复用采样结果按间隔节流刷新，息屏后自动停止刷新以降低唤醒",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = monitorConfig.showPowerInNotification,
                            onCheckedChange = { checked ->
                                viewModel.updateMonitorConfig { it.copy(showPowerInNotification = checked) }
                            }
                        )
                    }

                    if (monitorConfig.showPowerInNotification) {
                        Text(
                            text = "通知栏刷新间隔",
                            style = MaterialTheme.typography.labelLarge
                        )
                        val notifIntervals = listOf(5000L to "5s", 10000L to "10s", 15000L to "15s", 30000L to "30s")
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                        ) {
                            notifIntervals.forEachIndexed { idx, (ms, label) ->
                                val shapes = when (idx) {
                                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    notifIntervals.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                }
                                ToggleButton(
                                    checked = monitorConfig.notifIntervalMs == ms,
                                    onCheckedChange = {
                                        viewModel.updateMonitorConfig { cfg -> cfg.copy(notifIntervalMs = ms) }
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
                            text = "实际刷新周期不快于亮屏采样周期，内容未变化时不重复推送",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("充电后自动归档并重置日用记录", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "插电并拔掉电源后自动将上一轮记录存入历史列表，并开始新一轮统计",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = monitorConfig.autoResetAfterCharge,
                            onCheckedChange = { checked ->
                                viewModel.updateMonitorConfig { it.copy(autoResetAfterCharge = checked) }
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("开机自动恢复日用监测", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "仅在日用监测已开启时，开机完成后自动拉起轻量统计",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = monitorConfig.startDailyOnBoot,
                            onCheckedChange = { checked ->
                                viewModel.updateMonitorConfig { it.copy(startDailyOnBoot = checked) }
                            }
                        )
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
                    Text("基础权限状态", style = MaterialTheme.typography.titleMediumEmphasized)

                    PermissionRow(
                        title = "悬浮窗显示权限",
                        subtitle = "用于在游戏中展示帧率、功耗与点按记录胶囊",
                        granted = hasOverlayPermission,
                        onGrant = onRequestOverlayPermission
                    )
                    PermissionRow(
                        title = "应用使用情况访问",
                        subtitle = "授予后日用监测可按前台软件统计耗电且零 Root 轮询",
                        granted = hasUsagePermission,
                        onGrant = onRequestUsagePermission
                    )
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
                    Text("功耗单位与电芯校准", style = MaterialTheme.typography.titleMediumEmphasized)
                    Text(
                        text = "电流单位模式",
                        style = MaterialTheme.typography.labelLarge
                    )
                    val unitModes = CurrentUnitMode.entries
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        unitModes.forEachIndexed { idx, mode ->
                            val shapes = when (idx) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                unitModes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            }
                            ToggleButton(
                                checked = calibration.currentUnitMode == mode,
                                onCheckedChange = {
                                    viewModel.updateCalibration { it.copy(currentUnitMode = mode) }
                                },
                                shapes = shapes,
                                colors = toggleColors,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(mode.label)
                            }
                        }
                    }

                    Text(
                        text = "电池串联倍率（双电芯快充机型可设为 2x）",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        listOf(1 to "单电芯 1x", 2 to "双电芯 2x").forEachIndexed { idx, (mult, label) ->
                            val shapes = if (idx == 0) {
                                ButtonGroupDefaults.connectedLeadingButtonShapes()
                            } else {
                                ButtonGroupDefaults.connectedTrailingButtonShapes()
                            }
                            ToggleButton(
                                checked = calibration.cellMultiplier == mult,
                                onCheckedChange = {
                                    viewModel.updateCalibration { it.copy(cellMultiplier = mult) }
                                },
                                shapes = shapes,
                                colors = toggleColors,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(label)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("反转电流符号", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "仅用于对齐部分机型电流正负号显示",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = calibration.invertCurrentSign,
                            onCheckedChange = { checked ->
                                viewModel.updateCalibration { it.copy(invertCurrentSign = checked) }
                            }
                        )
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
                    Text("悬浮窗样式与防误触", style = MaterialTheme.typography.titleMediumEmphasized)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("紧凑单行胶囊", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "关闭后在第二行补充电流、电压、SoC 温度与前台应用",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = overlayCfg.compactMode,
                            onCheckedChange = { compact ->
                                viewModel.updateOverlayConfig { it.copy(compactMode = compact) }
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (overlayCfg.locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text("锁定穿透（游戏防误触）", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "开启后悬浮窗完全透传触摸事件，不影响游戏操作",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = overlayCfg.locked,
                            onCheckedChange = { locked ->
                                viewModel.updateOverlayConfig { it.copy(locked = locked) }
                            }
                        )
                    }

                    Column {
                        Text(
                            text = String.format(Locale.US, "背景透明度: %d%%", (overlayCfg.alpha * 100).toInt()),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Slider(
                            value = overlayCfg.alpha,
                            onValueChange = { a -> viewModel.updateOverlayConfig { it.copy(alpha = a) } },
                            valueRange = 0.4f..1.0f
                        )
                    }

                    Column {
                        Text(
                            text = String.format(Locale.US, "文字缩放: %.1fx", overlayCfg.textScale),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Slider(
                            value = overlayCfg.textScale,
                            onValueChange = { s -> viewModel.updateOverlayConfig { it.copy(textScale = s) } },
                            valueRange = 0.85f..1.35f
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StealthItemRow(label: String, detail: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(16.dp)
        )
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLargeEmphasized,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
            )
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onGrant: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        if (granted) {
            Text(
                text = "已授权",
                style = MaterialTheme.typography.labelLargeEmphasized,
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            FilledTonalButton(onClick = onGrant) {
                Text("去设置")
            }
        }
    }
}
