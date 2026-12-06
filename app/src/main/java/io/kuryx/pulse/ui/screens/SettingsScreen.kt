@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.kuryx.pulse.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Shield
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kuryx.pulse.core.CurrentUnitMode
import io.kuryx.pulse.core.HudViewMode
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
    val keepAliveStatus by viewModel.keepAliveStatus.collectAsStateWithLifecycle()
    val keepAliveMessage by viewModel.keepAliveMessage.collectAsStateWithLifecycle()
    var showMechanismInfo by rememberSaveable { mutableStateOf(false) }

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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("详细拦截日志（调试用，默认关闭）", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "默认静默拦截以降低 LSPosed 刷盘开销；开启后按 60 秒窗口限频汇总输出",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = guardConfig.verboseGuardLog,
                            onCheckedChange = { viewModel.setVerboseGuardLog(it) }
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
                                text = "开启日用监测时，重启或应用更新后自动恢复后台监测",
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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Root + LSPosed 进程保活加固", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "自动加入 Doze 与后台白名单，并在监测进程被系统清理后由 system_server 自动拉起",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = monitorConfig.keepAliveEnabled,
                            onCheckedChange = { checked ->
                                viewModel.updateMonitorConfig { it.copy(keepAliveEnabled = checked) }
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val wlText = if (keepAliveStatus.ignoringBatteryOpt) "已加入" else "未加入"
                            val lsText = if (xposedStatus.active && xposedStatus.hasSystemScope) {
                                "已就绪"
                            } else {
                                "未连接"
                            }
                            Text(
                                text = "电池优化白名单: $wlText · LSPosed 守护: $lsText",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (keepAliveMessage != null) {
                                Text(
                                    text = keepAliveMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(onClick = { viewModel.hardenKeepAliveNow() }) {
                            Icon(Icons.Rounded.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("立即加固保活")
                        }
                    }
                    if (keepAliveMessage != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { viewModel.clearKeepAliveMessage() }) {
                                Text("知道了")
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
                    Text("基础权限状态", style = MaterialTheme.typography.titleMediumEmphasized)

                    PermissionRow(
                        title = "悬浮窗显示权限",
                        subtitle = "用于在游戏中展示帧率、功耗与点按记录胶囊",
                        granted = hasOverlayPermission,
                        onGrant = onRequestOverlayPermission
                    )
                    PermissionRow(
                        title = "应用使用情况访问",
                        subtitle = "授予后日用监测可按前台软件统计耗电",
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
                                checked = overlayCfg.viewMode == mode,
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
                        text = "精简胶囊仅单行；硬件扩展附带 CPU/GPU/SoC/RSS；详细面板另附全路温度、内存与实时热点线程",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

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

        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showMechanismInfo = !showMechanismInfo },
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerLow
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
                        Text(
                            text = "运行机制与环境信息",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Icon(
                            imageVector = if (showMechanismInfo) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = "展开详情",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    AnimatedVisibility(visible = showMechanismInfo) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            StealthItemRow(
                                label = "独立监测进程 (:monitor)",
                                detail = "采样服务与悬浮窗运行于 :monitor 进程，与界面隔离以降低内存常驻"
                            )
                            StealthItemRow(
                                label = "日用采集路径",
                                detail = "亮屏走系统 BatteryManager 采样，息屏改用硬件库仑计差值且不唤醒 CPU"
                            )
                            StealthItemRow(
                                label = "游戏按需 Root 通道",
                                detail = if (stealth.rootWorkerRunning) {
                                    "当前游戏悬浮窗活跃，占用单条按需 su 管道；关闭悬浮窗即释放"
                                } else {
                                    "未开启游戏悬浮窗时无 su 常驻进程"
                                }
                            )
                            StealthItemRow(
                                label = "单域 LSPosed 注入",
                                detail = "仅作用域勾选 system 框架，不向三方应用注入代码"
                            )
                            StealthItemRow(
                                label = "帧率与前台来源",
                                detail = "${stealth.fpsSourceLabel} · ${if (stealth.usingUsageStats) "使用情况访问" else "整机统计（建议授使用情况访问）"}"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StealthItemRow(label: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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
