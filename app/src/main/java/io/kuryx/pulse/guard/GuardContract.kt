package io.kuryx.pulse.guard

import java.util.Collections

object GuardContract {
    const val SELF_PACKAGE = "io.kuryx.pulse"

    const val PREF_GROUP = "pulse_guard"
    const val LOCAL_PREF_NAME = "pulse_guard_local"

    const val KEY_AUTOSTART_ENABLED = "autostart_enabled"
    const val KEY_AUTOSTART_PACKAGES = "autostart_packages"

    const val KEY_TASK_CLEANUP_ENABLED = "task_cleanup_enabled"
    const val KEY_TASK_CLEANUP_PACKAGES = "task_cleanup_packages"

    const val KEY_AUTO_REFREEZE_ENABLED = "auto_refreeze_enabled"
    const val KEY_AUTO_REFREEZE_PACKAGES = "auto_refreeze_packages"

    const val KEY_DAILY_KEEP_ALIVE = "daily_keep_alive"

    const val KEY_CMD_SEQ = "freeze_cmd_seq"
    const val KEY_CMD_ACTION = "freeze_cmd_action"
    const val KEY_CMD_PACKAGES = "freeze_cmd_packages"
    const val KEY_CMD_USER_ID = "freeze_cmd_user_id"

    const val ACTION_FREEZE = "freeze"
    const val ACTION_UNFREEZE = "unfreeze"

    val PROTECTED_CORE_PACKAGES: Set<String> = Collections.unmodifiableSet(
        HashSet<String>().apply {
            add("android")
            add("system")
            add(SELF_PACKAGE)
        }
    )

    val WARN_SYSTEM_PACKAGES: Set<String> = Collections.unmodifiableSet(
        HashSet<String>().apply {
            add("com.android.systemui")
            add("com.android.settings")
            add("com.android.phone")
            add("com.android.providers.settings")
            add("com.android.launcher3")
        }
    )

    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9._]+$")

    fun isValidPackageName(pkg: String): Boolean {
        return pkg.isNotEmpty() && pkg.length <= 256 && PACKAGE_NAME_REGEX.matches(pkg)
    }

    fun isProtectedCorePackage(pkg: String): Boolean {
        return pkg in PROTECTED_CORE_PACKAGES
    }

    fun encodePackages(pkgs: Collection<String>): String {
        if (pkgs.isEmpty()) return ""
        val clean = java.util.TreeSet<String>()
        for (raw in pkgs) {
            val pkg = raw.trim()
            if (isValidPackageName(pkg) && pkg !in PROTECTED_CORE_PACKAGES) {
                clean.add(pkg)
            }
        }
        return clean.joinToString("\n")
    }

    fun decodePackages(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        val out = java.util.HashSet<String>()
        var start = 0
        val len = raw.length
        while (start <= len) {
            val end = raw.indexOf('\n', start).let { if (it < 0) len else it }
            if (end > start) {
                val pkg = raw.substring(start, end).trim()
                if (isValidPackageName(pkg) && pkg !in PROTECTED_CORE_PACKAGES) {
                    out.add(pkg)
                }
            }
            if (end >= len) break
            start = end + 1
        }
        return Collections.unmodifiableSet(out)
    }
}
