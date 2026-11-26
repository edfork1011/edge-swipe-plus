package me.edfork.ohoplus.core.gesture

import me.edfork.ohoplus.core.model.ActionBinding
import me.edfork.ohoplus.core.model.ActionId
import me.edfork.ohoplus.core.model.GestureBehaviorConfig
import me.edfork.ohoplus.core.model.GestureDirection
import me.edfork.ohoplus.core.model.HandleConfig
import me.edfork.ohoplus.core.model.HandleSide
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class ZoneClassification {
    NONE,
    SHORT_HORIZONTAL,
    SHORT_DIAG_UP,
    SHORT_DIAG_DOWN,
    LONG_HORIZONTAL,
    LONG_DIAG_UP,
    LONG_DIAG_DOWN,
    SCROLL_CANCEL_UP,
    SCROLL_CANCEL_DOWN,
}

enum class HoldTimerAction {
    NONE,
    SCHEDULE_OR_RESET,
    KEEP,
    CANCEL,
}

data class GesturePoint(
    val x: Float,
    val y: Float,
)

interface GestureCallbacks {
    fun onAnimationStart(side: HandleSide, downPoint: GesturePoint, zone: ZoneClassification)
    fun onAnimationUpdate(x: Float, y: Float, zone: ZoneClassification)
    fun onAnimationCancel()
    fun onQuickVibrate()
    fun onActionTriggered(
        handleIndex: Int,
        side: HandleSide,
        direction: GestureDirection,
        binding: ActionBinding,
        downPoint: GesturePoint,
        endPoint: GesturePoint,
    )
}

/**
 * Pure 2-mode gesture recognizer:
 * 1. Swipe (no hover pause): regardless of distance >= [shortThreshold], releasing executes SHORT_*.
 * 2. Hover (when handle.longSwipeEnabled): pausing at ANY distance >= [shortThreshold] for holdDurationMs
 *    either triggers LONG_* immediately (quickLongAction=true) or arms LONG_* for release (quickLongAction=false).
 */
