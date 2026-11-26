package me.edfork.ohoplus.engine.scene

import android.app.ActivityManager
import android.app.IActivityTaskManager
import android.app.TaskStackListener
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.ServiceManager
import me.edfork.ohoplus.core.gesture.RuntimeSceneState
import me.edfork.ohoplus.engine.SystemUiBootstrap
import me.edfork.ohoplus.engine.hook.HookBridge
import me.edfork.ohoplus.engine.hook.HookUnregister
import me.edfork.ohoplus.rom.RomType

class SceneStateMonitor(
    private val appContext: Context,
    private val classLoader: ClassLoader,
    private val bgHandler: Handler,
    private val bridge: HookBridge,
    private val romType: RomType,
    private val onSceneChanged: (RuntimeSceneState) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val stateLock = Any()

    @Volatile
    private var sceneState = RuntimeSceneState()

    @Volatile
    private var homePackages: Set<String> = emptySet()

    private var activityTaskManager: IActivityTaskManager? = null
    private var taskStackListener: TaskStackListener? = null
    private var sysUiFlagsHook: HookUnregister? = null
    private var stopped = false

    val homePackageNames: Set<String>
        get() = homePackages

    private val queryTopTaskRunnable = Runnable {
        if (stopped) return@Runnable
        SystemUiBootstrap.runGuarded(bridge, "queryTopTask") {
            val topPkg = queryTopPackageName()
            if (topPkg != null) {
                val isHome = topPkg in refreshHomePackagesIfEmpty()
                updateState { cur ->
                    cur.copy(foregroundPackage = topPkg, isOnHomeScreen = isHome)
                }
            }
        }
    }

    fun currentState(): RuntimeSceneState = sceneState

    fun start() {
        refreshHomePackages()
        registerTaskStackListener()
        installSysUiFlagsHook()
        bgHandler.post(queryTopTaskRunnable)
    }

    fun refreshHomePackages() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolveInfos = runCatching {
            appContext.packageManager.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )
        }.getOrElse {
            @Suppress("DEPRECATION")
            appContext.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        val pkgs = resolveInfos.mapNotNull { it.activityInfo?.packageName }.toSet()
        homePackages = pkgs
    }

    private fun refreshHomePackagesIfEmpty(): Set<String> {
        if (homePackages.isEmpty()) {
            refreshHomePackages()
        }
        return homePackages
    }

    fun updateObservedImeHeight(imeBottomPx: Int) {
        val safeHeight = imeBottomPx.coerceAtLeast(0)
        updateState { cur ->
            cur.copy(
                imeHeightPx = safeHeight,
                imeVisible = cur.imeVisible || safeHeight > 0,
            )
        }
    }

    fun updateKeyguardFallback(locked: Boolean) {
        updateState { cur -> cur.copy(isKeyguardLocked = locked) }
    }

    fun setTemporarilyHidden(hidden: Boolean) {
        updateState { cur -> cur.copy(temporarilyHidden = hidden) }
    }

    fun shutdown() {
        if (stopped) return
        stopped = true
        bgHandler.removeCallbacks(queryTopTaskRunnable)
        runCatching {
            val atm = activityTaskManager
            val listener = taskStackListener
            if (atm != null && listener != null) {
                atm.unregisterTaskStackListener(listener)
            }
        }
        taskStackListener = null
        activityTaskManager = null
        runCatching { sysUiFlagsHook?.unhook() }
        sysUiFlagsHook = null
    }

    private fun registerTaskStackListener() {
        val atm = runCatching {
            IActivityTaskManager.Stub.asInterface(ServiceManager.getService("activity_task"))
        }.getOrNull()
        if (atm == null) {
            bridge.logInfo(TAG, "activity_task binder unavailable; skipping TaskStackListener")
            return
        }
        val listener = object : TaskStackListener() {
            override fun onTaskStackChanged() {
                scheduleTopTaskQuery()
            }

            override fun onTaskFocusChanged(taskId: Int, focused: Boolean) {
                if (focused) {
                    scheduleTopTaskQuery()
                }
            }
        }
        runCatching {
            atm.registerTaskStackListener(listener)
            activityTaskManager = atm
            taskStackListener = listener
            bridge.logInfo(TAG, "Registered IActivityTaskManager TaskStackListener")
        }.onFailure {
            bridge.logError(TAG, "Failed to register TaskStackListener", it)
        }
    }

    private fun scheduleTopTaskQuery() {
        if (stopped) return
        bgHandler.removeCallbacks(queryTopTaskRunnable)
        bgHandler.postDelayed(queryTopTaskRunnable, 80L)
    }

    private fun queryTopPackageName(): String? {
        val atm = activityTaskManager ?: runCatching {
            IActivityTaskManager.Stub.asInterface(ServiceManager.getService("activity_task"))
        }.getOrNull() ?: return null

        val tasks: List<ActivityManager.RunningTaskInfo>? = runCatching {
            atm.getTasks(1, false, false, -1)
        }.getOrElse {
            runCatching { atm.getTasks(1) }.getOrNull()
        }
        return tasks?.firstOrNull()?.topActivity?.packageName
    }

    private fun installSysUiFlagsHook() {
        val targets: List<Pair<String, String>> = when (romType) {
            RomType.COLOROS -> listOf(
                "com.oplus.systemui.navigationbar.gesture.sidegesture.SideGestureDetector" to "updateSysUiFlags",
                "com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler\$6" to "onSystemUiStateChanged",
            )
            RomType.AOSP -> listOf(
                "com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler\$6" to "onSystemUiStateChanged",
                "com.android.systemui.model.SysUiStateImpl" to "commitUpdate",
            )
        }

        for ((clsName, methodName) in targets) {
            val clazz = runCatching { Class.forName(clsName, false, classLoader) }.getOrNull() ?: continue
            val method = clazz.declaredMethods.firstOrNull { m ->
                m.name == methodName &&
                    m.parameterTypes.isNotEmpty() &&
                    m.parameterTypes[0] == java.lang.Long.TYPE
            } ?: continue
            val handle = bridge.hookMethod(method) { invocation ->
                val result = invocation.proceed()
                val flags = invocation.args.firstOrNull() as? Long
                if (flags != null && !stopped) {
                    applySysUiFlags(flags)
                }
                result
            }
            if (handle != null) {
                sysUiFlagsHook = handle
                bridge.logInfo(TAG, "Hooked SysUiFlags source: $clsName#$methodName")
                return
            }
        }
        bridge.logInfo(TAG, "No SysUiFlags hook matched; using Keyguard/WindowInsets fallback")
    }

    private fun applySysUiFlags(flags: Long) {
        val quickPanel = (flags and (FLAG_NOTIFICATION_PANEL or FLAG_QUICK_SETTINGS)) != 0L
        val keyguard = (flags and (FLAG_KEYGUARD_SHOWING or FLAG_BOUNCER_SHOWING)) != 0L
        val imeVisible = (flags and FLAG_IME_VISIBLE) != 0L
        updateState { cur ->
            cur.copy(
                isQuickPanelExpanded = quickPanel,
                isKeyguardLocked = keyguard,
                imeVisible = imeVisible,
                imeHeightPx = if (imeVisible) cur.imeHeightPx else 0,
            )
        }
    }

    private inline fun updateState(transform: (RuntimeSceneState) -> RuntimeSceneState) {
        val next: RuntimeSceneState
        val changed: Boolean
        synchronized(stateLock) {
            val current = sceneState
            next = transform(current)
            changed = next != current
            if (changed) {
                sceneState = next
            }
        }
        if (changed && !stopped) {
            mainHandler.post {
                if (!stopped) {
                    onSceneChanged(next)
                }
            }
        }
    }

    companion object {
        private const val TAG = "OhoSceneMonitor"
        private const val FLAG_NOTIFICATION_PANEL = 4L
        private const val FLAG_BOUNCER_SHOWING = 8L
        private const val FLAG_KEYGUARD_SHOWING = 64L
        private const val FLAG_QUICK_SETTINGS = 2048L
        private const val FLAG_IME_VISIBLE = 262144L
    }
}
