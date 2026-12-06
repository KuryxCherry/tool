package io.kuryx.pulse.guard

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import io.kuryx.pulse.core.RootPipe
import kotlinx.coroutines.delay
import java.util.Locale

object AppGuardRepository {

    fun loadInstalledApps(context: Context): List<ManagedAppInfo> {
        val pm = context.packageManager

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DISABLED_COMPONENTS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_DISABLED_COMPONENTS)
        }
        val launcherPkgs = HashSet<String>(resolveInfos.size)
        for (ri in resolveInfos) {
            val pkg = ri.activityInfo?.packageName
            if (!pkg.isNullOrBlank()) launcherPkgs.add(pkg)
        }

        val xposedProviderPkgs = HashSet<String>()
        runCatching {
            val providerFlags = PackageManager.MATCH_DISABLED_COMPONENTS
            val providers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryContentProviders(
                    null,
                    0,
                    PackageManager.ComponentInfoFlags.of(providerFlags.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryContentProviders(null, 0, providerFlags)
            }
            for (pi in providers) {
                val pkg = pi.packageName ?: continue
                val auth = pi.authority.orEmpty()
                val cls = pi.name.orEmpty()
                val hasXposedAuth = auth.split(';').any { part ->
                    part == "$pkg.XposedService" || part.endsWith(".XposedService")
                }
                if (hasXposedAuth ||
                    cls == "io.github.libxposed.service.XposedProvider" ||
                    cls.endsWith(".XposedServiceProvider")
                ) {
                    xposedProviderPkgs.add(pkg)
                }
            }
        }

        val appFlags = PackageManager.MATCH_DISABLED_COMPONENTS or
            PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS or
            PackageManager.GET_META_DATA
        val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(appFlags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(appFlags)
        }

        val result = ArrayList<ManagedAppInfo>(apps.size)
        for (app in apps) {
            val pkg = app.packageName
            if (pkg.isNullOrBlank()) continue
            val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val enabledSetting = runCatching { pm.getApplicationEnabledSetting(pkg) }
                .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            val isFrozen = !app.enabled ||
                enabledSetting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
                enabledSetting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val isStopped = (app.flags and ApplicationInfo.FLAG_STOPPED) != 0
            val label = runCatching { pm.getApplicationLabel(app).toString() }
                .getOrDefault(pkg)
                .ifBlank { pkg }

            val meta = app.metaData
            val isXposedModule = (pkg in xposedProviderPkgs) ||
                (meta?.getBoolean("xposedmodule", false) == true) ||
                (meta?.getString("xposedmodule")?.equals("true", ignoreCase = true) == true) ||
                (meta?.containsKey("xposedminversion") == true)

            result.add(
                ManagedAppInfo(
                    packageName = pkg,
                    label = label,
                    isSystem = isSystem,
                    isFrozen = isFrozen,
                    isStopped = isStopped,
                    hasLauncher = pkg in launcherPkgs,
                    uid = app.uid,
                    isXposedModule = isXposedModule
                )
            )
        }

        return result.sortedWith(
            compareBy<ManagedAppInfo> { it.label.lowercase(Locale.getDefault()) }
                .thenBy { it.packageName }
        )
    }

    fun isPackageFrozen(context: Context, packageName: String): Boolean {
        val pm = context.packageManager
        val flags = PackageManager.MATCH_DISABLED_COMPONENTS or
            PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, flags)
            }
        }.getOrNull() ?: return false

        val setting = runCatching { pm.getApplicationEnabledSetting(packageName) }
            .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return !info.enabled ||
            setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
            setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    suspend fun freezePackages(
        context: Context,
        packages: Collection<String>
    ): GuardActionResult {
        return setPackagesFrozen(context, packages, freeze = true)
    }

    suspend fun unfreezePackages(
        context: Context,
        packages: Collection<String>
    ): GuardActionResult {
        return setPackagesFrozen(context, packages, freeze = false)
    }

    suspend fun unfreezeAndLaunch(
        context: Context,
        packageName: String
    ): Result<Unit> {
        if (!GuardContract.isValidPackageName(packageName)) {
            return Result.failure(IllegalArgumentException("非法包名: $packageName"))
        }
        val res = unfreezePackages(context, listOf(packageName))
        if (res.successCount == 0 && isPackageFrozen(context, packageName)) {
            return Result.failure(IllegalStateException(res.detail.ifBlank { "解冻失败" }))
        }

        var waited = 0
        while (waited < 800 && isPackageFrozen(context, packageName)) {
            delay(100L)
            waited += 100
        }

        val pm = context.packageManager
        var launchIntent = pm.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            val probe = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(packageName)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    probe,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DISABLED_COMPONENTS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probe, PackageManager.MATCH_DISABLED_COMPONENTS)
            }
            val actInfo = resolved.firstOrNull()?.activityInfo
            if (actInfo != null) {
                launchIntent = Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(ComponentName(actInfo.packageName, actInfo.name))
            }
        }

        if (launchIntent == null) {
            return Result.failure(IllegalStateException("该应用无桌面启动入口"))
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(launchIntent) }
    }

    private suspend fun setPackagesFrozen(
        context: Context,
        packages: Collection<String>,
        freeze: Boolean
    ): GuardActionResult {
        val targets = packages
            .asSequence()
            .map { it.trim() }
            .filter { GuardContract.isValidPackageName(it) && !GuardContract.isProtectedCorePackage(it) }
            .distinct()
            .toList()

        if (targets.isEmpty()) {
            return GuardActionResult(
                successCount = 0,
                failCount = 0,
                channelLabel = "无有效目标",
                detail = "未选择可操作的应用"
            )
        }

        val action = if (freeze) GuardContract.ACTION_FREEZE else GuardContract.ACTION_UNFREEZE
        val xposedDispatched = PulseXposedBridge.dispatchFreezeCommand(action, targets, 0)

        var pending = targets
        if (xposedDispatched) {
            var elapsed = 0
            while (elapsed < 500) {
                delay(100L)
                elapsed += 100
                pending = targets.filter { isPackageFrozen(context, it) != freeze }
                if (pending.isEmpty()) break
            }
        }

        var usedRootFallback = false
        if (!xposedDispatched || pending.isNotEmpty()) {
            usedRootFallback = true
            val cmdBuilder = StringBuilder()
            for (pkg in pending) {
                if (!GuardContract.isValidPackageName(pkg)) continue
                val qPkg = RootPipe.shellQuote(pkg)
                if (freeze) {
                    cmdBuilder.append("am force-stop ").append(qPkg)
                        .append(" >/dev/null 2>&1; pm disable-user --user 0 ").append(qPkg)
                        .append(" >/dev/null 2>&1 || true\n")
                } else {
                    cmdBuilder.append("pm enable --user 0 ").append(qPkg)
                        .append(" >/dev/null 2>&1 || true\n")
                }
            }
            if (cmdBuilder.isNotEmpty()) {
                RootPipe.runOnce(cmdBuilder.toString(), timeoutMs = 20_000L)
            }
        }

        val failedList = targets.filter { isPackageFrozen(context, it) != freeze }
        val successCount = targets.size - failedList.size
        val failCount = failedList.size
        val channelLabel = when {
            !xposedDispatched -> "Root 兜底"
            usedRootFallback && pending.size < targets.size -> "LSPosed + Root 兜底"
            usedRootFallback -> "Root 兜底"
            else -> "LSPosed 系统框架"
        }

        val opName = if (freeze) "冻结" else "解冻"
        val detail = if (failCount == 0) {
            "已通过 $channelLabel ${opName} $successCount 个应用"
        } else {
            "${opName}完成：成功 $successCount 个，失败 $failCount 个 (${failedList.take(3).joinToString(", ")})"
        }

        return GuardActionResult(
            successCount = successCount,
            failCount = failCount,
            channelLabel = channelLabel,
            detail = detail
        )
    }
}
