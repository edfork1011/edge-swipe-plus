package me.edfork.ohoplus.engine.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import me.edfork.ohoplus.core.gesture.ZoneClassification
import me.edfork.ohoplus.core.model.AnimationConfig
import me.edfork.ohoplus.core.model.AnimationStyle
import me.edfork.ohoplus.core.model.HandleSide
import me.edfork.ohoplus.engine.hook.HookBridge
import java.lang.reflect.Field
import java.lang.reflect.Method
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tanh

class GestureAnimationOverlay(
    private val displayId: Int,
    private val windowContext: Context,
    private val windowManager: WindowManager,
    private val bridge: HookBridge,
    private val onImeHeightObserved: (Int) -> Unit,
) {
    private val canvasView = AnimationCanvasView(windowContext).apply {
        visibility = View.GONE
        setOnApplyWindowInsetsListener { _, insets ->
            val imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
            onImeHeightObserved(imeBottom)
            insets
        }
    }

    private var attached = false
    private var attachedWidth = 0
    private var attachedHeight = 0
    private var density = windowContext.resources.displayMetrics.density.coerceAtLeast(1f)

    private var animConfig = AnimationConfig()
    private var activeSide = HandleSide.LEFT
    private var anchorDownY = 0f
    private var currentInwardDx = 0f
    private var currentDistance = 0f
    private var currentZone = ZoneClassification.NONE
    private var shortAxisUnitPx = 108
    private var shortThresholdPx = 114

    private var progressFraction = 0f
    private var retracting = false
    private var retractAnimator: ValueAnimator? = null

    private var targetAngleDeg = 0f
    private var displayedAngleDeg = 0f
    private var targetExtent = 0f
    private var displayedExtent = 0f
    private var targetPeakOffsetY = 0f
    private var displayedPeakOffsetY = 0f
    private var targetRootOffsetY = 0f
    private var displayedRootOffsetY = 0f
    private var targetArrowScale = 0.88f
    private var displayedArrowScale = 0.88f

    private var frameLoopRunning = false
    private var lastFrameMs = 0L

    private val frameTickRunnable = Runnable {
        if (!frameLoopRunning || canvasView.visibility != View.VISIBLE) {
            frameLoopRunning = false
            return@Runnable
        }
        val now = SystemClock.uptimeMillis()
        val dtMs = (now - lastFrameMs).coerceIn(1L, 48L).toFloat()
        lastFrameMs = now

        val stillAnimating = stepInterpolation(dtMs)
        canvasView.invalidate()

        if (stillAnimating || !retracting) {
            scheduleNextFrame()
        } else {
            frameLoopRunning = false
        }
    }

    fun updateBounds(width: Int, height: Int, viewDensity: Float) {
        density = viewDensity.coerceAtLeast(1f)
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        if (!attached) {
            val lp = createLayoutParams(safeW, safeH)
            runCatching {
                windowManager.addView(canvasView, lp)
                attached = true
                attachedWidth = safeW
                attachedHeight = safeH
            }.onFailure {
                bridge.logError(TAG, "Failed to attach animation overlay on disp$displayId", it)
            }
        } else if (safeW != attachedWidth || safeH != attachedHeight) {
            val lp = createLayoutParams(safeW, safeH)
            runCatching {
                windowManager.updateViewLayout(canvasView, lp)
                attachedWidth = safeW
                attachedHeight = safeH
            }.onFailure {
                bridge.logError(TAG, "Failed to resize animation overlay on disp$displayId", it)
            }
        }
    }

    fun onGestureStart(
        side: HandleSide,
        @Suppress("UNUSED_PARAMETER") downX: Float,
        downY: Float,
        config: AnimationConfig,
        shortAxisUnitPx: Int,
        shortThresholdPx: Int,
        @Suppress("UNUSED_PARAMETER") longThresholdPx: Int,
        zone: ZoneClassification,
    ) {
        if (!config.enabled || !attached) return
        retractAnimator?.cancel()
        retractAnimator = null
        retracting = false

        this.animConfig = config
        this.activeSide = side
        this.anchorDownY = downY
        this.currentInwardDx = 0f
        this.currentDistance = 0f
        this.currentZone = zone
        this.shortAxisUnitPx = max(1, shortAxisUnitPx)
        this.shortThresholdPx = max(1, shortThresholdPx)
        this.progressFraction = 0f

        this.targetAngleDeg = 0f
        this.displayedAngleDeg = 0f
        this.targetExtent = 0f
        this.displayedExtent = 0f
        this.targetPeakOffsetY = 0f
        this.displayedPeakOffsetY = 0f
        this.targetRootOffsetY = 0f
        this.displayedRootOffsetY = 0f
        this.targetArrowScale = 0.88f
        this.displayedArrowScale = 0.88f

        if (canvasView.visibility != View.VISIBLE) {
            canvasView.visibility = View.VISIBLE
        }
        startFrameLoopIfNeeded()
        canvasView.invalidate()
    }

    fun onGestureMove(
        @Suppress("UNUSED_PARAMETER") x: Float,
        y: Float,
        inwardDx: Float,
        distance: Float,
        zone: ZoneClassification,
    ) {
        if (!animConfig.enabled || !attached) return
        retracting = false
        currentInwardDx = max(0f, inwardDx)
        currentDistance = max(0f, distance)
        currentZone = zone
        progressFraction = (currentDistance / shortThresholdPx.toFloat()).coerceIn(0f, 1.35f)

        val rawDy = y - anchorDownY
        val rawAngleDeg = Math.toDegrees(
            atan2(rawDy.toDouble(), max(1f, currentInwardDx).toDouble()),
        ).toFloat().coerceIn(-70f, 70f)
        targetAngleDeg = if (activeSide == HandleSide.LEFT) rawAngleDeg else -rawAngleDeg

        val isLong = isLongZone(zone)
        val thresholdMet = currentDistance >= shortThresholdPx
        targetArrowScale = when {
            isLong -> 1.14f
            thresholdMet -> 1.05f
            else -> 0.88f
        }

        val halfH = (animConfig.curveRootHeightDp.coerceIn(60, 240) * 0.5f) * density
        val maxPeakLean = halfH * 0.34f
        val maxRootFollow = halfH * 0.28f
        targetPeakOffsetY = maxPeakLean * tanh((rawDy / (halfH * 1.25f)).toDouble()).toFloat()
        targetRootOffsetY = maxRootFollow * tanh((rawDy / (halfH * 2.20f)).toDouble()).toFloat()

        val maxDepthPx = animConfig.curveMaxDepthDp.coerceIn(16, 72) * density + (if (isLong) 5f * density else 0f)
        val tNorm = (currentDistance / shortThresholdPx.toFloat()).coerceIn(0f, 1f)
        val extra = tanh((max(0f, currentDistance - shortThresholdPx) / (shortThresholdPx * 1.5f)).toDouble()).toFloat() * 0.15f
        targetExtent = maxDepthPx * (0.20f + 0.80f * tNorm + extra)

        if (canvasView.visibility != View.VISIBLE) {
            canvasView.visibility = View.VISIBLE
        }
        startFrameLoopIfNeeded()
        canvasView.invalidate()
    }

    fun onGestureEnd(@Suppress("UNUSED_PARAMETER") triggered: Boolean) {
        if (retracting || !attached || canvasView.visibility != View.VISIBLE) return
        retractAnimator?.cancel()
        retracting = true
        val startProgress = progressFraction
        val startExtent = displayedExtent
        val startPeakOffset = displayedPeakOffsetY
        val startRootOffset = displayedRootOffsetY
        if (startProgress <= 0.01f && startExtent <= 1f) {
            progressFraction = 0f
            displayedExtent = 0f
            targetExtent = 0f
            retracting = false
            stopFrameLoop()
            canvasView.visibility = View.GONE
            return
        }
        val anim = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 150L
            interpolator = DecelerateInterpolator()
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                progressFraction = startProgress * f
                displayedExtent = startExtent * f
                targetExtent = displayedExtent
                displayedPeakOffsetY = startPeakOffset * f
                targetPeakOffsetY = displayedPeakOffsetY
                displayedRootOffsetY = startRootOffset * f
                targetRootOffsetY = displayedRootOffsetY
                canvasView.invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (retractAnimator === animation) {
                        retractAnimator = null
                        retracting = false
                        progressFraction = 0f
                        displayedExtent = 0f
                        stopFrameLoop()
                        canvasView.visibility = View.GONE
                    }
                }

                override fun onAnimationCancel(animation: Animator) {
                    if (retractAnimator === animation) {
                        retractAnimator = null
                        retracting = false
                    }
                }
            })
        }
        retractAnimator = anim
        anim.start()
    }

    fun dispose() {
        retractAnimator?.cancel()
        retractAnimator = null
        retracting = false
        stopFrameLoop()
        if (attached) {
            runCatching { windowManager.removeViewImmediate(canvasView) }
            attached = false
        }
    }

    private fun startFrameLoopIfNeeded() {
        if (!frameLoopRunning) {
            frameLoopRunning = true
            lastFrameMs = SystemClock.uptimeMillis()
            scheduleNextFrame()
        }
    }

    private fun stopFrameLoop() {
        frameLoopRunning = false
        canvasView.removeCallbacks(frameTickRunnable)
    }

    private fun scheduleNextFrame() {
        canvasView.removeCallbacks(frameTickRunnable)
        canvasView.postOnAnimation(frameTickRunnable)
    }

    private fun stepInterpolation(dtMs: Float): Boolean {
        val alphaAngle = 1f - exp((-dtMs / 18f).toDouble()).toFloat()
        val alphaExtent = 1f - exp((-dtMs / 24f).toDouble()).toFloat()
        val alphaPeakY = 1f - exp((-dtMs / 26f).toDouble()).toFloat()
        val alphaScale = 1f - exp((-dtMs / 32f).toDouble()).toFloat()
        val alphaRootY = 1f - exp((-dtMs / 65f).toDouble()).toFloat()

        displayedAngleDeg += (targetAngleDeg - displayedAngleDeg) * alphaAngle
        displayedArrowScale += (targetArrowScale - displayedArrowScale) * alphaScale
        if (!retracting) {
            displayedExtent += (targetExtent - displayedExtent) * alphaExtent
            displayedPeakOffsetY += (targetPeakOffsetY - displayedPeakOffsetY) * alphaPeakY
            displayedRootOffsetY += (targetRootOffsetY - displayedRootOffsetY) * alphaRootY
        }

        return abs(targetAngleDeg - displayedAngleDeg) > 0.25f ||
            abs(targetExtent - displayedExtent) > 0.5f ||
            abs(targetPeakOffsetY - displayedPeakOffsetY) > 0.5f ||
            abs(targetRootOffsetY - displayedRootOffsetY) > 0.5f ||
            abs(targetArrowScale - displayedArrowScale) > 0.005f
    }

    private fun iconScaleFactor(): Float =
        0.75f + 0.50f * (animConfig.iconScalePercent.coerceIn(0, 100) / 100f)

    private fun createLayoutParams(width: Int, height: Int): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        val lp = WindowManager.LayoutParams(
            width,
            height,
            0,
            0,
            DisplayHandleSession.TYPE_NAVIGATION_BAR_PANEL,
            flags,
            PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.windowAnimations = 0
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.setFitInsetsTypes(0)
        lp.title = "OhoAnim_$displayId"
        runCatching { setTrustedOverlayMethod?.invoke(lp) }
        runCatching {
            val field = privateFlagsField ?: return@runCatching
            field.setInt(lp, field.getInt(lp) or PRIVATE_FLAG_TRUSTED_OVERLAY or PRIVATE_FLAG_NO_MOVE_ANIMATION)
        }
        return lp
    }

    private fun isLongZone(zone: ZoneClassification): Boolean =
        zone == ZoneClassification.LONG_HORIZONTAL ||
            zone == ZoneClassification.LONG_DIAG_UP ||
            zone == ZoneClassification.LONG_DIAG_DOWN

    private inner class AnimationCanvasView(context: Context) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val path = Path()
        private val pillRect = RectF()

        override fun onDraw(canvas: Canvas) {
            if (width <= 0 || height <= 0 || (progressFraction <= 0f && displayedExtent <= 0.5f)) return
            when (animConfig.style) {
                AnimationStyle.ARROW_1 -> drawArrowStyle(canvas, baseDp = 25f, withBadge = false)
                AnimationStyle.ARROW_2 -> drawArrowStyle(canvas, baseDp = 45f, withBadge = true)
                AnimationStyle.ARROW_3 -> drawOneUiPillStyle(canvas)
                AnimationStyle.CURVE -> drawFluidCurveStyle(canvas)
            }
        }

        private fun drawArrowStyle(canvas: Canvas, baseDp: Float, withBadge: Boolean) {
            val scale = iconScaleFactor()
            val sizePx = baseDp * density * scale * displayedArrowScale
            val t = progressFraction.coerceIn(0f, 1f)
            val isLong = isLongZone(currentZone)
            val thresholdMet = currentDistance >= shortThresholdPx

            val maxTravel = (if (withBadge) 54f else 42f) * density
            val travel = maxTravel * t + (if (isLong) 10f * density else 0f)
            val cx = if (activeSide == HandleSide.LEFT) {
                travel.coerceAtMost(width * 0.4f)
            } else {
                (width - travel).coerceAtLeast(width * 0.6f)
            }
            val cy = (anchorDownY + displayedPeakOffsetY).coerceIn(sizePx, height - sizePx)

            val alphaFactor = if (thresholdMet) 1f else (0.35f + 0.65f * t)
            if (withBadge) {
                val radius = sizePx * 0.56f * (if (isLong) 1.12f else 1f)
                shadowPaint.color = scaleAlpha(0x33000000, alphaFactor)
                canvas.drawCircle(cx, cy + 2f * density, radius + 1.5f * density, shadowPaint)

                fillPaint.color = scaleAlpha(animConfig.arrowFillColor, alphaFactor)
                canvas.drawCircle(cx, cy, radius, fillPaint)
                if (thresholdMet) {
                    strokePaint.color = scaleAlpha(animConfig.arrowIconColor, if (isLong) 0.55f else 0.25f)
                    strokePaint.strokeWidth = 1.5f * density
                    canvas.drawCircle(cx, cy, radius, strokePaint)
                }
            }

            val iconColor = if (withBadge) animConfig.arrowIconColor else animConfig.arrowFillColor
            val arrowColor = if (thresholdMet) {
                scaleAlpha(iconColor, alphaFactor)
            } else {
                scaleAlpha(iconColor, alphaFactor * 0.8f)
            }
            drawChevronArrow(
                canvas = canvas,
                cx = cx,
                cy = cy,
                sizePx = sizePx * (if (withBadge) 0.36f else 0.44f),
                strokeWidthPx = (if (withBadge) 2.6f else 2.4f) * density,
                color = arrowColor,
                doubleChevron = isLong,
            )
        }

        private fun drawOneUiPillStyle(canvas: Canvas) {
            if (currentInwardDx < shortAxisUnitPx && progressFraction < 0.35f) return
            val scale = iconScaleFactor()
            val baseSize = 48f * density * scale
            val revealDenominator = max(1f, (shortThresholdPx - shortAxisUnitPx).toFloat())
            val reveal = ((currentInwardDx - shortAxisUnitPx) / revealDenominator)
                .coerceIn(0f, 1f) * min(1f, progressFraction / 0.5f + 0.4f)
            if (reveal <= 0.02f) return

            val isLong = isLongZone(currentZone)
            val thresholdMet = currentDistance >= shortThresholdPx
            val pillW = baseSize * (if (isLong) 1.32f else 1.08f) * (0.7f + 0.3f * reveal)
            val pillH = baseSize * 0.82f
            val corner = pillH / 2f

            val insetMargin = (14f + 22f * reveal + if (isLong) 10f else 0f) * density
            val cx = if (activeSide == HandleSide.LEFT) {
                (insetMargin + pillW / 2f).coerceAtMost(width * 0.45f)
            } else {
                (width - insetMargin - pillW / 2f).coerceAtLeast(width * 0.55f)
            }
            val cy = (anchorDownY + displayedPeakOffsetY).coerceIn(pillH, height - pillH)

            shadowPaint.color = scaleAlpha(0x38000000, reveal)
            pillRect.set(
                cx - pillW / 2f,
                cy - pillH / 2f + 2f * density,
                cx + pillW / 2f,
                cy + pillH / 2f + 2f * density,
            )
            canvas.drawRoundRect(pillRect, corner, corner, shadowPaint)

            pillRect.set(cx - pillW / 2f, cy - pillH / 2f, cx + pillW / 2f, cy + pillH / 2f)
            fillPaint.color = scaleAlpha(animConfig.arrowFillColor, reveal * if (thresholdMet) 1f else 0.85f)
            canvas.drawRoundRect(pillRect, corner, corner, fillPaint)

            if (isLong) {
                strokePaint.color = scaleAlpha(animConfig.arrowIconColor, reveal * 0.55f)
                strokePaint.strokeWidth = 1.6f * density
                canvas.drawRoundRect(pillRect, corner, corner, strokePaint)
            }

            drawChevronArrow(
                canvas = canvas,
                cx = cx,
                cy = cy,
                sizePx = pillH * 0.34f * displayedArrowScale,
                strokeWidthPx = 2.6f * density,
                color = scaleAlpha(animConfig.arrowIconColor, reveal),
                doubleChevron = isLong,
            )
        }

        private fun drawFluidCurveStyle(canvas: Canvas) {
            val t = progressFraction.coerceIn(0f, 1.25f)
            val isLong = isLongZone(currentZone)
            val thresholdMet = currentDistance >= shortThresholdPx

            val halfHeight = (animConfig.curveRootHeightDp.coerceIn(60, 240) * 0.5f) * density +
                (if (isLong) 4f * density else 0f)
            val maxDepthPx = animConfig.curveMaxDepthDp.coerceIn(16, 72) * density +
                (if (isLong) 5f * density else 0f)
            val peakExtent = displayedExtent.coerceAtLeast(0f)
            if (peakExtent <= 0.5f) return

            val rootCenterY = (anchorDownY + displayedRootOffsetY).coerceIn(halfHeight, height - halfHeight)
            val topY = rootCenterY - halfHeight
            val botY = rootCenterY + halfHeight
            val apexY = (rootCenterY + displayedPeakOffsetY).coerceIn(
                topY + halfHeight * 0.55f,
                botY - halfHeight * 0.55f,
            )
            val topSpan = apexY - topY
            val botSpan = botY - apexY
            val apexHandle = min(halfHeight * 0.38f, min(topSpan, botSpan) * 0.58f)

            val edgeX = if (activeSide == HandleSide.LEFT) 0f else width.toFloat()
            val dir = if (activeSide == HandleSide.LEFT) 1f else -1f
            val peakX = edgeX + dir * peakExtent

            path.reset()
            path.moveTo(edgeX, topY)
            path.cubicTo(
                edgeX,
                topY + topSpan * 0.48f,
                peakX,
                apexY - apexHandle,
                peakX,
                apexY,
            )
            path.cubicTo(
                peakX,
                apexY + apexHandle,
                edgeX,
                botY - botSpan * 0.48f,
                edgeX,
                botY,
            )
            path.close()

            val alphaFactor = min(1f, 0.55f + 0.45f * t) * if (thresholdMet) 1f else 0.85f
            fillPaint.color = scaleAlpha(animConfig.fluidFillColor, alphaFactor)
            canvas.drawPath(path, fillPaint)

            if (Color.alpha(animConfig.fluidStrokeColor) > 0) {
                strokePaint.color = scaleAlpha(animConfig.fluidStrokeColor, alphaFactor)
                strokePaint.strokeWidth = max(1f, 1f * density)
                canvas.drawPath(path, strokePaint)
            }

            val arrowCx = edgeX + dir * (peakExtent * 0.48f)
            val arrowAlpha = min(1f, 0.45f + 0.55f * t)
            val arrowSize = min(maxDepthPx * 0.24f, 9.5f * density) * displayedArrowScale
            val strokeW = max(1.8f * density, min(maxDepthPx * 0.075f, 3.0f * density))
            drawChevronArrow(
                canvas = canvas,
                cx = arrowCx,
                cy = apexY,
                sizePx = arrowSize,
                strokeWidthPx = strokeW,
                color = scaleAlpha(animConfig.fluidArrowColor, arrowAlpha),
                doubleChevron = isLong,
            )
        }

        private fun drawChevronArrow(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            sizePx: Float,
            strokeWidthPx: Float,
            color: Int,
            doubleChevron: Boolean,
        ) {
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(displayedAngleDeg)

            strokePaint.color = color
            strokePaint.strokeWidth = strokeWidthPx

            val offsets = if (doubleChevron) {
                floatArrayOf(-sizePx * 0.30f, sizePx * 0.30f)
            } else {
                floatArrayOf(0f)
            }
            val dir = if (activeSide == HandleSide.LEFT) 1f else -1f
            for (offset in offsets) {
                path.reset()
                path.moveTo(offset - dir * sizePx * 0.42f, -sizePx * 0.72f)
                path.lineTo(offset + dir * sizePx * 0.42f, 0f)
                path.lineTo(offset - dir * sizePx * 0.42f, sizePx * 0.72f)
                canvas.drawPath(path, strokePaint)
            }
            canvas.restore()
        }

        private fun scaleAlpha(argb: Int, factor: Float): Int {
            val a = (Color.alpha(argb) * factor.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
            return Color.argb(a, Color.red(argb), Color.green(argb), Color.blue(argb))
        }
    }

    companion object {
        private const val TAG = "OhoAnimOverlay"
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
    }
}
