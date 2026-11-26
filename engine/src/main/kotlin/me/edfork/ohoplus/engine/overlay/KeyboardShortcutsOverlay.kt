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

class KeyboardShortcutsOverlay(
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

        val panelWidth = (dm.widthPixels * 0.78f).toInt().coerceIn(dp(240), dp(340))
        val panel = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = OverlayWindowHelper.createCardDrawable(
                bgColor = 0xEE1A1D24.toInt(),
                radiusPx = dp(18).toFloat(),
            )
        }

        val lp = OverlayWindowHelper.createFloatingLayoutParams(
            width = panelWidth,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            gravity = Gravity.TOP or Gravity.START,
            x = (dm.widthPixels - panelWidth) / 2,
            y = (dm.heightPixels * 0.52f).toInt(),
            touchable = true,
            title = "OHO+ Keyboard Shortcuts",
        )

        val header = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dragTitle = TextView(displayCtx).apply {
            text = "≡ 快捷编辑面板（可拖动）"
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(0xCCFFFFFF.toInt())
            setPadding(dp(4), dp(4), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        var downRawX = 0f
        var downRawY = 0f
        var origX = 0
        var origY = 0
        dragTitle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    origX = lp.x
                    origY = lp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (origX + (ev.rawX - downRawX).toInt()).coerceIn(0, dm.widthPixels - panelWidth)
                    lp.y = (origY + (ev.rawY - downRawY).toInt()).coerceIn(0, dm.heightPixels - dp(100))
                    runCatching { wm.updateViewLayout(panel, lp) }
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
        panel.addView(header)

        fun addKeyRow(keys: List<Triple<String, Int, Int>>) {
            val row = LinearLayout(displayCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, 0)
            }
            for ((idx, keySpec) in keys.withIndex()) {
                val (label, code, meta) = keySpec
                val btn = OverlayWindowHelper.createPillButton(
                    displayCtx,
                    label,
                    bgColor = 0x26FFFFFF,
                    textColor = Color.WHITE,
                    cornerDp = 10,
                    textSizeSp = 12f,
                ) {
                    bgHandler.post { taskActions.injectKeyWithMeta(code, meta, displayId) }
                }
                row.addView(
                    btn,
                    LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                        if (idx > 0) marginStart = dp(4)
                    },
                )
            }
            panel.addView(row)
        }

        val ctrl = KeyEvent.META_CTRL_ON
        addKeyRow(
            listOf(
                Triple("全选", KeyEvent.KEYCODE_A, ctrl),
                Triple("复制", KeyEvent.KEYCODE_C, ctrl),
                Triple("剪切", KeyEvent.KEYCODE_X, ctrl),
                Triple("粘贴", KeyEvent.KEYCODE_V, ctrl),
            ),
        )
        addKeyRow(
            listOf(
                Triple("撤销", KeyEvent.KEYCODE_Z, ctrl),
                Triple("重做", KeyEvent.KEYCODE_Y, ctrl),
                Triple("行首", KeyEvent.KEYCODE_MOVE_HOME, 0),
                Triple("行尾", KeyEvent.KEYCODE_MOVE_END, 0),
            ),
        )
        addKeyRow(
            listOf(
                Triple("←", KeyEvent.KEYCODE_DPAD_LEFT, 0),
                Triple("↑", KeyEvent.KEYCODE_DPAD_UP, 0),
                Triple("↓", KeyEvent.KEYCODE_DPAD_DOWN, 0),
                Triple("→", KeyEvent.KEYCODE_DPAD_RIGHT, 0),
                Triple("退格", KeyEvent.KEYCODE_DEL, 0),
            ),
        )

        runCatching {
            wm.addView(panel, lp)
            rootView = panel
            windowManager = wm
        }
    }
}
