@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.kuryx.pulse.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kuryx.pulse.guard.AppFilterType
import io.kuryx.pulse.guard.AppSortType
import io.kuryx.pulse.guard.GuardContract
import io.kuryx.pulse.guard.GuardSubTab
import io.kuryx.pulse.guard.ManagedAppInfo
import io.kuryx.pulse.guard.XposedBridgeStatus
import io.kuryx.pulse.ui.PulseViewModel
import io.kuryx.pulse.ui.components.AppIconCache
import java.util.Locale

@Composable
fun GuardScreen(
    viewModel: PulseViewModel,
    modifier: Modifier = Modifier
) {
    val xposedStatus by viewModel.xposedStatus.collectAsStateWithLifecycle()
    val guardConfig by viewModel.guardConfig.collectAsStateWithLifecycle()
    val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
    val isLoadingApps by viewModel.isLoadingApps.collectAsStateWithLifecycle()
    val guardBusy by viewModel.guardBusy.collectAsStateWithLifecycle()
    val guardMessage by viewModel.guardMessage.collectAsStateWithLifecycle()
    val selectedFreezePackages by viewModel.selectedFreezePackages.collectAsStateWithLifecycle()

    var selectedSubTab by rememberSaveable { mutableStateOf(GuardSubTab.AUTOSTART) }
    var filterType by rememberSaveable { mutableStateOf(AppFilterType.THIRD_PARTY) }
    var sortType by rememberSaveable { mutableStateOf(AppSortType.DEFAULT) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    var showFilterMenu by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var infoDialogContent by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingCriticalToggle by remember { mutableStateOf<Triple<GuardSubTab, String, String>?>(null) }
    var pendingSystemFreeze by remember { mutableStateOf<Pair<List<String>, List<String>>?>(null) }
    var dismissedRiskBanner by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshInstalledApps(force = false)
    }

    LaunchedEffect(selectedSubTab) {
        if (selectedSubTab == GuardSubTab.FREEZE) {
            if (filterType == AppFilterType.ACTIVE_SELECTED) {
                filterType = AppFilterType.FROZEN_ONLY
            } else if (filterType == AppFilterType.INACTIVE_UNSELECTED) {
                filterType = AppFilterType.UNFROZEN_ONLY
            }
        } else {
            if (filterType == AppFilterType.FROZEN_ONLY) {
                filterType = AppFilterType.ACTIVE_SELECTED
            } else if (filterType == AppFilterType.UNFROZEN_ONLY) {
                filterType = AppFilterType.INACTIVE_UNSELECTED
            }
        }
    }

    val toggleColors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer
    )

    val availableFilters = remember(selectedSubTab) {
        if (selectedSubTab == GuardSubTab.FREEZE) {
            listOf(
                AppFilterType.THIRD_PARTY,
                AppFilterType.SYSTEM,
                AppFilterType.ALL,
                AppFilterType.FROZEN_ONLY,
                AppFilterType.UNFROZEN_ONLY
            )
        } else {
            listOf(
                AppFilterType.THIRD_PARTY,
                AppFilterType.SYSTEM,
                AppFilterType.ALL,
                AppFilterType.ACTIVE_SELECTED,
                AppFilterType.INACTIVE_UNSELECTED
            )
        }
    }

    val appsByPackage = remember(installedApps) {
        installedApps.associateBy { it.packageName }
    }

    val frozenCount = remember(installedApps) {
        installedApps.count { it.isFrozen }
    }

    val riskyActivePackages = remember(installedApps, guardConfig) {
        installedApps
            .asSequence()
            .filter { app ->
                !GuardContract.isProtectedCorePackage(app.packageName) &&
                    (app.isXposedModule || GuardContract.isWarnInfrastructurePackage(app.packageName)) &&
                    (app.packageName in guardConfig.autostartPackages || app.packageName in guardConfig.taskCleanupPackages)
            }
            .map { it.packageName }
            .toList()
    }

    val visibleApps = remember(
        installedApps,
        selectedSubTab,
        filterType,
        sortType,
        searchQuery,
        guardConfig,
        selectedFreezePackages
    ) {
        val activeSet = when (selectedSubTab) {
            GuardSubTab.AUTOSTART -> guardConfig.autostartPackages
            GuardSubTab.TASK_CLEANUP -> guardConfig.taskCleanupPackages
            GuardSubTab.FREEZE -> selectedFreezePackages
        }
        val q = searchQuery.trim().lowercase(Locale.getDefault())

        val filtered = installedApps.filter { app ->
            val typeOk = when (filterType) {
                AppFilterType.THIRD_PARTY -> !app.isSystem
                AppFilterType.SYSTEM -> app.isSystem
                AppFilterType.ALL -> true
                AppFilterType.ACTIVE_SELECTED -> app.packageName in activeSet
                AppFilterType.INACTIVE_UNSELECTED ->
                    app.packageName !in activeSet && !GuardContract.isProtectedCorePackage(app.packageName)
                AppFilterType.FROZEN_ONLY -> app.isFrozen
                AppFilterType.UNFROZEN_ONLY -> !app.isFrozen
            }
            if (!typeOk) return@filter false
            if (q.isEmpty()) return@filter true
            app.label.lowercase(Locale.getDefault()).contains(q) ||
                app.packageName.lowercase(Locale.getDefault()).contains(q)
        }

        val comparator = when (sortType) {
            AppSortType.DEFAULT -> compareByDescending<ManagedAppInfo> { !it.isSystem && it.hasLauncher }
                .thenByDescending { it.hasLauncher }
                .thenBy { it.label.lowercase(Locale.getDefault()) }
                .thenBy { it.packageName }
            AppSortType.SELECTED_FIRST -> compareByDescending<ManagedAppInfo> {
                if (selectedSubTab == GuardSubTab.FREEZE) {
                    (it.packageName in selectedFreezePackages) || it.isFrozen
                } else {
                    it.packageName in activeSet
                }
            }.thenBy { it.label.lowercase(Locale.getDefault()) }
            AppSortType.NAME -> compareBy<ManagedAppInfo> { it.label.lowercase(Locale.getDefault()) }
                .thenBy { it.packageName }
            AppSortType.RUNNING_FIRST -> compareByDescending<ManagedAppInfo> { !it.isStopped && !it.isFrozen }
                .thenByDescending { it.hasLauncher }
                .thenBy { it.label.lowercase(Locale.getDefault()) }
        }
        filtered.sortedWith(comparator)
    }

    val toFreezeList = remember(selectedFreezePackages, appsByPackage) {
        selectedFreezePackages.filter { pkg -> appsByPackage[pkg]?.isFrozen != true }
    }
    val toUnfreezeList = remember(selectedFreezePackages, appsByPackage) {
        selectedFreezePackages.filter { pkg -> appsByPackage[pkg]?.isFrozen == true }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            XposedStatusBanner(
                status = xposedStatus,
                busy = guardBusy,
                onRequestScope = { viewModel.requestSystemScope() },
                onHotReload = { viewModel.hotReloadXposed() }
            )

            if (riskyActivePackages.isNotEmpty() && !dismissedRiskBanner) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "检测到 ${riskyActivePackages.size} 个系统组件或 Xposed 模块在管控中，可能引发重试或冲突",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { dismissedRiskBanner = true }) {
                                Text("忽略")
                            }
                            TextButton(onClick = { viewModel.exemptGuardPackages(riskyActivePackages) }) {
                                Text("一键豁免")
                            }
                        }
                    }
                }
            }

            if (guardMessage != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = guardMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.clearGuardMessage() }) {
                            Text("知道了")
                        }
                    }
                }
            }

            if (guardBusy) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Spacer(modifier = Modifier.height(10.dp))

            val tabs = GuardSubTab.entries
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
            ) {
                tabs.forEachIndexed { idx, tab ->
                    val shapes = when (idx) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        tabs.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    }
                    val count = when (tab) {
                        GuardSubTab.AUTOSTART -> guardConfig.autostartPackages.size
                        GuardSubTab.TASK_CLEANUP -> guardConfig.taskCleanupPackages.size
                        GuardSubTab.FREEZE -> frozenCount
                    }
                    ToggleButton(
                        checked = selectedSubTab == tab,
                        onCheckedChange = { selectedSubTab = tab },
                        shapes = shapes,
                        colors = toggleColors,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = if (count > 0) "${tab.label} ($count)" else tab.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            when (selectedSubTab) {
                GuardSubTab.AUTOSTART -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MasterTogglePillCard(
                            title = "使用「后台启动限制」",
                            checked = guardConfig.autostartEnabled,
                            onInfoClick = {
                                infoDialogContent = "后台启动限制" to
                                    "开启后，仅对下方开启开关的应用生效。当被限制应用不在前台时，系统框架会拦截广播、服务、ContentProvider 与定时任务拉起其进程；你从桌面主动打开时正常放行。"
                            },
                            onCheckedChange = { viewModel.setAutostartEnabled(it) }
                        )
                        SubToggleOptionCard(
                            title = "同时限制链接启动",
                            subtitle = if (guardConfig.autostartEnabled) {
                                "拦截三方应用通过 URL 链接或跨应用跳转拉起已限制应用"
                            } else {
                                "需先开启上方「后台启动限制」总开关后生效"
                            },
                            checked = guardConfig.linkStartRestrictEnabled,
                            enabled = guardConfig.autostartEnabled,
                            onInfoClick = {
                                infoDialogContent = "同时限制链接启动" to
                                    "开启后，对下方已启用「后台启动限制」的应用，同步拦截其他三方应用通过 URL Scheme、网页 Deep Link 或跨应用 Activity 跳转将其拉起。从桌面图标、通知栏、系统设置、系统选择器、文件或拍照选取以及应用自身打开均正常放行。若某个应用需要被其他软件跳转唤起（例如支付或登录授权），关闭该应用的后台启动限制即可。"
                            },
                            onCheckedChange = { viewModel.setLinkStartRestrictEnabled(it) }
                        )
                    }
                }
                GuardSubTab.TASK_CLEANUP -> {
                    MasterTogglePillCard(
                        title = "使用「任务清理」",
                        checked = guardConfig.taskCleanupEnabled,
                        onInfoClick = {
                            infoDialogContent = "任务清理" to
                                "开启后，仅对下方开启开关的应用生效。在最近任务划掉应用卡片或一键清理时，系统框架会异步强杀对应应用的全部后台进程与服务。"
                        },
                        onCheckedChange = { viewModel.setTaskCleanupEnabled(it) }
                    )
                }
                GuardSubTab.FREEZE -> {
                    FreezeOverviewCard(
                        frozenCount = frozenCount,
                        selectedCount = selectedFreezePackages.size,
                        showingFrozenOnly = filterType == AppFilterType.FROZEN_ONLY,
                        onInfoClick = {
                            infoDialogContent = "应用冻结与解冻" to
                                "勾选需要冻结或解冻的应用后，点击底部按钮即可强杀并停用或重新启用组件（对全部用户态生效，不默认加入任何应用）。划卡自动回冻默认为关闭状态，如需要可在设置页可选开启。"
                        },
                        onToggleFrozenOnly = {
                            filterType = if (filterType == AppFilterType.FROZEN_ONLY) {
                                AppFilterType.THIRD_PARTY
                            } else {
                                AppFilterType.FROZEN_ONLY
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        FilterChip(
                            selected = filterType != AppFilterType.THIRD_PARTY,
                            onClick = { showFilterMenu = true },
                            label = { Text(filterType.label) },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.ArrowDropDown,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        )
                        DropdownMenu(
                            expanded = showFilterMenu,
                            onDismissRequest = { showFilterMenu = false }
                        ) {
                            availableFilters.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    onClick = {
                                        filterType = option
                                        showFilterMenu = false
                                    }
                                )
                            }
                        }
                    }

                    Box {
                        FilterChip(
                            selected = sortType != AppSortType.DEFAULT,
                            onClick = { showSortMenu = true },
                            label = { Text(sortType.label) },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.ArrowDropDown,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        )
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false }
                        ) {
                            AppSortType.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    onClick = {
                                        sortType = option
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        searchExpanded = !searchExpanded
                        if (!searchExpanded) searchQuery = ""
                    }) {
                        Icon(
                            imageVector = if (searchExpanded) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = "搜索应用"
                        )
                    }
                    IconButton(
                        onClick = { viewModel.refreshInstalledApps(force = true) },
                        enabled = !isLoadingApps
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新应用列表")
                    }
                }
            }

            AnimatedVisibility(visible = searchExpanded) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索应用名称或包名") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除搜索")
                            }
                        }
                    },
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                )
            }

            if (isLoadingApps && installedApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ContainedLoadingIndicator(modifier = Modifier.size(48.dp))
                        Text(
                            text = "正在读取已安装应用列表...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (visibleApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "当前筛选条件下没有匹配的应用",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                val bottomPad = if (selectedSubTab == GuardSubTab.FREEZE && selectedFreezePackages.isNotEmpty()) {
                    96.dp
                } else {
                    20.dp
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(top = 4.dp, bottom = bottomPad),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(visibleApps, key = { it.packageName }) { app ->
                        val isProtected = GuardContract.isProtectedCorePackage(app.packageName)
                        when (selectedSubTab) {
                            GuardSubTab.AUTOSTART -> {
                                val checked = app.packageName in guardConfig.autostartPackages
                                AppGuardSwitchRow(
                                    app = app,
                                    checked = checked,
                                    isProtected = isProtected,
                                    onToggle = { next ->
                                        if (next && (GuardContract.isWarnInfrastructurePackage(app.packageName) || app.isXposedModule)) {
                                            pendingCriticalToggle = Triple(GuardSubTab.AUTOSTART, app.packageName, app.label)
                                        } else {
                                            viewModel.toggleAutostartPackage(app.packageName, next)
                                        }
                                    }
                                )
                            }
                            GuardSubTab.TASK_CLEANUP -> {
                                val checked = app.packageName in guardConfig.taskCleanupPackages
                                AppGuardSwitchRow(
                                    app = app,
                                    checked = checked,
                                    isProtected = isProtected,
                                    onToggle = { next ->
                                        if (next && (GuardContract.isWarnInfrastructurePackage(app.packageName) || app.isXposedModule)) {
                                            pendingCriticalToggle = Triple(GuardSubTab.TASK_CLEANUP, app.packageName, app.label)
                                        } else {
                                            viewModel.toggleTaskCleanupPackage(app.packageName, next)
                                        }
                                    }
                                )
                            }
                            GuardSubTab.FREEZE -> {
                                val selected = app.packageName in selectedFreezePackages
                                val autoRefreezeTracked = guardConfig.autoRefreezeEnabled &&
                                    (app.packageName in guardConfig.autoRefreezePackages)
                                AppFreezeRow(
                                    app = app,
                                    selected = selected,
                                    autoRefreezeTracked = autoRefreezeTracked,
                                    isProtected = isProtected,
                                    busy = guardBusy,
                                    onToggleSelect = { viewModel.toggleFreezeSelection(app.packageName) },
                                    onUnfreeze = { viewModel.unfreezePackages(listOf(app.packageName)) }
                                )
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = selectedSubTab == GuardSubTab.FREEZE && selectedFreezePackages.isNotEmpty(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                tonalElevation = 6.dp,
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { viewModel.clearFreezeSelection() },
                        enabled = !guardBusy
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "清空勾选")
                    }

                    if (toFreezeList.isNotEmpty()) {
                        Button(
                            onClick = {
                                val systemTargets = toFreezeList.filter { pkg ->
                                    val info = appsByPackage[pkg]
                                    info?.isSystem == true ||
                                        info?.isXposedModule == true ||
                                        GuardContract.isWarnInfrastructurePackage(pkg)
                                }
                                if (systemTargets.isNotEmpty()) {
                                    pendingSystemFreeze = toFreezeList to systemTargets
                                } else {
                                    viewModel.freezePackages(toFreezeList)
                                }
                            },
                            enabled = !guardBusy
                        ) {
                            Icon(Icons.Rounded.AcUnit, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("冻结 (${toFreezeList.size})")
                        }
                    }

                    if (toUnfreezeList.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = { viewModel.unfreezePackages(toUnfreezeList) },
                            enabled = !guardBusy
                        ) {
                            Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("解冻 (${toUnfreezeList.size})")
                        }
                    }
                }
            }
        }
    }

    val infoPair = infoDialogContent
    if (infoPair != null) {
        AlertDialog(
            onDismissRequest = { infoDialogContent = null },
            title = { Text(infoPair.first) },
            text = { Text(infoPair.second, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = { infoDialogContent = null }) {
                    Text("知道了")
                }
            }
        )
    }

    val critical = pendingCriticalToggle
    if (critical != null) {
        AlertDialog(
            onDismissRequest = { pendingCriticalToggle = null },
            icon = { Icon(Icons.Rounded.Warning, contentDescription = null) },
            title = { Text("系统组件或模块提醒") },
            text = {
                Text(
                    "「${critical.third}」(${critical.second}) 属于系统基础组件或 Xposed 模块，开启后台拦截或划卡强杀可能导致桌面、电话异常、模块失效或高频重试风暴。确认继续开启吗？",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(onClick = {
                    pendingCriticalToggle = null
                    when (critical.first) {
                        GuardSubTab.AUTOSTART -> viewModel.toggleAutostartPackage(critical.second, true)
                        GuardSubTab.TASK_CLEANUP -> viewModel.toggleTaskCleanupPackage(critical.second, true)
                        GuardSubTab.FREEZE -> Unit
                    }
                }) {
                    Text("确认开启")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingCriticalToggle = null }) {
                    Text("取消")
                }
            }
        )
    }

    val sysFreeze = pendingSystemFreeze
    if (sysFreeze != null) {
        val (allTargets, sysTargets) = sysFreeze
        val preview = sysTargets.take(5).joinToString("\n") { pkg ->
            val label = appsByPackage[pkg]?.label ?: pkg
            "• $label ($pkg)"
        }
        val extra = if (sysTargets.size > 5) "\n...等共 ${sysTargets.size} 个受保护提醒项" else ""
        AlertDialog(
            onDismissRequest = { pendingSystemFreeze = null },
            icon = { Icon(Icons.Rounded.Warning, contentDescription = null) },
            title = { Text("冻结包含系统组件或模块") },
            text = {
                Text(
                    "以下系统组件或 Xposed 模块将被强杀并停用，冻结它们可能导致系统功能异常或模块失效：\n\n$preview$extra",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(onClick = {
                    pendingSystemFreeze = null
                    viewModel.freezePackages(allTargets)
                }) {
                    Text("确认冻结")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSystemFreeze = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun XposedStatusBanner(
    status: XposedBridgeStatus,
    busy: Boolean,
    onRequestScope: () -> Unit,
    onHotReload: () -> Unit
) {
    val containerColor = when {
        status.active && status.hasSystemScope -> MaterialTheme.colorScheme.primaryContainer
        status.active -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when {
        status.active && status.hasSystemScope -> MaterialTheme.colorScheme.onPrimaryContainer
        status.active -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (status.active && status.hasSystemScope) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.Rounded.Info
                    },
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = when {
                            status.active && status.hasSystemScope ->
                                "LSPosed 已就绪 · ${status.frameworkName} API ${status.apiVersion}"
                            status.active ->
                                "LSPosed 已连接，需授予 system 作用域"
                            else ->
                                "LSPosed 未激活 · 冻结仍可走 Root"
                        },
                        style = MaterialTheme.typography.labelLargeEmphasized,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!status.active) {
                        Text(
                            text = "请在 LSPosed 启用 Pulse 并勾选「系统框架」后重启",
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor.copy(alpha = 0.85f)
                        )
                    }
                }
            }

            if (status.active && !status.hasSystemScope) {
                TextButton(onClick = onRequestScope, enabled = !busy) {
                    Text("申请作用域")
                }
            } else if (status.active && status.hasSystemScope && status.supportsHotReload) {
                TextButton(onClick = onHotReload, enabled = !busy) {
                    Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("热重载")
                }
            }
        }
    }
}

@Composable
private fun MasterTogglePillCard(
    title: String,
    checked: Boolean,
    onInfoClick: () -> Unit,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(onClick = onInfoClick, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "说明",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun SubToggleOptionCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onInfoClick: () -> Unit,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (enabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(onClick = onInfoClick, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = "说明",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Switch(
                checked = checked,
                enabled = enabled,
                onCheckedChange = onCheckedChange
            )
        }
    }
}

@Composable
private fun FreezeOverviewCard(
    frozenCount: Int,
    selectedCount: Int,
    showingFrozenOnly: Boolean,
    onInfoClick: () -> Unit,
    onToggleFrozenOnly: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "应用冻结与解冻",
                        style = MaterialTheme.typography.titleMediumEmphasized
                    )
                    IconButton(onClick = onInfoClick, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = "说明",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = "已冻结 $frozenCount 个 · 当前已勾选 $selectedCount 个",
                    style = MaterialTheme.typography.bodySmall.merge(
                        TextStyle(fontFeatureSettings = "tnum")
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (frozenCount > 0) {
                FilterChip(
                    selected = showingFrozenOnly,
                    onClick = onToggleFrozenOnly,
                    label = { Text("仅看已冻结") }
                )
            }
        }
    }
}

@Composable
private fun AppGuardSwitchRow(
    app: ManagedAppInfo,
    checked: Boolean,
    isProtected: Boolean,
    onToggle: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(enabled = !isProtected) { onToggle(!checked) },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AppIconView(packageName = app.packageName, dimmed = app.isFrozen)

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (app.isSystem) {
                        SmallTagBadge("系统")
                    }
                    if (app.isXposedModule && !isProtected) {
                        SmallTagBadge("模块")
                    }
                    if (isProtected) {
                        SmallTagBadge("保护")
                    }
                }
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (app.isFrozen) {
                Icon(
                    imageVector = Icons.Rounded.AcUnit,
                    contentDescription = "已冻结",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            } else if (app.isStopped) {
                Icon(
                    imageVector = Icons.Rounded.Bedtime,
                    contentDescription = "已停止",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.size(16.dp)
                )
            }

            Switch(
                checked = checked,
                enabled = !isProtected,
                onCheckedChange = onToggle
            )
        }
    }
}

