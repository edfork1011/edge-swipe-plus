package me.edfork.ohoplus.engine.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import me.edfork.ohoplus.engine.action.SwitchableTaskItem
import me.edfork.ohoplus.engine.action.TaskAndPanelActions

class TaskSwitcherOverlay(
    private val appContext: Context,
    private val bgHandler: Handler,
    private val taskActions: TaskAndPanelActions,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var rootView: View? = null
    private var windowManager: WindowManager? = null

    fun toggle(displayId: Int) {
        if (rootView != null) {
            dismiss()
            return
        }
        bgHandler.post {
            val items = taskActions.listSwitchableTasks(maxNum = 14)
            mainHandler.post {
                showWithItems(displayId, items)
            }
        }
    }

    fun dismiss() {
        val view = rootView ?: return
        val wm = windowManager
        rootView = null
        windowManager = null
        runCatching { wm?.removeViewImmediate(view) }
    }

    private fun showWithItems(displayId: Int, items: List<SwitchableTaskItem>) {
        if (rootView != null) return
        val displayCtx = OverlayWindowHelper.displayContext(appContext, displayId)
        val wm = displayCtx.getSystemService(WindowManager::class.java) ?: return
        val dm = displayCtx.resources.displayMetrics
        fun dp(v: Int): Int = OverlayWindowHelper.dp(displayCtx, v)

        if (items.isEmpty()) {
            Toast.makeText(displayCtx, "暂无可切换的最近应用", Toast.LENGTH_SHORT).show()
            return
        }

        val cardWidth = (dm.widthPixels * 0.86f).toInt().coerceIn(dp(260), dp(420))
        val card = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = OverlayWindowHelper.createCardDrawable(radiusPx = dp(20).toFloat())
        }

        val header = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(displayCtx).apply {
            text = "任务切换器 (${items.size})"
            textSize = 16f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = OverlayWindowHelper.createPillButton(displayCtx, "关闭", cornerDp = 10, textSizeSp = 12f) {
            dismiss()
        }
        header.addView(titleTv)
        header.addView(closeBtn)
        card.addView(header)

        val listCol = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        for (item in items) {
            val row = createTaskRow(displayCtx, listCol, item, ::dp)
            listCol.addView(row)
        }

        val scroll = ScrollView(displayCtx).apply {
            addView(listCol)
        }
        val maxListHeight = (dm.heightPixels * 0.56f).toInt().coerceAtLeast(dp(180))
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxListHeight))

        val root = OverlayWindowHelper.wrapDismissibleBackdrop(
            displayCtx = displayCtx,
            cardView = card,
            cardWidthPx = cardWidth,
            onDismiss = ::dismiss,
        )
        runCatching {
            wm.addView(root, OverlayWindowHelper.createModalLayoutParams("OHO+ Task Switcher"))
            rootView = root
            windowManager = wm
        }
    }

    private fun createTaskRow(
        ctx: Context,
        listCol: LinearLayout,
        item: SwitchableTaskItem,
        dp: (Int) -> Int,
    ): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(8), dp(8))
            background = OverlayWindowHelper.createCardDrawable(
                bgColor = if (item.isFront) 0x261E88E5 else 0x16FFFFFF,
                radiusPx = dp(12).toFloat(),
                strokeColor = 0,
                strokePx = 0,
            )
            setOnClickListener {
                dismiss()
                bgHandler.post { taskActions.bringTaskToFront(item.taskId) }
            }
        }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = dp(6)
        }
        row.layoutParams = lp

        val iconView = ImageView(ctx).apply {
            if (item.icon != null) {
                setImageDrawable(item.icon)
            } else {
                setImageResource(android.R.drawable.sym_def_app_icon)
            }
        }
        row.addView(iconView, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) })

        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val nameTv = TextView(ctx).apply {
            text = if (item.isFront) "${item.appLabel} · 当前" else item.appLabel
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val pkgTv = TextView(ctx).apply {
            text = item.packageName
            textSize = 11f
            setTextColor(0x99FFFFFF.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(nameTv)
        textCol.addView(pkgTv)
        row.addView(textCol)

        val killBtn = OverlayWindowHelper.createPillButton(
            ctx,
            "×",
            bgColor = 0x33D32F2F,
            cornerDp = 10,
            textSizeSp = 13f,
        ) {
            listCol.removeView(row)
            bgHandler.post { taskActions.removeTaskById(item.taskId) }
            if (listCol.childCount == 0) {
                dismiss()
            }
        }
        row.addView(killBtn, LinearLayout.LayoutParams(dp(34), dp(32)).apply { marginStart = dp(8) })
        return row
    }
}
