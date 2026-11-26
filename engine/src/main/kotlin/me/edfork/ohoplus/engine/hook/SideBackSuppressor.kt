package me.edfork.ohoplus.engine.hook

import android.content.Context
import android.view.MotionEvent
import me.edfork.ohoplus.core.gesture.HandleHitTester
import me.edfork.ohoplus.core.gesture.ResolvedHandle
import me.edfork.ohoplus.core.model.OhoConfig
import me.edfork.ohoplus.engine.SystemUiBootstrap
import me.edfork.ohoplus.rom.HookMethodCandidate
import me.edfork.ohoplus.rom.RomType
import me.edfork.ohoplus.rom.SideGestureHookSpec
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

data class DisplaySnapshot(
    val screenWidth: Int,
    val edgeBandPx: Int,
    val handles: List<ResolvedHandle>,
)

class SideBackSuppressor {

    @Volatile
    var activeConfig: OhoConfig = OhoConfig()

    private val snapshots = ConcurrentHashMap<Int, DisplaySnapshot>()
    private val suppressedDisplays = ConcurrentHashMap<Int, Boolean>()
    private val pilferedDisplays = ConcurrentHashMap<Int, Boolean>()
    private val colorOsSuppressDownThreadLocal = ThreadLocal<Boolean>()

    @Volatile
    private var hookUnregister: HookUnregister? = null

    @Volatile
    private var companionUnregister: HookUnregister? = null

    @Volatile
    private var checkSideGestureHooked: Boolean = false

    @Volatile
    var isHooked: Boolean = false
        private set

    @Volatile
    var hookedTarget: String = "None"
        private set

    fun updateSnapshot(displayId: Int, snapshot: DisplaySnapshot?) {
        if (snapshot == null || snapshot.handles.isEmpty()) {
            snapshots.remove(displayId)
            suppressedDisplays.remove(displayId)
            pilferedDisplays.remove(displayId)
        } else {
            snapshots[displayId] = snapshot
        }
    }

    fun markGesturePilfered(displayId: Int) {
        pilferedDisplays[displayId] = true
    }

    fun clearAll() {
        snapshots.clear()
        suppressedDisplays.clear()
        pilferedDisplays.clear()
    }

    fun unhook() {
        runCatching { hookUnregister?.unhook() }
        runCatching { companionUnregister?.unhook() }
        hookUnregister = null
        companionUnregister = null
        checkSideGestureHooked = false
        isHooked = false
        clearAll()
    }

    fun install(
        bridge: HookBridge,
        classLoader: ClassLoader,
        romType: RomType,
        isDisabled: () -> Boolean,
    ): Boolean {
        if (romType == RomType.COLOROS) {
            installColorOsPreProcessHook(bridge, classLoader, isDisabled)
        }

        val spec = SideGestureHookSpec.forRom(romType)
        for (candidate in spec.allCandidates) {
            val method = resolveMethod(candidate, classLoader) ?: continue
            val returnsBoolean = method.returnType == java.lang.Boolean.TYPE
            val suppressedValue: Any? = if (returnsBoolean) false else null
            val handle = bridge.hookMethod(method) { invocation ->
                if (isDisabled()) {
                    return@hookMethod invocation.proceed()
                }
                val event = invocation.args.firstOrNull { it is MotionEvent } as? MotionEvent
                    ?: return@hookMethod invocation.proceed()

                if ((event.edgeFlags and COLOROS_INJECTED_EDGE_FLAG) != 0) {
                    return@hookMethod invocation.proceed()
                }

                val isColorOsSideDetector = candidate.className.endsWith("SideGestureDetector")
                if (isColorOsSideDetector && checkSideGestureHooked) {
                    return@hookMethod handleColorOsMotionEvent(
                        invocation = invocation,
                        event = event,
                        suppressedValue = suppressedValue,
                        classLoader = classLoader,
                        bridge = bridge,
                    )
                }

                val suppress = try {
                    shouldSuppressDirect(event)
                } catch (t: Throwable) {
                    SystemUiBootstrap.recordError(bridge, "SideBackSuppressor", t)
                    false
                }
                if (suppress) suppressedValue else invocation.proceed()
            }
            if (handle != null) {
                hookUnregister = handle
                isHooked = true
                hookedTarget = "${candidate.className}#${candidate.methodName}" +
                    if (checkSideGestureHooked) " (+ClickPassThrough)" else ""
                bridge.logInfo(TAG, "Hooked native side-back target: $hookedTarget")
                return true
            }
        }
        isHooked = false
        hookedTarget = "Unresolved (${spec.className}#${spec.methodName})"
        bridge.logError(TAG, "Unable to locate any native side-back target for rom=$romType")
        return false
    }

    private fun installColorOsPreProcessHook(
        bridge: HookBridge,
        classLoader: ClassLoader,
        isDisabled: () -> Boolean,
    ) {
        val preProcessCls = runCatching {
            Class.forName(
                "com.oplus.systemui.navigationbar.gesture.sidegesture.OplusSideGesturePreProcess",
                false,
                classLoader,
            )
        }.getOrNull() ?: return

        val method = preProcessCls.declaredMethods.firstOrNull { it.name == "checkSideGesture" } ?: return
        val handle = bridge.hookMethod(method) { invocation ->
            if (!isDisabled() && colorOsSuppressDownThreadLocal.get() == true) {
                setColorOsDetectToViewTrue(classLoader)
                return@hookMethod false
            }
            invocation.proceed()
        }
        if (handle != null) {
            companionUnregister = handle
            checkSideGestureHooked = true
            bridge.logInfo(TAG, "Installed ColorOS edge click pass-through companion hook")
        }
    }

