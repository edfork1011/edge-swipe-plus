package me.edfork.ohoplus.engine.action

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent
import me.edfork.ohoplus.core.model.ActionBinding
import me.edfork.ohoplus.core.model.ActionId
import me.edfork.ohoplus.core.model.GestureBehaviorConfig
import me.edfork.ohoplus.core.model.OhoConfig
import me.edfork.ohoplus.engine.SystemUiBootstrap
import me.edfork.ohoplus.engine.hook.HookBridge
import me.edfork.ohoplus.engine.overlay.FloatingNavOverlay
import me.edfork.ohoplus.engine.overlay.KeyboardShortcutsOverlay
import me.edfork.ohoplus.engine.overlay.QuickLauncherOverlay
import me.edfork.ohoplus.engine.overlay.QuickToolsOverlay
import me.edfork.ohoplus.engine.overlay.RegionCaptureOverlay
import me.edfork.ohoplus.engine.overlay.ScreenMagnifierOverlay
import me.edfork.ohoplus.engine.overlay.ScreenTimeoutOverlay
import me.edfork.ohoplus.engine.overlay.TaskSwitcherOverlay
import me.edfork.ohoplus.engine.overlay.VirtualTouchpadOverlay
import me.edfork.ohoplus.rom.MultiWindowAdapter
import me.edfork.ohoplus.rom.RomType
import me.edfork.ohoplus.rom.ScreenRecorderAdapter
import me.edfork.ohoplus.rom.WmShellActionBridge

