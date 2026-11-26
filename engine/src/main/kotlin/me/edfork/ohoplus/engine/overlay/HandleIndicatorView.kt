package me.edfork.ohoplus.engine.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import me.edfork.ohoplus.core.gesture.HandleLayoutCalculator
import me.edfork.ohoplus.core.model.HandleConfig
import me.edfork.ohoplus.core.model.HandleSide
import kotlin.math.max
import kotlin.math.min

class HandleIndicatorView(
    context: Context,
) : View(context) {

    private var handleConfig: HandleConfig? = null
    private var density: Float = context.resources.displayMetrics.density
    private var isGestureActive: Boolean = false
    private var hideVisual: Boolean = false
    private var fallbackTouchListener: ((MotionEvent) -> Boolean)? = null

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val barRect = RectF()
    private val barPath = Path()

    fun bind(
        config: HandleConfig,
        viewDensity: Float,
        hideVisual: Boolean = false,
        onFallbackTouch: ((MotionEvent) -> Boolean)?,
    ) {
        val changed = handleConfig != config || density != viewDensity || this.hideVisual != hideVisual
        handleConfig = config
        density = viewDensity
        this.hideVisual = hideVisual
        fallbackTouchListener = onFallbackTouch
        if (changed) {
            invalidate()
        }
    }

    fun setGestureActive(active: Boolean) {
        if (hideVisual) {
            isGestureActive = false
            return
        }
        if (isGestureActive != active) {
            isGestureActive = active
            invalidate()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val listener = fallbackTouchListener ?: return false
        return listener.invoke(event)
    }

    override fun onDraw(canvas: Canvas) {
        if (hideVisual) return
        val cfg = handleConfig ?: return
        if (width <= 0 || height <= 0) return

        val baseColor = cfg.colorArgb
        val baseAlpha = Color.alpha(baseColor)
        val drawColor = if (isGestureActive) {
            val boostedAlpha = min(255, max(baseAlpha + 90, 180))
            Color.argb(boostedAlpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
        } else {
            baseColor
        }
        barPaint.color = drawColor

        val barWidthDp = if (isGestureActive) {
            HandleLayoutCalculator.VISIBLE_BAR_WIDTH_DP + 2.0f
        } else {
            HandleLayoutCalculator.VISIBLE_BAR_WIDTH_DP
        }
        val barWidth = (barWidthDp * density).coerceIn(2f, width.toFloat())
        val radius = barWidth / 2f

        val top = 0f
        val bottom = height.toFloat()
        if (cfg.side == HandleSide.LEFT) {
            barRect.set(0f, top, barWidth, bottom)
        } else {
            barRect.set(width - barWidth, top, width.toFloat(), bottom)
        }

        val radii = if (cfg.side == HandleSide.LEFT) {
            floatArrayOf(0f, 0f, radius, radius, radius, radius, 0f, 0f)
        } else {
            floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
        }

        barPath.reset()
        barPath.addRoundRect(barRect, radii, Path.Direction.CW)
        canvas.drawPath(barPath, barPaint)

        if (isGestureActive) {
            borderPaint.strokeWidth = max(1f, density)
            borderPaint.color = 0xAAFFFFFF.toInt()
            canvas.drawPath(barPath, borderPaint)
        }
    }
}
