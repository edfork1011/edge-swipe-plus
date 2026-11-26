package me.edfork.ohoplus.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Custom OneUI 8 thick-track blue capsule slider with a white blue-ringed circular thumb
 * and optional min/max range labels (`小` / `大`, `低` / `高`).
 */
class OneUiSliderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    private val palette = OneUiPalette(context)
    private val density = context.resources.displayMetrics.density

    private val titleTv: TextView
    private val valueTv: TextView
    private val rangeRow: LinearLayout
    private val minLabelTv: TextView
    private val maxLabelTv: TextView
    private val trackView: SliderTrackView

    private var minVal = 0
    private var maxVal = 100
    private var currentVal = 0
    private var formatter: (Int) -> String = { it.toString() }
    private var onValueChanged: ((Int) -> Unit)? = null

    init {
        orientation = VERTICAL
        setPadding(dp(20), dp(14), dp(20), dp(10))

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        titleTv = TextView(context).apply {
            textSize = 15.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(palette.textPrimary)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        valueTv = TextView(context).apply {
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(palette.accent)
        }
        header.addView(titleTv)
        header.addView(valueTv)
        addView(header)

        rangeRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        minLabelTv = TextView(context).apply {
            textSize = 12f
            setTextColor(palette.textSecondary)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        maxLabelTv = TextView(context).apply {
            textSize = 12f
            setTextColor(palette.textSecondary)
        }
        rangeRow.addView(minLabelTv)
        rangeRow.addView(maxLabelTv)
        addView(rangeRow)

        trackView = SliderTrackView(context)
        addView(
            trackView,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(36)).apply {
                topMargin = dp(2)
            },
        )
    }

    fun configure(
        title: String,
        min: Int,
        max: Int,
        initialValue: Int,
        minLabel: String = "",
        maxLabel: String = "",
        formatter: (Int) -> String = { it.toString() },
        onValueChanged: (Int) -> Unit,
    ) {
        this.minVal = min
        this.maxVal = max.coerceAtLeast(min + 1)
        this.currentVal = initialValue.coerceIn(this.minVal, this.maxVal)
        this.formatter = formatter
        this.onValueChanged = onValueChanged

        titleTv.text = title
        valueTv.text = formatter(currentVal)
        if (minLabel.isEmpty() && maxLabel.isEmpty()) {
            rangeRow.visibility = GONE
        } else {
            rangeRow.visibility = VISIBLE
            minLabelTv.text = minLabel
            maxLabelTv.text = maxLabel
        }
        trackView.invalidate()
    }

    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private inner class SliderTrackView(context: Context) : View(context) {
        private val trackHeightPx = 11f * density
        private val thumbRadiusPx = 10.5f * density
        private val thumbStrokePx = 2.6f * density
        private val horizPadPx = thumbRadiusPx + 3f * density

        private val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.sliderTrackInactive
            style = Paint.Style.FILL
        }
        private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            style = Paint.Style.FILL
        }
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x26000000
            style = Paint.Style.FILL
        }
        private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val thumbStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            style = Paint.Style.STROKE
            strokeWidth = thumbStrokePx
        }
        private val trackRect = RectF()
        private val activeRect = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= horizPadPx * 2f) return

            val cy = h / 2f
            val startX = horizPadPx
            val endX = w - horizPadPx
            val span = (endX - startX).coerceAtLeast(1f)
            val corner = trackHeightPx / 2f

            trackRect.set(startX - corner, cy - corner, endX + corner, cy + corner)
            canvas.drawRoundRect(trackRect, corner, corner, inactivePaint)

            val fraction = ((currentVal - minVal).toFloat() / (maxVal - minVal).toFloat()).coerceIn(0f, 1f)
            val thumbX = startX + span * fraction

            activeRect.set(startX - corner, cy - corner, (thumbX + corner * 0.4f).coerceAtLeast(startX), cy + corner)
            canvas.drawRoundRect(activeRect, corner, corner, activePaint)

            canvas.drawCircle(thumbX, cy + 1f * density, thumbRadiusPx + 1.5f * density, shadowPaint)
            canvas.drawCircle(thumbX, cy, thumbRadiusPx, thumbFillPaint)
            canvas.drawCircle(thumbX, cy, thumbRadiusPx - thumbStrokePx * 0.45f, thumbStrokePaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    updateFromTouchX(event.x)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    updateFromTouchX(event.x)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        private fun updateFromTouchX(x: Float) {
            val w = width.toFloat()
            val startX = horizPadPx
            val endX = (w - horizPadPx).coerceAtLeast(startX + 1f)
            val frac = ((x - startX) / (endX - startX)).coerceIn(0f, 1f)
            val next = (minVal + (frac * (maxVal - minVal)).roundToInt()).coerceIn(minVal, maxVal)
            if (next != currentVal) {
                currentVal = next
                valueTv.text = formatter(next)
                invalidate()
                onValueChanged?.invoke(next)
            }
        }
    }
}
