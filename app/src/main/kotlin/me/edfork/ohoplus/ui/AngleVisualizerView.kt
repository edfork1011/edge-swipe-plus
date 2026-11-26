package me.edfork.ohoplus.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import me.edfork.ohoplus.core.model.AngleConfig
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Interactive preview rendering the 5 angular gesture zones anchored along the screen edge
 * (scroll-up ignore, diagonal up, horizontal, diagonal down, scroll-down ignore).
 */
class AngleVisualizerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var angleConfig: AngleConfig = AngleConfig()
    private val density = context.resources.displayMetrics.density
    private val arcBounds = RectF()

    private val ignorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x22808080
        style = Paint.Style.FILL
    }
    private val diagUpPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x4A1E88E5
        style = Paint.Style.FILL
    }
    private val horizPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x4A2E7D32
        style = Paint.Style.FILL
    }
    private val diagDownPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x4AFB8C00
        style = Paint.Style.FILL
    }
    private val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAA607D8B.toInt()
        strokeWidth = 1.5f * density
        style = Paint.Style.STROKE
    }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1E88E5.toInt()
        strokeWidth = 3f * density
        style = Paint.Style.STROKE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF455A64.toInt()
        textSize = 11f * density
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x10808080
        style = Paint.Style.FILL
    }

    fun setAngles(config: AngleConfig) {
        angleConfig = config
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = (180f * density).toInt()
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, resolveSize(desiredH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padX = 16f * density
        val padY = 12f * density
        val cx = padX
        val cy = h / 2f
        val radius = min(w - padX * 2f, (h - padY * 2f) * 0.5f).coerceAtLeast(32f * density)
        arcBounds.set(cx - radius, cy - radius, cx + radius, cy + radius)

        canvas.drawRoundRect(0f, 0f, w, h, 14f * density, 14f * density, bgPaint)

        // Screen coordinates: Canvas 0 deg = right, -90 deg = top (positive slope -> negative sweep/angle!)
        val scrollUpDeg = slopeToDegrees(angleConfig.shortScrollUpSlope).coerceIn(45f, 88f)
        val diagUpDeg = slopeToDegrees(angleConfig.shortDiagUpSlope).coerceIn(5f, scrollUpDeg - 4f)
        val diagDownDeg = slopeToDegrees(-angleConfig.shortDiagDownSlope).coerceIn(5f, 75f)
        val scrollDownDeg = slopeToDegrees(-angleConfig.shortScrollDownSlope).coerceIn(diagDownDeg + 4f, 88f)

        // 1. Top ignore (-90 to -scrollUpDeg)
        canvas.drawArc(arcBounds, -90f, 90f - scrollUpDeg, true, ignorePaint)
        // 2. Diagonal Up (-scrollUpDeg to -diagUpDeg)
        canvas.drawArc(arcBounds, -scrollUpDeg, scrollUpDeg - diagUpDeg, true, diagUpPaint)
        // 3. Horizontal (-diagUpDeg to +diagDownDeg)
        canvas.drawArc(arcBounds, -diagUpDeg, diagUpDeg + diagDownDeg, true, horizPaint)
        // 4. Diagonal Down (+diagDownDeg to +scrollDownDeg)
        canvas.drawArc(arcBounds, diagDownDeg, scrollDownDeg - diagDownDeg, true, diagDownPaint)
        // 5. Bottom ignore (+scrollDownDeg to +90)
        canvas.drawArc(arcBounds, scrollDownDeg, 90f - scrollDownDeg, true, ignorePaint)

        // Draw boundary rays
        val boundaryAngles = floatArrayOf(-scrollUpDeg, -diagUpDeg, 0f, diagDownDeg, scrollDownDeg)
        for (deg in boundaryAngles) {
            val rad = Math.toRadians(deg.toDouble())
            val ex = cx + (radius * cos(rad)).toFloat()
            val ey = cy + (radius * sin(rad)).toFloat()
            canvas.drawLine(cx, cy, ex, ey, rayPaint)
        }

        // Draw edge bar indicator
        canvas.drawLine(cx, cy - radius * 0.85f, cx, cy + radius * 0.85f, edgePaint)

        // Draw sector labels to the right of the semicircle
        val labelX = (cx + radius + (w - cx - radius) * 0.5f).coerceAtMost(w - 54f * density)
        textPaint.color = 0xFF1565C0.toInt()
        canvas.drawText("斜上 ${diagUpDeg.toInt()}°–${scrollUpDeg.toInt()}°", labelX, cy - radius * 0.55f, textPaint)
        textPaint.color = 0xFF2E7D32.toInt()
        canvas.drawText("水平 (-${diagDownDeg.toInt()}°..+${diagUpDeg.toInt()}°)", labelX, cy + 4f * density, textPaint)
        textPaint.color = 0xFFE65100.toInt()
        canvas.drawText("斜下 ${diagDownDeg.toInt()}°–${scrollDownDeg.toInt()}°", labelX, cy + radius * 0.60f, textPaint)

        textPaint.color = Color.GRAY
        canvas.drawText("纵向忽略 >${scrollUpDeg.toInt()}° / >${scrollDownDeg.toInt()}°", labelX, padY + 12f * density, textPaint)
    }

    private fun slopeToDegrees(slope: Double): Float =
        Math.toDegrees(atan(slope.coerceAtLeast(0.0))).toFloat()
}
