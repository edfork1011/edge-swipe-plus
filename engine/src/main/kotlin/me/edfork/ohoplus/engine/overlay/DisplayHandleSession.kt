package me.edfork.ohoplus.engine.overlay

import android.app.KeyguardManager
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.hardware.input.InputManagerGlobal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.InputMonitor
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import me.edfork.ohoplus.core.gesture.DisplayLayoutParams
import me.edfork.ohoplus.core.gesture.GestureCallbacks
import me.edfork.ohoplus.core.gesture.GesturePoint
import me.edfork.ohoplus.core.gesture.GestureRecognizer
import me.edfork.ohoplus.core.gesture.HandleHitTester
import me.edfork.ohoplus.core.gesture.HandleLayoutCalculator
import me.edfork.ohoplus.core.gesture.HoldTimerAction
import me.edfork.ohoplus.core.gesture.ResolvedHandle
import me.edfork.ohoplus.core.gesture.RuntimeSceneState
import me.edfork.ohoplus.core.gesture.ZoneClassification
import me.edfork.ohoplus.core.model.ActionBinding
import me.edfork.ohoplus.core.model.DisplayProfile
import me.edfork.ohoplus.core.model.GestureDirection
import me.edfork.ohoplus.core.model.HandleSide
import me.edfork.ohoplus.core.model.OhoConfig
import me.edfork.ohoplus.engine.SystemUiBootstrap
import me.edfork.ohoplus.engine.action.ActionExecutor
import me.edfork.ohoplus.engine.hook.DisplaySnapshot
import me.edfork.ohoplus.engine.hook.HookBridge
import me.edfork.ohoplus.engine.hook.SideBackSuppressor
import java.lang.reflect.Field
import java.lang.reflect.Method
import kotlin.math.max
import kotlin.math.min

data class DisplaySessionSummary(
    val displayId: Int,
    val profile: DisplayProfile,
    val widthPx: Int,
    val heightPx: Int,
    val activeHandleCount: Int,
    val inputMonitorActive: Boolean,
)

