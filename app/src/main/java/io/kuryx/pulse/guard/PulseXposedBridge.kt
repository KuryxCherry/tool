package io.kuryx.pulse.guard

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.kuryx.pulse.core.TelemetryStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object PulseXposedBridge {

    private const val KEY_LOCAL_CMD_SEQ = "local_cmd_seq"

    private val initialized = AtomicBoolean(false)
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PulseXposedSync").apply { isDaemon = true }
    }

    private lateinit var appContext: Context
    private lateinit var localPrefs: SharedPreferences

    @Volatile
    private var currentService: XposedService? = null

    private val _status = MutableStateFlow(XposedBridgeStatus())
    val status: StateFlow<XposedBridgeStatus> = _status.asStateFlow()

    fun init(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        appContext = context.applicationContext
        localPrefs = appContext.getSharedPreferences(
            GuardContract.LOCAL_PREF_NAME,
            Context.MODE_PRIVATE
        )

        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                currentService = service
                val scope = runCatching { service.scope }.getOrDefault(emptyList())
                val api = runCatching { service.apiVersion }.getOrDefault(0)
                _status.value = XposedBridgeStatus(
                    active = true,
                    frameworkName = runCatching { service.frameworkName }.getOrDefault("LSPosed"),
                    frameworkVersion = runCatching { service.frameworkVersion }.getOrDefault(""),
                    apiVersion = api,
                    scope = scope,
                    hasSystemScope = "system" in scope,
                    supportsHotReload = api >= XposedService.API_102
                )
                val snapshot = loadConfig()
                val monitorCfg = runCatching { TelemetryStore(appContext).loadMonitorConfig() }.getOrNull()
                val keepAlive = if (monitorCfg != null) {
                    monitorCfg.dailyEnabled && monitorCfg.keepAliveEnabled
                } else {
                    localPrefs.getBoolean(GuardContract.KEY_DAILY_KEEP_ALIVE, false)
                }
                localPrefs.edit().putBoolean(GuardContract.KEY_DAILY_KEEP_ALIVE, keepAlive).apply()
                ioExecutor.execute {
                    pushConfigToRemote(service, snapshot, keepAlive)
                }
            }

            override fun onServiceDied(service: XposedService) {
                if (currentService === service) {
                    currentService = null
                }
                _status.value = XposedBridgeStatus()
            }
        })
    }

    fun loadConfig(): GuardConfig {
        if (!::localPrefs.isInitialized) return GuardConfig()
        val associatedEnabled = if (localPrefs.contains(GuardContract.KEY_ASSOCIATED_START_ENABLED)) {
            localPrefs.getBoolean(GuardContract.KEY_ASSOCIATED_START_ENABLED, false)
        } else {
            localPrefs.getBoolean(GuardContract.KEY_LEGACY_LINK_START_RESTRICT_ENABLED, false)
        }
        return GuardConfig(
            autostartEnabled = localPrefs.getBoolean(GuardContract.KEY_AUTOSTART_ENABLED, false),
            autostartPackages = GuardContract.decodePackages(
                localPrefs.getString(GuardContract.KEY_AUTOSTART_PACKAGES, "")
            ),
            associatedStartEnabled = associatedEnabled,
            associatedStartPackages = GuardContract.decodePackages(
                localPrefs.getString(GuardContract.KEY_ASSOCIATED_START_PACKAGES, "")
            ),
            taskCleanupEnabled = localPrefs.getBoolean(GuardContract.KEY_TASK_CLEANUP_ENABLED, false),
            taskCleanupPackages = GuardContract.decodePackages(
                localPrefs.getString(GuardContract.KEY_TASK_CLEANUP_PACKAGES, "")
            ),
            autoRefreezeEnabled = localPrefs.getBoolean(GuardContract.KEY_AUTO_REFREEZE_ENABLED, false),
            autoRefreezePackages = GuardContract.decodePackages(
                localPrefs.getString(GuardContract.KEY_AUTO_REFREEZE_PACKAGES, "")
            ),
            verboseGuardLog = localPrefs.getBoolean(GuardContract.KEY_VERBOSE_GUARD_LOG, false)
        )
    }

    fun saveConfig(config: GuardConfig) {
        if (!::localPrefs.isInitialized) return
        val autostartRaw = GuardContract.encodePackages(config.autostartPackages)
        val associatedRaw = GuardContract.encodePackages(config.associatedStartPackages)
        val cleanupRaw = GuardContract.encodePackages(config.taskCleanupPackages)
        val refreezeRaw = GuardContract.encodePackages(config.autoRefreezePackages)

        localPrefs.edit()
            .putBoolean(GuardContract.KEY_AUTOSTART_ENABLED, config.autostartEnabled)
            .putString(GuardContract.KEY_AUTOSTART_PACKAGES, autostartRaw)
            .putBoolean(GuardContract.KEY_ASSOCIATED_START_ENABLED, config.associatedStartEnabled)
            .putString(GuardContract.KEY_ASSOCIATED_START_PACKAGES, associatedRaw)
            .putBoolean(GuardContract.KEY_TASK_CLEANUP_ENABLED, config.taskCleanupEnabled)
            .putString(GuardContract.KEY_TASK_CLEANUP_PACKAGES, cleanupRaw)
            .putBoolean(GuardContract.KEY_AUTO_REFREEZE_ENABLED, config.autoRefreezeEnabled)
            .putString(GuardContract.KEY_AUTO_REFREEZE_PACKAGES, refreezeRaw)
            .putBoolean(GuardContract.KEY_VERBOSE_GUARD_LOG, config.verboseGuardLog)
            .apply()

        val keepAlive = localPrefs.getBoolean(GuardContract.KEY_DAILY_KEEP_ALIVE, false)
        val service = currentService ?: return
        ioExecutor.execute {
            pushConfigToRemote(service, config, keepAlive)
        }
    }

    fun setDailyKeepAlive(enabled: Boolean) {
        if (!::localPrefs.isInitialized) return
        localPrefs.edit().putBoolean(GuardContract.KEY_DAILY_KEEP_ALIVE, enabled).apply()
        val service = currentService ?: return
        ioExecutor.execute {
            runCatching {
                val remote = service.getRemotePreferences(GuardContract.PREF_GROUP)
                remote.edit()
                    .putBoolean(GuardContract.KEY_DAILY_KEEP_ALIVE, enabled)
                    .commit()
            }
        }
    }

    fun dispatchFreezeCommand(
        action: String,
        packages: Collection<String>,
        userId: Int = 0
    ): Boolean {
        val service = currentService ?: return false
        if ("system" !in _status.value.scope) return false
        val encoded = GuardContract.encodePackages(packages)
        if (encoded.isEmpty()) return false

        return runCatching {
            val remote = service.getRemotePreferences(GuardContract.PREF_GROUP)
            val localSeq = if (::localPrefs.isInitialized) {
                localPrefs.getLong(KEY_LOCAL_CMD_SEQ, 0L)
            } else {
                0L
            }
            val remoteSeq = remote.getLong(GuardContract.KEY_CMD_SEQ, 0L)
            val nextSeq = maxOf(localSeq, remoteSeq) + 1L
            if (::localPrefs.isInitialized) {
                localPrefs.edit().putLong(KEY_LOCAL_CMD_SEQ, nextSeq).apply()
            }
            remote.edit()
                .putString(GuardContract.KEY_CMD_ACTION, action)
                .putString(GuardContract.KEY_CMD_PACKAGES, encoded)
                .putInt(GuardContract.KEY_CMD_USER_ID, userId)
                .putLong(GuardContract.KEY_CMD_SEQ, nextSeq)
                .commit()
        }.getOrDefault(false)
    }

    fun requestSystemScope(onResult: (Boolean, String) -> Unit) {
        val service = currentService
        if (service == null) {
            onResult(false, "LSPosed 服务未连接，请先在 LSPosed 管理器中启用模块")
            return
        }
        runCatching {
            service.requestScope(listOf("system"), object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: List<String>) {
                    val updatedScope = runCatching { service.scope }.getOrDefault(approved)
                    _status.value = _status.value.copy(
                        scope = updatedScope,
                        hasSystemScope = "system" in updatedScope
                    )
                    onResult("system" in updatedScope, "已授予系统框架作用域，如未生效请执行热重载或重启系统")
                }

                override fun onScopeRequestFailed(message: String) {
                    onResult(false, "作用域请求被拒绝: $message")
                }
            })
        }.onFailure { t ->
            onResult(false, t.message ?: "请求作用域失败")
        }
    }

    fun hotReloadSystemServer(onResult: (Boolean, String) -> Unit) {
        val service = currentService
        if (service == null) {
            onResult(false, "LSPosed 服务未连接")
            return
        }
        val api = runCatching { service.apiVersion }.getOrDefault(0)
        if (api < XposedService.API_102) {
            onResult(false, "当前 Xposed API ($api) 不支持热重载，请重启系统生效")
            return
        }

        val targets = runCatching {
            service.runningTargets.filter { it.state != HookedTarget.State.RELOADING }
        }.getOrElse { t ->
            onResult(false, "读取运行目标失败: ${t.message}")
            return
        }

        if (targets.isEmpty()) {
            onResult(false, "未发现已注入的系统进程，请确认已勾选系统框架作用域或重启一次")
            return
        }

        val lock = Any()
        var remaining = targets.size
        var anyFailed = false
        val messages = ArrayList<String>(targets.size)

        for (target in targets) {
            runCatching {
                service.hotReloadModule(target, Bundle()) { reloadedTarget, result ->
                    val status = result.status()
                    val msg = result.message()
                    val line = if (msg.isNullOrBlank()) {
                        "${reloadedTarget.processName}: $status"
                    } else {
                        "${reloadedTarget.processName}: $status ($msg)"
                    }
                    val allDone: Boolean
                    synchronized(lock) {
                        if (status.name != "SUCCEEDED") {
                            anyFailed = true
                        }
                        messages += line
                        remaining -= 1
                        allDone = remaining == 0
                    }
                    if (allDone) {
                        onResult(!anyFailed, messages.joinToString("\n"))
                    }
                }
            }.onFailure { t ->
                val allDone: Boolean
                synchronized(lock) {
                    anyFailed = true
                    messages += "${target.processName}: ${t.message ?: "ERROR"}"
                    remaining -= 1
                    allDone = remaining == 0
                }
                if (allDone) {
                    onResult(false, messages.joinToString("\n"))
                }
            }
        }
    }

    private fun pushConfigToRemote(service: XposedService, config: GuardConfig, dailyKeepAlive: Boolean) {
        runCatching {
            val remote = service.getRemotePreferences(GuardContract.PREF_GROUP)
            remote.edit()
                .putBoolean(GuardContract.KEY_AUTOSTART_ENABLED, config.autostartEnabled)
                .putString(
                    GuardContract.KEY_AUTOSTART_PACKAGES,
                    GuardContract.encodePackages(config.autostartPackages)
                )
                .putBoolean(GuardContract.KEY_ASSOCIATED_START_ENABLED, config.associatedStartEnabled)
                .putString(
                    GuardContract.KEY_ASSOCIATED_START_PACKAGES,
                    GuardContract.encodePackages(config.associatedStartPackages)
                )
                .putBoolean(GuardContract.KEY_TASK_CLEANUP_ENABLED, config.taskCleanupEnabled)
                .putString(
                    GuardContract.KEY_TASK_CLEANUP_PACKAGES,
                    GuardContract.encodePackages(config.taskCleanupPackages)
                )
                .putBoolean(GuardContract.KEY_AUTO_REFREEZE_ENABLED, config.autoRefreezeEnabled)
                .putString(
                    GuardContract.KEY_AUTO_REFREEZE_PACKAGES,
                    GuardContract.encodePackages(config.autoRefreezePackages)
                )
                .putBoolean(GuardContract.KEY_VERBOSE_GUARD_LOG, config.verboseGuardLog)
                .putBoolean(GuardContract.KEY_DAILY_KEEP_ALIVE, dailyKeepAlive)
                .commit()
        }
    }
}
