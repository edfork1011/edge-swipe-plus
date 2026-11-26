package me.edfork.ohoplus.engine.hook

import me.edfork.ohoplus.rom.WmShellActionBridge
import java.lang.ref.WeakReference
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hooks WMShell multi-window controllers inside `com.android.systemui` at bootstrap time
 * so [me.edfork.ohoplus.rom.ColorOsMultiWindowAdapter] and [me.edfork.ohoplus.rom.AospMultiWindowAdapter]
 * can dispatch native transitions directly on the Shell executor.
 */
object WmShellBridge : WmShellActionBridge {

    private const val TAG = "OhoWmShellBridge"
    private const val CLASS_FULLSCREEN_OPS = "com.android.wm.shell.fullscreen.FullscreenTaskOperations"
    private const val CLASS_ZOOM_CONTROLLER = "com.oplus.zoom.ZoomRootTaskController"
    private const val CLASS_SPLIT_CONTROLLER = "com.android.wm.shell.splitscreen.SplitScreenController"
    private const val CLASS_SPLIT_TOGGLE_HELPER = "com.oplus.splitscreen.SplitToggleHelper"

    private val installed = AtomicBoolean(false)

    @Volatile
    private var appClassLoader: ClassLoader? = null

    @Volatile
    private var fullscreenOpsRef: WeakReference<Any>? = null

    @Volatile
    private var zoomControllerRef: WeakReference<Any>? = null

    @Volatile
    private var splitControllerRef: WeakReference<Any>? = null

    fun install(bridge: HookBridge, classLoader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        appClassLoader = classLoader

        hookConstructors(bridge, classLoader, CLASS_FULLSCREEN_OPS) { instance ->
            fullscreenOpsRef = WeakReference(instance)
        }
        hookConstructors(bridge, classLoader, CLASS_ZOOM_CONTROLLER) { instance ->
            zoomControllerRef = WeakReference(instance)
        }
        hookConstructors(bridge, classLoader, CLASS_SPLIT_CONTROLLER) { instance ->
            splitControllerRef = WeakReference(instance)
        }
    }

    private inline fun hookConstructors(
        bridge: HookBridge,
        classLoader: ClassLoader,
        className: String,
        crossinline onConstructed: (Any) -> Unit,
    ) {
        runCatching {
            val clazz = Class.forName(className, false, classLoader)
            val ctors = clazz.declaredConstructors
            for (ctor in ctors) {
                bridge.hookMethod(ctor) { invocation ->
                    val result = invocation.proceed()
                    invocation.thisObject?.let { onConstructed(it) }
                    result
                }
            }
            bridge.logInfo(TAG, "Hooked ${ctors.size} constructor(s) on $className")
        }.onFailure { tr ->
            bridge.logInfo(TAG, "Optional WMShell class $className not hooked: ${tr.javaClass.simpleName}")
        }
    }

    override fun moveTaskToFreeform(taskId: Int): Boolean {
        val ops = fullscreenOpsRef?.get() ?: return false
        return runOnShellExecutor(resolveShellExecutor(ops)) {
            val method = ops.javaClass.getMethod("moveTaskToFreeform", Int::class.javaPrimitiveType)
            method.invoke(ops, taskId)
        }
    }

    override fun moveTaskToSplitScreen(taskId: Int): Boolean {
        val ops = fullscreenOpsRef?.get() ?: return false
        return runOnShellExecutor(resolveShellExecutor(ops)) {
            val method = ops.javaClass.getMethod("moveTaskToSplitScreen", Int::class.javaPrimitiveType)
            method.invoke(ops, taskId)
        }
    }

    override fun requestChangeZoomState(
        taskId: Int,
        flag: Int,
        needAnim: Boolean,
        fromOutside: Boolean,
    ): Boolean {
        val ctrl = zoomControllerRef?.get() ?: return false
        return runOnShellExecutor(resolveShellExecutor(ctrl)) {
            val method = ctrl.javaClass.getMethod(
                "requestChangeZoomState",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
            method.invoke(ctrl, taskId, flag, needAnim, fromOutside)
        }
    }

    override fun enterAospSplitScreen(taskId: Int): Boolean {
        val ctrl = splitControllerRef?.get() ?: return false
        return runOnShellExecutor(resolveShellExecutor(ctrl)) {
            val method = ctrl.javaClass.getMethod(
                "enterSplitScreen",
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
            method.invoke(ctrl, taskId, true)
        }
    }

    override fun exitAospSplitScreen(taskId: Int): Boolean {
        val ctrl = splitControllerRef?.get() ?: return false
        return runOnShellExecutor(resolveShellExecutor(ctrl)) {
            val method = ctrl.javaClass.getMethod(
                "exitSplitScreen",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
            method.invoke(ctrl, taskId, 0)
        }
    }

    override fun isAospSplitScreenVisible(): Boolean {
        val ctrl = splitControllerRef?.get() ?: return false
        return runCatching {
            val method = ctrl.javaClass.getMethod("isSplitScreenVisible")
            method.invoke(ctrl) as? Boolean == true
        }.getOrDefault(false)
    }

    override fun describeState(): String {
        val fs = if (fullscreenOpsRef?.get() != null) "ok" else "wait"
        val zm = if (zoomControllerRef?.get() != null) "ok" else "wait"
        val sp = if (splitControllerRef?.get() != null) "ok" else "wait"
        return "FS=$fs, Zoom=$zm, Split=$sp"
    }

    private fun resolveShellExecutor(target: Any): Executor? {
        runCatching {
            val field = target.javaClass.getDeclaredField("mMainExecutor")
            field.isAccessible = true
            (field.get(target) as? Executor)?.let { return it }
        }
        runCatching {
            val method = target.javaClass.getMethod("getRemoteCallExecutor")
            (method.invoke(target) as? Executor)?.let { return it }
        }
        val cl = appClassLoader ?: target.javaClass.classLoader
        runCatching {
            val helperClass = Class.forName(CLASS_SPLIT_TOGGLE_HELPER, false, cl)
            val helper = helperClass.getMethod("getInstance").invoke(null) ?: return@runCatching
            val field = helperClass.getField("mMainExecutor")
            (field.get(helper) as? Executor)?.let { return it }
        }
        return null
    }

    private inline fun runOnShellExecutor(executor: Executor?, crossinline block: () -> Unit): Boolean =
        runCatching {
            if (executor != null) {
                executor.execute {
                    runCatching { block() }
                }
            } else {
                block()
            }
            true
        }.getOrDefault(false)
}