class DisplayHandleSession(
    val displayId: Int,
    private val appContext: Context,
    display: Display,
    private val bridge: HookBridge,
    private val sideBackSuppressor: SideBackSuppressor,
    private val actionExecutor: ActionExecutor,
    private val onImeHeightObserved: (Int) -> Unit,
    private val onGestureRecorded: (String) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val displayContext: Context = runCatching {
        appContext.createDisplayContext(display)
    }.getOrDefault(appContext)
    private val windowContext: Context = runCatching {
        displayContext.createWindowContext(display, TYPE_NAVIGATION_BAR_PANEL, null)
    }.getOrDefault(displayContext)
    private val windowManager: WindowManager = windowContext.getSystemService(WindowManager::class.java)
        ?: appContext.getSystemService(WindowManager::class.java)!!

    @Volatile
    private var observedImeHeightPx: Int = 0

    private val animationOverlay = GestureAnimationOverlay(
        displayId = displayId,
        windowContext = windowContext,
        windowManager = windowManager,
        bridge = bridge,
        onImeHeightObserved = { bottom ->
            if (observedImeHeightPx != bottom) {
                observedImeHeightPx = bottom
                onImeHeightObserved(bottom)
            }
        },
    )

    private val views = mutableMapOf<Int, HandleIndicatorView>()
    private var resolvedHandles: List<ResolvedHandle> = emptyList()
    private var currentConfig: OhoConfig = OhoConfig()
    private var currentParams: DisplayLayoutParams? = null
    private var isDisabledFn: () -> Boolean = { false }

    private var inputMonitor: InputMonitor? = null
    private var inputEventReceiver: InputEventReceiver? = null
    private var inputMonitorAttached: Boolean = false

    private var activeRecognizer: GestureRecognizer? = null
    private var activeHandleIndex: Int = -1
    private var pilferedCurrentGesture: Boolean = false

    private val timeoutRunnable = Runnable {
        SystemUiBootstrap.runGuarded(bridge, "gestureTimeout:disp$displayId") {
            activeRecognizer?.onTimeoutExpired()
            finishTracking(triggered = false)
        }
    }

    private val holdRunnable = Runnable {
        SystemUiBootstrap.runGuarded(bridge, "gestureHold:disp$displayId") {
            if (activeRecognizer?.onHoldTimerExpired(SystemClock.uptimeMillis()) == true) {
                finishTracking(triggered = true)
            }
        }
    }

    fun update(
        config: OhoConfig,
        sceneState: RuntimeSceneState,
        isDisabled: () -> Boolean,
    ): DisplaySessionSummary {
        currentConfig = config
        isDisabledFn = isDisabled

        val params = buildLayoutParams(sceneState.isKeyguardLocked)
        currentParams = params
        animationOverlay.updateBounds(params.screenWidth, params.screenHeight, params.density)

        val currentWindowIme = runCatching {
            windowManager.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.ime()).bottom
        }.getOrDefault(0)
        val bestImeHeight = max(max(sceneState.imeHeightPx, observedImeHeightPx), currentWindowIme)
        val effectiveImeHeight = if (sceneState.imeVisible && bestImeHeight == 0) {
            (params.screenHeight * 0.40f).toInt()
        } else {
            bestImeHeight
        }
        val effectiveScene = sceneState.copy(imeHeightPx = effectiveImeHeight)

        val nextHandles = HandleHitTester.resolveHandles(config, params, effectiveScene)
        resolvedHandles = nextHandles

        val needsTouchPipeline = nextHandles.isNotEmpty()
        if (needsTouchPipeline) {
            ensureInputMonitor()
        } else {
            disposeInputMonitor()
        }

        syncWindows(nextHandles, params.density)

        val profileConfig = config.profileFor(params.profile)
        val leftBand = HandleLayoutCalculator.calculateTouchWidthPx(HandleSide.LEFT, profileConfig, params)
        val rightBand = HandleLayoutCalculator.calculateTouchWidthPx(HandleSide.RIGHT, profileConfig, params)
        val edgeBandPx = max(leftBand, rightBand)
        sideBackSuppressor.updateSnapshot(
            displayId = displayId,
            snapshot = DisplaySnapshot(
                screenWidth = params.screenWidth,
                edgeBandPx = edgeBandPx,
                handles = nextHandles,
            ),
        )

        return DisplaySessionSummary(
            displayId = displayId,
            profile = params.profile,
            widthPx = params.screenWidth,
            heightPx = params.screenHeight,
            activeHandleCount = nextHandles.size,
            inputMonitorActive = inputMonitorAttached,
        )
    }

    fun dispose() {
        mainHandler.removeCallbacks(timeoutRunnable)
        mainHandler.removeCallbacks(holdRunnable)
        activeRecognizer = null
        disposeInputMonitor()
        animationOverlay.dispose()
        for (view in views.values) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
        views.clear()
        resolvedHandles = emptyList()
        sideBackSuppressor.updateSnapshot(displayId, null)
    }

    private fun buildLayoutParams(keyguardLockedFromScene: Boolean): DisplayLayoutParams {
        val metrics = windowManager.maximumWindowMetrics
        val bounds = metrics.bounds
        val width = bounds.width().coerceAtLeast(1)
        val height = bounds.height().coerceAtLeast(1)
        val density = metrics.density.takeIf { it > 0f }
            ?: windowContext.resources.displayMetrics.density.coerceAtLeast(1f)
        val touchSlop = ViewConfiguration.get(windowContext).scaledTouchSlop

        val insets = metrics.windowInsets
        val topBars = insets.getInsetsIgnoringVisibility(
            WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout(),
        )
        val navBars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())

        val smallestWidthDp = min(width, height) / density
        val aspectRatio = min(width, height).toFloat() / max(width, height).toFloat()
        val isMainScreen = smallestWidthDp >= 600f || (smallestWidthDp >= 500f && aspectRatio >= 0.72f)
        val profile = if (isMainScreen) DisplayProfile.MAIN else DisplayProfile.COVER
        val isLocked = keyguardLockedFromScene ||
            (appContext.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true)

        return DisplayLayoutParams(
            screenWidth = width,
            screenHeight = height,
            density = density,
            touchSlopPx = touchSlop,
            topInsetPx = topBars.top,
            bottomMarginPx = navBars.bottom,
            profile = profile,
            isLandscape = width > height,
            isUnfolded = profile == DisplayProfile.MAIN,
            isKeyguardLocked = isLocked,
            adjustForKeyboard = currentConfig.sceneRules.adjustForKeyboard,
        )
    }

    private fun syncWindows(handles: List<ResolvedHandle>, density: Float) {
        val hideCompletely = currentConfig.sceneRules.completelyHideHandles
        if (inputMonitorAttached && hideCompletely) {
            for (view in views.values) {
                runCatching { windowManager.removeViewImmediate(view) }
            }
            views.clear()
            return
        }

        val activeIndices = handles.map { it.config.index }.toSet()
        val staleIndices = views.keys.filter { it !in activeIndices }
        for (stale in staleIndices) {
            views.remove(stale)?.let { view ->
                runCatching { windowManager.removeViewImmediate(view) }
            }
        }

        val fallbackListener: ((MotionEvent) -> Boolean)? = if (inputMonitorAttached) {
            null
        } else {
            { ev ->
                handleMotionEvent(ev, useRawCoords = true)
                true
            }
        }

        for (resolved in handles) {
            val idx = resolved.config.index
            val existing = views[idx]
            val view = existing ?: HandleIndicatorView(windowContext)
            view.bind(resolved.config, density, hideCompletely, fallbackListener)
            val lp = createWindowLayoutParams(resolved)
            if (existing == null) {
                runCatching {
                    windowManager.addView(view, lp)
                    views[idx] = view
                }.onFailure {
                    bridge.logError(TAG, "Failed to add handle window idx=$idx on display=$displayId", it)
                }
            } else {
                runCatching {
                    windowManager.updateViewLayout(view, lp)
                }.onFailure {
                    bridge.logError(TAG, "Failed to update handle window idx=$idx on display=$displayId", it)
                }
            }
        }
    }

    private fun createWindowLayoutParams(resolved: ResolvedHandle): WindowManager.LayoutParams {
        val rect = resolved.rect
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_SPLIT_TOUCH or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        if (inputMonitorAttached) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

        val lp = WindowManager.LayoutParams(
            rect.width.coerceAtLeast(1),
            rect.height.coerceAtLeast(1),
            rect.left,
            rect.top,
            TYPE_NAVIGATION_BAR_PANEL,
            flags,
            PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.windowAnimations = 0
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.setFitInsetsTypes(0)
        lp.title = "OhoHandle_${displayId}_${resolved.config.index}"
        applyTrustedOverlay(lp)
        return lp
    }

    private fun ensureInputMonitor() {
        if (inputMonitorAttached && inputMonitor != null && inputEventReceiver != null) return
        val monitor = obtainInputMonitor()
        if (monitor == null) {
            inputMonitorAttached = false
            return
        }
        val receiver = runCatching {
            object : InputEventReceiver(monitor.inputChannel, Looper.getMainLooper()) {
                override fun onInputEvent(event: InputEvent) {
                    var handled = false
                    try {
                        if (!isDisabledFn() && event is MotionEvent) {
                            SystemUiBootstrap.runGuarded(bridge, "onInputEvent:disp$displayId") {
                                handled = handleMotionEvent(event, useRawCoords = false)
                            }
                        }
                    } finally {
                        finishInputEvent(event, handled)
                    }
                }
            }
        }.getOrElse {
            bridge.logError(TAG, "Failed to create InputEventReceiver on display=$displayId", it)
            runCatching { monitor.dispose() }
            inputMonitorAttached = false
            return
        }
        inputMonitor = monitor
        inputEventReceiver = receiver
        inputMonitorAttached = true
        bridge.logInfo(TAG, "Attached SPY InputMonitor oho-edge-$displayId")
    }

    private fun obtainInputMonitor(): InputMonitor? {
        val monitorName = "oho-edge-$displayId"
        val viaGlobal = runCatching {
            InputManagerGlobal.getInstance().monitorGestureInput(monitorName, displayId)
        }.getOrNull()
        if (viaGlobal != null) return viaGlobal

        val im = appContext.getSystemService(InputManager::class.java) ?: return null
        return runCatching {
            monitorGestureMethod?.invoke(im, monitorName, displayId) as? InputMonitor
        }.onFailure {
            bridge.logError(TAG, "monitorGestureInput failed on display=$displayId", it)
        }.getOrNull()
    }

    private fun disposeInputMonitor() {
        inputMonitorAttached = false
        runCatching { inputEventReceiver?.dispose() }
        inputEventReceiver = null
        runCatching { inputMonitor?.dispose() }
        inputMonitor = null
    }

    private fun handleMotionEvent(event: MotionEvent, useRawCoords: Boolean): Boolean {
        // Ignore ColorOS re-injected edge tap events forwarded by OplusInputInjector so taps under handles never double-trigger.
        if ((event.edgeFlags and SideBackSuppressor.COLOROS_INJECTED_EDGE_FLAG) != 0) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN && (event.eventTime - event.downTime) == 1L) return false

        val x = if (useRawCoords) event.rawX else event.x
        val y = if (useRawCoords) event.rawY else event.y
        val params = currentParams ?: return false

        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mainHandler.removeCallbacks(timeoutRunnable)
                mainHandler.removeCallbacks(holdRunnable)
                clearActiveGestureVisual()

                val hit = HandleHitTester.findHandleAt(resolvedHandles, x.toInt(), y.toInt())
                    ?: return false
                lateinit var recognizerRef: GestureRecognizer
                recognizerRef = GestureRecognizer(
                    side = hit.config.side,
                    callbacks = createCallbacks(hit.config.index) { recognizerRef },
                )
                val started = recognizerRef.onDown(
                    x = x,
                    y = y,
                    timeMs = event.eventTime,
                    pointerId = event.getPointerId(event.actionIndex),
                    handle = hit.config,
                    behaviorConfig = currentConfig.gesture,
                    screenWidth = params.screenWidth,
                    screenHeight = params.screenHeight,
                    touchSlop = params.touchSlopPx,
                    density = params.density,
                )
                if (!started) return false
                activeRecognizer = recognizerRef
                activeHandleIndex = hit.config.index
                pilferedCurrentGesture = false
                mainHandler.postDelayed(timeoutRunnable, GestureRecognizer.GESTURE_TIMEOUT_MS)
                true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val recognizer = activeRecognizer ?: return false
                recognizer.onCancel()
                finishTracking(triggered = false)
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val recognizer = activeRecognizer ?: return false
                if (!recognizer.isActive) return false
                mainHandler.removeCallbacks(timeoutRunnable)
                mainHandler.postDelayed(timeoutRunnable, GestureRecognizer.GESTURE_TIMEOUT_MS)
                when (recognizer.onMove(x, y, event.eventTime)) {
                    HoldTimerAction.SCHEDULE_OR_RESET -> {
                        mainHandler.removeCallbacks(holdRunnable)
                        mainHandler.postDelayed(holdRunnable, recognizer.pendingHoldDelayMs)
                    }
                    HoldTimerAction.KEEP -> Unit
                    HoldTimerAction.CANCEL -> mainHandler.removeCallbacks(holdRunnable)
                    HoldTimerAction.NONE -> Unit
                }
                true
            }
            MotionEvent.ACTION_UP -> {
                val recognizer = activeRecognizer ?: return false
                mainHandler.removeCallbacks(timeoutRunnable)
                mainHandler.removeCallbacks(holdRunnable)
                val handled = recognizer.onUp(x, y, event.eventTime)
                finishTracking(triggered = handled)
                handled
            }
            MotionEvent.ACTION_CANCEL -> {
                val recognizer = activeRecognizer ?: return false
                mainHandler.removeCallbacks(timeoutRunnable)
                mainHandler.removeCallbacks(holdRunnable)
                recognizer.onCancel()
                finishTracking(triggered = false)
                false
            }
            else -> activeRecognizer?.isActive == true
        }
    }

    private fun createCallbacks(
        handleIdx: Int,
        recognizerProvider: () -> GestureRecognizer,
    ): GestureCallbacks = object : GestureCallbacks {
        override fun onAnimationStart(side: HandleSide, downPoint: GesturePoint, zone: ZoneClassification) {
            views[handleIdx]?.setGestureActive(true)
            val rec = recognizerProvider()
            animationOverlay.onGestureStart(
                side = side,
                downX = downPoint.x,
                downY = downPoint.y,
                config = currentConfig.animation,
                shortAxisUnitPx = rec.shortAxisUnit,
                shortThresholdPx = rec.shortThreshold,
                longThresholdPx = rec.longThreshold,
                zone = zone,
            )
            if (!pilferedCurrentGesture) {
                pilferedCurrentGesture = true
                sideBackSuppressor.markGesturePilfered(displayId)
                runCatching { inputMonitor?.pilferPointers() }
            }
        }

        override fun onAnimationUpdate(x: Float, y: Float, zone: ZoneClassification) {
            val rec = recognizerProvider()
            animationOverlay.onGestureMove(
                x = x,
                y = y,
                inwardDx = rec.currentInwardDx,
                distance = rec.currentDistance,
                zone = zone,
            )
        }

        override fun onAnimationCancel() {
            views[handleIdx]?.setGestureActive(false)
            animationOverlay.onGestureEnd(triggered = false)
        }

        override fun onQuickVibrate() {
            actionExecutor.vibrate(currentConfig.gesture, isQuick = true)
        }

        override fun onActionTriggered(
            handleIndex: Int,
            side: HandleSide,
            direction: GestureDirection,
            binding: ActionBinding,
            downPoint: GesturePoint,
            endPoint: GesturePoint,
        ) {
            views[handleIdx]?.setGestureActive(false)
            animationOverlay.onGestureEnd(triggered = true)
            actionExecutor.vibrate(currentConfig.gesture, isQuick = false)
            actionExecutor.dispatch(binding, displayId)
            onGestureRecorded("disp$displayId h$handleIndex $side ${direction.name} -> ${binding.action.id}")
        }
    }

    private fun finishTracking(triggered: Boolean) {
        mainHandler.removeCallbacks(timeoutRunnable)
        mainHandler.removeCallbacks(holdRunnable)
        clearActiveGestureVisual()
        animationOverlay.onGestureEnd(triggered = triggered)
        activeRecognizer = null
        pilferedCurrentGesture = false
    }

    private fun clearActiveGestureVisual() {
        if (activeHandleIndex >= 0) {
            views[activeHandleIndex]?.setGestureActive(false)
            activeHandleIndex = -1
        }
    }

    private fun applyTrustedOverlay(lp: WindowManager.LayoutParams) {
        runCatching { setTrustedOverlayMethod?.invoke(lp) }
        runCatching {
            val field = privateFlagsField ?: return@runCatching
            val current = field.getInt(lp)
            field.setInt(lp, current or PRIVATE_FLAG_TRUSTED_OVERLAY or PRIVATE_FLAG_NO_MOVE_ANIMATION)
        }
    }

    companion object {
        private const val TAG = "OhoDisplaySession"
        const val TYPE_NAVIGATION_BAR_PANEL = 2024
        private const val PRIVATE_FLAG_NO_MOVE_ANIMATION = 0x00000040
        private const val PRIVATE_FLAG_TRUSTED_OVERLAY = 0x20000000

        private val setTrustedOverlayMethod: Method? by lazy {
            runCatching {
                WindowManager.LayoutParams::class.java.getMethod("setTrustedOverlay")
            }.getOrNull()
        }

        private val privateFlagsField: Field? by lazy {
            runCatching {
                WindowManager.LayoutParams::class.java.getField("privateFlags")
            }.getOrNull()
        }

        private val monitorGestureMethod: Method? by lazy {
            runCatching {
                InputManager::class.java.getMethod(
                    "monitorGestureInput",
                    String::class.java,
                    Int::class.javaPrimitiveType,
                )
            }.getOrNull()
        }
    }
}
