package me.edfork.ohoplus.engine.action

import android.app.ActivityManager
import android.app.IActivityTaskManager
import android.content.Context
import android.graphics.drawable.Drawable
import android.hardware.input.InputManager
import android.hardware.input.InputManagerGlobal
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.ServiceManager
import android.os.SystemClock
import android.view.IWindowManager
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import com.android.internal.statusbar.IStatusBarService
import me.edfork.ohoplus.engine.hook.HookBridge
import me.edfork.ohoplus.rom.TopTaskTarget
import java.lang.reflect.Method
import java.util.function.Consumer

data class SwitchableTaskItem(
    val taskId: Int,
    val packageName: String,
    val appLabel: String,
    val icon: Drawable?,
    val isFront: Boolean,
)

class TaskAndPanelActions(
    private val context: Context,
    private val bridge: HookBridge,
    private val homePackagesProvider: () -> Set<String>,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager: AudioManager? by lazy {
        context.getSystemService(AudioManager::class.java)
    }

    private val setDisplayIdMethod: Method? by lazy {
        runCatching {
            KeyEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
        }.getOrNull()
    }

    private val setMotionDisplayIdMethod: Method? by lazy {
        runCatching {
            MotionEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
        }.getOrNull()
    }

    private val fallbackInjectMethod: Method? by lazy {
        runCatching {
            InputManager::class.java.getMethod(
                "injectInputEvent",
                InputEvent::class.java,
                Int::class.javaPrimitiveType,
            )
        }.getOrNull()
    }

    private val goToSleepMethod: Method? by lazy {
        runCatching {
            PowerManager::class.java.getMethod(
                "goToSleep",
                Long::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
        }.getOrNull()
    }

    fun injectKey(keyCode: Int, displayId: Int): Boolean =
        injectKeyWithMeta(keyCode = keyCode, metaState = 0, displayId = displayId)

    fun injectKeyWithMeta(keyCode: Int, metaState: Int, displayId: Int): Boolean {
        val downTime = SystemClock.uptimeMillis()
        val flags = KeyEvent.FLAG_FROM_SYSTEM or FLAG_VIRTUAL_HARD_KEY
        val down = KeyEvent(
            downTime,
            downTime,
            KeyEvent.ACTION_DOWN,
            keyCode,
            0,
            metaState,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            flags,
            InputDevice.SOURCE_KEYBOARD,
        )
        val upTime = SystemClock.uptimeMillis()
        val up = KeyEvent(
            downTime,
            upTime,
            KeyEvent.ACTION_UP,
            keyCode,
            0,
            metaState,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            flags,
            InputDevice.SOURCE_KEYBOARD,
        )
        runCatching {
            setDisplayIdMethod?.invoke(down, displayId)
            setDisplayIdMethod?.invoke(up, displayId)
        }
        return injectEvent(down) && injectEvent(up)
    }

    fun injectTouchEvent(
        action: Int,
        downTime: Long,
        x: Float,
        y: Float,
        displayId: Int,
    ): Boolean {
        val eventTime = SystemClock.uptimeMillis()
        val props = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f
            size = 1f
        }
        val ev = MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            arrayOf(props),
            arrayOf(coords),
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
        return try {
            runCatching { setMotionDisplayIdMethod?.invoke(ev, displayId) }
            injectEvent(ev)
        } finally {
            ev.recycle()
        }
    }

    fun triggerRecents(displayId: Int) {
        if (!injectKey(KeyEvent.KEYCODE_APP_SWITCH, displayId)) {
            runCatching { getStatusBarService()?.toggleRecentApps() }
                .onFailure { bridge.logError(TAG, "toggleRecentApps failed", it) }
        }
    }

    fun adjustVolume(direction: Int) {
        val am = audioManager ?: return
        runCatching {
            am.adjustSuggestedStreamVolume(
                direction,
                AudioManager.USE_DEFAULT_STREAM_TYPE,
                AudioManager.FLAG_SHOW_UI or AudioManager.FLAG_VIBRATE,
            )
        }.onFailure {
            runCatching {
                am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    direction,
                    AudioManager.FLAG_SHOW_UI,
                )
            }
        }
    }

    fun toggleMute(displayId: Int) {
        val am = audioManager
        if (am != null) {
            val handled = runCatching {
                am.adjustSuggestedStreamVolume(
                    AudioManager.ADJUST_TOGGLE_MUTE,
                    AudioManager.USE_DEFAULT_STREAM_TYPE,
                    AudioManager.FLAG_SHOW_UI,
                )
                true
            }.getOrDefault(false)
            if (handled) return
        }
        injectKey(KeyEvent.KEYCODE_VOLUME_MUTE, displayId)
    }

    fun dispatchMediaKey(keyCode: Int) {
        val am = audioManager
        if (am != null) {
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
            val up = KeyEvent(now, now + 10L, KeyEvent.ACTION_UP, keyCode, 0)
            am.dispatchMediaKeyEvent(down)
            am.dispatchMediaKeyEvent(up)
        } else {
            injectKey(keyCode, 0)
        }
    }

    fun screenOff(displayId: Int) {
        val pm = context.getSystemService(PowerManager::class.java)
        val slept = if (pm != null && goToSleepMethod != null) {
            runCatching {
                goToSleepMethod?.invoke(pm, SystemClock.uptimeMillis(), GO_TO_SLEEP_REASON_ACCESSIBILITY, 0)
                true
            }.getOrDefault(false)
        } else {
            false
        }
        val locked = runCatching {
            getWindowManagerService()?.lockNow(null)
            true
        }.getOrDefault(false)
        if (!slept && !locked) {
            injectKey(KeyEvent.KEYCODE_SLEEP, displayId)
        }
    }

    fun showPowerMenu() {
        runCatching { getWindowManagerService()?.showGlobalActions() }
            .onFailure { bridge.logError(TAG, "showGlobalActions failed", it) }
    }

    fun expandNotificationsPanel() {
        runCatching { getStatusBarService()?.expandNotificationsPanel() }
            .onFailure { bridge.logError(TAG, "expandNotificationsPanel failed", it) }
    }

    fun expandQuickSettingsPanel() {
        runCatching { getStatusBarService()?.expandSettingsPanel(null) }
            .onFailure { bridge.logError(TAG, "expandSettingsPanel failed", it) }
    }

    fun takeScreenshot(displayId: Int) {
        val helperOk = runCatching {
            val helperClass = Class.forName("com.android.internal.util.ScreenshotHelper", false, context.classLoader)
            val ctor = helperClass.getConstructor(Context::class.java)
            val helper = ctor.newInstance(context)
            val takeMethod = helperClass.getMethod(
                "takeScreenshot",
                Int::class.javaPrimitiveType,
                Handler::class.java,
                Consumer::class.java,
            )
            takeMethod.invoke(helper, SCREENSHOT_SEC_SYS_ACTIONS, mainHandler, null)
            true
        }.getOrDefault(false)
        if (!helperOk) {
            injectKey(KeyEvent.KEYCODE_SYSRQ, displayId)
        }
    }

    fun switchToPreviousApp(displayId: Int) {
        val am = context.getSystemService(ActivityManager::class.java)
        val tasks = queryRecentRunningTasks(maxNum = 6)
        val homePkgs = homePackagesProvider()
        val candidate = tasks
            .drop(1)
            .firstOrNull { task ->
                val pkg = task.topActivity?.packageName
                pkg != null && pkg != "com.android.systemui" && pkg !in homePkgs
            }
        if (candidate != null && am != null) {
            val moved = runCatching {
                am.moveTaskToFront(candidate.taskId, 0)
                true
            }.getOrDefault(false)
            if (moved) return
        }

        // Fallback: quick double-tap AppSwitch triggers Alt-Tab / previous app on Android.
        injectKey(KeyEvent.KEYCODE_APP_SWITCH, displayId)
        mainHandler.postDelayed({ injectKey(KeyEvent.KEYCODE_APP_SWITCH, displayId) }, 140L)
    }

    fun closeCurrentApp() {
        val atm = getActivityTaskManager() ?: return
        val tasks = queryRecentRunningTasks(maxNum = 4)
        val homePkgs = homePackagesProvider()
        val target = tasks.firstOrNull { task ->
            val pkg = task.topActivity?.packageName ?: task.baseIntent.component?.packageName
            pkg != null &&
                pkg != "com.android.systemui" &&
                pkg != "me.edfork.ohoplus" &&
                pkg !in homePkgs
        } ?: return
        runCatching { atm.removeTask(target.taskId) }
            .onFailure { bridge.logError(TAG, "removeTask failed for taskId=${target.taskId}", it) }
    }

    fun startAssistant(context: Context) {
        val statusBarHandled = runCatching {
            getStatusBarService()?.startAssist(Bundle())
            true
        }.getOrDefault(false)
        if (!statusBarHandled) {
            runCatching {
                val intent = android.content.Intent(android.content.Intent.ACTION_ASSIST).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }.onFailure {
                bridge.logError(TAG, "startAssistant failed", it)
            }
        }
    }

    fun listSwitchableTasks(maxNum: Int = 14): List<SwitchableTaskItem> {
        val tasks = queryRecentRunningTasks(maxNum = maxNum)
        val homePkgs = homePackagesProvider()
        val pm = context.packageManager
        val result = ArrayList<SwitchableTaskItem>()
        val seenPackages = HashSet<String>()
        for ((idx, task) in tasks.withIndex()) {
            val pkg = task.topActivity?.packageName
                ?: task.baseIntent?.component?.packageName
                ?: continue
            if (pkg == "com.android.systemui" || pkg == "me.edfork.ohoplus" || pkg in homePkgs) continue
            if (!seenPackages.add("$pkg#${task.taskId}")) continue
            val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
            val label = runCatching { appInfo?.let { pm.getApplicationLabel(it).toString() } }.getOrNull() ?: pkg
            val icon = runCatching { appInfo?.let { pm.getApplicationIcon(it) } }.getOrNull()
            result += SwitchableTaskItem(
                taskId = task.taskId,
                packageName = pkg,
                appLabel = label,
                icon = icon,
                isFront = idx == 0,
            )
        }
        return result
    }

    fun bringTaskToFront(taskId: Int): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        return runCatching {
            am.moveTaskToFront(taskId, ActivityManager.MOVE_TASK_WITH_HOME)
            true
        }.getOrDefault(false)
    }

    fun removeTaskById(taskId: Int): Boolean {
        val atm = getActivityTaskManager() ?: return false
        return runCatching { atm.removeTask(taskId) }.getOrDefault(false)
    }

    fun findTopAndZoomTasks(): Pair<TopTaskTarget?, TopTaskTarget?> {
        val tasks = queryRecentRunningTasks(maxNum = 6)
        val homePkgs = homePackagesProvider()
        var zoomTarget: TopTaskTarget? = null
        var topTarget: TopTaskTarget? = null

        for (task in tasks) {
            val pkg = task.topActivity?.packageName
                ?: task.baseIntent?.component?.packageName
                ?: continue
            if (pkg == "com.android.systemui") continue

            val mode = extractWindowingMode(task)
            val userId = extractUserId(task)
            val target = TopTaskTarget(
                taskId = task.taskId,
                packageName = pkg,
                baseIntent = task.baseIntent,
                windowingMode = mode,
                userId = userId,
            )

            if (zoomTarget == null && (mode == WINDOWING_MODE_ZOOM || mode == WINDOWING_MODE_FREEFORM)) {
                zoomTarget = target
            }
            if (topTarget == null && pkg != "me.edfork.ohoplus" && pkg !in homePkgs) {
                topTarget = target
            }
        }
        return topTarget to zoomTarget
    }

    fun getCurrentUserId(): Int = runCatching {
        ActivityManager::class.java.getMethod("getCurrentUser").invoke(null) as? Int
    }.getOrNull() ?: 0

    private fun extractWindowingMode(task: ActivityManager.RunningTaskInfo): Int = runCatching {
        val configField = task.javaClass.getField("configuration")
        val configObj = configField.get(task) ?: return@runCatching 0
        val wcField = configObj.javaClass.getField("windowConfiguration")
        val wcObj = wcField.get(configObj) ?: return@runCatching 0
        wcObj.javaClass.getMethod("getWindowingMode").invoke(wcObj) as? Int ?: 0
    }.getOrDefault(0)

    private fun extractUserId(task: ActivityManager.RunningTaskInfo): Int = runCatching {
        val userField = task.javaClass.getField("userId")
        userField.getInt(task)
    }.getOrDefault(getCurrentUserId())

    private fun queryRecentRunningTasks(maxNum: Int): List<ActivityManager.RunningTaskInfo> {
        val atm = getActivityTaskManager() ?: return emptyList()
        return runCatching {
            atm.getTasks(maxNum, false, false, -1)
        }.getOrElse {
            runCatching { atm.getTasks(maxNum) }.getOrDefault(emptyList())
        }
    }

    private fun injectEvent(event: InputEvent): Boolean {
        val primary = runCatching {
            InputManagerGlobal.getInstance().injectInputEvent(event, INJECT_INPUT_EVENT_MODE_ASYNC)
        }.getOrNull()
        if (primary == true) return true

        val im = context.getSystemService(InputManager::class.java) ?: return false
        return runCatching {
            (fallbackInjectMethod?.invoke(im, event, INJECT_INPUT_EVENT_MODE_ASYNC) as? Boolean) == true
        }.getOrDefault(false)
    }

    private fun getStatusBarService(): IStatusBarService? = runCatching {
        IStatusBarService.Stub.asInterface(ServiceManager.getService("statusbar"))
    }.getOrNull()

    private fun getWindowManagerService(): IWindowManager? = runCatching {
        IWindowManager.Stub.asInterface(ServiceManager.getService("window"))
    }.getOrNull()

    private fun getActivityTaskManager(): IActivityTaskManager? = runCatching {
        IActivityTaskManager.Stub.asInterface(ServiceManager.getService("activity_task"))
    }.getOrNull()

    companion object {
        private const val TAG = "OhoTaskPanelActions"
        private const val FLAG_VIRTUAL_HARD_KEY = 0x40
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
        private const val GO_TO_SLEEP_REASON_ACCESSIBILITY = 7
        private const val SCREENSHOT_SEC_SYS_ACTIONS = 4
        private const val WINDOWING_MODE_FREEFORM = 5
        private const val WINDOWING_MODE_ZOOM = 100
    }
}
