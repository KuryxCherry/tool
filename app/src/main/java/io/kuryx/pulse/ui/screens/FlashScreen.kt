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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kuryx.pulse.core.BackupEntry
import io.kuryx.pulse.core.PartitionInfo
import io.kuryx.pulse.core.RebootMode
import io.kuryx.pulse.ui.PulseViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FlashScreen(
    viewModel: PulseViewModel,
    onPickImageFile: () -> Unit,
    onExportBackupFile: (defaultName: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.flashState.collectAsStateWithLifecycle()
    var restoreConfirmTarget by remember { mutableStateOf<BackupEntry?>(null) }
    var showRebootDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (state.partitions.isEmpty() && !state.isScanning) {
            viewModel.inspectPartitions()
        }
    }

    val toggleColors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer
    )

    val activeSlot = state.deviceInfo.activeSlot
    val inactiveSlot = when (activeSlot) {
        "_a" -> "_b"
        "_b" -> "_a"
        else -> ""
    }
    val targetSlot = if (state.showInactiveSlot && inactiveSlot.isNotEmpty()) inactiveSlot else activeSlot

    val visiblePartitions = remember(
        state.partitions,
        state.showAllPartitions,
        state.showInactiveSlot,
        targetSlot
    ) {
        state.partitions.filter { part ->
            val typeMatch = state.showAllPartitions || part.isCommonSafe
            val slotMatch = if (state.deviceInfo.isAbDevice && part.slot.isNotEmpty() && targetSlot.isNotEmpty()) {
                part.slot == targetSlot
            } else {
                true
            }
            typeMatch && slotMatch
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.deviceInfo.model.ifBlank { "等待 Root 探测设备分区" },
                                style = MaterialTheme.typography.titleLargeEmphasized
                            )
                            Text(
                                text = if (state.deviceInfo.androidRelease.isNotBlank()) {
                                    "Android ${state.deviceInfo.androidRelease} (SDK ${state.deviceInfo.sdkInt}) · 槽位 ${activeSlot.ifBlank { "Single" }}"
                                } else {
                                    "仅在点击刷新或刷写时按需调用单次 su"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (state.deviceInfo.kernelVersion.isNotBlank()) {
                                Text(
                                    text = "内核: ${state.deviceInfo.kernelVersion}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (state.isScanning) {
                            ContainedLoadingIndicator(modifier = Modifier.size(40.dp))
                        } else {
                            Row {
                                IconButton(onClick = { showRebootDialog = true }) {
                                    Icon(Icons.Rounded.RestartAlt, contentDescription = "重启选项")
                                }
                                IconButton(onClick = { viewModel.inspectPartitions() }) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新分区")
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.statusMessage != null) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = state.statusMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.clearFlashMessage() }) {
                            Text("知道了")
                        }
                    }
                }
            }
        }

        if (state.deviceInfo.isAbDevice) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                ) {
                    ToggleButton(
                        checked = !state.showInactiveSlot,
                        onCheckedChange = { viewModel.setShowInactiveSlot(false) },
                        shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                        colors = toggleColors,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("当前槽位 ($activeSlot)")
                    }
                    ToggleButton(
                        checked = state.showInactiveSlot,
                        onCheckedChange = { viewModel.setShowInactiveSlot(true) },
                        shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                        colors = toggleColors,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("非活动槽位 ($inactiveSlot)")
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
            ) {
                ToggleButton(
                    checked = !state.showAllPartitions,
                    onCheckedChange = { viewModel.setShowAllPartitions(false) },
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                    colors = toggleColors,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("常用引导分区")
                }
                ToggleButton(
                    checked = state.showAllPartitions,
                    onCheckedChange = { viewModel.setShowAllPartitions(true) },
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                    colors = toggleColors,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("全部分区 (${state.partitions.size})")
                }
            }
        }

        items(visiblePartitions, key = { it.name }) { part ->
            PartitionCard(
                partition = part,
                enabled = !state.isBusy,
                onBackup = { viewModel.backupSinglePartition(part) },
                onFlash = {
                    viewModel.beginImagePickFor(part)
                    onPickImageFile()
                }
            )
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "本机分区备份 (${state.backups.size})",
                style = MaterialTheme.typography.titleMediumEmphasized
            )
        }

        if (state.backups.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Text(
                        text = "暂无备份。刷入重要分区前建议保持开启自动备份，备份文件仅保存在应用私有目录并附带 SHA-256 校验。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(state.backups, key = { it.id }) { backup ->
                BackupCard(
                    backup = backup,
                    enabled = !state.isBusy,
                    onRestore = { restoreConfirmTarget = backup },
                    onExport = {
                        viewModel.prepareExportBackup(backup)
                        onExportBackupFile(backup.fileName)
                    },
                    onDelete = { viewModel.deleteBackup(backup) }
                )
            }
        }
    }

    val confirmPart = state.pendingPartition
    val confirmStaged = state.pendingStaged
    if (confirmPart != null && confirmStaged != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissFlashConfirm() },
            icon = { Icon(Icons.Rounded.Warning, contentDescription = null) },
            title = { Text("确认刷入 ${confirmPart.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "文件: ${confirmStaged.displayName}\n" +
                            "镜像大小: ${formatSize(confirmStaged.sizeBytes)} / 分区容量: ${formatSize(confirmPart.sizeBytes)}\n" +
                            "块设备: ${confirmPart.blockPath}\n" +
                            "SHA-256: ${confirmStaged.sha256.take(24)}...",
                        style = MaterialTheme.typography.bodySmall.merge(TextStyle(fontFeatureSettings = "tnum"))
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("刷入前自动备份当前分区", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = state.autoBackupBeforeFlash,
                            onCheckedChange = { viewModel.setAutoBackup(it) }
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { viewModel.confirmAndFlash() }) {
                    Text("确认刷入")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissFlashConfirm() }) {
                    Text("取消")
                }
            }
        )
    }

    if (state.isBusy) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("正在执行分区操作") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(state.busyStep.ifBlank { "请保持设备通电，切勿强行关闭应用..." })
                    LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {}
        )
    }

    val restoreTarget = restoreConfirmTarget
    if (restoreTarget != null) {
        AlertDialog(
            onDismissRequest = { restoreConfirmTarget = null },
            title = { Text("还原备份到 ${restoreTarget.partitionName}") },
            text = {
                Text(
                    "将把 ${restoreTarget.fileName} 写回 /dev/block/by-name/${restoreTarget.partitionName} 并执行 SHA-256 回读校验。",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(onClick = {
                    val target = restoreTarget
                    restoreConfirmTarget = null
                    viewModel.restoreBackup(target)
                }) {
                    Text("确认还原")
                }
            },
            dismissButton = {
                TextButton(onClick = { restoreConfirmTarget = null }) {
                    Text("取消")
                }
            }
        )
    }

    if (showRebootDialog) {
        AlertDialog(
            onDismissRequest = { showRebootDialog = false },
            title = { Text("电源与重启") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RebootMode.entries.forEach { mode ->
                        FilledTonalButton(
                            onClick = {
                                showRebootDialog = false
                                viewModel.rebootDevice(mode)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(mode.label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRebootDialog = false }) {
                    Text("关闭")
                }
            }
        )
    }
}

@Composable
private fun PartitionCard(
    partition: PartitionInfo,
    enabled: Boolean,
    onBackup: () -> Unit,
    onFlash: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = partition.name,
                    style = MaterialTheme.typography.titleMediumEmphasized
                )
                Text(
                    text = "${formatSize(partition.sizeBytes)} · ${partition.blockPath}",
                    style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(
                    onClick = onBackup,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("备份")
                }
                Button(
                    onClick = onFlash,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("刷入")
                }
            }
        }
    }
}

@Composable
private fun BackupCard(
    backup: BackupEntry,
    enabled: Boolean,
    onRestore: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = backup.fileName,
                        style = MaterialTheme.typography.titleSmallEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${dateFmt.format(Date(backup.createdAtMs))} · ${formatSize(backup.sizeBytes)} · ${backup.sha256.take(12)}...",
                        style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDelete, enabled = enabled) {
                    Icon(Icons.Rounded.Delete, contentDescription = "删除备份")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onExport, enabled = enabled) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("导出")
                }
                Spacer(modifier = Modifier.width(6.dp))
                FilledTonalButton(onClick = onRestore, enabled = enabled) {
                    Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("还原")
                }
            }
        }
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "未知"
    val mib = bytes / (1024.0 * 1024.0)
    return if (mib >= 1.0) {
        String.format(Locale.US, "%.1f MiB", mib)
    } else {
        String.format(Locale.US, "%d KiB", bytes / 1024L)
    }
}
