package io.kuryx.pulse.xposed

import android.app.usage.UsageEvents
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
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
    }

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
    private var taskCleanupEnabled: Boolean = false

    @Volatile
    private var taskCleanupPackages: Set<String> = emptySet()

    @Volatile
    private var autoRefreezeEnabled: Boolean = false

    @Volatile
    private var autoRefreezePackages: Set<String> = emptySet()

    private var workerThread: HandlerThread? = null

    @Volatile
    private var workerHandler: Handler? = null

    // Keep strong references because RemotePreferences tracks listeners in a WeakHashMap.
    private var remotePrefs: SharedPreferences? = null
    private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val cmdLock = Any()
    private var lastHandledCmdSeq: Long = 0L

    private val hookHandles = CopyOnWriteArrayList<XposedInterface.HookHandle>()
    private val activityTokens = ConcurrentHashMap<String, MutableSet<Int>>()
    private val lastActivityLaunchMs = ConcurrentHashMap<String, Long>()
    private val recentTaskEventsMs = ConcurrentHashMap<String, Long>()

    // Reflection caches resolved lazily against host ClassLoader.
    @Volatile
    private var processRecordInfoField: Field? = null

    @Volatile
    private var activityRecordPkgField: Field? = null

    @Volatile
    private var activityRecordInfoField: Field? = null

    @Volatile
    private var taskUserIdField: Field? = null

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

        val savedState = java.util.HashMap<String, Any>()
        hostClassLoader?.let { savedState["hostClassLoader"] = it }
        amsInstance?.let { savedState["amsInstance"] = it }
        savedState["activeFg"] = java.util.ArrayList<String>(activityTokens.keys)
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
            reloadGuardConfig(prefs)

            val initialSeq = prefs.getLong(GuardContract.KEY_CMD_SEQ, 0L)
            synchronized(cmdLock) {
                lastHandledCmdSeq = if (isHotReload) {
                    maxOf(lastHandledCmdSeq, initialSeq)
                } else {
                    initialSeq
                }
            }

            val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
                reloadGuardConfig(sp)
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

    private fun reloadGuardConfig(prefs: SharedPreferences) {
        autostartEnabled = prefs.getBoolean(GuardContract.KEY_AUTOSTART_ENABLED, false)
        autostartPackages = GuardContract.decodePackages(
            prefs.getString(GuardContract.KEY_AUTOSTART_PACKAGES, "")
        )
        taskCleanupEnabled = prefs.getBoolean(GuardContract.KEY_TASK_CLEANUP_ENABLED, false)
        taskCleanupPackages = GuardContract.decodePackages(
            prefs.getString(GuardContract.KEY_TASK_CLEANUP_PACKAGES, "")
        )
        autoRefreezeEnabled = prefs.getBoolean(GuardContract.KEY_AUTO_REFREEZE_ENABLED, false)
        autoRefreezePackages = GuardContract.decodePackages(
            prefs.getString(GuardContract.KEY_AUTO_REFREEZE_PACKAGES, "")
        )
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
        installRemoveTaskHook(cl)
        installNotifyTaskRemovedHook(cl)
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
                            if (autostartEnabled || taskCleanupEnabled || autoRefreezeEnabled) {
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
            val set = activityTokens.computeIfAbsent(pkg) {
                Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())
            }
            set.add(token)
            lastActivityLaunchMs[pkg] = SystemClock.elapsedRealtime()
        } else {
            val set = activityTokens[pkg]
            if (set != null) {
                set.remove(token)
                if (set.isEmpty()) {
                    activityTokens.remove(pkg, set)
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

        val activeTokens = activityTokens[pkg]
        if (activeTokens != null && activeTokens.isNotEmpty()) {
            return true
        }

        val lastLaunch = lastActivityLaunchMs[pkg] ?: 0L
        if (lastLaunch > 0L && (SystemClock.elapsedRealtime() - lastLaunch) < LAUNCH_GRACE_WINDOW_MS) {
            return true
        }

        val hostType = extractHostingType(hostingRecord)
        logI("Blocked background start: pkg=$pkg, type=$hostType")
        return false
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
                    var removeFromRecents = false
                    if (taskCleanupEnabled || autoRefreezeEnabled) {
                        runCatching {
                            removeFromRecents = (chain.getArg(2) as? Boolean) == true
                            if (removeFromRecents) {
                                val task = chain.getArg(0)
                                if (task != null) {
                                    pkg = extractTaskPackage(task)
                                    userId = extractTaskUserId(task)
                                }
                            }
                        }
                    }
                    val res = chain.proceed()
                    val targetPkg = pkg
                    if (removeFromRecents && targetPkg != null) {
                        handleTaskRemovedFromRecents(targetPkg, userId)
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
                    var shouldProcess = false
                    if (taskCleanupEnabled || autoRefreezeEnabled) {
                        runCatching {
                            val wasTrimmed = (chain.getArg(1) as? Boolean) == true
                            val killProcess = (chain.getArg(2) as? Boolean) == true
                            if (wasTrimmed && killProcess) {
                                val task = chain.getArg(0)
                                if (task != null) {
                                    pkg = extractTaskPackage(task)
                                    userId = extractTaskUserId(task)
                                    shouldProcess = pkg != null
                                }
                            }
                        }
                    }
                    val res = chain.proceed()
                    val targetPkg = pkg
                    if (shouldProcess && targetPkg != null) {
                        handleTaskRemovedFromRecents(targetPkg, userId)
                    }
                    res
                })
        } catch (t: Throwable) {
            logE("Failed to install notifyTaskRemoved hook", t)
        }
    }

    private fun handleTaskRemovedFromRecents(pkg: String, userId: Int) {
        if (GuardContract.isProtectedCorePackage(pkg)) return
        val shouldKill = taskCleanupEnabled && pkg in taskCleanupPackages
        val shouldRefreeze = autoRefreezeEnabled && pkg in autoRefreezePackages
        if (!shouldKill && !shouldRefreeze) return

        activityTokens.remove(pkg)
        lastActivityLaunchMs.remove(pkg)

        val dedupKey = "$pkg:$userId"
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
        processRecordInfoField = null
        activityRecordPkgField = null
        activityRecordInfoField = null
        taskUserIdField = null
        taskRealActivityField = null
        taskOrigActivityField = null
        taskIntentField = null
        hostingIsTypeActivityMethod = null
        hostingIsTopAppMethod = null
        hostingGetTypeMethod = null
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
