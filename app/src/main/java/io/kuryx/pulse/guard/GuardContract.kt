package io.kuryx.pulse.guard

import java.util.Collections

object GuardContract {
    const val SELF_PACKAGE = "io.kuryx.pulse"

    const val PREF_GROUP = "pulse_guard"
    const val LOCAL_PREF_NAME = "pulse_guard_local"

    const val KEY_AUTOSTART_ENABLED = "autostart_enabled"
    const val KEY_AUTOSTART_PACKAGES = "autostart_packages"
    const val KEY_ASSOCIATED_START_ENABLED = "associated_start_enabled"
    const val KEY_ASSOCIATED_START_PACKAGES = "associated_start_packages"
    const val KEY_LEGACY_LINK_START_RESTRICT_ENABLED = "link_start_restrict_enabled"

    const val KEY_TASK_CLEANUP_ENABLED = "task_cleanup_enabled"
    const val KEY_TASK_CLEANUP_PACKAGES = "task_cleanup_packages"

    const val KEY_AUTO_REFREEZE_ENABLED = "auto_refreeze_enabled"
    const val KEY_AUTO_REFREEZE_PACKAGES = "auto_refreeze_packages"

    const val KEY_DAILY_KEEP_ALIVE = "daily_keep_alive"
    const val KEY_VERBOSE_GUARD_LOG = "verbose_guard_log"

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

    val TRUSTED_ASSOCIATED_CALLER_PACKAGES: Set<String> = Collections.unmodifiableSet(
        HashSet<String>().apply {
            add("android")
            add("system")
            add(SELF_PACKAGE)
            add("com.android.systemui")
            add("com.android.settings")
            add("com.android.nfc")
            add("com.google.android.nfc")
            add("com.android.intentresolver")
            add("com.google.android.intentresolver")
            add("com.android.packageinstaller")
            add("com.google.android.packageinstaller")
            add("com.android.permissioncontroller")
            add("com.google.android.permissioncontroller")
            add("com.android.documentsui")
            add("com.google.android.documentsui")
            add("com.android.shell")
        }
    )

    val NFC_DISCOVERY_ACTIONS: Set<String> = Collections.unmodifiableSet(
        HashSet<String>().apply {
            add("android.nfc.action.NDEF_DISCOVERED")
            add("android.nfc.action.TECH_DISCOVERED")
            add("android.nfc.action.TAG_DISCOVERED")
            add("android.nfc.action.TRANSACTION_DETECTED")
        }
    )

    const val PERM_BIND_NFC_SERVICE = "android.permission.BIND_NFC_SERVICE"

    val NFC_HCE_SERVICE_ACTIONS: Set<String> = Collections.unmodifiableSet(
        HashSet<String>().apply {
            add("android.nfc.cardemulation.action.HOST_APDU_SERVICE")
            add("android.nfc.cardemulation.action.OFF_HOST_APDU_SERVICE")
            add("android.nfc.cardemulation.action.HOST_NFCF_SERVICE")
        }
    )

    val FALLBACK_LAUNCHER_PACKAGES: Set<String> = Collections.unmodifiableSet(
        HashSet<String>().apply {
            add("com.android.launcher3")
            add("com.android.launcher")
            add("com.google.android.apps.nexuslauncher")
            add("com.miui.home")
            add("com.sec.android.app.launcher")
            add("com.oppo.launcher")
            add("com.huawei.android.launcher")
        }
    )

    val WARN_SYSTEM_PACKAGES: Set<String> = Collections.unmodifiableSet(
        HashSet<String>().apply {
            add("com.android.systemui")
            add("com.android.settings")
            add("com.android.phone")
            add("com.android.providers.settings")
            add("com.android.providers.contacts")
            add("com.android.providers.downloads")
            add("com.android.providers.downloads.ui")
            add("com.android.bookmarkprovider")
            add("com.android.launcher3")
            add("com.android.inputmethod.latin")
            add("com.android.deskclock")
            add("nep.timeline.cirno")
            add("org.lsposed.manager")
            add("com.tsng.hidemyapplist")
            add("io.github.magisk317.mipush")
            add("org.rouyashiki.yukisu")
            add("me.weishu.kernelsu")
            add("com.topjohnwu.magisk")
        }
    )

    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9._]+$")

    fun isValidPackageName(pkg: String): Boolean {
        return pkg.isNotEmpty() && pkg.length <= 256 && PACKAGE_NAME_REGEX.matches(pkg)
    }

    fun isProtectedCorePackage(pkg: String): Boolean {
        return pkg in PROTECTED_CORE_PACKAGES
    }

    fun isWarnInfrastructurePackage(pkg: String): Boolean {
        return pkg in WARN_SYSTEM_PACKAGES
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