    private fun handleColorOsMotionEvent(
        invocation: MethodInvocation,
        event: MotionEvent,
        suppressedValue: Any?,
        classLoader: ClassLoader,
        bridge: HookBridge,
    ): Any? {
        val displayId = resolveDisplayId(event)
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pilferedDisplays.remove(displayId)
                val suppress = try {
                    shouldSuppressAtDown(event, displayId)
                } catch (t: Throwable) {
                    SystemUiBootstrap.recordError(bridge, "SideBackSuppressor", t)
                    false
                }
                if (suppress) {
                    suppressedDisplays[displayId] = true
                    colorOsSuppressDownThreadLocal.set(true)
                    try {
                        // Let SideGestureDetector run so ColorOS sets mAllowGesture=false and forwards taps underneath.
                        invocation.proceed()
                    } finally {
                        colorOsSuppressDownThreadLocal.set(false)
                    }
                } else {
                    suppressedDisplays.remove(displayId)
                    invocation.proceed()
                }
            }
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP,
            -> {
                if (pilferedDisplays[displayId] == true) {
                    suppressedValue
                } else {
                    invocation.proceed()
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL,
            -> {
                val wasPilfered = pilferedDisplays.remove(displayId) == true
                suppressedDisplays.remove(displayId)
                if (wasPilfered) {
                    resetColorOsEventInterceptHelper(classLoader)
                    suppressedValue
                } else {
                    invocation.proceed()
                }
            }
            else -> invocation.proceed()
        }
    }

    private fun shouldSuppressDirect(event: MotionEvent): Boolean {
        val displayId = resolveDisplayId(event)
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val suppress = shouldSuppressAtDown(event, displayId)
                if (suppress) {
                    suppressedDisplays[displayId] = true
                } else {
                    suppressedDisplays.remove(displayId)
                }
                suppress
            }
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP,
            -> suppressedDisplays[displayId] == true
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL,
            -> suppressedDisplays.remove(displayId) == true
            else -> false
        }
    }

    private fun shouldSuppressAtDown(event: MotionEvent, displayId: Int): Boolean {
        val snapshot = snapshots[displayId] ?: return false
        return HandleHitTester.shouldSuppressSystemBack(
            handles = snapshot.handles,
            x = event.x.toInt(),
            y = event.y.toInt(),
            screenWidth = snapshot.screenWidth,
            edgeBandPx = snapshot.edgeBandPx,
            config = activeConfig,
        )
    }

    private fun setColorOsDetectToViewTrue(classLoader: ClassLoader) {
        runCatching {
            val navMgrCls = Class.forName(
                "com.oplus.systemui.navigationbar.gesture.manager.OplusNavigationBarManager",
                false,
                classLoader,
            )
            val inst = navMgrCls.getMethod("getInstance").invoke(null) ?: return
            navMgrCls.getMethod("setSideGestureDetectToView", Boolean::class.javaPrimitiveType)
                .invoke(inst, true)
        }
    }

    private fun resetColorOsEventInterceptHelper(classLoader: ClassLoader) {
        runCatching {
            val helperCls = Class.forName(
                "com.oplus.systemui.navigationbar.gesture.sidegesture.EventInterceptInjectHelper",
                false,
                classLoader,
            )
            val singletonHolder = helperCls.getField("INSTANCE").get(null) ?: return
            val helper = singletonHolder.javaClass.getMethod("get").invoke(singletonHolder) ?: return
            helperCls.getMethod("resetState").invoke(helper)
        }
    }

    private fun resolveMethod(candidate: HookMethodCandidate, classLoader: ClassLoader): Method? {
        val clazz = runCatching { Class.forName(candidate.className, false, classLoader) }.getOrNull()
            ?: return null
        val paramClasses = candidate.parameterTypes.map { name ->
            runCatching { Class.forName(name, false, classLoader) }.getOrNull()
        }
        if (paramClasses.none { it == null }) {
            val exact = runCatching {
                clazz.getDeclaredMethod(candidate.methodName, *paramClasses.filterNotNull().toTypedArray())
            }.getOrNull()
            if (exact != null) return exact
        }
        return clazz.declaredMethods.firstOrNull { m ->
            m.name == candidate.methodName && m.parameterTypes.any { it == MotionEvent::class.java }
        }
    }

    private fun resolveDisplayId(event: MotionEvent): Int = runCatching {
        (getDisplayIdMethod?.invoke(event) as? Int) ?: 0
    }.getOrDefault(0)

    companion object {
        private const val TAG = "OhoBackSuppressor"
        const val COLOROS_INJECTED_EDGE_FLAG = 0x40000000

        private val getDisplayIdMethod: Method? by lazy {
            runCatching { MotionEvent::class.java.getMethod("getDisplayId") }.getOrNull()
        }
    }
}
