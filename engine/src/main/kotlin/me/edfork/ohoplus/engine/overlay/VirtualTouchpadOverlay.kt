package me.edfork.ohoplus.engine.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import me.edfork.ohoplus.engine.action.TaskAndPanelActions
import kotlin.math.hypot

class VirtualTouchpadOverlay(
    private val appContext: Context,
    private val bgHandler: Handler,
    private val taskActions: TaskAndPanelActions,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var cursorView: CursorOverlayView? = null
    private var padView: View? = null
    private var windowManager: WindowManager? = null

    private var cursorX = 0f
    private var cursorY = 0f
    private var screenW = 1080f
    private var screenH = 2400f
    private var dragLocked = false
    private var dragDownTime = 0L

    fun toggle(displayId: Int) {
        if (padView != null || cursorView != null) {
            dismiss()
            return
        }
        show(displayId)
    }

    fun dismiss() {
        if (dragLocked) {
            val downTs = dragDownTime
            val x = cursorX
            val y = cursorY
            dragLocked = false
            bgHandler.post {
                taskActions.injectTouchEvent(MotionEvent.ACTION_UP, downTs, x, y, 0)
            }
        }
        val wm = windowManager
        val cView = cursorView
        val pView = padView
        cursorView = null
        padView = null
        windowManager = null
        runCatching { if (pView != null) wm?.removeViewImmediate(pView) }
        runCatching { if (cView != null) wm?.removeViewImmediate(cView) }
    }

    private fun show(displayId: Int) {
        val displayCtx = OverlayWindowHelper.displayContext(appContext, displayId)
        val wm = displayCtx.getSystemService(WindowManager::class.java) ?: return
        val dm = displayCtx.resources.displayMetrics
        fun dp(v: Int): Int = OverlayWindowHelper.dp(displayCtx, v)

        screenW = dm.widthPixels.toFloat()
        screenH = dm.heightPixels.toFloat()
        cursorX = screenW * 0.5f
        cursorY = screenH * 0.38f
        dragLocked = false

        val cursor = CursorOverlayView(displayCtx)
        val cursorLp = OverlayWindowHelper.createFloatingLayoutParams(
            width = WindowManager.LayoutParams.MATCH_PARENT,
            height = WindowManager.LayoutParams.MATCH_PARENT,
            gravity = Gravity.TOP or Gravity.START,
            touchable = false,
            title = "OHO+ Virtual Cursor",
        )

        val padWidth = (dm.widthPixels * 0.72f).toInt().coerceIn(dp(230), dp(320))
        val pad = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = OverlayWindowHelper.createCardDrawable(
                bgColor = 0xEA1B1E24.toInt(),
                radiusPx = dp(18).toFloat(),
            )
        }
        val padLp = OverlayWindowHelper.createFloatingLayoutParams(
            width = padWidth,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            gravity = Gravity.TOP or Gravity.START,
            x = (dm.widthPixels - padWidth) / 2,
            y = (dm.heightPixels * 0.62f).toInt(),
            touchable = true,
            title = "OHO+ Virtual Touchpad",
        )

        val header = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dragTitle = TextView(displayCtx).apply {
            text = "≡ 虚拟触控板（可拖动窗口）"
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(0xCCFFFFFF.toInt())
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        var winDownX = 0f
        var winDownY = 0f
        var winOrigX = 0
        var winOrigY = 0
        dragTitle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    winDownX = ev.rawX
                    winDownY = ev.rawY
                    winOrigX = padLp.x
                    winOrigY = padLp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    padLp.x = (winOrigX + (ev.rawX - winDownX).toInt()).coerceIn(0, dm.widthPixels - padWidth)
                    padLp.y = (winOrigY + (ev.rawY - winDownY).toInt()).coerceIn(0, dm.heightPixels - dp(120))
                    runCatching { wm.updateViewLayout(pad, padLp) }
                    true
                }
                else -> false
            }
        }
        header.addView(dragTitle)
        header.addView(
            OverlayWindowHelper.createPillButton(displayCtx, "×", bgColor = 0x38D32F2F, cornerDp = 10, textSizeSp = 12f) {
                dismiss()
            },
        )
        pad.addView(header)

        // Trackpad touch surface
        val slop = ViewConfiguration.get(displayCtx).scaledTouchSlop.toFloat()
        var lastX = 0f
        var lastY = 0f
        var startX = 0f
        var startY = 0f
        var moved = false

        val touchSurface = TextView(displayCtx).apply {
            text = "滑动移动光标 · 单击触控点按"
            textSize = 12f
            setTextColor(0x88FFFFFF.toInt())
            gravity = Gravity.CENTER
            background = OverlayWindowHelper.createCardDrawable(
                bgColor = 0x1EFFFFFF,
                radiusPx = dp(12).toFloat(),
                strokeColor = 0x33FFFFFF,
                strokePx = 1,
            )
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = ev.x
                        startY = ev.y
                        lastX = ev.x
                        lastY = ev.y
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.x - lastX
                        val dy = ev.y - lastY
                        lastX = ev.x
                        lastY = ev.y
                        if (!moved && hypot(ev.x - startX, ev.y - startY) > slop) {
                            moved = true
                        }
                        cursorX = (cursorX + dx * 1.7f).coerceIn(4f, screenW - 4f)
                        cursorY = (cursorY + dy * 1.7f).coerceIn(4f, screenH - 4f)
                        cursor.invalidate()
                        if (dragLocked) {
                            val cx = cursorX
                            val cy = cursorY
                            val dts = dragDownTime
                            bgHandler.post {
                                taskActions.injectTouchEvent(MotionEvent.ACTION_MOVE, dts, cx, cy, displayId)
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved && !dragLocked) {
                            performTap(displayId, cursor)
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        pad.addView(
            touchSurface,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(125)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            },
        )

        val btnRow = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        lateinit var dragBtn: Button
        fun addPadBtn(label: String, bg: Int = 0x28FFFFFF, onClick: () -> Unit): Button {
            val b = OverlayWindowHelper.createPillButton(displayCtx, label, bgColor = bg, cornerDp = 10, textSizeSp = 12f, onClick = onClick)
            btnRow.addView(
                b,
                LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    if (btnRow.childCount > 0) marginStart = dp(4)
                },
            )
            return b
        }

        addPadBtn("长按") { performLongPress(displayId, cursor) }
        dragBtn = addPadBtn("拖拽") {
            if (!dragLocked) {
                dragLocked = true
                dragDownTime = SystemClock.uptimeMillis()
                val dts = dragDownTime
                val cx = cursorX
                val cy = cursorY
                bgHandler.post { taskActions.injectTouchEvent(MotionEvent.ACTION_DOWN, dts, cx, cy, displayId) }
                dragBtn.text = "松开"
                dragBtn.background = OverlayWindowHelper.createCardDrawable(0xFF1E88E5.toInt(), dp(10).toFloat(), 0, 0)
                cursor.invalidate()
            } else {
                dragLocked = false
                val dts = dragDownTime
                val cx = cursorX
                val cy = cursorY
                bgHandler.post { taskActions.injectTouchEvent(MotionEvent.ACTION_UP, dts, cx, cy, displayId) }
                dragBtn.text = "拖拽"
                dragBtn.background = OverlayWindowHelper.createCardDrawable(0x28FFFFFF, dp(10).toFloat(), 0, 0)
                cursor.invalidate()
            }
        }
        addPadBtn("上滑") { performScroll(displayId, cursor, deltaY = -260f) }
        addPadBtn("下滑") { performScroll(displayId, cursor, deltaY = 260f) }
        pad.addView(btnRow)

        runCatching {
            wm.addView(cursor, cursorLp)
            wm.addView(pad, padLp)
            cursorView = cursor
            padView = pad
            windowManager = wm
        }.onFailure {
            runCatching { wm.removeViewImmediate(cursor) }
            runCatching { wm.removeViewImmediate(pad) }
        }
    }

    private fun performTap(displayId: Int, cursor: CursorOverlayView) {
        val cx = cursorX
        val cy = cursorY
        cursor.triggerRipple()
        bgHandler.post {
            val downTs = SystemClock.uptimeMillis()
            taskActions.injectTouchEvent(MotionEvent.ACTION_DOWN, downTs, cx, cy, displayId)
            bgHandler.postDelayed({
                taskActions.injectTouchEvent(MotionEvent.ACTION_UP, downTs, cx, cy, displayId)
            }, 35L)
        }
    }

    private fun performLongPress(displayId: Int, cursor: CursorOverlayView) {
        val cx = cursorX
        val cy = cursorY
        cursor.triggerRipple()
        bgHandler.post {
            val downTs = SystemClock.uptimeMillis()
            taskActions.injectTouchEvent(MotionEvent.ACTION_DOWN, downTs, cx, cy, displayId)
            bgHandler.postDelayed({
                taskActions.injectTouchEvent(MotionEvent.ACTION_UP, downTs, cx, cy, displayId)
            }, 560L)
        }
    }

    private fun performScroll(displayId: Int, cursor: CursorOverlayView, deltaY: Float) {
        val cx = cursorX
        val startY = cursorY
        cursor.triggerRipple()
        bgHandler.post {
            val downTs = SystemClock.uptimeMillis()
            taskActions.injectTouchEvent(MotionEvent.ACTION_DOWN, downTs, cx, startY, displayId)
            val steps = 6
            for (step in 1..steps) {
                val frac = step.toFloat() / steps
                val curY = (startY + deltaY * frac).coerceIn(4f, screenH - 4f)
                bgHandler.postDelayed({
                    taskActions.injectTouchEvent(MotionEvent.ACTION_MOVE, downTs, cx, curY, displayId)
                }, step * 18L)
            }
            val endY = (startY + deltaY).coerceIn(4f, screenH - 4f)
            bgHandler.postDelayed({
                taskActions.injectTouchEvent(MotionEvent.ACTION_UP, downTs, cx, endY, displayId)
            }, (steps + 1) * 18L)
        }
    }

    private inner class CursorOverlayView(context: Context) : View(context) {
        private val density = context.resources.displayMetrics.density
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xDD111111.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * density
            strokeJoin = Paint.Join.ROUND
        }
        private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x881E88E5.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
        }
        private val path = Path()
        private var rippleUntilMs = 0L

        fun triggerRipple() {
            rippleUntilMs = SystemClock.uptimeMillis() + 260L
            postInvalidate()
            mainHandler.postDelayed({ postInvalidate() }, 270L)
        }

        override fun onDraw(canvas: Canvas) {
            val x = cursorX
            val y = cursorY
            if (dragLocked || SystemClock.uptimeMillis() < rippleUntilMs) {
                canvas.drawCircle(x, y, 14f * density, ripplePaint)
            }
            val s = 18f * density
            path.reset()
            path.moveTo(x, y)
            path.lineTo(x + s * 0.72f, y + s * 0.72f)
            path.lineTo(x + s * 0.34f, y + s * 0.74f)
            path.lineTo(x + s * 0.50f, y + s * 1.12f)
            path.lineTo(x + s * 0.30f, y + s * 1.20f)
            path.lineTo(x + s * 0.14f, y + s * 0.80f)
            path.lineTo(x, y + s * 0.96f)
            path.close()
            canvas.drawPath(path, fillPaint)
            canvas.drawPath(path, strokePaint)
        }
    }
}
