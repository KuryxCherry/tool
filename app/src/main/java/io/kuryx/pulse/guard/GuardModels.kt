package io.kuryx.pulse.guard

data class XposedBridgeStatus(
    val active: Boolean = false,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val apiVersion: Int = 0,
    val scope: List<String> = emptyList(),
    val hasSystemScope: Boolean = false,
    val supportsHotReload: Boolean = false
)

data class GuardConfig(
    val autostartEnabled: Boolean = false,
    val autostartPackages: Set<String> = emptySet(),
    val associatedStartEnabled: Boolean = false,
    val associatedStartPackages: Set<String> = emptySet(),
    val taskCleanupEnabled: Boolean = false,
    val taskCleanupPackages: Set<String> = emptySet(),
    val autoRefreezeEnabled: Boolean = false,
    val autoRefreezePackages: Set<String> = emptySet(),
    val verboseGuardLog: Boolean = false
)

data class ManagedAppInfo(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val isFrozen: Boolean,
    val isStopped: Boolean,
    val hasLauncher: Boolean,
    val uid: Int,
    val isXposedModule: Boolean = false
)

enum class GuardSubTab(val label: String) {
    AUTOSTART("后台启动"),
    ASSOCIATED_START("关联启动"),
    TASK_CLEANUP("任务清理"),
    FREEZE("应用冻结")
}

enum class AppFilterType(val label: String) {
    THIRD_PARTY("三方"),
    SYSTEM("系统"),
    ALL("全部"),
    ACTIVE_SELECTED("已启用"),
    INACTIVE_UNSELECTED("未启用"),
    FROZEN_ONLY("已冻结"),
    UNFROZEN_ONLY("未冻结")
}

enum class AppSortType(val label: String) {
    DEFAULT("默认"),
    SELECTED_FIRST("已选优先"),
    NAME("名称"),
    RUNNING_FIRST("运行优先")
}

data class GuardActionResult(
    val successCount: Int,
    val failCount: Int,
    val channelLabel: String,
    val detail: String
)