class ActionExecutor(
    private val context: Context,
    private val bgHandler: Handler,
    private val bridge: HookBridge,
    private val romType: RomType,
    private val configProvider: () -> OhoConfig,
    wmShellBridge: WmShellActionBridge,
    homePackagesProvider: () -> Set<String>,
    private val onToggleHideHandles: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val taskAndPanelActions = TaskAndPanelActions(context, bridge, homePackagesProvider)
    private val toggleActions = SystemToggleActions(context, bgHandler, bridge)
    private val screenRecorder = ScreenRecorderAdapter.forRom(romType)
    private val multiWindowAdapter = MultiWindowAdapter.forRom(romType, wmShellBridge)
    private val shellClient = ShellCommandClient(context, bridge, romType, configProvider)

    private val screenTimeoutOverlay = ScreenTimeoutOverlay(context, bgHandler, toggleActions)
    private val taskSwitcherOverlay = TaskSwitcherOverlay(context, bgHandler, taskAndPanelActions)
    private val quickToolsOverlay = QuickToolsOverlay(context, bgHandler, toggleActions, taskAndPanelActions)
    private val quickLauncherOverlay = QuickLauncherOverlay(context, bgHandler, configProvider, multiWindowAdapter, taskAndPanelActions)
    private val floatingNavOverlay = FloatingNavOverlay(context, bgHandler, taskAndPanelActions)
    private val virtualTouchpadOverlay = VirtualTouchpadOverlay(context, bgHandler, taskAndPanelActions)
    private val keyboardShortcutsOverlay = KeyboardShortcutsOverlay(context, bgHandler, taskAndPanelActions)
    private val screenMagnifierOverlay = ScreenMagnifierOverlay(context)
    private val regionCaptureOverlay = RegionCaptureOverlay(context, bgHandler)

    private val vibrator: Vibrator? by lazy {
        runCatching {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        }.getOrNull()
    }

    fun start() {
        toggleActions.start()
    }

    fun shutdown() {
        toggleActions.shutdown()
        shellClient.shutdown()
        mainHandler.post {
            screenTimeoutOverlay.dismiss()
            taskSwitcherOverlay.dismiss()
            quickToolsOverlay.dismiss()
            quickLauncherOverlay.dismiss()
            floatingNavOverlay.dismiss()
            virtualTouchpadOverlay.dismiss()
            keyboardShortcutsOverlay.dismiss()
            screenMagnifierOverlay.dismiss()
            regionCaptureOverlay.dismissAll()
        }
    }

    fun vibrate(behavior: GestureBehaviorConfig, isQuick: Boolean) {
        val vib = vibrator ?: return
        if (!vib.hasVibrator()) return
        runCatching {
            val effect = if (behavior.customVibrationEnabled) {
                val level = behavior.vibrationLevel.coerceIn(1, 10)
                val amplitude = (level * 25).coerceIn(25, 255)
                val duration = if (isQuick) 12L else 20L
                VibrationEffect.createOneShot(duration, amplitude)
            } else {
                val predefined = if (isQuick) {
                    VibrationEffect.EFFECT_TICK
                } else {
                    VibrationEffect.EFFECT_CLICK
                }
                VibrationEffect.createPredefined(predefined)
            }
            vib.vibrate(effect)
        }
    }

    fun dispatch(binding: ActionBinding, displayId: Int) {
        when (binding.action) {
            ActionId.NONE -> Unit

            // Navigation & Keys (14)
            ActionId.KEY_BACK -> postBg("KEY_BACK") { taskAndPanelActions.injectKey(KeyEvent.KEYCODE_BACK, displayId) }
            ActionId.KEY_HOME -> postBg("KEY_HOME") { taskAndPanelActions.injectKey(KeyEvent.KEYCODE_HOME, displayId) }
            ActionId.KEY_RECENTS -> postBg("KEY_RECENTS") { taskAndPanelActions.triggerRecents(displayId) }
            ActionId.KEY_MENU -> postBg("KEY_MENU") { taskAndPanelActions.injectKey(KeyEvent.KEYCODE_MENU, displayId) }
            ActionId.KEY_SEARCH -> postBg("KEY_SEARCH") { taskAndPanelActions.injectKey(KeyEvent.KEYCODE_SEARCH, displayId) }
            ActionId.KEY_FORWARD -> postBg("KEY_FORWARD") { taskAndPanelActions.injectKey(KeyEvent.KEYCODE_FORWARD, displayId) }
            ActionId.VOLUME_UP -> postBg("VOLUME_UP") { taskAndPanelActions.adjustVolume(AudioManager.ADJUST_RAISE) }
            ActionId.VOLUME_DOWN -> postBg("VOLUME_DOWN") { taskAndPanelActions.adjustVolume(AudioManager.ADJUST_LOWER) }
            ActionId.VOLUME_MUTE -> postBg("VOLUME_MUTE") { taskAndPanelActions.toggleMute(displayId) }
            ActionId.MEDIA_PLAY_PAUSE -> postBg("MEDIA_PLAY_PAUSE") { taskAndPanelActions.dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
            ActionId.MEDIA_PREVIOUS -> postBg("MEDIA_PREVIOUS") { taskAndPanelActions.dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
            ActionId.MEDIA_NEXT -> postBg("MEDIA_NEXT") { taskAndPanelActions.dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
            ActionId.SCREEN_OFF -> postBg("SCREEN_OFF") { taskAndPanelActions.screenOff(displayId) }
            ActionId.POWER_MENU -> postBg("POWER_MENU") { taskAndPanelActions.showPowerMenu() }

            // Panels & Display (5)
            ActionId.NOTIFICATION_PANEL -> postBg("NOTIFICATION_PANEL") { taskAndPanelActions.expandNotificationsPanel() }
            ActionId.QUICK_PANEL -> postBg("QUICK_PANEL") { taskAndPanelActions.expandQuickSettingsPanel() }
            ActionId.SCREENSHOT -> postBg("SCREENSHOT") { taskAndPanelActions.takeScreenshot(displayId) }
            ActionId.SCREEN_TIMEOUT_PANEL -> postMain("SCREEN_TIMEOUT_PANEL") { screenTimeoutOverlay.show(displayId) }
            ActionId.COLOR_INVERSION -> postBg("COLOR_INVERSION") { toggleActions.toggleColorInversion() }

            // Tasks (3)
            ActionId.PREVIOUS_APP -> postBg("PREVIOUS_APP") { taskAndPanelActions.switchToPreviousApp(displayId) }
            ActionId.CLOSE_APP -> postBg("CLOSE_APP") { taskAndPanelActions.closeCurrentApp() }
            ActionId.TASK_SWITCHER -> postMain("TASK_SWITCHER") { taskSwitcherOverlay.toggle(displayId) }

            // System Toggles (13)
            ActionId.FLASHLIGHT -> postBg("FLASHLIGHT") { toggleActions.toggleFlashlight() }
            ActionId.AUTO_ROTATION -> postBg("AUTO_ROTATION") { toggleActions.toggleAutoRotation() }
            ActionId.ROTATE_LEFT -> postBg("ROTATE_LEFT") { toggleActions.rotateRelative(step = 1) }
            ActionId.ROTATE_RIGHT -> postBg("ROTATE_RIGHT") { toggleActions.rotateRelative(step = -1) }
            ActionId.BLUETOOTH -> postBg("BLUETOOTH") { toggleActions.toggleBluetooth() }
            ActionId.WIFI -> postBg("WIFI") { toggleActions.toggleWifi() }
            ActionId.HOTSPOT -> postBg("HOTSPOT") { toggleActions.toggleHotspot() }
            ActionId.MOBILE_DATA -> postBg("MOBILE_DATA") { toggleActions.toggleMobileData() }
            ActionId.AIRPLANE_MODE -> postBg("AIRPLANE_MODE") { toggleActions.toggleAirplaneMode() }
            ActionId.NFC -> postBg("NFC") { toggleActions.toggleNfc() }
            ActionId.SOUND_MODE -> postBg("SOUND_MODE") { toggleActions.cycleSoundMode() }
            ActionId.DARK_MODE -> postBg("DARK_MODE") { toggleActions.toggleDarkMode() }
            ActionId.DND_MODE -> postBg("DND_MODE") { toggleActions.toggleDndMode() }

            // Launch & Control (4)
            ActionId.LAUNCH_APP -> postBg("LAUNCH_APP") { launchApp(binding.argument) }
            ActionId.LAUNCH_SHORTCUT -> postBg("LAUNCH_SHORTCUT") { launchShortcut(binding.argument) }
            ActionId.ASSISTANT_APP -> postBg("ASSISTANT_APP") { taskAndPanelActions.startAssistant(context) }
            ActionId.HIDE_HANDLES -> postMain("HIDE_HANDLES") { onToggleHideHandles() }

            // Composite Overlays & Screen Recorder (8)
            ActionId.VIRTUAL_TOUCHPAD -> postMain("VIRTUAL_TOUCHPAD") { virtualTouchpadOverlay.toggle(displayId) }
            ActionId.KEYBOARD_SHORTCUTS -> postMain("KEYBOARD_SHORTCUTS") { keyboardShortcutsOverlay.toggle(displayId) }
            ActionId.QUICK_TOOLS -> postMain("QUICK_TOOLS") { quickToolsOverlay.toggle(displayId) }
            ActionId.QUICK_LAUNCHER -> postMain("QUICK_LAUNCHER") { quickLauncherOverlay.toggle(displayId) }
            ActionId.WIDGET_POPUP -> postBg("WIDGET_POPUP") { launchWidgetPopup(binding.argument) }
            ActionId.FLOATING_NAV_BUTTONS -> postMain("FLOATING_NAV_BUTTONS") { floatingNavOverlay.toggle(displayId) }
            ActionId.SCREEN_MAGNIFIER -> postMain("SCREEN_MAGNIFIER") { screenMagnifierOverlay.toggle(displayId) }
            ActionId.SCREEN_RECORDER -> postBg("SCREEN_RECORDER") {
                if (!screenRecorder.toggleOrLaunch(context)) {
                    bridge.logInfo(TAG, "ScreenRecorder unavailable on rom=$romType")
                }
            }

            // Region Capture (4)
            ActionId.REGION_CAPTURE_RECT -> postMain("REGION_CAPTURE_RECT") {
                regionCaptureOverlay.startSelection(displayId, RegionCaptureOverlay.CaptureMode.RECT)
            }
            ActionId.REGION_CAPTURE_OVAL -> postMain("REGION_CAPTURE_OVAL") {
                regionCaptureOverlay.startSelection(displayId, RegionCaptureOverlay.CaptureMode.OVAL)
            }
            ActionId.REGION_CAPTURE_GIF -> postMain("REGION_CAPTURE_GIF") {
                regionCaptureOverlay.startSelection(displayId, RegionCaptureOverlay.CaptureMode.GIF)
            }
            ActionId.REGION_CAPTURE_PIN -> postMain("REGION_CAPTURE_PIN") {
                regionCaptureOverlay.startSelection(displayId, RegionCaptureOverlay.CaptureMode.PIN)
            }

            // Multi-Window (4)
            ActionId.SPLIT_SCREEN -> postBg("SPLIT_SCREEN") {
                val (topTask, zoomTask) = taskAndPanelActions.findTopAndZoomTasks()
                if (!multiWindowAdapter.toggleSplitScreen(context, displayId, topTask, zoomTask)) {
                    bridge.logInfo(TAG, "SPLIT_SCREEN returned false (rom=$romType, top=${topTask?.packageName})")
                }
            }
            ActionId.POPUP_VIEW -> postBg("POPUP_VIEW") {
                val (topTask, zoomTask) = taskAndPanelActions.findTopAndZoomTasks()
                if (!multiWindowAdapter.togglePopupView(context, displayId, topTask, zoomTask)) {
                    bridge.logInfo(TAG, "POPUP_VIEW returned false (rom=$romType, top=${topTask?.packageName})")
                }
            }
            ActionId.MINIMIZE_POPUP_VIEW -> postBg("MINIMIZE_POPUP_VIEW") {
                val (topTask, zoomTask) = taskAndPanelActions.findTopAndZoomTasks()
                if (!multiWindowAdapter.minimizePopupView(context, displayId, topTask, zoomTask)) {
                    bridge.logInfo(TAG, "MINIMIZE_POPUP_VIEW returned false (rom=$romType, top=${topTask?.packageName})")
                }
            }
            ActionId.LAUNCH_IN_POPUP -> postBg("LAUNCH_IN_POPUP") {
                val intent = resolveLaunchIntent(binding.argument)
                if (intent == null) {
                    bridge.logInfo(TAG, "LAUNCH_IN_POPUP could not resolve target: '${binding.argument}'")
                } else {
                    val userId = taskAndPanelActions.getCurrentUserId()
                    if (!multiWindowAdapter.launchInPopup(context, displayId, intent, userId)) {
                        bridge.logInfo(TAG, "LAUNCH_IN_POPUP returned false for '${binding.argument}'")
                    }
                }
            }

            // Custom Shell (1)
            ActionId.CUSTOM_SHELL -> shellClient.executeAction(binding.argument, displayId)
        }
    }

    private fun launchWidgetPopup(argument: String) {
        val intent = Intent().apply {
            component = ComponentName("me.edfork.ohoplus", "me.edfork.ohoplus.ui.WidgetPopupActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            argument.trim().toIntOrNull()?.let { putExtra("widget_id", it) }
        }
        runCatching { context.startActivity(intent) }
            .onFailure { bridge.logError(TAG, "Failed to launch WidgetPopupActivity", it) }
    }

    private fun launchApp(argument: String) {
        val intent = resolveLaunchIntent(argument) ?: return
        runCatching { context.startActivity(intent) }
            .onFailure { bridge.logError(TAG, "LAUNCH_APP failed for $argument", it) }
    }

    private fun resolveLaunchIntent(argument: String): Intent? {
        if (argument.isBlank()) {
            bridge.logInfo(TAG, "Launch target argument is empty")
            return null
        }
        val intent = ComponentName.unflattenFromString(argument.trim())?.let { cn ->
            Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = cn
            }
        } ?: context.packageManager.getLaunchIntentForPackage(argument.trim())

        if (intent == null) {
            bridge.logInfo(TAG, "Could not resolve launch intent for target: $argument")
            return null
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent
    }

    private fun launchShortcut(argument: String) {
        if (argument.isBlank()) {
            bridge.logInfo(TAG, "LAUNCH_SHORTCUT triggered with empty URI argument")
            return
        }
        runCatching {
            val intent = Intent.parseUri(argument, Intent.URI_INTENT_SCHEME).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            bridge.logError(TAG, "LAUNCH_SHORTCUT failed for $argument", it)
        }
    }

    private inline fun postBg(label: String, crossinline block: () -> Unit) {
        bgHandler.post {
            SystemUiBootstrap.runGuarded(bridge, "action:$label") {
                block()
            }
        }
    }

    private inline fun postMain(label: String, crossinline block: () -> Unit) {
        mainHandler.post {
            SystemUiBootstrap.runGuarded(bridge, "action:$label") {
                block()
            }
        }
    }

    companion object {
        private const val TAG = "OhoActionExecutor"
    }
}
