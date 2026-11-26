package me.edfork.ohoplus.rom

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import com.oplus.flexiblewindow.FlexibleWindowManager
import com.oplus.splitscreen.OplusSplitScreenManager
import com.oplus.zoomwindow.OplusZoomWindowManager

/**
 * Callback bridge provided by `:engine` inside SystemUI so `:rom` can invoke
 * live WMShell / ZoomRootTaskController / FullscreenTaskOperations transitions
 * without depending on Xposed APIs directly.
 */
interface WmShellActionBridge {
    fun moveTaskToFreeform(taskId: Int): Boolean = false
    fun moveTaskToSplitScreen(taskId: Int): Boolean = false
    fun requestChangeZoomState(
        taskId: Int,
        flag: Int,
        needAnim: Boolean = true,
        fromOutside: Boolean = false,
    ): Boolean = false

    fun enterAospSplitScreen(taskId: Int): Boolean = false
    fun exitAospSplitScreen(taskId: Int): Boolean = false
    fun isAospSplitScreenVisible(): Boolean = false
    fun describeState(): String = "None"
}

data class TopTaskTarget(
    val taskId: Int,
    val packageName: String,
    val baseIntent: Intent?,
    val windowingMode: Int,
    val userId: Int,
)

interface MultiWindowAdapter {
    fun toggleSplitScreen(
        context: Context,
        displayId: Int,
        topTask: TopTaskTarget?,
        zoomTask: TopTaskTarget?,
    ): Boolean

    fun togglePopupView(
        context: Context,
        displayId: Int,
        topTask: TopTaskTarget?,
        zoomTask: TopTaskTarget?,
    ): Boolean

    fun minimizePopupView(
        context: Context,
        displayId: Int,
        topTask: TopTaskTarget?,
        zoomTask: TopTaskTarget?,
    ): Boolean

    fun launchInPopup(
        context: Context,
        displayId: Int,
        intent: Intent,
        userId: Int,
    ): Boolean

    companion object {
        fun forRom(
            romType: RomType,
            wmShellBridge: WmShellActionBridge = object : WmShellActionBridge {},
        ): MultiWindowAdapter = when (romType) {
            RomType.COLOROS -> ColorOsMultiWindowAdapter(wmShellBridge)
            RomType.AOSP -> AospMultiWindowAdapter(wmShellBridge)
        }
    }
}

