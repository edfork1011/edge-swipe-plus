package me.edfork.ohoplus.engine.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import me.edfork.ohoplus.engine.action.SystemToggleActions

class ScreenTimeoutOverlay(
    private val appContext: Context,
    private val bgHandler: Handler,
    private val toggleActions: SystemToggleActions,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var rootView: View? = null
    private var windowManager: WindowManager? = null

    fun show(displayId: Int) {
        if (rootView != null) {
            dismiss()
            return
        }
        val displayCtx = OverlayWindowHelper.displayContext(appContext, displayId)
        val wm = displayCtx.getSystemService(WindowManager::class.java) ?: return
        val dm = displayCtx.resources.displayMetrics
        fun dp(v: Int): Int = OverlayWindowHelper.dp(displayCtx, v)

        val currentMs = toggleActions.getScreenTimeoutMs()
        val cardWidth = (dm.widthPixels * 0.80f).toInt().coerceIn(dp(240), dp(360))
        val card = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(16))
            background = OverlayWindowHelper.createCardDrawable(radiusPx = dp(20).toFloat())
        }

        val header = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(displayCtx).apply {
            text = "屏幕自动熄屏时间"
            textSize = 15.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(titleTv)
        header.addView(OverlayWindowHelper.createPillButton(displayCtx, "关闭", cornerDp = 10, textSizeSp = 12f) { dismiss() })
        card.addView(header)

        val listCol = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        for ((label, ms) in PRESETS) {
            val isSelected = currentMs == ms
            val btn = OverlayWindowHelper.createPillButton(
                displayCtx,
                if (isSelected) "$label（当前）" else label,
                bgColor = if (isSelected) 0xFF1E88E5.toInt() else 0x24FFFFFF,
                cornerDp = 12,
                textSizeSp = 13.5f,
            ) {
                dismiss()
                bgHandler.post {
                    toggleActions.setScreenTimeoutMs(ms)
                    mainHandler.post {
                        Toast.makeText(displayCtx, "屏幕熄屏时间已设为 $label", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            listCol.addView(
                btn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
                    bottomMargin = dp(6)
                },
            )
        }
        card.addView(listCol)

        val root = OverlayWindowHelper.wrapDismissibleBackdrop(
            displayCtx = displayCtx,
            cardView = card,
            cardWidthPx = cardWidth,
            onDismiss = ::dismiss,
        )
        runCatching {
            wm.addView(root, OverlayWindowHelper.createModalLayoutParams("OHO+ Screen Timeout"))
            rootView = root
            windowManager = wm
        }
    }

    fun dismiss() {
        val view = rootView ?: return
        val wm = windowManager
        rootView = null
        windowManager = null
        runCatching { wm?.removeViewImmediate(view) }
    }

    private companion object {
        val PRESETS = listOf(
            "15 秒" to 15_000,
            "30 秒" to 30_000,
            "1 分钟" to 60_000,
            "2 分钟" to 120_000,
            "5 分钟" to 300_000,
            "10 分钟" to 600_000,
            "30 分钟" to 1_800_000,
        )
    }
}