@Composable
private fun AppFreezeRow(
    app: ManagedAppInfo,
    selected: Boolean,
    autoRefreezeTracked: Boolean,
    isProtected: Boolean,
    busy: Boolean,
    onToggleSelect: () -> Unit,
    onUnfreeze: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(enabled = !isProtected && !busy) { onToggleSelect() },
        shape = MaterialTheme.shapes.large,
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AppIconView(packageName = app.packageName, dimmed = app.isFrozen)

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .alpha(if (app.isFrozen) 0.65f else 1f)
                    )
                    if (app.isFrozen) {
                        SmallTagBadge("已冻结")
                    }
                    if (autoRefreezeTracked) {
                        SmallTagBadge("回冻")
                    }
                    if (app.isSystem) {
                        SmallTagBadge("系统")
                    }
                    if (app.isXposedModule && !isProtected) {
                        SmallTagBadge("模块")
                    }
                    if (isProtected) {
                        SmallTagBadge("保护")
                    }
                }
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (app.isFrozen) {
                FilledTonalButton(
                    onClick = onUnfreeze,
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LockOpen,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("解冻")
                }
            } else if (app.isStopped) {
                Icon(
                    imageVector = Icons.Rounded.Bedtime,
                    contentDescription = "已停止",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.size(16.dp)
                )
            }

            Checkbox(
                checked = selected,
                enabled = !isProtected && !busy,
                onCheckedChange = { onToggleSelect() }
            )
        }
    }
}

@Composable
private fun AppIconView(packageName: String, dimmed: Boolean) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(
        initialValue = AppIconCache.getCached(packageName),
        key1 = packageName
    ) {
        if (value == null) {
            value = AppIconCache.loadIcon(context, packageName)
        }
    }

    val iconAlpha = if (dimmed) 0.45f else 1f
    val img = bitmap
    if (img != null) {
        Image(
            bitmap = img,
            contentDescription = null,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .alpha(iconAlpha)
        )
    } else {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .alpha(iconAlpha),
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
private fun SmallTagBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}