class ColorOsMultiWindowAdapter(
    private val wmShellBridge: WmShellActionBridge = object : WmShellActionBridge {},
) : MultiWindowAdapter {

    override fun toggleSplitScreen(
        context: Context,
        displayId: Int,
        topTask: TopTaskTarget?,
        zoomTask: TopTaskTarget?,
    ): Boolean = runCatching {
        val splitMgr = OplusSplitScreenManager.getInstance()
        val flexMgr = FlexibleWindowManager.getInstance()

        val inSplit = runCatching { splitMgr.isInSplitScreenMode }.getOrDefault(false)
        if (inSplit) {
            if (runCatching { splitMgr.dismissSplitScreenMode(OplusSplitScreenManager.SPLIT_SCREEN_FROM_FLOAT_ASSISTANT) }.getOrDefault(false)) {
                return true
            }
        }
        val inPocketStudio = runCatching { flexMgr.isInPocketStudio(displayId) }.getOrDefault(false)
        if (inPocketStudio) {
            if (topTask != null && runCatching { flexMgr.exitSplitTask(topTask.taskId, Bundle()); true }.getOrDefault(false)) {
                return true
            }
            if (runCatching { splitMgr.dismissSplitScreenMode(OplusSplitScreenManager.SPLIT_SCREEN_FROM_FLOAT_ASSISTANT) }.getOrDefault(false)) {
                return true
            }
        }

        if (zoomTask != null && (topTask == null || zoomTask.taskId == topTask.taskId)) {
            val zoomedToSplit = runCatching {
                flexMgr.notifyFlexibleTaskEvent(
                    zoomTask.taskId,
                    FlexibleWindowManager.FLEXIBLE_TASK_MENU_TO_SPLIT_SCREEN_EVENT,
                    Bundle(),
                )
                true
            }.getOrDefault(false)
            if (zoomedToSplit) return true
        }

        val supportPocketStudio = runCatching { flexMgr.isSupportPocketStudio(context) }.getOrDefault(false)
        if (supportPocketStudio) {
            val intent = topTask?.baseIntent
            if (topTask != null && intent != null) {
                val startedPocketSplit = runCatching {
                    FlexibleWindowManager.startTaskToSplit(intent, topTask.taskId, Bundle())
                    true
                }.getOrDefault(false)
                if (startedPocketSplit) return true
            }
            if (runCatching { splitMgr.splitScreenForTopApp(OplusSplitScreenManager.SPLIT_SCREEN_FROM_FLOAT_ASSISTANT) }.getOrDefault(false)) {
                return true
            }
            if (topTask != null && runCatching { splitMgr.setTaskWindowingModeSplitScreen(topTask.taskId) == 1 }.getOrDefault(false)) {
                return true
            }
            return false
        }

        if (runCatching { splitMgr.splitScreenForTopApp(OplusSplitScreenManager.SPLIT_SCREEN_FROM_FLOAT_ASSISTANT) }.getOrDefault(false)) {
            return true
        }
        if (topTask != null && wmShellBridge.moveTaskToSplitScreen(topTask.taskId)) {
            return true
        }
        if (topTask != null && runCatching { splitMgr.setTaskWindowingModeSplitScreen(topTask.taskId) == 1 }.getOrDefault(false)) {
            return true
        }
        false
    }.getOrDefault(false)

    override fun togglePopupView(
        context: Context,
        displayId: Int,
        topTask: TopTaskTarget?,
        zoomTask: TopTaskTarget?,
    ): Boolean = runCatching {
        val zoomMgr = OplusZoomWindowManager.getInstance()
        val flexMgr = FlexibleWindowManager.getInstance()
        val zoomInfo = runCatching { zoomMgr.currentZoomWindowState }.getOrNull()

        if (zoomInfo != null && zoomInfo.windowShown) {
            if (wmShellBridge.requestChangeZoomState(-1, ZOOM_FLAG_TO_FULL, needAnim = true, fromOutside = false)) {
                return true
            }
            if (zoomTask != null) {
                val sentFullEvent = runCatching {
                    flexMgr.notifyFlexibleTaskEvent(zoomTask.taskId, FlexibleWindowManager.FLEXIBLE_TASK_FULL_EVENT, Bundle())
                    true
                }.getOrDefault(false)
                if (sentFullEvent) return true
                val toggledFull = runCatching {
                    flexMgr.toggleFlexibleWindow(null, zoomTask.taskId, true, false)
                }.getOrDefault(false)
                if (toggledFull) return true
            }
            val pkg = zoomInfo.zoomPkg
            if (!pkg.isNullOrBlank()) {
                val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    val opts = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
                    runCatching {
                        setLaunchWindowingModeCompat(opts, WINDOWING_MODE_FULLSCREEN)
                        context.startActivity(launchIntent, opts.toBundle())
                        return true
                    }
                }
            }
            return runCatching {
                zoomMgr.hideZoomWindow(OplusZoomWindowManager.FLAG_HIDE_ZOOM_WINDOW)
                true
            }.getOrDefault(false)
        }

        val target = topTask ?: return false
        if (wmShellBridge.moveTaskToFreeform(target.taskId)) {
            return true
        }
        if (runCatching { flexMgr.toggleFlexibleWindow(null, target.taskId, true, true) }.getOrDefault(false)) {
            return true
        }
        val intent = target.baseIntent ?: return false
        launchInPopup(context, displayId, intent, target.userId)
    }.getOrDefault(false)

    override fun minimizePopupView(
        context: Context,
        displayId: Int,
        topTask: TopTaskTarget?,
        zoomTask: TopTaskTarget?,
    ): Boolean = runCatching {
        val zoomMgr = OplusZoomWindowManager.getInstance()
        val flexMgr = FlexibleWindowManager.getInstance()
        val zoomInfo = runCatching { zoomMgr.currentZoomWindowState }.getOrNull()

        if (zoomInfo == null || !zoomInfo.windowShown) {
            return togglePopupView(context, displayId, topTask, zoomTask)
        }

        when (zoomInfo.windowType) {
            OplusZoomWindowManager.WINDOW_TYPE_ZOOM -> {
                if (wmShellBridge.requestChangeZoomState(-1, ZOOM_FLAG_TO_MINI, needAnim = true, fromOutside = false)) {
                    return true
                }
                val startedMini = runCatching {
                    zoomMgr.startMiniZoomFromZoom(OplusZoomWindowManager.FLAG_ON_START_BY_MINI_ZOOM_BUTTON_FROM_ZOOM)
                    true
                }.getOrDefault(false)
                if (startedMini) return true
                if (zoomTask != null) {
                    return runCatching {
                        flexMgr.notifyFlexibleTaskEvent(zoomTask.taskId, FlexibleWindowManager.FLEXIBLE_TASK_MINI_EVENT, Bundle())
                        true
                    }.getOrDefault(false)
                }
                false
            }
            OplusZoomWindowManager.WINDOW_TYPE_MINIZOOM,
            ZOOM_STATE_FLOAT,
            ZOOM_STATE_SUPER_MINI,
            -> {
                if (wmShellBridge.requestChangeZoomState(-1, ZOOM_FLAG_TO_ZOOM, needAnim = true, fromOutside = false)) {
                    return true
                }
                if (zoomTask != null && runCatching { flexMgr.toggleFlexibleWindow(null, zoomTask.taskId, true, true) }.getOrDefault(false)) {
                    return true
                }
                val pkg = zoomInfo.zoomPkg
                val launchIntent = if (!pkg.isNullOrBlank()) {
                    context.packageManager.getLaunchIntentForPackage(pkg)
                } else {
                    null
                }
                if (launchIntent != null) {
                    launchInPopup(context, displayId, launchIntent, zoomInfo.zoomUserId)
                } else {
                    false
                }
            }
            else -> false
        }
    }.getOrDefault(false)

    override fun launchInPopup(
        context: Context,
        displayId: Int,
        intent: Intent,
        userId: Int,
    ): Boolean = runCatching {
        val options = ActivityOptions.makeBasic()
            .setLaunchDisplayId(displayId)
            .toBundle()
            .apply {
                putInt(OplusZoomWindowManager.EXTRA_WINDOW_MODE, OplusZoomWindowManager.WINDOWING_MODE_ZOOM)
                putInt("android.activity.splashScreenStyle", 1)
            }
        val launchIntent = Intent(intent).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        OplusZoomWindowManager.getInstance().startZoomWindow(
            launchIntent,
            options,
            userId,
            context.packageName,
        ) >= 0
    }.getOrDefault(false)

    private companion object {
        const val WINDOWING_MODE_FULLSCREEN = 1
        const val ZOOM_FLAG_TO_MINI = 1
        const val ZOOM_FLAG_TO_ZOOM = 2
        const val ZOOM_FLAG_TO_FULL = 4
        const val ZOOM_STATE_FLOAT = 3
        const val ZOOM_STATE_SUPER_MINI = 5
    }
}

