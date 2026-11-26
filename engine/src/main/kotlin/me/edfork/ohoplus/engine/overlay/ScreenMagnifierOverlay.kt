package me.edfork.ohoplus.engine.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import me.edfork.ohoplus.engine.action.DisplayCaptureHelper
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ScreenMagnifierOverlay(
    private val appContext: Context,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private var rootView: View? = null
    private var windowManager: WindowManager? = null
    private var captureScheduler: ScheduledExecutorService? = null

    @Volatile
    private var frozen = false

    @Volatile
    private var dragging = false

    @Volatile
    private var zoomIndex = 1 // 1.5x, 2x, 3x, 4x

    @Volatile
    private var currentBitmap: Bitmap? = null

    fun toggle(displayId: Int) {
        if (rootView != null) {
            dismiss()
            return
        }
        show(displayId)
    }

    fun dismiss() {
        running.set(false)
        captureScheduler?.shutdownNow()
        captureScheduler = null
        val view = rootView ?: return
        val wm = windowManager
        rootView = null
        windowManager = null
        runCatching { wm?.removeViewImmediate(view) }
        currentBitmap?.recycle()
        currentBitmap = null
    }

    private fun show(displayId: Int) {
        val displayCtx = OverlayWindowHelper.displayContext(appContext, displayId)
        val wm = displayCtx.getSystemService(WindowManager::class.java) ?: return
        val dm = displayCtx.resources.displayMetrics
        fun dp(v: Int): Int = OverlayWindowHelper.dp(displayCtx, v)

        frozen = false
        dragging = false

        val cardW = dp(220)
        val lensH = dp(180)
        val card = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
            background = OverlayWindowHelper.createCardDrawable(
                bgColor = 0xF0181A20.toInt(),
                radiusPx = dp(16).toFloat(),
                strokeColor = 0x66FFFFFF,
                strokePx = 2,
            )
        }
        val lp = OverlayWindowHelper.createFloatingLayoutParams(
            width = cardW,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            gravity = Gravity.TOP or Gravity.START,
            x = (dm.widthPixels - cardW) / 2,
            y = (dm.heightPixels * 0.28f).toInt(),
            touchable = true,
            title = "OHO+ Screen Magnifier",
        )

        val header = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dragTitle = TextView(displayCtx).apply {
            text = "≡ 放大镜"
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        var downRawX = 0f
        var downRawY = 0f
        var origX = 0
        var origY = 0
        dragTitle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    origX = lp.x
                    origY = lp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (origX + (ev.rawX - downRawX).toInt()).coerceIn(0, dm.widthPixels - cardW)
                    lp.y = (origY + (ev.rawY - downRawY).toInt()).coerceIn(0, dm.heightPixels - dp(210))
                    runCatching { wm.updateViewLayout(card, lp) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    true
                }
                else -> false
            }
        }
        header.addView(dragTitle)

        lateinit var zoomBtn: View
        zoomBtn = OverlayWindowHelper.createPillButton(
            displayCtx,
            "${ZOOM_FACTORS[zoomIndex]}x",
            bgColor = 0x331E88E5,
            cornerDp = 8,
            textSizeSp = 11f,
        ) {
            zoomIndex = (zoomIndex + 1) % ZOOM_FACTORS.size
            (zoomBtn as? TextView)?.text = "${ZOOM_FACTORS[zoomIndex]}x"
        }
        header.addView(zoomBtn, LinearLayout.LayoutParams(dp(44), dp(30)).apply { marginEnd = dp(4) })

        lateinit var freezeBtn: View
        freezeBtn = OverlayWindowHelper.createPillButton(
            displayCtx,
            "定格",
            bgColor = 0x26FFFFFF,
            cornerDp = 8,
            textSizeSp = 11f,
        ) {
            frozen = !frozen
            (freezeBtn as? TextView)?.text = if (frozen) "继续" else "定格"
        }
        header.addView(freezeBtn, LinearLayout.LayoutParams(dp(44), dp(30)).apply { marginEnd = dp(4) })

        val closeBtn = OverlayWindowHelper.createPillButton(
            displayCtx,
            "×",
            bgColor = 0x38D32F2F,
            cornerDp = 8,
            textSizeSp = 12f,
        ) { dismiss() }
        header.addView(closeBtn, LinearLayout.LayoutParams(dp(30), dp(30)))
        card.addView(header)

        val lensView = MagnifierLensView(displayCtx)
        card.addView(
            lensView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, lensH).apply {
                topMargin = dp(6)
            },
        )

        runCatching {
            wm.addView(card, lp)
            rootView = card
            windowManager = wm
            running.set(true)
            startCaptureLoop(displayCtx, displayId, card, lensView, dm.widthPixels, dm.heightPixels)
        }
    }

    private fun startCaptureLoop(
        displayCtx: Context,
        displayId: Int,
        card: View,
        lensView: MagnifierLensView,
        dispW: Int,
        dispH: Int,
    ) {
        val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "OhoMagnifier").apply { isDaemon = true }
        }
        captureScheduler = scheduler
        val loc = IntArray(2)
        scheduler.scheduleWithFixedDelay(
            {
                if (!running.get() || frozen || dragging) return@scheduleWithFixedDelay
                val lw = lensView.width
                val lh = lensView.height
                if (lw <= 0 || lh <= 0) return@scheduleWithFixedDelay

                lensView.getLocationOnScreen(loc)
                val centerX = loc[0] + lw / 2f
                val centerY = loc[1] + lh / 2f
                val zoom = ZOOM_FACTORS[zoomIndex]
                val cropW = (lw / zoom).toInt().coerceIn(32, dispW)
                val cropH = (lh / zoom).toInt().coerceIn(32, dispH)
                val left = (centerX - cropW / 2f).toInt().coerceIn(0, (dispW - cropW).coerceAtLeast(0))
                val top = (centerY - cropH / 2f).toInt().coerceIn(0, (dispH - cropH).coerceAtLeast(0))
                val cropRect = Rect(left, top, left + cropW, top + cropH)

                val captured = DisplayCaptureHelper.captureDisplay(
                    context = displayCtx,
                    displayId = displayId,
                    cropRect = cropRect,
                    excludeViews = listOf(card),
                ) ?: return@scheduleWithFixedDelay

                mainHandler.post {
                    if (!running.get()) {
                        captured.recycle()
                        return@post
                    }
                    val prev = currentBitmap
                    currentBitmap = captured
                    lensView.invalidate()
                    if (prev != null && prev !== captured) {
                        prev.recycle()
                    }
                }
            },
            60L,
            80L,
            TimeUnit.MILLISECONDS,
        )
    }

    private inner class MagnifierLensView(context: Context) : View(context) {
        private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x66FFFFFF
            strokeWidth = context.resources.displayMetrics.density
            style = Paint.Style.STROKE
        }
        private val dstRect = Rect()

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(0xFF101216.toInt())
            val bmp = currentBitmap
            if (bmp != null && !bmp.isRecycled) {
                dstRect.set(0, 0, width, height)
                canvas.drawBitmap(bmp, null, dstRect, bmpPaint)
            }
            val cx = width / 2f
            val cy = height / 2f
            val arm = 8f * context.resources.displayMetrics.density
            canvas.drawLine(cx - arm, cy, cx + arm, cy, crosshairPaint)
            canvas.drawLine(cx, cy - arm, cx, cy + arm, crosshairPaint)
        }
    }

    private companion object {
        val ZOOM_FACTORS = floatArrayOf(1.5f, 2f, 3f, 4f)
    }
}