class GestureRecognizer(
    private val side: HandleSide,
    private val callbacks: GestureCallbacks,
) {
    companion object {
        const val GESTURE_TIMEOUT_MS = 5000L
    }

    private var activeHandle: HandleConfig? = null
    private var behavior: GestureBehaviorConfig = GestureBehaviorConfig()
    private var shortAxisUnitPx: Int = 108
    private var shortThresholdPx: Int = 105
    private var touchSlopPx: Int = 24
    private var hoverStillSlopPx: Float = 30f
    private var holdDurationMs: Long = 200L

    private var downX: Float = 0f
    private var downY: Float = 0f
    private var downTimeMs: Long = 0L
    private var lastX: Float = 0f
    private var lastY: Float = 0f

    private var dxInward: Float = 0f
    private var dyUpward: Float = 0f
    private var distance: Float = 0f
    private var maxDistance: Float = 0f
    private var maxInwardX: Float = 0f

    private var currentZone: ZoneClassification = ZoneClassification.NONE
    private var animationVisible: Boolean = false
    private var quickVibrated: Boolean = false
    private var committedGesture: Boolean = false
    private var triggered: Boolean = false
    private var cancelled: Boolean = false
    private var isTracking: Boolean = false

    private var hoverActive: Boolean = false
    private var hoverArmed: Boolean = false
    private var hoverAnchorX: Float = 0f
    private var hoverAnchorY: Float = 0f
    private var hoverSector: GestureDirection? = null

    val isActive: Boolean get() = isTracking && !cancelled && !triggered
    val pendingHoldDelayMs: Long get() = holdDurationMs
    val shortAxisUnit: Int get() = shortAxisUnitPx
    val shortThreshold: Int get() = shortThresholdPx
    val longThreshold: Int get() = shortThresholdPx * 2
    val currentDistance: Float get() = distance
    val currentInwardDx: Float get() = dxInward
    val currentUpwardDy: Float get() = dyUpward

    fun computeShortThresholdPx(refWidthPx: Int, shortDistancePercent: Int): Int {
        val ratio = 0.06f + 0.19f * (shortDistancePercent.coerceIn(0, 100) / 100f)
        return max(1, (refWidthPx * ratio).toInt())
    }

    fun onDown(
        x: Float,
        y: Float,
        timeMs: Long,
        pointerId: Int,
        handle: HandleConfig,
        behaviorConfig: GestureBehaviorConfig,
        screenWidth: Int,
        screenHeight: Int,
        touchSlop: Int,
        density: Float = 3.0f,
    ): Boolean {
        if (pointerId > 0) return false

        val shortScreen = min(screenWidth, screenHeight).coerceAtLeast(100)
        val safeDensity = density.coerceAtLeast(1f)
        // Cap reference width at 360dp so unfolded foldable inner screens keep thumb-friendly distances.
        val refWidthPx = min(shortScreen, (360f * safeDensity).toInt().coerceAtLeast(100))

        this.activeHandle = handle
        this.behavior = behaviorConfig
        this.shortAxisUnitPx = max(1, refWidthPx / 10)
        this.shortThresholdPx = computeShortThresholdPx(refWidthPx, behaviorConfig.shortDistancePercent)
        this.touchSlopPx = touchSlop.coerceAtLeast(4)
        this.hoverStillSlopPx = max(this.touchSlopPx.toFloat(), 10f * safeDensity)
        this.holdDurationMs = behaviorConfig.longHoldStep.coerceAtLeast(1) * 50L

        this.downX = x
        this.downY = y
        this.lastX = x
        this.lastY = y
        this.downTimeMs = timeMs

        this.dxInward = 0f
        this.dyUpward = 0f
        this.distance = 0f
        this.maxDistance = 0f
        this.maxInwardX = 0f

        this.currentZone = ZoneClassification.NONE
        this.animationVisible = false
        this.quickVibrated = false
        this.committedGesture = false
        this.triggered = false
        this.cancelled = false
        this.isTracking = true

        this.hoverActive = false
        this.hoverArmed = false
        this.hoverAnchorX = x
        this.hoverAnchorY = y
        this.hoverSector = null
        return true
    }

    fun onMove(x: Float, y: Float, @Suppress("UNUSED_PARAMETER") timeMs: Long): HoldTimerAction {
        if (!isTracking || cancelled || triggered) return HoldTimerAction.NONE

        updateKinematics(x, y)

        if (dxInward < -touchSlopPx) {
            cancelInternal()
            return HoldTimerAction.CANCEL
        }

        if (maxDistance > shortThresholdPx && isPullBackCancelled()) {
            cancelInternal()
            return HoldTimerAction.CANCEL
        }

        currentZone = classifyZone()

        if (currentZone == ZoneClassification.SCROLL_CANCEL_UP ||
            currentZone == ZoneClassification.SCROLL_CANCEL_DOWN
        ) {
            resetHoverState()
            if (animationVisible) {
                callbacks.onAnimationCancel()
                animationVisible = false
            }
            if (distance > shortAxisUnitPx * 2f) {
                cancelled = true
            }
            return HoldTimerAction.CANCEL
        }

        if (distance >= shortThresholdPx) {
            committedGesture = true
        }

        if (behavior.quickVibration && !quickVibrated && distance >= shortThresholdPx) {
            quickVibrated = true
            callbacks.onQuickVibrate()
        }

        if (distance > touchSlopPx) {
            if (!animationVisible) {
                animationVisible = true
                callbacks.onAnimationStart(side, GesturePoint(downX, downY), currentZone)
            }
            callbacks.onAnimationUpdate(x, y, currentZone)
        }

        val handle = activeHandle ?: return HoldTimerAction.NONE
        if (distance < shortThresholdPx) {
            return if (hoverActive) {
                hoverActive = false
                hoverSector = null
                HoldTimerAction.CANCEL
            } else {
                HoldTimerAction.NONE
            }
        }

        val sector = toDirection(currentZone, allowLong = false) ?: return HoldTimerAction.NONE
        if (handle.longSwipeEnabled) {
            if (hoverArmed) {
                // Already armed for hover release; keep indicator updated without scheduling another timer.
                return HoldTimerAction.NONE
            }
            val movedPastAnchor = hypot((x - hoverAnchorX).toDouble(), (y - hoverAnchorY).toDouble()) > hoverStillSlopPx
            if (!hoverActive || movedPastAnchor || hoverSector != sector) {
                hoverActive = true
                hoverAnchorX = x
                hoverAnchorY = y
                hoverSector = sector
                return HoldTimerAction.SCHEDULE_OR_RESET
            }
            return HoldTimerAction.KEEP
        } else {
            val isQuick = behavior.quickAction || isContinuousQuickAction(currentZone)
            if (isQuick) {
                triggerForZone(allowLong = false, endX = x, endY = y)
                return HoldTimerAction.CANCEL
            }
            return HoldTimerAction.NONE
        }
    }

    fun onHoldTimerExpired(@Suppress("UNUSED_PARAMETER") timeMs: Long): Boolean {
        if (!isTracking || cancelled || triggered || !hoverActive) return false
        val handle = activeHandle ?: return false
        if (!handle.longSwipeEnabled || distance < shortThresholdPx) return false
        val sector = toDirection(currentZone, allowLong = false) ?: return false

        hoverActive = false
        hoverSector = null

        return if (behavior.quickLongAction || isContinuousQuickAction(currentZone)) {
            triggerForZone(allowLong = true, endX = lastX, endY = lastY)
        } else {
            hoverArmed = true
            callbacks.onQuickVibrate()
            currentZone = classifyZone()
            if (animationVisible) {
                callbacks.onAnimationUpdate(lastX, lastY, currentZone)
            }
            // Keep tracking until release; selected sector triggers LONG_* onUp().
            false
        }
    }

    fun onUp(x: Float, y: Float, @Suppress("UNUSED_PARAMETER") timeMs: Long): Boolean {
        if (!isTracking) return false
        isTracking = false
        val wasHoverArmed = hoverArmed
        resetHoverState()
        if (cancelled || triggered) return false

        updateKinematics(x, y)
        if (dxInward < -touchSlopPx || (maxDistance > shortThresholdPx && isPullBackCancelled())) {
            cancelInternal()
            return false
        }

        currentZone = classifyZone(forceLong = wasHoverArmed)
        if (currentZone == ZoneClassification.SCROLL_CANCEL_UP ||
            currentZone == ZoneClassification.SCROLL_CANCEL_DOWN ||
            distance < shortThresholdPx
        ) {
            cancelInternal()
            return false
        }

        val handle = activeHandle ?: return false
        val allowLong = wasHoverArmed && handle.longSwipeEnabled
        val didTrigger = triggerForZone(allowLong = allowLong, endX = x, endY = y)
        if (!didTrigger && animationVisible) {
            callbacks.onAnimationCancel()
            animationVisible = false
        }
        return didTrigger
    }

    fun onCancel() {
        isTracking = false
        resetHoverState()
        cancelInternal()
    }

    fun onTimeoutExpired() {
        isTracking = false
        resetHoverState()
        cancelInternal()
    }

    fun remainingHoldDelayMs(@Suppress("UNUSED_PARAMETER") currentTimeMs: Long): Long = holdDurationMs

    private fun updateKinematics(x: Float, y: Float) {
        lastX = x
        lastY = y
        dxInward = if (side == HandleSide.LEFT) x - downX else downX - x
        dyUpward = downY - y
        distance = hypot(dxInward.toDouble(), dyUpward.toDouble()).toFloat()
        if (distance > maxDistance) {
            maxDistance = distance
        }
        val absX = abs(dxInward)
        if (absX > maxInwardX) {
            maxInwardX = absX
        }
    }

    private fun isPullBackCancelled(): Boolean {
        val absX = abs(dxInward)
        if (distance < maxDistance / 2f) return true
        if (absX < maxInwardX - (shortAxisUnitPx * 2f)) return true
        return false
    }

    private fun classifyZone(forceLong: Boolean = false): ZoneClassification {
        val handle = activeHandle ?: return ZoneClassification.NONE
        val angles = behavior.angles
        val absX = abs(dxInward).toDouble()
        val absY = abs(dyUpward).toDouble()
        val effectiveX = max(absX, 1e-4)

        val useLong = forceLong || hoverArmed
        val hasShortUp = handle.shortDiagUp.action != ActionId.NONE
        val hasShortDown = handle.shortDiagDown.action != ActionId.NONE
        val hasLongUp = handle.longDiagUp.action != ActionId.NONE
        val hasLongDown = handle.longDiagDown.action != ActionId.NONE
        val hasLongHoriz = handle.longHorizontal.action != ActionId.NONE

        if (dyUpward > 0f) {
            val scrollUpLimit = if (useLong) angles.longScrollUpSlope else angles.shortScrollUpSlope
            if (!committedGesture && absY > scrollUpLimit * effectiveX) {
                return ZoneClassification.SCROLL_CANCEL_UP
            }
            val diagUpLimit = if (useLong) angles.longDiagUpSlope else angles.shortDiagUpSlope
            if (absY > diagUpLimit * effectiveX) {
                return if (useLong) {
                    when {
                        hasLongUp -> ZoneClassification.LONG_DIAG_UP
                        hasLongHoriz -> ZoneClassification.LONG_HORIZONTAL
                        hasShortUp -> ZoneClassification.SHORT_DIAG_UP
                        else -> ZoneClassification.SHORT_HORIZONTAL
                    }
                } else {
                    if (hasShortUp) ZoneClassification.SHORT_DIAG_UP else ZoneClassification.SHORT_HORIZONTAL
                }
            }
        } else if (dyUpward < 0f) {
            val scrollDownLimit = abs(if (useLong) angles.longScrollDownSlope else angles.shortScrollDownSlope)
            if (!committedGesture && absY > scrollDownLimit * effectiveX) {
                return ZoneClassification.SCROLL_CANCEL_DOWN
            }
            val diagDownLimit = abs(if (useLong) angles.longDiagDownSlope else angles.shortDiagDownSlope)
            if (absY > diagDownLimit * effectiveX) {
                return if (useLong) {
                    when {
                        hasLongDown -> ZoneClassification.LONG_DIAG_DOWN
                        hasLongHoriz -> ZoneClassification.LONG_HORIZONTAL
                        hasShortDown -> ZoneClassification.SHORT_DIAG_DOWN
                        else -> ZoneClassification.SHORT_HORIZONTAL
                    }
                } else {
                    if (hasShortDown) ZoneClassification.SHORT_DIAG_DOWN else ZoneClassification.SHORT_HORIZONTAL
                }
            }
        }

        return if (useLong && hasLongHoriz) {
            ZoneClassification.LONG_HORIZONTAL
        } else {
            ZoneClassification.SHORT_HORIZONTAL
        }
    }

    private fun isContinuousQuickAction(zone: ZoneClassification): Boolean {
        val handle = activeHandle ?: return false
        val dir = toDirection(zone, allowLong = handle.longSwipeEnabled) ?: return false
        val action = handle.bindingFor(dir).action
        return action == ActionId.SCREEN_MAGNIFIER
    }

    private fun toDirection(zone: ZoneClassification, allowLong: Boolean): GestureDirection? = when (zone) {
        ZoneClassification.SHORT_HORIZONTAL -> if (allowLong) GestureDirection.LONG_HORIZONTAL else GestureDirection.SHORT_HORIZONTAL
        ZoneClassification.SHORT_DIAG_UP -> if (allowLong) GestureDirection.LONG_DIAG_UP else GestureDirection.SHORT_DIAG_UP
        ZoneClassification.SHORT_DIAG_DOWN -> if (allowLong) GestureDirection.LONG_DIAG_DOWN else GestureDirection.SHORT_DIAG_DOWN
        ZoneClassification.LONG_HORIZONTAL -> if (allowLong) GestureDirection.LONG_HORIZONTAL else GestureDirection.SHORT_HORIZONTAL
        ZoneClassification.LONG_DIAG_UP -> if (allowLong) GestureDirection.LONG_DIAG_UP else GestureDirection.SHORT_DIAG_UP
        ZoneClassification.LONG_DIAG_DOWN -> if (allowLong) GestureDirection.LONG_DIAG_DOWN else GestureDirection.SHORT_DIAG_DOWN
        ZoneClassification.NONE,
        ZoneClassification.SCROLL_CANCEL_UP,
        ZoneClassification.SCROLL_CANCEL_DOWN,
        -> null
    }

    private fun triggerForZone(allowLong: Boolean, endX: Float, endY: Float): Boolean {
        val handle = activeHandle ?: return false
        val direction = toDirection(currentZone, allowLong) ?: return false
        var resolvedDirection = direction
        var binding = handle.bindingFor(direction)
        if (binding.action == ActionId.NONE) {
            if (allowLong) {
                resolvedDirection = GestureDirection.LONG_HORIZONTAL
                binding = handle.longHorizontal
            } else {
                resolvedDirection = GestureDirection.SHORT_HORIZONTAL
                binding = handle.shortHorizontal
            }
        }
        if (binding.action == ActionId.NONE) return false

        triggered = true
        resetHoverState()
        if (animationVisible) {
            callbacks.onAnimationCancel()
            animationVisible = false
        }
        callbacks.onActionTriggered(
            handleIndex = handle.index,
            side = side,
            direction = resolvedDirection,
            binding = binding,
            downPoint = GesturePoint(downX, downY),
            endPoint = GesturePoint(endX, endY),
        )
        return true
    }

    private fun resetHoverState() {
        hoverActive = false
        hoverArmed = false
        hoverSector = null
    }

    private fun cancelInternal() {
        resetHoverState()
        if (!cancelled) {
            cancelled = true
            if (animationVisible) {
                callbacks.onAnimationCancel()
                animationVisible = false
            }
        }
    }
}
