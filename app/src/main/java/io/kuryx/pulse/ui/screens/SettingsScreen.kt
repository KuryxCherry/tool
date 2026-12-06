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
    val calibration by viewModel.calibration.collectAsStateWithLifecycle()
    val overlayCfg by viewModel.overlayConfig.collectAsStateWithLifecycle()
    val xposedStatus by viewModel.xposedStatus.collectAsStateWithLifecycle()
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
                            text = "环境隐蔽自检",
                            style = MaterialTheme.typography.titleLargeEmphasized,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    StealthItemRow(
                        label = "无常驻 Root 守护进程",
                        detail = if (stealth.rootWorkerRunning) "仅当前活跃采样会话占用单条 su 管道" else "空闲态零 su 进程"
                    )
                    StealthItemRow(
                        label = "单域 LSPosed 注入",
                        detail = "仅声明 system 作用域，不向任何三方或敏感应用进程注入代码"
                    )
                    StealthItemRow(
                        label = "无外部载荷落地",
                        detail = "未向 /data/local/tmp 或系统分区释放任何二进制文件"
                    )
                    StealthItemRow(
                        label = "无本地端口与无障碍监听",
                        detail = "零 Socket 监听、零 AccessibilityService、文件读写全走系统 SAF"
                    )
                    StealthItemRow(
                        label = "当前帧率与前台识别通道",
                        detail = "${stealth.fpsSourceLabel} · ${if (stealth.usingUsageStats) "使用情况访问（免 Root）" else "按需窗口焦点回退"}"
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
                    Text("基础权限状态", style = MaterialTheme.typography.titleMediumEmphasized)

                    PermissionRow(
                        title = "悬浮窗显示权限",
                        subtitle = "用于在游戏中展示帧率、功耗与计时胶囊",
                        granted = hasOverlayPermission,
                        onGrant = onRequestOverlayPermission
                    )
                    PermissionRow(
                        title = "应用使用情况访问",
                        subtitle = "授予后识别前台软件无需轮询系统窗口，更省电隐蔽",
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
