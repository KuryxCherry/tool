@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.kuryx.pulse.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kuryx.pulse.core.BackupEntry
import io.kuryx.pulse.core.ImageMatchConfidence
import io.kuryx.pulse.core.PartitionInfo
import io.kuryx.pulse.core.RebootMode
import io.kuryx.pulse.ui.PulseViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class PartitionPickerMode {
    SELECT_FLASH_TARGET,
    BACKUP_PARTITION
}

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
    var pickerMode by remember { mutableStateOf<PartitionPickerMode?>(null) }

    LaunchedEffect(Unit) {
        if (state.partitions.isEmpty() && !state.isScanning) {
            viewModel.inspectPartitions()
        }
    }

    val activeSlot = state.deviceInfo.activeSlot
    val inspection = state.stagedInspection
    val selectedPart = state.selectedPartition

    val oversized = remember(inspection, selectedPart) {
        inspection != null && selectedPart != null &&
            selectedPart.sizeBytes > 0L && inspection.staged.sizeBytes > selectedPart.sizeBytes
    }
    val canFlash = inspection != null && selectedPart != null &&
        !inspection.isSparseImage && !oversized && !state.isBusy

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
                    verticalArrangement = Arrangement.spacedBy(6.dp)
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
                                    "Android ${state.deviceInfo.androidRelease} · 当前槽位 ${activeSlot.ifBlank { "Single" }} · 已识别 ${state.partitions.size} 个分区"
                                } else {
                                    "仅在探测、备份或刷写时按需调用单次 su"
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
                    if (inspection == null) {
                        Text(
                            text = "镜像刷入",
                            style = MaterialTheme.typography.titleMediumEmphasized
                        )
                        Text(
                            text = "先选择本地 .img 镜像文件，Pulse 会解析镜像头魔数并结合文件名自动匹配目标分区（如 boot、init_boot、vendor_boot、dtbo、recovery、vbmeta），也可随时搜索或手动指定任意分区。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onPickImageFile,
                                enabled = !state.isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("选择镜像文件")
                            }
                            FilledTonalButton(
                                onClick = { pickerMode = PartitionPickerMode.BACKUP_PARTITION },
                                enabled = !state.isBusy && state.partitions.isNotEmpty()
                            ) {
                                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("备份分区")
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = inspection.staged.displayName,
                                    style = MaterialTheme.typography.titleMediumEmphasized,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatSize(inspection.staged.sizeBytes)} · SHA-256: ${inspection.staged.sha256.take(14)}...",
                                    style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { viewModel.clearStagedImage() }, enabled = !state.isBusy) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除镜像")
                            }
                        }

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            color = if (inspection.isSparseImage) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (inspection.isSparseImage) Icons.Rounded.Warning else Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = if (inspection.isSparseImage) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = inspection.detectedTypeLabel,
                                        style = MaterialTheme.typography.labelLargeEmphasized,
                                        color = if (inspection.isSparseImage) {
                                            MaterialTheme.colorScheme.onErrorContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        }
                                    )
                                    Text(
                                        text = if (inspection.isSparseImage) {
                                            "Android Sparse 稀疏镜像不可直接 dd 刷入块设备，请先解包为 raw 镜像"
                                        } else {
                                            inspection.confidence.label
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (inspection.isSparseImage) {
                                            MaterialTheme.colorScheme.onErrorContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                        }
                                    )
                                }
                            }
                        }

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
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (selectedPart != null) "目标分区: ${selectedPart.name}" else "尚未选定目标分区",
                                            style = MaterialTheme.typography.titleSmallEmphasized,
                                            color = if (oversized) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (selectedPart != null) {
                                                val capLabel = formatSize(selectedPart.sizeBytes)
                                                val warn = if (oversized) " · 超出分区容量！" else ""
                                                "分区容量 $capLabel · ${selectedPart.blockPath}$warn"
                                            } else {
                                                "请点击右侧按钮搜索并选择要刷入的分区"
                                            },
                                            style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                                            color = if (oversized) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = { pickerMode = PartitionPickerMode.SELECT_FLASH_TARGET },
                                        enabled = !state.isBusy && state.partitions.isNotEmpty()
                                    ) {
                                        Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(if (selectedPart == null) "选择分区" else "更换")
                                    }
                                }

                                if (selectedPart != null && selectedPart.slot.isNotEmpty() && state.deviceInfo.isAbDevice) {
                                    val siblingA = state.partitions.any { it.baseName == selectedPart.baseName && it.slot == "_a" }
                                    val siblingB = state.partitions.any { it.baseName == selectedPart.baseName && it.slot == "_b" }
                                    if (siblingA && siblingB) {
                                        val toggleColors = ToggleButtonDefaults.colors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                                        ) {
                                            ToggleButton(
                                                checked = selectedPart.slot == "_a",
                                                onCheckedChange = { viewModel.switchSelectedPartitionSlot("_a") },
                                                shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                                                colors = toggleColors,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(if (activeSlot == "_a") "槽位 _a (当前)" else "槽位 _a")
                                            }
                                            ToggleButton(
                                                checked = selectedPart.slot == "_b",
                                                onCheckedChange = { viewModel.switchSelectedPartitionSlot("_b") },
                                                shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                                                colors = toggleColors,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(if (activeSlot == "_b") "槽位 _b (当前)" else "槽位 _b")
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("刷入前自动备份当前分区", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = state.autoBackupBeforeFlash,
                                onCheckedChange = { viewModel.setAutoBackup(it) },
                                enabled = !state.isBusy
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onPickImageFile,
                                enabled = !state.isBusy
                            ) {
                                Text("重选镜像")
                            }
                            Button(
                                onClick = { viewModel.requestFlashConfirm() },
                                enabled = canFlash,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (selectedPart != null) "刷入到 ${selectedPart.name}" else "请先选择分区",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "本机分区备份 (${state.backups.size})",
                    style = MaterialTheme.typography.titleMediumEmphasized
                )
                if (inspection != null) {
                    TextButton(
                        onClick = { pickerMode = PartitionPickerMode.BACKUP_PARTITION },
                        enabled = !state.isBusy && state.partitions.isNotEmpty()
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("备份其他分区")
                    }
                }
            }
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

    val currentPickerMode = pickerMode
    if (currentPickerMode != null) {
        PartitionPickerDialog(
            title = if (currentPickerMode == PartitionPickerMode.SELECT_FLASH_TARGET) {
                "选择刷入目标分区"
            } else {
                "选择要备份的分区"
            },
            partitions = state.partitions,
            activeSlot = activeSlot,
            isAbDevice = state.deviceInfo.isAbDevice,
            stagedBytes = if (currentPickerMode == PartitionPickerMode.SELECT_FLASH_TARGET) {
                inspection?.staged?.sizeBytes ?: 0L
            } else {
                0L
            },
            candidateBaseNames = if (currentPickerMode == PartitionPickerMode.SELECT_FLASH_TARGET) {
                inspection?.candidateBaseNames.orEmpty()
            } else {
                emptyList()
            },
            onSelect = { part ->
                pickerMode = null
                if (currentPickerMode == PartitionPickerMode.SELECT_FLASH_TARGET) {
                    viewModel.selectTargetPartition(part)
                } else {
                    viewModel.backupSinglePartition(part)
                }
            },
            onDismiss = { pickerMode = null }
        )
    }

    if (state.showFlashConfirmDialog && selectedPart != null && inspection != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissFlashConfirmDialog() },
            icon = { Icon(Icons.Rounded.Warning, contentDescription = null) },
            title = { Text("确认刷入 ${selectedPart.name}") },
            text = {
                Text(
                    text = "镜像文件: ${inspection.staged.displayName}\n" +
                        "镜像大小: ${formatSize(inspection.staged.sizeBytes)} / 分区容量: ${formatSize(selectedPart.sizeBytes)}\n" +
                        "目标设备: ${selectedPart.blockPath}\n" +
                        "自动备份: ${if (state.autoBackupBeforeFlash) "是（刷入前先备份）" else "否"}\n" +
                        "SHA-256: ${inspection.staged.sha256.take(24)}...",
                    style = MaterialTheme.typography.bodySmall.merge(TextStyle(fontFeatureSettings = "tnum"))
                )
            },
            confirmButton = {
                Button(onClick = { viewModel.confirmAndFlash() }) {
                    Text("确认刷入")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissFlashConfirmDialog() }) {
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
private fun PartitionPickerDialog(
    title: String,
    partitions: List<PartitionInfo>,
    activeSlot: String,
    isAbDevice: Boolean,
    stagedBytes: Long,
    candidateBaseNames: List<String>,
    onSelect: (PartitionInfo) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(false) }
    var slotFilter by remember { mutableIntStateOf(0) } // 0=active/all, 1=inactive, 2=all

    val inactiveSlot = when (activeSlot) {
        "_a" -> "_b"
        "_b" -> "_a"
        else -> ""
    }

    val toggleColors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer
    )

    val filtered = remember(partitions, query, showAll, slotFilter, activeSlot, inactiveSlot, candidateBaseNames) {
        val q = query.trim().lowercase(Locale.US)
        val effectiveAll = showAll || q.isNotEmpty()
        partitions.filter { part ->
            val typeOk = effectiveAll || part.isCommonSafe || part.baseName in candidateBaseNames
            val slotOk = if (!isAbDevice || part.slot.isEmpty()) {
                true
            } else {
                when (slotFilter) {
                    0 -> activeSlot.isEmpty() || part.slot == activeSlot
                    1 -> inactiveSlot.isEmpty() || part.slot == inactiveSlot
                    else -> true
                }
            }
            val queryOk = q.isEmpty() || part.name.lowercase(Locale.US).contains(q)
            typeOk && slotOk && queryOk
        }.sortedWith(
            compareByDescending<PartitionInfo> { it.baseName in candidateBaseNames }
                .thenByDescending { it.isCommonSafe }
                .thenBy { it.name }
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = title, style = MaterialTheme.typography.titleMediumEmphasized)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索分区名（如 boot、dtbo、abl）") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除")
                            }
                        }
                    },
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                ) {
                    ToggleButton(
                        checked = !showAll,
                        onCheckedChange = { showAll = false },
                        shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                        colors = toggleColors,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("常用引导")
                    }
                    ToggleButton(
                        checked = showAll,
                        onCheckedChange = { showAll = true },
                        shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                        colors = toggleColors,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("全部 (${partitions.size})")
                    }
                }

                if (isAbDevice && activeSlot.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        val slotTabs = listOf("当前 ($activeSlot)", "另一槽 ($inactiveSlot)", "全部槽位")
                        slotTabs.forEachIndexed { idx, label ->
                            val shapes = when (idx) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                slotTabs.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            }
                            ToggleButton(
                                checked = slotFilter == idx,
                                onCheckedChange = { slotFilter = idx },
                                shapes = shapes,
                                colors = toggleColors,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "没有匹配的分区",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { it.name }) { part ->
                            val tooSmall = stagedBytes > 0L && part.sizeBytes > 0L && stagedBytes > part.sizeBytes
                            val isCandidate = part.baseName in candidateBaseNames
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.large)
                                    .clickable { onSelect(part) },
                                shape = MaterialTheme.shapes.large,
                                color = if (isCandidate) {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = part.name,
                                                style = MaterialTheme.typography.titleSmallEmphasized
                                            )
                                            if (isCandidate) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = MaterialTheme.colorScheme.primaryContainer
                                                ) {
                                                    Text(
                                                        text = "推荐",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                            if (tooSmall) {
                                                Text(
                                                    text = "容量不足",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${formatSize(part.sizeBytes)} · ${part.blockPath}",
                                            style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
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