class AospMultiWindowAdapter(
    private val wmShellBridge: WmShellActionBridge = object : WmShellActionBridge {},
) : MultiWindowAdapter {

    override fun toggleSplitScreen(
        context: Context,
        displayId: Int,
        topTask: TopTaskTarget?,
        zoomTask: TopTaskTarget?,
    ): Boolean = runCatching {
        if (wmShellBridge.isAospSplitScreenVisible()) {
            wmShellBridge.exitAospSplitScreen(topTask?.taskId ?: -1)
        } else {
            val target = topTask ?: return false
            wmShellBridge.enterAospSplitScreen(target.taskId)
        }
    }.getOrDefault(false)

    override fun togglePopupView(
        context: Context,
        displayId: Int,
        topTask: TopTaskTarget?,
        zoomTask: TopTaskTarget?,
    ): Boolean = runCatching {
        val target = topTask ?: return false
        val intent = target.baseIntent ?: return false
        if (target.windowingMode == WINDOWING_MODE_FREEFORM) {
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
            setLaunchWindowingModeCompat(options, WINDOWING_MODE_FULLSCREEN)
            val relaunch = Intent(intent).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            }
            context.startActivity(relaunch, options.toBundle())
            true
        } else {
            launchInPopup(context, displayId, intent, target.userId)
        }
    }.getOrDefault(false)

    override fun minimizePopupView(
        context: Context,
        displayId: Int,
        topTask: TopTaskTarget?,
        zoomTask: TopTaskTarget?,
    ): Boolean = togglePopupView(context, displayId, topTask, zoomTask)

    override fun launchInPopup(
        context: Context,
        displayId: Int,
        intent: Intent,
        userId: Int,
    ): Boolean = runCatching {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
        setLaunchWindowingModeCompat(options, WINDOWING_MODE_FREEFORM)
        val dm = context.resources.displayMetrics
        val w = (dm.widthPixels * 0.72f).toInt()
        val h = (dm.heightPixels * 0.58f).toInt()
        val left = (dm.widthPixels - w) / 2
        val top = (dm.heightPixels - h) / 2
        options.setLaunchBounds(Rect(left, top, left + w, top + h))
        val launchIntent = Intent(intent).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        context.startActivity(launchIntent, options.toBundle())
        true
    }.getOrDefault(false)

    private companion object {
        const val WINDOWING_MODE_FULLSCREEN = 1
        const val WINDOWING_MODE_FREEFORM = 5
    }
}

private fun setLaunchWindowingModeCompat(options: ActivityOptions, mode: Int) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        runCatching {
            ActivityOptions::class.java
                .getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                .invoke(options, mode)
        }
    }
}
