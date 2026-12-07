package io.kuryx.pulse.xposed

import android.annotation.SuppressLint
import android.app.usage.UsageEvents
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.util.Log
import android.util.SparseArray
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import io.kuryx.pulse.guard.GuardContract
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class PulseXposedEntry : XposedModule() {

    companion object {
        private const val TAG = "PulseGuard"
        private const val LAUNCH_GRACE_WINDOW_MS = 8_000L
        private const val TASK_REMOVAL_DELAY_MS = 220L
        private const val TASK_EVENT_DEDUP_MS = 600L
        private const val ACTIVITY_STOPPED_EVENT = UsageEvents.Event.ACTIVITY_STOPPED
        private const val ACTIVITY_DESTROYED_EVENT = UsageEvents.Event.ACTIVITY_STOPPED + 1
        private const val MONITOR_PROCESS_NAME = "io.kuryx.pulse:monitor"
        private const val MONITOR_SERVICE_CLASS = "io.kuryx.pulse.service.MonitorService"
        private const val ACTION_REVIVE_DAILY = "io.kuryx.pulse.ACTION_REVIVE_DAILY"
        private const val REVIVE_WINDOW_MS = 120_000L
        private const val MAX_REVIVES_PER_WINDOW = 3
        private const val BLOCK_LOG_WINDOW_MS = 60_000L
        private const val MAX_BLOCK_LOG_KEYS = 256
        private const val START_ABORTED = 102
        private const val PER_USER_RANGE = 100_000

        private val STANDARD_PICKER_ACTIONS: Set<String> = Collections.unmodifiableSet(
            HashSet<String>().apply {
                add(Intent.ACTION_OPEN_DOCUMENT)
                add(Intent.ACTION_GET_CONTENT)
                add(Intent.ACTION_CREATE_DOCUMENT)
                add(Intent.ACTION_OPEN_DOCUMENT_TREE)
                add(Intent.ACTION_PICK)
                add(Intent.ACTION_CHOOSER)
                add(Intent.ACTION_DELETE)
                add("android.provider.action.PICK_IMAGES")
                add("android.media.action.IMAGE_CAPTURE")
                add("android.media.action.VIDEO_CAPTURE")
                add("android.intent.action.INSTALL_PACKAGE")
                add("android.intent.action.UNINSTALL_PACKAGE")
            }
        )
    }

    private class BlockLogBucket(
        var windowStartMs: Long,
        var suppressedCount: Int = 0
    )

    @Volatile
    private var hostClassLoader: ClassLoader? = null

    @Volatile
    private var amsInstance: Any? = null

    @Volatile
    private var amsContext: Context? = null

    @Volatile
    private var forceStopMethod: Method? = null

    @Volatile
    private var autostartEnabled: Boolean = false

    @Volatile
    private var autostartPackages: Set<String> = emptySet()

    @Volatile
    private var associatedStartEnabled: Boolean = false

    @Volatile
    private var associatedStartPackages: Set<String> = emptySet()

    @Volatile
    private var cachedLauncherPackages: Set<String> = GuardContract.FALLBACK_LAUNCHER_PACKAGES

    @Volatile
    private var trustedCallerAppIds: Set<Int> = emptySet()

    @Volatile
    private var cachedNfcHceServices: Set<String> = emptySet()

    @Volatile
    private var taskCleanupEnabled: Boolean = false

    @Volatile
    private var taskCleanupPackages: Set<String> = emptySet()

    @Volatile
    private var autoRefreezeEnabled: Boolean = false

    @Volatile
    private var autoRefreezePackages: Set<String> = emptySet()

    @Volatile
    private var dailyKeepAlive: Boolean = false

    @Volatile
    private var verboseGuardLog: Boolean = false

    @Volatile
    private var monitorProcessAlive: Boolean = false

    @Volatile
    private var receiversRegistered: Boolean = false

    @Volatile
    private var keepAliveSysReceiver: BroadcastReceiver? = null

    @Volatile
    private var keepAlivePkgReceiver: BroadcastReceiver? = null

    private val reviveLock = Any()
    private val reviveTimestampsMs = ArrayDeque<Long>()
    private var reviveRunnable: Runnable? = null

    private var workerThread: HandlerThread? = null

    @Volatile
    private var workerHandler: Handler? = null

    // Keep strong references because RemotePreferences tracks listeners in a WeakHashMap.
    private var remotePrefs: SharedPreferences? = null
    private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val cmdLock = Any()
    private var lastHandledCmdSeq: Long = 0L

    private val hookHandles = CopyOnWriteArrayList<XposedInterface.HookHandle>()
    private val activityTokens = ConcurrentHashMap<String, ConcurrentHashMap<Int, Int>>()
    private val lastActivityLaunchMs = ConcurrentHashMap<String, Long>()
    private val recentTaskEventsMs = ConcurrentHashMap<String, Long>()
    private val blockLogBuckets = ConcurrentHashMap<String, BlockLogBucket>()

    // Reflection caches resolved lazily against host ClassLoader.
    @Volatile
    private var amsPidsField: Field? = null

    @Volatile
    private var pidMapSizeMethod: Method? = null

    @Volatile
    private var pidMapValueAtMethod: Method? = null

    @Volatile
    private var pidMapSparseArrayField: Field? = null

    @Volatile
    private var processRecordInfoField: Field? = null

    @Volatile
    private var processRecordNameField: Field? = null

    @Volatile
    private var activityRecordPkgField: Field? = null

    @Volatile
    private var activityRecordInfoField: Field? = null

    @Volatile
    private var activityRecordGetTaskMethod: Method? = null

    @Volatile
    private var taskUserIdField: Field? = null

    @Volatile
    private var taskIdField: Field? = null

    @Volatile
    private var taskRealActivityField: Field? = null

    @Volatile
    private var taskOrigActivityField: Field? = null

    @Volatile
    private var taskIntentField: Field? = null

    @Volatile
    private var hostingIsTypeActivityMethod: Method? = null

    @Volatile
    private var hostingIsTopAppMethod: Method? = null

    @Volatile
    private var hostingGetTypeMethod: Method? = null

    @Volatile
    private var hostingGetNameMethod: Method? = null

    @Volatile
    private var starterServiceField: Field? = null

    @Volatile
    private var atmsGetProcessControllerMethod: Method? = null

    @Volatile
    private var wpcInfoField: Field? = null

    @Volatile
    private var requestIntentField: Field? = null

    @Volatile
    private var requestActivityInfoField: Field? = null

    @Volatile
    private var requestCallingPackageField: Field? = null

    @Volatile
    private var requestCallingUidField: Field? = null

    @Volatile
    private var requestRealCallingUidField: Field? = null

    @Volatile
    private var requestCallerField: Field? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (!param.isSystemServer) {
            runCatching { detach() }
            return
        }
        logI("Loaded in system_server (${param.processName}), framework=$frameworkName $frameworkVersion")
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        val cl = param.classLoader
        hostClassLoader = cl
        initWorker()
        initRemotePreferences(isHotReload = false)
        installAllHooks(cl)
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        val prefs = remotePrefs
        val listener = prefListener
        if (prefs != null && listener != null) {
            runCatching { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }
        remotePrefs = null
        prefListener = null

        workerHandler?.removeCallbacksAndMessages(null)
        workerHandler = null
        workerThread?.quitSafely()
        workerThread = null
        unregisterKeepAliveReceivers()

        val savedState = java.util.HashMap<String, Any>()
        hostClassLoader?.let { savedState["hostClassLoader"] = it }
        amsInstance?.let { savedState["amsInstance"] = it }
        savedState["activeFg"] = java.util.ArrayList<String>(activityTokens.keys)
        savedState["monitorAlive"] = java.lang.Boolean.valueOf(monitorProcessAlive)
        val seqSnapshot = synchronized(cmdLock) { lastHandledCmdSeq }
        savedState["lastCmdSeq"] = java.lang.Long.valueOf(seqSnapshot)
        param.setSavedInstanceState(savedState)

        hostClassLoader = null
        amsInstance = null
        amsContext = null
        forceStopMethod = null
        clearReflectionCaches()
        activityTokens.clear()
        lastActivityLaunchMs.clear()
        recentTaskEventsMs.clear()
        blockLogBuckets.clear()
        hookHandles.clear()

        return true
    }

    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        for (handle in param.oldHookHandles) {
            runCatching { handle.unhook() }
        }
        hookHandles.clear()

        val saved = param.savedInstanceState as? Map<*, *>
        if (saved == null) {
            logW("Hot reload missing saved state, hooks will not reinstall")
            return
        }

        val cl = saved["hostClassLoader"] as? ClassLoader
        if (cl == null) {
            logW("Hot reload missing hostClassLoader")
            return
        }
        hostClassLoader = cl

        val ams = saved["amsInstance"]
        monitorProcessAlive = (saved["monitorAlive"] as? Boolean) ?: false
        if (ams != null) {
            captureAms(ams)
        }

        val seq = (saved["lastCmdSeq"] as? Number)?.toLong() ?: 0L
        synchronized(cmdLock) {
            lastHandledCmdSeq = seq
        }

        val now = SystemClock.elapsedRealtime()
        val activeFg = saved["activeFg"] as? List<*>
        if (activeFg != null) {
            for (item in activeFg) {
                if (item is String && item.isNotEmpty()) {
                    lastActivityLaunchMs[item] = now
                }
            }
        }

        initWorker()
        workerHandler?.post {
            syncMonitorProcessAlive()
            refreshTrustedCallersInternal()
        }
        initRemotePreferences(isHotReload = true)
        installAllHooks(cl)
        logI("Hot reload completed in system_server")
    }

    private fun initWorker() {
        val thread = HandlerThread("PulseGuardWorker").apply {
            isDaemon = true
            start()
        }
        workerThread = thread
        workerHandler = Handler(thread.looper)
    }

    private fun initRemotePreferences(isHotReload: Boolean) {
        try {
            val prefs = getRemotePreferences(GuardContract.PREF_GROUP)
            remotePrefs = prefs
            reloadGuardConfig(prefs, changedKey = null)

            val initialSeq = prefs.getLong(GuardContract.KEY_CMD_SEQ, 0L)
            synchronized(cmdLock) {
                lastHandledCmdSeq = if (isHotReload) {
                    maxOf(lastHandledCmdSeq, initialSeq)
                } else {
                    initialSeq
                }
            }

            val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
                reloadGuardConfig(sp, changedKey = key)
                if (key == GuardContract.KEY_CMD_SEQ || key == null) {
                    maybeDispatchFreezeCommand(sp)
                }
            }
            prefListener = listener
            prefs.registerOnSharedPreferenceChangeListener(listener)
        } catch (t: Throwable) {
            logE("Failed to initialize RemotePreferences", t)
        }
    }

    private fun reloadGuardConfig(prefs: SharedPreferences, changedKey: String?) {
        val prevAutostart = autostartEnabled
        autostartEnabled = prefs.getBoolean(GuardContract.KEY_AUTOSTART_ENABLED, false)
        autostartPackages = GuardContract.decodePackages(
            prefs.getString(GuardContract.KEY_AUTOSTART_PACKAGES, "")
        )
        val prevAssociated = associatedStartEnabled
        associatedStartEnabled = if (prefs.contains(GuardContract.KEY_ASSOCIATED_START_ENABLED)) {
            prefs.getBoolean(GuardContract.KEY_ASSOCIATED_START_ENABLED, false)
        } else {
            prefs.getBoolean(GuardContract.KEY_LEGACY_LINK_START_RESTRICT_ENABLED, false)
        }
        associatedStartPackages = GuardContract.decodePackages(
            prefs.getString(GuardContract.KEY_ASSOCIATED_START_PACKAGES, "")
        )
        if ((!prevAutostart && autostartEnabled) || (!prevAssociated && associatedStartEnabled)) {
            refreshTrustedCallersAsync()
        }
        taskCleanupEnabled = prefs.getBoolean(GuardContract.KEY_TASK_CLEANUP_ENABLED, false)
        taskCleanupPackages = GuardContract.decodePackages(
            prefs.getString(GuardContract.KEY_TASK_CLEANUP_PACKAGES, "")
        )
        autoRefreezeEnabled = prefs.getBoolean(GuardContract.KEY_AUTO_REFREEZE_ENABLED, false)
        autoRefreezePackages = GuardContract.decodePackages(
            prefs.getString(GuardContract.KEY_AUTO_REFREEZE_PACKAGES, "")
        )
        verboseGuardLog = prefs.getBoolean(GuardContract.KEY_VERBOSE_GUARD_LOG, false)
        if (!verboseGuardLog) {
            blockLogBuckets.clear()
        }
        val prevKeepAlive = dailyKeepAlive
        dailyKeepAlive = prefs.getBoolean(GuardContract.KEY_DAILY_KEEP_ALIVE, false)
        val keepAliveJustEnabled = !prevKeepAlive && dailyKeepAlive
        val shouldCheckRevive = dailyKeepAlive &&
            amsContext != null &&
            !monitorProcessAlive &&
            (keepAliveJustEnabled || changedKey == null || changedKey == GuardContract.KEY_DAILY_KEEP_ALIVE)
        if (shouldCheckRevive) {
            scheduleMonitorRevive(if (prevKeepAlive) "config_sync" else "keepalive_enabled", 2_500L)
        } else if (!dailyKeepAlive) {
            cancelPendingRevive()
        }
    }

    private fun maybeDispatchFreezeCommand(prefs: SharedPreferences) {
        val action: String
        val pkgs: Set<String>
        val userId: Int
        synchronized(cmdLock) {
            val seq = prefs.getLong(GuardContract.KEY_CMD_SEQ, 0L)
            if (seq <= lastHandledCmdSeq) return
            val rawAction = prefs.getString(GuardContract.KEY_CMD_ACTION, "")?.trim().orEmpty()
            val decoded = GuardContract.decodePackages(prefs.getString(GuardContract.KEY_CMD_PACKAGES, ""))
            if (rawAction.isEmpty() || decoded.isEmpty()) return
            lastHandledCmdSeq = seq
            action = rawAction
            pkgs = decoded
            userId = prefs.getInt(GuardContract.KEY_CMD_USER_ID, 0)
        }
        workerHandler?.post {
            executeFreezeCommand(action, pkgs, userId)
        }
    }

    private fun installAllHooks(cl: ClassLoader) {
        installAmsHook(cl)
        installActivityUsageHook(cl)
        installProcessStartHooks(cl)
        installActivityStartHook(cl)
        installMonitorProcessTrackHooks(cl)
        installRemoveTaskHook(cl)
        installNotifyTaskRemovedHook(cl)
    }

    private fun installMonitorProcessTrackHooks(cl: ClassLoader) {
        try {
            val processListClass = Class.forName("com.android.server.am.ProcessList", false, cl)

            val addMethods = processListClass.declaredMethods.filter { m ->
                m.name == "addProcessNameLocked" &&
                    m.parameterTypes.any { it.name == "com.android.server.am.ProcessRecord" }
            }
            for (method in addMethods) {
                val prIdx = method.parameterTypes.indexOfFirst { it.name == "com.android.server.am.ProcessRecord" }
                hookHandles += hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(XposedInterface.Hooker { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val pr = chain.getArg(prIdx)
                            if (extractProcessName(pr) == MONITOR_PROCESS_NAME) {
                                monitorProcessAlive = true
                                cancelPendingRevive()
                            }
                        }
                        res
                    })
            }

            val removeMethods = processListClass.declaredMethods.filter { m ->
                m.name == "removeProcessNameLocked" &&
                    m.parameterTypes.any { it == String::class.java }
            }
            for (method in removeMethods) {
                val strIdx = method.parameterTypes.indexOfFirst { it == String::class.java }
                val prIdx = method.parameterTypes.indexOfFirst { it.name == "com.android.server.am.ProcessRecord" }
                hookHandles += hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(XposedInterface.Hooker { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val name = (if (strIdx >= 0) chain.getArg(strIdx) as? String else null)
                                ?: (if (prIdx >= 0) extractProcessName(chain.getArg(prIdx)) else null)
                            if (name == MONITOR_PROCESS_NAME) {
                                monitorProcessAlive = false
                                if (dailyKeepAlive) {
                                    scheduleMonitorRevive("process_removed", 3_500L)
                                }
                            }
                        }
                        res
                    })
            }
        } catch (t: Throwable) {
            logW("Failed to install monitor process track hooks", t)
        }
    }

    private fun installAmsHook(cl: ClassLoader) {
        try {
            val amsClass = Class.forName("com.android.server.am.ActivityManagerService", false, cl)
            val setSystemProcess = runCatching { amsClass.getDeclaredMethod("setSystemProcess") }.getOrNull()
            if (setSystemProcess != null) {
                hookHandles += hook(setSystemProcess)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(XposedInterface.Hooker { chain ->
                        val res = chain.proceed()
                        chain.thisObject?.let { captureAms(it) }
                        res
                    })
                return
            }

            val lifecycleClass = Class.forName("com.android.server.am.ActivityManagerService\$Lifecycle", false, cl)
            val onStart = lifecycleClass.getDeclaredMethod("onStart")
            hookHandles += hook(onStart)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(XposedInterface.Hooker { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val thisObj = chain.thisObject ?: return@runCatching
                        val field = findFieldInHierarchy(thisObj.javaClass, "mService") ?: return@runCatching
                        field.get(thisObj)?.let { captureAms(it) }
                    }
                    res
                })
        } catch (t: Throwable) {
            logE("Failed to install AMS hook", t)
        }
    }

    private fun installActivityUsageHook(cl: ClassLoader) {
        try {
            val atmsClass = Class.forName("com.android.server.wm.ActivityTaskManagerService", false, cl)
            val methods = atmsClass.declaredMethods.filter {
                it.name == "updateActivityUsageStats" && it.parameterCount == 2
            }
            if (methods.isEmpty()) {
                logW("updateActivityUsageStats method not found on ATMS")
                return
            }
            for (method in methods) {
                val pTypes = method.parameterTypes
                val valid = (pTypes[0].name == "com.android.server.wm.ActivityRecord" && pTypes[1] == Int::class.javaPrimitiveType) ||
                    (pTypes[1].name == "com.android.server.wm.ActivityRecord" && pTypes[0] == Int::class.javaPrimitiveType)
                if (!valid) continue

                hookHandles += hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(XposedInterface.Hooker { chain ->
                        try {
                            if (autostartEnabled || associatedStartEnabled || taskCleanupEnabled || autoRefreezeEnabled) {
                                val args = chain.args
                                if (args.size == 2) {
                                    val eventFirst = args[0] is Int
                                    val event = (if (eventFirst) args[0] else args[1]) as? Int
                                    val record = if (eventFirst) args[1] else args[0]
                                    if (event != null && record != null) {
                                        handleActivityUsageEvent(record, event)
                                    }
                                }
                            }
                        } catch (t: Throwable) {
                            logW("Error in updateActivityUsageStats hook", t)
                        }
                        chain.proceed()
                    })
            }
        } catch (t: Throwable) {
            logE("Failed to install ActivityUsage hook", t)
        }
    }

    private fun handleActivityUsageEvent(activityRecord: Any, event: Int) {
        if (event != UsageEvents.Event.ACTIVITY_RESUMED &&
            event != ACTIVITY_STOPPED_EVENT &&
            event != ACTIVITY_DESTROYED_EVENT
        ) {
            return
        }
        val pkg = extractActivityPackage(activityRecord) ?: return
        val token = System.identityHashCode(activityRecord)
        if (event == UsageEvents.Event.ACTIVITY_RESUMED) {
            val taskId = extractActivityTaskId(activityRecord)
            val map = activityTokens.computeIfAbsent(pkg) {
                ConcurrentHashMap<Int, Int>()
            }
            map[token] = taskId
            lastActivityLaunchMs[pkg] = SystemClock.elapsedRealtime()
        } else {
            val map = activityTokens[pkg]
            if (map != null) {
                map.remove(token)
                if (map.isEmpty()) {
                    activityTokens.remove(pkg, map)
                }
            }
        }
    }

    private fun installProcessStartHooks(cl: ClassLoader) {
        try {
            val processListClass = Class.forName("com.android.server.am.ProcessList", false, cl)

            // Overload A: startProcessLocked(..., ApplicationInfo, ..., HostingRecord, ...) -> ProcessRecord
            val overloadA = processListClass.declaredMethods.firstOrNull { m ->
                m.name == "startProcessLocked" &&
                    m.returnType.name == "com.android.server.am.ProcessRecord" &&
                    m.parameterTypes.any { it == ApplicationInfo::class.java } &&
                    m.parameterTypes.any { it.name == "com.android.server.am.HostingRecord" }
            }
            if (overloadA != null) {
                val appInfoIdx = overloadA.parameterTypes.indexOfFirst { it == ApplicationInfo::class.java }
                val hostingIdx = overloadA.parameterTypes.indexOfFirst { it.name == "com.android.server.am.HostingRecord" }
                hookHandles += hook(overloadA)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(XposedInterface.Hooker { chain ->
                        ensureAmsFromProcessList(chain.thisObject)
                        if (!autostartEnabled) {
                            return@Hooker chain.proceed()
                        }
                        val blocked = try {
                            val appInfo = chain.getArg(appInfoIdx) as? ApplicationInfo
                            val pkg = appInfo?.packageName
                            val hostingRecord = chain.getArg(hostingIdx)
                            pkg != null && !shouldAllowProcessStart(pkg, hostingRecord)
                        } catch (t: Throwable) {
                            logW("Error checking startProcessLocked(A)", t)
                            false
                        }
                        if (blocked) null else chain.proceed()
                    })
            } else {
                logW("ProcessList.startProcessLocked overload A not found")
            }

            // Overload B: longest startProcessLocked(ProcessRecord, HostingRecord, ...) -> boolean
            val overloadB = processListClass.declaredMethods
                .filter { m ->
                    m.name == "startProcessLocked" &&
                        m.returnType == Boolean::class.javaPrimitiveType &&
                        m.parameterCount >= 2 &&
                        m.parameterTypes[0].name == "com.android.server.am.ProcessRecord" &&
                        m.parameterTypes[1].name == "com.android.server.am.HostingRecord"
                }
                .maxByOrNull { it.parameterCount }
            if (overloadB != null) {
                hookHandles += hook(overloadB)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(XposedInterface.Hooker { chain ->
                        ensureAmsFromProcessList(chain.thisObject)
                        if (!autostartEnabled) {
                            return@Hooker chain.proceed()
                        }
                        val blocked = try {
                            val processRecord = chain.getArg(0)
                            val pkg = extractProcessRecordPackage(processRecord)
                            val hostingRecord = chain.getArg(1)
                            pkg != null && !shouldAllowProcessStart(pkg, hostingRecord)
                        } catch (t: Throwable) {
                            logW("Error checking startProcessLocked(B)", t)
                            false
                        }
                        if (blocked) java.lang.Boolean.FALSE else chain.proceed()
                    })
            } else {
                logW("ProcessList.startProcessLocked overload B not found")
            }
        } catch (t: Throwable) {
            logE("Failed to install ProcessList hooks", t)
        }
    }

    private fun shouldAllowProcessStart(pkg: String, hostingRecord: Any?): Boolean {
        if (!autostartEnabled) return true
        if (GuardContract.isProtectedCorePackage(pkg)) return true
        if (pkg !in autostartPackages) return true

        if (hostingRecord == null) return true
        if (isActivityHosting(hostingRecord)) {
            lastActivityLaunchMs[pkg] = SystemClock.elapsedRealtime()
            return true
        }
        if (isNfcHceServiceHosting(pkg, hostingRecord)) {
            return true
        }

        val activeTokens = activityTokens[pkg]
        if (activeTokens != null && activeTokens.isNotEmpty()) {
            return true
        }

        val lastLaunch = lastActivityLaunchMs[pkg] ?: 0L
        if (lastLaunch > 0L && (SystemClock.elapsedRealtime() - lastLaunch) < LAUNCH_GRACE_WINDOW_MS) {
            return true
        }

        if (verboseGuardLog) {
            val hostType = extractHostingType(hostingRecord)
            logBlockedStartRateLimited(pkg, hostType)
        }
        return false
    }

    private fun installActivityStartHook(cl: ClassLoader) {
        try {
            val starterClass = Class.forName("com.android.server.wm.ActivityStarter", false, cl)
            val methods = starterClass.declaredMethods.filter { m ->
                m.name == "executeRequest" &&
                    m.parameterCount == 1 &&
                    m.returnType == Int::class.javaPrimitiveType
            }
            if (methods.isEmpty()) {
                logW("ActivityStarter.executeRequest not found")
                return
            }
            for (method in methods) {
                hookHandles += hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(XposedInterface.Hooker { chain ->
                        if (!associatedStartEnabled) {
                            return@Hooker chain.proceed()
                        }
                        val blocked = try {
                            val request = chain.getArg(0)
                            request != null && !shouldAllowActivityStart(chain.thisObject, request)
                        } catch (t: Throwable) {
                            logW("Error checking ActivityStarter.executeRequest", t)
                            false
                        }
                        if (blocked) START_ABORTED else chain.proceed()
                    })
            }
        } catch (t: Throwable) {
            logE("Failed to install ActivityStarter hook", t)
        }
    }

    private fun shouldAllowActivityStart(activityStarter: Any?, request: Any): Boolean {
        if (!associatedStartEnabled) return true

        val actInfoField = requestActivityInfoField ?: findFieldInHierarchy(request.javaClass, "activityInfo")?.also {
            requestActivityInfoField = it
        }
        val activityInfo = actInfoField?.get(request) as? ActivityInfo

        val intentField = requestIntentField ?: findFieldInHierarchy(request.javaClass, "intent")?.also {
            requestIntentField = it
        }
        val intent = intentField?.get(request) as? Intent

        val targetPkg = activityInfo?.packageName
            ?.takeIf { it.isNotEmpty() }
            ?: intent?.component?.packageName?.takeIf { it.isNotEmpty() }
            ?: intent?.`package`?.takeIf { it.isNotEmpty() }
            ?: return true

        if (GuardContract.isProtectedCorePackage(targetPkg)) return true
        if (targetPkg !in associatedStartPackages) return true

        val activeTokens = activityTokens[targetPkg]
        if (activeTokens != null && activeTokens.isNotEmpty()) {
            return true
        }

        val action = intent?.action
        if (action != null && (action in STANDARD_PICKER_ACTIONS || action.startsWith("android.settings."))) {
            return true
        }

        val callingPkgField = requestCallingPackageField ?: findFieldInHierarchy(request.javaClass, "callingPackage")?.also {
            requestCallingPackageField = it
        }
        var callingPkg = callingPkgField?.get(request) as? String

        val callingUidField = requestCallingUidField ?: findFieldInHierarchy(request.javaClass, "callingUid")?.also {
            requestCallingUidField = it
        }
        val realCallingUidField = requestRealCallingUidField ?: findFieldInHierarchy(request.javaClass, "realCallingUid")?.also {
            requestRealCallingUidField = it
        }

        var resolvedCallingUid = (callingUidField?.get(request) as? Int) ?: -1
        val rawRealCallingUid = (realCallingUidField?.get(request) as? Int) ?: -1

        if (resolvedCallingUid < 0 || callingPkg.isNullOrEmpty()) {
            val callerAppInfo = resolveCallerAppInfoFromRequest(activityStarter, request)
            if (callerAppInfo != null) {
                if (resolvedCallingUid < 0 && callerAppInfo.uid >= 0) {
                    resolvedCallingUid = callerAppInfo.uid
                }
                if (callingPkg.isNullOrEmpty() && !callerAppInfo.packageName.isNullOrEmpty()) {
                    callingPkg = callerAppInfo.packageName
                }
            }
        }

        val effectiveCallingUid = if (resolvedCallingUid >= 0) resolvedCallingUid else rawRealCallingUid

        if (callingPkg == targetPkg) {
            lastActivityLaunchMs[targetPkg] = SystemClock.elapsedRealtime()
            return true
        }

        val targetUid = activityInfo?.applicationInfo?.uid ?: -1
        if (targetUid > 0 && (resolvedCallingUid == targetUid || rawRealCallingUid == targetUid)) {
            lastActivityLaunchMs[targetPkg] = SystemClock.elapsedRealtime()
            return true
        }

        val callingAppId = if (resolvedCallingUid >= 0) resolvedCallingUid % PER_USER_RANGE else -1
        val realAppId = if (rawRealCallingUid >= 0) rawRealCallingUid % PER_USER_RANGE else -1

        val isSystemCaller = if (callingAppId >= 0) {
            callingAppId < Process.FIRST_APPLICATION_UID
        } else {
            realAppId in 0 until Process.FIRST_APPLICATION_UID
        }
        if (isSystemCaller) {
            lastActivityLaunchMs[targetPkg] = SystemClock.elapsedRealtime()
            return true
        }

        if (action != null &&
            action in GuardContract.NFC_DISCOVERY_ACTIONS &&
            (isSystemCaller ||
                callingPkg == "com.android.nfc" ||
                callingPkg == "com.google.android.nfc" ||
                realAppId == 1027)
        ) {
            lastActivityLaunchMs[targetPkg] = SystemClock.elapsedRealtime()
            return true
        }

        val launchers = cachedLauncherPackages
        val trustedAppIds = trustedCallerAppIds
        if ((callingAppId >= 0 && callingAppId in trustedAppIds) ||
            (realAppId >= 0 && realAppId in trustedAppIds) ||
            ((callingAppId < 0 || trustedAppIds.isEmpty()) &&
                callingPkg != null &&
                (callingPkg in launchers || callingPkg in GuardContract.TRUSTED_ASSOCIATED_CALLER_PACKAGES))
        ) {
            lastActivityLaunchMs[targetPkg] = SystemClock.elapsedRealtime()
            return true
        }

        if (callingPkg.isNullOrEmpty() && resolvedCallingUid < 0 && rawRealCallingUid < 0) {
            return true
        }

        if (verboseGuardLog) {
            val callerLabel = callingPkg ?: "uid:$effectiveCallingUid"
            val scheme = intent?.scheme
            val detail = if (!scheme.isNullOrEmpty()) {
                "associated-start($callerLabel,$scheme)"
            } else {
                "associated-start($callerLabel)"
            }
            logBlockedStartRateLimited(targetPkg, detail, isAssociated = true)
        }
        return false
    }

    private fun logBlockedStartRateLimited(pkg: String, hostType: String, isAssociated: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        val key = "$pkg|$hostType"
        if (blockLogBuckets.size >= MAX_BLOCK_LOG_KEYS && !blockLogBuckets.containsKey(key)) {
            val iter = blockLogBuckets.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                synchronized(entry.value) {
                    if (now - entry.value.windowStartMs >= BLOCK_LOG_WINDOW_MS) {
                        iter.remove()
                    }
                }
            }
            if (blockLogBuckets.size >= MAX_BLOCK_LOG_KEYS) {
                blockLogBuckets.clear()
            }
        }
        val bucket = blockLogBuckets.computeIfAbsent(key) { BlockLogBucket(windowStartMs = 0L) }
        var shouldLog = false
        var suppressed = 0
        synchronized(bucket) {
            if (bucket.windowStartMs == 0L) {
                bucket.windowStartMs = now
                shouldLog = true
            } else if (now - bucket.windowStartMs >= BLOCK_LOG_WINDOW_MS) {
                suppressed = bucket.suppressedCount
                bucket.suppressedCount = 0
                bucket.windowStartMs = now
                shouldLog = true
            } else {
                bucket.suppressedCount += 1
            }
        }
        if (shouldLog) {
            val kind = if (isAssociated) "associated" else "background"
            if (suppressed > 0) {
                logI("Blocked $kind start: pkg=$pkg, type=$hostType (suppressed $suppressed repeats in last 60s)")
            } else {
                logI("Blocked $kind start: pkg=$pkg, type=$hostType")
            }
        }
    }

    private fun installRemoveTaskHook(cl: ClassLoader) {
        try {
            val supervisorClass = Class.forName("com.android.server.wm.ActivityTaskSupervisor", false, cl)
            val method = supervisorClass.declaredMethods
                .filter { m ->
                    m.name == "removeTask" &&
                        m.parameterCount >= 4 &&
                        m.parameterTypes[0].name == "com.android.server.wm.Task" &&
                        m.parameterTypes[1] == Boolean::class.javaPrimitiveType &&
                        m.parameterTypes[2] == Boolean::class.javaPrimitiveType &&
                        m.parameterTypes[3] == String::class.java
                }
                .maxByOrNull { it.parameterCount }
            if (method == null) {
                logW("ActivityTaskSupervisor.removeTask not found")
                return
            }

            hookHandles += hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(XposedInterface.Hooker { chain ->
                    var pkg: String? = null
                    var userId = 0
                    var taskId = -1
                    var shouldProcess = false
                    if (taskCleanupEnabled || autoRefreezeEnabled) {
                        runCatching {
                            val killProcess = (chain.getArg(1) as? Boolean) == true
                            val removeFromRecents = (chain.getArg(2) as? Boolean) == true
                            val reason = (chain.getArg(3) as? String).orEmpty()
                            if (killProcess && removeFromRecents && isRecentsCleanupReason(reason)) {
                                val task = chain.getArg(0)
                                if (task != null) {
                                    pkg = extractTaskPackage(task)
                                    userId = extractTaskUserId(task)
                                    taskId = extractTaskId(task)
                                    shouldProcess = pkg != null
                                }
                            }
                        }
                    }
                    val res = chain.proceed()
                    val targetPkg = pkg
                    if (shouldProcess && targetPkg != null) {
                        handleTaskRemovedFromRecents(targetPkg, userId, taskId)
                    }
                    res
                })
        } catch (t: Throwable) {
            logE("Failed to install removeTask hook", t)
        }
    }

    private fun installNotifyTaskRemovedHook(cl: ClassLoader) {
        try {
            val recentClass = Class.forName("com.android.server.wm.RecentTasks", false, cl)
            val method = recentClass.declaredMethods
                .filter { m ->
                    m.name == "notifyTaskRemoved" &&
                        m.parameterCount >= 3 &&
                        m.parameterTypes[0].name == "com.android.server.wm.Task" &&
                        m.parameterTypes[1] == Boolean::class.javaPrimitiveType &&
                        m.parameterTypes[2] == Boolean::class.javaPrimitiveType
                }
                .maxByOrNull { it.parameterCount }
            if (method == null) {
                logW("RecentTasks.notifyTaskRemoved not found")
                return
            }

            hookHandles += hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(XposedInterface.Hooker { chain ->
                    var pkg: String? = null
                    var userId = 0
                    var taskId = -1
                    var shouldProcess = false
                    if (taskCleanupEnabled || autoRefreezeEnabled) {
                        runCatching {
                            val wasTrimmed = (chain.getArg(1) as? Boolean) == true
                            val killProcess = (chain.getArg(2) as? Boolean) == true
                            val removedForAddTask = chain.args.size >= 4 && (chain.getArg(3) as? Boolean) == true
                            if (wasTrimmed && killProcess && !removedForAddTask) {
                                val task = chain.getArg(0)
                                if (task != null) {
                                    pkg = extractTaskPackage(task)
                                    userId = extractTaskUserId(task)
                                    taskId = extractTaskId(task)
                                    shouldProcess = pkg != null
                                }
                            }
                        }
                    }
                    val res = chain.proceed()
                    val targetPkg = pkg
                    if (shouldProcess && targetPkg != null) {
                        handleTaskRemovedFromRecents(targetPkg, userId, taskId)
                    }
                    res
                })
        } catch (t: Throwable) {
            logE("Failed to install notifyTaskRemoved hook", t)
        }
    }

    private fun isRecentsCleanupReason(reason: String): Boolean {
        val lower = reason.trim().lowercase(Locale.US)
        if (lower.isEmpty()) return true
        if (lower.startsWith("finish-") ||
            lower == "app-request" ||
            lower == "suspended-package" ||
            lower == "remove-hidden-task" ||
            lower == "remove-low-priority" ||
            lower == "remove-inactive-associations"
        ) {
            return false
        }
        return true
    }

    private fun handleTaskRemovedFromRecents(pkg: String, userId: Int, taskId: Int) {
        if (GuardContract.isProtectedCorePackage(pkg)) return
        val shouldKill = taskCleanupEnabled && pkg in taskCleanupPackages
        val shouldRefreeze = autoRefreezeEnabled && pkg in autoRefreezePackages
        if (!shouldKill && !shouldRefreeze) return

        if (taskId > 0) {
            val map = activityTokens[pkg]
            if (map != null) {
                val iter = map.entries.iterator()
                while (iter.hasNext()) {
                    if (iter.next().value == taskId) {
                        iter.remove()
                    }
                }
                if (map.isEmpty()) {
                    activityTokens.remove(pkg, map)
                }
            }
        }

        val dedupKey = if (taskId > 0) "$pkg:$userId:$taskId" else "$pkg:$userId"
        val now = SystemClock.elapsedRealtime()
        val prev = recentTaskEventsMs[dedupKey]
        if (prev != null && (now - prev) < TASK_EVENT_DEDUP_MS) {
            return
        }
        recentTaskEventsMs[dedupKey] = now
        val scheduledAt = now

        val handler = workerHandler ?: return
        // Always defer force-stop/disable off the WindowManager global lock call chain.
        handler.postDelayed({
            val lastLaunch = lastActivityLaunchMs[pkg] ?: 0L
            val active = activityTokens[pkg]
            if (lastLaunch > scheduledAt || (active != null && active.isNotEmpty())) {
                return@postDelayed
            }
            val killNow = taskCleanupEnabled && pkg in taskCleanupPackages
            val refreezeNow = autoRefreezeEnabled && pkg in autoRefreezePackages
            if (killNow || refreezeNow) {
                activityTokens.remove(pkg)
                lastActivityLaunchMs.remove(pkg)
                forceStopPackageInternal(pkg, userId)
            }
            if (refreezeNow) {
                setPackageEnabledInternal(pkg, enabled = false, userId = userId)
            }
        }, TASK_REMOVAL_DELAY_MS)
    }

    private fun executeFreezeCommand(action: String, pkgs: Set<String>, userId: Int) {
        val isFreeze = action == GuardContract.ACTION_FREEZE
        val isUnfreeze = action == GuardContract.ACTION_UNFREEZE
        if (!isFreeze && !isUnfreeze) return

        for (pkg in pkgs) {
            if (GuardContract.isProtectedCorePackage(pkg)) continue
            if (isFreeze) {
                activityTokens.remove(pkg)
                lastActivityLaunchMs.remove(pkg)
                forceStopPackageInternal(pkg, userId)
                setPackageEnabledInternal(pkg, enabled = false, userId = userId)
            } else {
                setPackageEnabledInternal(pkg, enabled = true, userId = userId)
            }
        }
    }

    private fun forceStopPackageInternal(pkg: String, userId: Int) {
        val ams = amsInstance ?: return
        val method = forceStopMethod ?: return
        val token = Binder.clearCallingIdentity()
        try {
            method.invoke(ams, pkg, userId)
            logI("Force-stopped package=$pkg userId=$userId")
        } catch (t: Throwable) {
            logW("forceStopPackage failed for $pkg (userId=$userId)", t)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun setPackageEnabledInternal(pkg: String, enabled: Boolean, userId: Int) {
        val newState = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
        }
        val token = Binder.clearCallingIdentity()
        try {
            val ctx = amsContext
            if (userId == 0 && ctx != null) {
                ctx.packageManager.setApplicationEnabledSetting(pkg, newState, 0)
                logI("Set enabled=$enabled for pkg=$pkg (user=0)")
                return
            }

            val cl = hostClassLoader ?: javaClass.classLoader
            val activityThreadClass = Class.forName("android.app.ActivityThread", false, cl)
            val getPm = activityThreadClass.getMethod("getPackageManager")
            val iPm = getPm.invoke(null) ?: return
            val setMethod = iPm.javaClass.getMethod(
                "setApplicationEnabledSetting",
                String::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java
            )
            setMethod.invoke(iPm, pkg, newState, 0, userId, "android")
            logI("Set enabled=$enabled for pkg=$pkg (user=$userId)")
        } catch (t: Throwable) {
            logW("setPackageEnabled failed for $pkg (enabled=$enabled, userId=$userId)", t)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun captureAms(ams: Any) {
        amsInstance = ams
        runCatching {
            val ctxField = findFieldInHierarchy(ams.javaClass, "mContext")
            val ctx = ctxField?.get(ams) as? Context
            if (ctx != null) {
                amsContext = ctx
                registerKeepAliveReceiversIfNeeded(ctx)
            }
        }
        runCatching {
            val m = ams.javaClass.getMethod(
                "forceStopPackage",
                String::class.java,
                Int::class.javaPrimitiveType
            )
            m.isAccessible = true
            forceStopMethod = m
        }
        workerHandler?.post {
            syncMonitorProcessAlive()
            refreshTrustedCallersInternal()
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerKeepAliveReceiversIfNeeded(ctx: Context) {
        synchronized(reviveLock) {
            if (receiversRegistered) return
            receiversRegistered = true
        }
        val sysReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_USER_UNLOCKED,
                    Intent.ACTION_BOOT_COMPLETED -> {
                        refreshTrustedCallersAsync()
                        if (dailyKeepAlive && !monitorProcessAlive) {
                            scheduleMonitorRevive("boot_unlocked", 4_000L)
                        }
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        if (dailyKeepAlive && !monitorProcessAlive) {
                            scheduleMonitorRevive("screen_on_heal", 2_000L)
                        }
                    }
                }
            }
        }
        val pkgReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                if (action == Intent.ACTION_PACKAGE_ADDED ||
                    action == Intent.ACTION_PACKAGE_REPLACED ||
                    action == Intent.ACTION_PACKAGE_REMOVED
                ) {
                    refreshTrustedCallersAsync()
                }
                if (action == Intent.ACTION_PACKAGE_REPLACED &&
                    intent.data?.schemeSpecificPart == GuardContract.SELF_PACKAGE &&
                    dailyKeepAlive
                ) {
                    monitorProcessAlive = false
                    scheduleMonitorRevive("pkg_replaced", 2_500L)
                }
            }
        }

        val sysFilter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_UNLOCKED)
            addAction(Intent.ACTION_BOOT_COMPLETED)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        val pkgFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(sysReceiver, sysFilter, Context.RECEIVER_EXPORTED)
                ctx.registerReceiver(pkgReceiver, pkgFilter, Context.RECEIVER_EXPORTED)
            } else {
                ctx.registerReceiver(sysReceiver, sysFilter)
                ctx.registerReceiver(pkgReceiver, pkgFilter)
            }
            keepAliveSysReceiver = sysReceiver
            keepAlivePkgReceiver = pkgReceiver
        }.onFailure { t ->
            synchronized(reviveLock) { receiversRegistered = false }
            logW("Failed to register keep-alive receivers", t)
        }
    }

    private fun unregisterKeepAliveReceivers() {
        val ctx = amsContext
        val sysR = keepAliveSysReceiver
        val pkgR = keepAlivePkgReceiver
        keepAliveSysReceiver = null
        keepAlivePkgReceiver = null
        synchronized(reviveLock) {
            receiversRegistered = false
        }
        cancelPendingRevive()
        if (ctx != null) {
            if (sysR != null) runCatching { ctx.unregisterReceiver(sysR) }
            if (pkgR != null) runCatching { ctx.unregisterReceiver(pkgR) }
        }
    }

    private fun cancelPendingRevive() {
        val handler = workerHandler ?: return
        synchronized(reviveLock) {
            reviveRunnable?.let { handler.removeCallbacks(it) }
            reviveRunnable = null
        }
    }

    private fun scheduleMonitorRevive(reason: String, delayMs: Long) {
        val handler = workerHandler ?: return
        synchronized(reviveLock) {
            reviveRunnable?.let { handler.removeCallbacks(it) }
            val task = Runnable {
                synchronized(reviveLock) {
                    reviveRunnable = null
                }
                reviveMonitorServiceInternal(reason)
            }
            reviveRunnable = task
            handler.postDelayed(task, delayMs)
        }
    }

    private fun reviveMonitorServiceInternal(reason: String) {
        if (!dailyKeepAlive || isMonitorProcessCurrentlyAlive()) return
        val ctx = amsContext ?: return

        val allowed = synchronized(reviveLock) {
            val now = SystemClock.elapsedRealtime()
            while (reviveTimestampsMs.isNotEmpty() && (now - reviveTimestampsMs.first()) > REVIVE_WINDOW_MS) {
                reviveTimestampsMs.removeFirst()
            }
            if (reviveTimestampsMs.size >= MAX_REVIVES_PER_WINDOW) {
                false
            } else {
                reviveTimestampsMs.addLast(now)
                true
            }
        }
        if (!allowed) {
            logW("Skipped monitor revive ($reason): rate limited")
            return
        }

        val token = Binder.clearCallingIdentity()
        try {
            val appInfo = runCatching {
                ctx.packageManager.getApplicationInfo(GuardContract.SELF_PACKAGE, 0)
            }.getOrNull() ?: return
            if (!appInfo.enabled) return

            val intent = Intent(ACTION_REVIVE_DAILY).apply {
                component = ComponentName(GuardContract.SELF_PACKAGE, MONITOR_SERVICE_CLASS)
            }
            val startedViaUser = runCatching {
                val userHandleOf = UserHandle::class.java.getMethod("of", Int::class.javaPrimitiveType)
                val user0 = userHandleOf.invoke(null, 0) as UserHandle
                val startAsUser = Context::class.java.getMethod(
                    "startForegroundServiceAsUser",
                    Intent::class.java,
                    UserHandle::class.java
                )
                startAsUser.invoke(ctx, intent, user0)
                true
            }.getOrDefault(false)

            if (!startedViaUser) {
                ctx.startForegroundService(intent)
            }
            logI("Revived Pulse monitor service ($reason)")
        } catch (t: Throwable) {
            logW("Failed to revive Pulse monitor service ($reason)", t)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun refreshTrustedCallersAsync() {
        workerHandler?.post {
            refreshTrustedCallersInternal()
        }
    }

    private fun refreshTrustedCallersInternal() {
        val ctx = amsContext ?: return
        val token = Binder.clearCallingIdentity()
        try {
            val pm = ctx.packageManager
            val launchers = HashSet<String>(GuardContract.FALLBACK_LAUNCHER_PACKAGES)
            runCatching {
                val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                val allHome = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(homeIntent, PackageManager.ResolveInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(homeIntent, 0)
                }
                for (ri in allHome) {
                    val pkg = ri.activityInfo?.packageName
                    if (!pkg.isNullOrEmpty()) launchers.add(pkg)
                }
            }
            cachedLauncherPackages = Collections.unmodifiableSet(launchers)

            val appIds = HashSet<Int>()
            val allTrusted = HashSet<String>(launchers.size + GuardContract.TRUSTED_ASSOCIATED_CALLER_PACKAGES.size)
            allTrusted.addAll(launchers)
            allTrusted.addAll(GuardContract.TRUSTED_ASSOCIATED_CALLER_PACKAGES)
            for (pkg in allTrusted) {
                val uid = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L)).uid
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getApplicationInfo(pkg, 0).uid
                    }
                }.getOrNull() ?: continue
                if (uid >= Process.FIRST_APPLICATION_UID) {
                    appIds.add(uid % PER_USER_RANGE)
                }
            }
            trustedCallerAppIds = Collections.unmodifiableSet(appIds)

            val hceServices = HashSet<String>()
            val queryFlags = PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE
            for (hceAction in GuardContract.NFC_HCE_SERVICE_ACTIONS) {
                runCatching {
                    val hceIntent = Intent(hceAction)
                    val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.queryIntentServices(hceIntent, PackageManager.ResolveInfoFlags.of(queryFlags.toLong()))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.queryIntentServices(hceIntent, queryFlags)
                    }
                    for (ri in resolved) {
                        val si = ri.serviceInfo ?: continue
                        if (si.permission == GuardContract.PERM_BIND_NFC_SERVICE &&
                            !si.packageName.isNullOrEmpty() &&
                            !si.name.isNullOrEmpty()
                        ) {
                            val cn = ComponentName(si.packageName, si.name)
                            hceServices.add("${cn.packageName}/${cn.className}")
                        }
                    }
                }
            }
            cachedNfcHceServices = Collections.unmodifiableSet(hceServices)
        } catch (t: Throwable) {
            logW("Failed to refresh trusted associated callers", t)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun syncMonitorProcessAlive() {
        val live = probeMonitorProcessAliveInAms() ?: return
        monitorProcessAlive = live
        if (live) {
            cancelPendingRevive()
        }
    }

    private fun isMonitorProcessCurrentlyAlive(): Boolean {
        if (monitorProcessAlive) return true
        val live = probeMonitorProcessAliveInAms()
        if (live == true) {
            monitorProcessAlive = true
            cancelPendingRevive()
            return true
        }
        return false
    }

    private fun probeMonitorProcessAliveInAms(): Boolean? {
        val ams = amsInstance ?: return null
        return runCatching {
            val pidsField = amsPidsField ?: findFieldInHierarchy(ams.javaClass, "mPidsSelfLocked")?.also {
                amsPidsField = it
            } ?: return@runCatching null
            val pidsSelfLocked = pidsField.get(ams) ?: return@runCatching null

            val snapshot = ArrayList<Any>()
            synchronized(pidsSelfLocked) {
                val sizeMethod = pidMapSizeMethod ?: (
                    runCatching {
                        pidsSelfLocked.javaClass.getDeclaredMethod("size").apply { isAccessible = true }
                    }.getOrNull() ?: runCatching {
                        pidsSelfLocked.javaClass.getMethod("size").apply { isAccessible = true }
                    }.getOrNull()
                    )?.also { pidMapSizeMethod = it }

                val valueAtMethod = pidMapValueAtMethod ?: (
                    runCatching {
                        pidsSelfLocked.javaClass.getDeclaredMethod("valueAt", Int::class.javaPrimitiveType)
                            .apply { isAccessible = true }
                    }.getOrNull() ?: runCatching {
                        pidsSelfLocked.javaClass.getMethod("valueAt", Int::class.javaPrimitiveType)
                            .apply { isAccessible = true }
                    }.getOrNull()
                    )?.also { pidMapValueAtMethod = it }

                if (sizeMethod != null && valueAtMethod != null) {
                    val size = (sizeMethod.invoke(pidsSelfLocked) as? Int) ?: 0
                    for (i in 0 until size) {
                        val pr = valueAtMethod.invoke(pidsSelfLocked, i)
                        if (pr != null) snapshot.add(pr)
                    }
                } else {
                    val mapField = pidMapSparseArrayField ?: findFieldInHierarchy(
                        pidsSelfLocked.javaClass,
                        "mPidMap"
                    )?.also { pidMapSparseArrayField = it } ?: return@runCatching null
                    val sparse = mapField.get(pidsSelfLocked) as? SparseArray<*> ?: return@runCatching null
                    val size = sparse.size()
                    for (i in 0 until size) {
                        val pr = sparse.valueAt(i)
                        if (pr != null) snapshot.add(pr)
                    }
                }
            }

            for (pr in snapshot) {
                if (extractProcessName(pr) == MONITOR_PROCESS_NAME) {
                    return@runCatching true
                }
            }
            false
        }.getOrNull()
    }

    private fun ensureAmsFromProcessList(processList: Any?) {
        if (amsInstance != null || processList == null) return
        runCatching {
            val field = findFieldInHierarchy(processList.javaClass, "mService") ?: return
            val ams = field.get(processList) ?: return
            captureAms(ams)
        }
    }

    private fun extractProcessRecordPackage(processRecord: Any?): String? {
        if (processRecord == null) return null
        val field = processRecordInfoField ?: findFieldInHierarchy(processRecord.javaClass, "info")?.also {
            processRecordInfoField = it
        } ?: return null
        val appInfo = field.get(processRecord) as? ApplicationInfo ?: return null
        return appInfo.packageName
    }

    private fun extractProcessName(processRecord: Any?): String? {
        if (processRecord == null) return null
        val field = processRecordNameField ?: (
            findFieldInHierarchy(processRecord.javaClass, "processName")
                ?: findFieldInHierarchy(processRecord.javaClass, "mProcessName")
            )?.also { processRecordNameField = it } ?: return null
        return field.get(processRecord) as? String
    }

    private fun extractActivityPackage(activityRecord: Any): String? {
        val pkgField = activityRecordPkgField ?: findFieldInHierarchy(activityRecord.javaClass, "packageName")?.also {
            activityRecordPkgField = it
        }
        val pkg = pkgField?.get(activityRecord) as? String
        if (!pkg.isNullOrEmpty()) return pkg

        val infoField = activityRecordInfoField ?: findFieldInHierarchy(activityRecord.javaClass, "info")?.also {
            activityRecordInfoField = it
        }
        val actInfo = infoField?.get(activityRecord)
        if (actInfo != null) {
            val infoPkg = runCatching {
                findFieldInHierarchy(actInfo.javaClass, "packageName")?.get(actInfo) as? String
            }.getOrNull()
            if (!infoPkg.isNullOrEmpty()) return infoPkg
        }
        return null
    }

    private fun extractActivityTaskId(activityRecord: Any): Int {
        return runCatching {
            val getTask = activityRecordGetTaskMethod ?: findMethodInHierarchy(
                activityRecord.javaClass,
                "getTask"
            )?.also { activityRecordGetTaskMethod = it } ?: return -1
            val task = getTask.invoke(activityRecord) ?: return -1
            extractTaskId(task)
        }.getOrDefault(-1)
    }

    private fun extractTaskId(task: Any): Int {
        val field = taskIdField ?: findFieldInHierarchy(task.javaClass, "mTaskId")?.also {
            taskIdField = it
        } ?: return -1
        return (field.get(task) as? Int) ?: -1
    }

    private fun extractTaskPackage(task: Any): String? {
        val realField = taskRealActivityField ?: findFieldInHierarchy(task.javaClass, "realActivity")?.also {
            taskRealActivityField = it
        }
        val realComp = realField?.get(task) as? ComponentName
        if (realComp != null && realComp.packageName.isNotEmpty()) {
            return realComp.packageName
        }

        val origField = taskOrigActivityField ?: findFieldInHierarchy(task.javaClass, "origActivity")?.also {
            taskOrigActivityField = it
        }
        val origComp = origField?.get(task) as? ComponentName
        if (origComp != null && origComp.packageName.isNotEmpty()) {
            return origComp.packageName
        }

        val intentField = taskIntentField ?: findFieldInHierarchy(task.javaClass, "intent")?.also {
            taskIntentField = it
        }
        val intent = intentField?.get(task) as? Intent
        return intent?.component?.packageName ?: intent?.`package`
    }

    private fun extractTaskUserId(task: Any): Int {
        val field = taskUserIdField ?: findFieldInHierarchy(task.javaClass, "mUserId")?.also {
            taskUserIdField = it
        } ?: return 0
        return (field.get(task) as? Int) ?: 0
    }

    private fun isActivityHosting(hostingRecord: Any): Boolean {
        val typeActMethod = hostingIsTypeActivityMethod ?: runCatching {
            hostingRecord.javaClass.getMethod("isTypeActivity").apply { isAccessible = true }
        }.getOrNull()?.also { hostingIsTypeActivityMethod = it }
        if (typeActMethod != null) {
            val isAct = runCatching { typeActMethod.invoke(hostingRecord) as? Boolean }.getOrNull()
            if (isAct == true) return true
        }

        val topAppMethod = hostingIsTopAppMethod ?: runCatching {
            hostingRecord.javaClass.getMethod("isTopApp").apply { isAccessible = true }
        }.getOrNull()?.also { hostingIsTopAppMethod = it }
        if (topAppMethod != null) {
            val isTop = runCatching { topAppMethod.invoke(hostingRecord) as? Boolean }.getOrNull()
            if (isTop == true) return true
        }

        val hostType = extractHostingType(hostingRecord).lowercase(Locale.US)
        return "activity" in hostType
    }

    private fun extractHostingType(hostingRecord: Any): String {
        val getTypeMethod = hostingGetTypeMethod ?: runCatching {
            hostingRecord.javaClass.getMethod("getType").apply { isAccessible = true }
        }.getOrNull()?.also { hostingGetTypeMethod = it } ?: return ""
        return runCatching { getTypeMethod.invoke(hostingRecord) as? String }.getOrNull().orEmpty()
    }

    private fun extractHostingName(hostingRecord: Any): String {
        val getNameMethod = hostingGetNameMethod ?: runCatching {
            hostingRecord.javaClass.getMethod("getName").apply { isAccessible = true }
        }.getOrNull()?.also { hostingGetNameMethod = it } ?: return ""
        return runCatching { getNameMethod.invoke(hostingRecord) as? String }.getOrNull().orEmpty()
    }

    private fun isNfcHceServiceHosting(pkg: String, hostingRecord: Any): Boolean {
        val hceServices = cachedNfcHceServices
        if (hceServices.isEmpty()) return false
        val hostType = extractHostingType(hostingRecord).lowercase(Locale.US)
        if ("service" !in hostType) return false
        val rawName = extractHostingName(hostingRecord).trim()
        if (rawName.isEmpty()) return false
        val cleaned = rawName.removePrefix("{").removeSuffix("}")
        val cn = ComponentName.unflattenFromString(cleaned) ?: return false
        return cn.packageName == pkg && "${cn.packageName}/${cn.className}" in hceServices
    }

    private fun resolveCallerAppInfoFromRequest(activityStarter: Any?, request: Any): ApplicationInfo? {
        if (activityStarter == null) return null
        return runCatching {
            val callerField = requestCallerField ?: findFieldInHierarchy(request.javaClass, "caller")?.also {
                requestCallerField = it
            } ?: return null
            val caller = callerField.get(request) ?: return null

            val serviceField = starterServiceField ?: findFieldInHierarchy(
                activityStarter.javaClass,
                "mService"
            )?.also { starterServiceField = it } ?: return null
            val atms = serviceField.get(activityStarter) ?: return null

            val getPcMethod = atmsGetProcessControllerMethod ?: findMethodInHierarchy(
                atms.javaClass,
                "getProcessController",
                paramCount = 1,
                firstParamExcluded = String::class.java
            )?.also { atmsGetProcessControllerMethod = it } ?: return null

            val wpc = getPcMethod.invoke(atms, caller) ?: return null
            val infoField = wpcInfoField ?: findFieldInHierarchy(wpc.javaClass, "mInfo")?.also {
                wpcInfoField = it
            } ?: return null
            infoField.get(wpc) as? ApplicationInfo
        }.getOrNull()
    }

    private fun findMethodInHierarchy(
        clazz: Class<*>,
        methodName: String,
        paramCount: Int = 0,
        firstParamExcluded: Class<*>? = null
    ): Method? {
        var cur: Class<*>? = clazz
        while (cur != null && cur != Any::class.java) {
            val found = cur.declaredMethods.firstOrNull { m ->
                m.name == methodName &&
                    m.parameterCount == paramCount &&
                    (firstParamExcluded == null || paramCount == 0 || m.parameterTypes[0] != firstParamExcluded)
            }
            if (found != null) {
                found.isAccessible = true
                return found
            }
            cur = cur.superclass
        }
        return null
    }

    private fun findFieldInHierarchy(clazz: Class<*>, fieldName: String): Field? {
        var cur: Class<*>? = clazz
        while (cur != null && cur != Any::class.java) {
            try {
                val field = cur.getDeclaredField(fieldName)
                field.isAccessible = true
                return field
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            }
        }
        return null
    }

    private fun clearReflectionCaches() {
        amsPidsField = null
        pidMapSizeMethod = null
        pidMapValueAtMethod = null
        pidMapSparseArrayField = null
        processRecordInfoField = null
        processRecordNameField = null
        activityRecordPkgField = null
        activityRecordInfoField = null
        activityRecordGetTaskMethod = null
        taskUserIdField = null
        taskIdField = null
        taskRealActivityField = null
        taskOrigActivityField = null
        taskIntentField = null
        hostingIsTypeActivityMethod = null
        hostingIsTopAppMethod = null
        hostingGetTypeMethod = null
        hostingGetNameMethod = null
        starterServiceField = null
        atmsGetProcessControllerMethod = null
        wpcInfoField = null
        requestIntentField = null
        requestActivityInfoField = null
        requestCallingPackageField = null
        requestCallingUidField = null
        requestRealCallingUidField = null
        requestCallerField = null
    }

    private fun logI(msg: String) {
        runCatching { log(Log.INFO, TAG, msg) }
    }

    private fun logW(msg: String, tr: Throwable? = null) {
        runCatching {
            if (tr != null) log(Log.WARN, TAG, msg, tr) else log(Log.WARN, TAG, msg)
        }
    }

    private fun logE(msg: String, tr: Throwable? = null) {
        runCatching {
            if (tr != null) log(Log.ERROR, TAG, msg, tr) else log(Log.ERROR, TAG, msg)
        }
    }
}
