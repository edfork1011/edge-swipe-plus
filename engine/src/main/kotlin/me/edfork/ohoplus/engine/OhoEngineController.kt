package me.edfork.ohoplus.engine

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import me.edfork.ohoplus.core.gesture.RuntimeSceneState
import me.edfork.ohoplus.core.model.OhoConfig
import me.edfork.ohoplus.engine.action.ActionExecutor
import me.edfork.ohoplus.engine.config.EngineConfigStore
import me.edfork.ohoplus.engine.hook.HookBridge
import me.edfork.ohoplus.engine.hook.SideBackSuppressor
import me.edfork.ohoplus.engine.hook.WmShellBridge
import me.edfork.ohoplus.engine.overlay.DisplayHandleSession
import me.edfork.ohoplus.engine.overlay.DisplaySessionSummary
import me.edfork.ohoplus.engine.scene.SceneStateMonitor
import me.edfork.ohoplus.rom.RomType

class OhoEngineController(
    private val appContext: Context,
    private val classLoader: ClassLoader,
    private val bridge: HookBridge,
    private val romType: RomType,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val displayManager = appContext.getSystemService(DisplayManager::class.java)
    private val configStore = EngineConfigStore(appContext, bridge)
    private val sideBackSuppressor = SideBackSuppressor()

    private lateinit var sceneMonitor: SceneStateMonitor
    private lateinit var actionExecutor: ActionExecutor

    private val sessions = linkedMapOf<Int, DisplayHandleSession>()

    @Volatile
    private var currentConfig: OhoConfig = OhoConfig()

    @Volatile
    private var latestSummaries: List<DisplaySessionSummary> = emptyList()

    @Volatile
    private var lastGestureSummary: String = "None"

    @Volatile
    private var lastConfigInteractionMs: Long = SystemClock.uptimeMillis()

    private var started = false
    private var shuttingDown = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshOnMain("displayAdded:$displayId", forceReport = true)
        override fun onDisplayRemoved(displayId: Int) = refreshOnMain("displayRemoved:$displayId", forceReport = true)
        override fun onDisplayChanged(displayId: Int) = refreshOnMain("displayChanged:$displayId", forceReport = true)
    }

    private val componentCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) =
            refreshOnMain("configChanged", forceReport = true)

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (shuttingDown || intent == null) return
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    sceneMonitor.setTemporarilyHidden(false)
                    sceneMonitor.updateKeyguardFallback(isSystemKeyguardLocked())
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    sceneMonitor.updateKeyguardFallback(isSystemKeyguardLocked())
                    sceneMonitor.refreshHomePackages()
                }
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        lastConfigInteractionMs = SystemClock.uptimeMillis()

        sceneMonitor = SceneStateMonitor(
            appContext = appContext,
            classLoader = classLoader,
            bgHandler = configStore.backgroundHandler,
            bridge = bridge,
            romType = romType,
            onSceneChanged = {
                if (!shuttingDown) {
                    refreshAllDisplays(forceReport = false)
                }
            },
        )
        actionExecutor = ActionExecutor(
            context = appContext,
            bgHandler = configStore.backgroundHandler,
            bridge = bridge,
            romType = romType,
            configProvider = { currentConfig },
            wmShellBridge = WmShellBridge,
            homePackagesProvider = { sceneMonitor.homePackageNames },
            onToggleHideHandles = {
                val nextHidden = !sceneMonitor.currentState().temporarilyHidden
                sceneMonitor.setTemporarilyHidden(nextHidden)
            },
        )

        SystemUiBootstrap.runGuarded(bridge, "installSideBackSuppressor") {
            sideBackSuppressor.install(
                bridge = bridge,
                classLoader = classLoader,
                romType = romType,
                isDisabled = { SystemUiBootstrap.isCircuitBroken || shuttingDown },
            )
        }

        sceneMonitor.updateKeyguardFallback(isSystemKeyguardLocked())
        sceneMonitor.start()
        actionExecutor.start()
        displayManager?.registerDisplayListener(displayListener, mainHandler)
        appContext.registerComponentCallbacks(componentCallbacks)
        registerScreenReceiver()

        configStore.start { updatedConfig ->
            if (shuttingDown) return@start
            lastConfigInteractionMs = SystemClock.uptimeMillis()
            currentConfig = updatedConfig
            sideBackSuppressor.activeConfig = updatedConfig
            refreshAllDisplays(forceReport = true)
        }
    }

    fun shutdown() {
        if (shuttingDown) return
        shuttingDown = true
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
        runCatching { appContext.unregisterComponentCallbacks(componentCallbacks) }
        runCatching { appContext.unregisterReceiver(screenReceiver) }
        if (::sceneMonitor.isInitialized) {
            runCatching { sceneMonitor.shutdown() }
        }
        if (::actionExecutor.isInitialized) {
            runCatching { actionExecutor.shutdown() }
        }
        for (session in sessions.values) {
            runCatching { session.dispose() }
        }
        sessions.clear()
        sideBackSuppressor.unhook()
        publishStatus(emptyList(), force = true)
        configStore.shutdown()
    }

    private fun refreshOnMain(reason: String, forceReport: Boolean) {
        if (shuttingDown) return
        mainHandler.post {
            SystemUiBootstrap.runGuarded(bridge, "refresh:$reason") {
                if (!shuttingDown) {
                    refreshAllDisplays(forceReport = forceReport)
                }
            }
        }
    }

    private fun refreshAllDisplays(forceReport: Boolean) {
        val dm = displayManager ?: return
        val scene = sceneMonitor.currentState()
        val eligibleDisplays = dm.displays.filter { isEligibleDisplay(it) }
        val eligibleIds = eligibleDisplays.map { it.displayId }.toSet()

        val staleIds = sessions.keys.filter { it !in eligibleIds }
        for (staleId in staleIds) {
            sessions.remove(staleId)?.dispose()
        }

        val summaries = mutableListOf<DisplaySessionSummary>()
        for (display in eligibleDisplays) {
            val id = display.displayId
            val session = sessions.getOrPut(id) {
                DisplayHandleSession(
                    displayId = id,
                    appContext = appContext,
                    display = display,
                    bridge = bridge,
                    sideBackSuppressor = sideBackSuppressor,
                    actionExecutor = actionExecutor,
                    onImeHeightObserved = { bottom ->
                        sceneMonitor.updateObservedImeHeight(bottom)
                    },
                    onGestureRecorded = { summary ->
                        lastGestureSummary = summary
                        publishStatus(latestSummaries, force = false)
                    },
                )
            }
            summaries += session.update(
                config = currentConfig,
                sceneState = scene,
                isDisabled = { SystemUiBootstrap.isCircuitBroken || shuttingDown },
            )
        }
        latestSummaries = summaries
        publishStatus(summaries, force = forceReport)
    }

    private fun isEligibleDisplay(display: Display): Boolean {
        val flags = display.flags
        if ((flags and Display.FLAG_PRIVATE) != 0) return false
        if ((flags and Display.FLAG_PRESENTATION) != 0) return false
        return display.displayId == Display.DEFAULT_DISPLAY || display.state == Display.STATE_ON
    }

    private fun isSystemKeyguardLocked(): Boolean = runCatching {
        appContext.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    }.getOrDefault(false)

    private fun registerScreenReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Context.RECEIVER_EXPORTED
        } else {
            0
        }
        runCatching { appContext.registerReceiver(screenReceiver, filter, flags) }
    }

    private fun publishStatus(summaries: List<DisplaySessionSummary>, force: Boolean) {
        if (!force && (SystemClock.uptimeMillis() - lastConfigInteractionMs) > DIAGNOSTICS_ACTIVE_WINDOW_MS) {
            // Avoid waking frozen me.edfork.ohoplus via ColorOS OplusHansManager during routine background usage.
            return
        }
        val scene: RuntimeSceneState = if (::sceneMonitor.isInitialized) {
            sceneMonitor.currentState()
        } else {
            RuntimeSceneState()
        }
        val displaysSummary = if (summaries.isEmpty()) {
            "None"
        } else {
            summaries.joinToString("; ") { s ->
                "disp${s.displayId}: ${s.profile} ${s.widthPx}x${s.heightPx} (${s.activeHandleCount} handles)"
            }
        }
        val inputSummary = when {
            summaries.isEmpty() -> "Inactive"
            summaries.any { it.inputMonitorActive } -> {
                val activeDisps = summaries.filter { it.inputMonitorActive }.joinToString(",") { "disp${it.displayId}" }
                "SPY InputMonitor ($activeDisps)"
            }
            else -> "Fallback View Touch"
        }
        val sceneSummary = "home=${scene.isOnHomeScreen}, qs=${scene.isQuickPanelExpanded}, " +
            "lock=${scene.isKeyguardLocked}, ime=${scene.imeVisible}(${scene.imeHeightPx}px), " +
            "wm=${WmShellBridge.describeState()}"

        val bundle = Bundle().apply {
            putBoolean(KEY_ACTIVE, !shuttingDown && !SystemUiBootstrap.isCircuitBroken && currentConfig.enabled)
            putString(KEY_FRAMEWORK, "${bridge.frameworkName} (API ${bridge.apiVersion})")
            putString(KEY_ROM, romType.name)
            putBoolean(KEY_HOOKED, sideBackSuppressor.isHooked)
            putString(KEY_HOOK_TARGET, sideBackSuppressor.hookedTarget)
            putString(KEY_INPUT_MONITOR, inputSummary)
            putString(KEY_DISPLAYS_SUMMARY, displaysSummary)
            putInt(KEY_HANDLE_COUNT, summaries.sumOf { it.activeHandleCount })
            putBoolean(KEY_TEMP_HIDDEN, scene.temporarilyHidden)
            putString(KEY_LAST_GESTURE, lastGestureSummary)
            putBoolean(KEY_CIRCUIT_BROKEN, SystemUiBootstrap.isCircuitBroken)
            putString(KEY_FG_PKG, scene.foregroundPackage ?: "Unknown")
            putString(KEY_SCENE_SUMMARY, sceneSummary)
        }
        configStore.reportStatus(bundle)
    }

    companion object {
        private const val DIAGNOSTICS_ACTIVE_WINDOW_MS = 60_000L
        const val KEY_ACTIVE = "active"
        const val KEY_FRAMEWORK = "framework"
        const val KEY_ROM = "rom"
        const val KEY_HOOKED = "hooked"
        const val KEY_HOOK_TARGET = "hook_target"
        const val KEY_INPUT_MONITOR = "input_monitor"
        const val KEY_DISPLAYS_SUMMARY = "displays_summary"
        const val KEY_HANDLE_COUNT = "handle_count"
        const val KEY_TEMP_HIDDEN = "temporarily_hidden"
        const val KEY_LAST_GESTURE = "last_gesture"
        const val KEY_CIRCUIT_BROKEN = "circuit_broken"
        const val KEY_FG_PKG = "fg_pkg"
        const val KEY_SCENE_SUMMARY = "scene_summary"
    }
}
