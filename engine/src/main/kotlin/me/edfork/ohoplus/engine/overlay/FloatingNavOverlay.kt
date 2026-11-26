package me.edfork.ohoplus.engine.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import me.edfork.ohoplus.engine.action.TaskAndPanelActions

class FloatingNavOverlay(
    private val appContext: Context,
    private val bgHandler: Handler,
    private val taskActions: TaskAndPanelActions,
) {
    private var rootView: View? = null
    private var windowManager: WindowManager? = null

    fun toggle(displayId: Int) {
        if (rootView != null) {
            dismiss()
            return
        }
        show(displayId)
    }

    fun dismiss() {
        val view = rootView ?: return
        val wm = windowManager
        rootView = null
        windowManager = null
        runCatching { wm?.removeViewImmediate(view) }
    }

    private fun show(displayId: Int) {
        val displayCtx = OverlayWindowHelper.displayContext(appContext, displayId)
        val wm = displayCtx.getSystemService(WindowManager::class.java) ?: return
        val dm = displayCtx.resources.displayMetrics
        fun dp(v: Int): Int = OverlayWindowHelper.dp(displayCtx, v)

        val pill = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = OverlayWindowHelper.createCardDrawable(
                bgColor = 0xEA1B1E24.toInt(),
                radiusPx = dp(24).toFloat(),
                strokeColor = 0x44FFFFFF,
                strokePx = 2,
            )
        }

        val lp = OverlayWindowHelper.createFloatingLayoutParams(
            gravity = Gravity.TOP or Gravity.START,
            x = (dm.widthPixels * 0.14f).toInt(),
            y = (dm.heightPixels * 0.72f).toInt(),
            touchable = true,
            title = "OHO+ Floating Nav",
        )

        val dragHandle = TextView(displayCtx).apply {
            text = "≡"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(0xAAFFFFFF.toInt())
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        var downRawX = 0f
        var downRawY = 0f
        var origX = 0
        var origY = 0
        dragHandle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    origX = lp.x
                    origY = lp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (origX + (ev.rawX - downRawX).toInt()).coerceIn(0, dm.widthPixels - dp(80))
                    lp.y = (origY + (ev.rawY - downRawY).toInt()).coerceIn(0, dm.heightPixels - dp(48))
                    runCatching { wm.updateViewLayout(pill, lp) }
                    true
                }
                else -> false
            }
        }
        pill.addView(dragHandle)

        fun addNavButton(label: String, bgColor: Int = 0x22FFFFFF, onClick: () -> Unit) {
            val btn = OverlayWindowHelper.createPillButton(
                displayCtx,
                label,
                bgColor = bgColor,
                cornerDp = 16,
                textSizeSp = 12.5f,
                onClick = onClick,
            )
            pill.addView(
                btn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                    marginStart = dp(4)
                },
            )
        }

        addNavButton("返回") { bgHandler.post { taskActions.injectKey(KeyEvent.KEYCODE_BACK, displayId) } }
        addNavButton("主页") { bgHandler.post { taskActions.injectKey(KeyEvent.KEYCODE_HOME, displayId) } }
        addNavButton("最近") { bgHandler.post { taskActions.triggerRecents(displayId) } }
        addNavButton("熄屏") { bgHandler.post { taskActions.screenOff(displayId) } }
        addNavButton("×", bgColor = 0x38D32F2F) { dismiss() }

        runCatching {
            wm.addView(pill, lp)
            rootView = pill
            windowManager = wm
        }
    }
}
