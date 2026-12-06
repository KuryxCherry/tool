@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package io.kuryx.pulse

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kuryx.pulse.core.ForegroundTracker
import io.kuryx.pulse.ui.PulseViewModel
import io.kuryx.pulse.ui.screens.FlashScreen
import io.kuryx.pulse.ui.screens.GuardScreen
import io.kuryx.pulse.ui.screens.MonitorScreen
import io.kuryx.pulse.ui.screens.RecordsScreen
import io.kuryx.pulse.ui.screens.SettingsScreen
import io.kuryx.pulse.ui.theme.PulseTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PulseTheme {
                PulseRootShell()
            }
        }
    }
}

@Composable
private fun PulseRootShell(viewModel: PulseViewModel = viewModel()) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    var hasOverlayPermission by remember {
        mutableStateOf(Settings.canDrawOverlays(context))
    }
    var hasUsagePermission by remember {
        mutableStateOf(ForegroundTracker(context).hasUsageStatsPermission())
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {}

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        viewModel.onImagePicked(uri)
    }

    val csvExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            viewModel.writePendingCsvToUri(uri) { ok ->
                Toast.makeText(
                    context,
                    if (ok) "CSV 导出成功" else "CSV 导出失败",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            viewModel.writePendingBackupToUri(uri)
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    viewModel.attachMonitorClient()
                }
                Lifecycle.Event.ON_RESUME -> {
                    hasOverlayPermission = Settings.canDrawOverlays(context)
                    hasUsagePermission = ForegroundTracker(context).hasUsageStatsPermission()
                    viewModel.refreshUsagePermissionState()
                }
                Lifecycle.Event.ON_STOP -> {
                    viewModel.detachMonitorClient()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val openOverlaySettings = {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
        context.startActivity(intent)
    }

    val openUsageSettings = {
        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    }

    val tabs = listOf(
        "监测" to Icons.Rounded.Speed,
        "记录" to Icons.Rounded.BarChart,
        "管控" to Icons.Rounded.Shield,
        "刷写" to Icons.Rounded.Memory,
        "设置" to Icons.Rounded.Settings
    )

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when (selectedTab) {
                            0 -> "Pulse · 日用与游戏功耗"
                            1 -> "功耗归因与游戏记录"
                            2 -> "应用管控 · 自启 / 清理 / 冻结"
                            3 -> "系统下分区刷写"
                            else -> "设置与模块状态"
                        },
                        style = MaterialTheme.typography.titleLargeEmphasized
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            ShortNavigationBar {
                tabs.forEachIndexed { idx, (label, icon) ->
                    ShortNavigationBarItem(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            0 -> MonitorScreen(
                viewModel = viewModel,
                hasOverlayPermission = hasOverlayPermission,
                hasUsagePermission = hasUsagePermission,
                onRequestOverlayPermission = openOverlaySettings,
                onRequestUsagePermission = openUsageSettings,
                modifier = Modifier.padding(innerPadding)
            )
            1 -> RecordsScreen(
                viewModel = viewModel,
                onExportCsv = { defaultName -> csvExportLauncher.launch(defaultName) },
                modifier = Modifier.padding(innerPadding)
            )
            2 -> GuardScreen(
                viewModel = viewModel,
                modifier = Modifier.padding(innerPadding)
            )
            3 -> FlashScreen(
                viewModel = viewModel,
                onPickImageFile = { imagePickerLauncher.launch(arrayOf("*/*")) },
                onExportBackupFile = { defaultName -> backupExportLauncher.launch(defaultName) },
                modifier = Modifier.padding(innerPadding)
            )
            else -> SettingsScreen(
                viewModel = viewModel,
                hasOverlayPermission = hasOverlayPermission,
                hasUsagePermission = hasUsagePermission,
                onRequestOverlayPermission = openOverlaySettings,
                onRequestUsagePermission = openUsageSettings,
                modifier = Modifier.padding(innerPadding)
            )
        }
    }
}
