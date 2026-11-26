package me.edfork.ohoplus.engine.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout

/**
 * Pure Android View / WindowManager helpers shared by all `:engine` SystemUI overlays.
 * Strictly free of AppCompat / Material / SESL dependencies.
 */
object OverlayWindowHelper {
    const val TYPE_NAVIGATION_BAR_PANEL = 2024

    fun displayContext(appContext: Context, displayId: Int): Context = runCatching {
        val dm = appContext.getSystemService(DisplayManager::class.java)
        val disp = dm?.getDisplay(displayId)
        if (disp != null && disp.displayId != Display.DEFAULT_DISPLAY) {
            appContext.createDisplayContext(disp)
        } else {
            appContext
        }
    }.getOrDefault(appContext)

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun createCardDrawable(
        bgColor: Int = 0xF21C1F26.toInt(),
        radiusPx: Float,
        strokeColor: Int = 0x38FFFFFF,
        strokePx: Int = 2,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(bgColor)
        if (strokePx > 0 && strokeColor != 0) {
            setStroke(strokePx, strokeColor)
        }
    }

    fun createPillButton(
        context: Context,
        label: String,
        bgColor: Int = 0x2AFFFFFF,
        textColor: Int = Color.WHITE,
        cornerDp: Int = 12,
        textSizeSp: Float = 13f,
        onClick: () -> Unit,
    ): Button = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = textSizeSp
        setTextColor(textColor)
        minimumWidth = 0
        minWidth = 0
        minimumHeight = 0
        minHeight = dp(context, 36)
        setPadding(dp(context, 10), dp(context, 6), dp(context, 10), dp(context, 6))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, cornerDp).toFloat()
            setColor(bgColor)
        }
        setOnClickListener { onClick() }
    }

    fun createModalLayoutParams(title: String): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            TYPE_NAVIGATION_BAR_PANEL,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT,
        ).apply {
            dimAmount = 0.42f
            gravity = Gravity.CENTER
            this.title = title
        }

    fun createFloatingLayoutParams(
        width: Int = WindowManager.LayoutParams.WRAP_CONTENT,
        height: Int = WindowManager.LayoutParams.WRAP_CONTENT,
        gravity: Int = Gravity.TOP or Gravity.START,
        x: Int = 0,
        y: Int = 0,
        touchable: Boolean = true,
        title: String,
    ): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (!touchable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return WindowManager.LayoutParams(
            width,
            height,
            TYPE_NAVIGATION_BAR_PANEL,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            this.gravity = gravity
            this.x = x
            this.y = y
            this.title = title
        }
    }

    fun wrapDismissibleBackdrop(
        displayCtx: Context,
        cardView: View,
        cardWidthPx: Int,
        gravity: Int = Gravity.CENTER,
        onDismiss: () -> Unit,
    ): FrameLayout {
        val root = object : FrameLayout(displayCtx) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    onDismiss()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(0x52000000)
            setOnClickListener { onDismiss() }
        }
        cardView.isClickable = true
        root.addView(
            cardView,
            FrameLayout.LayoutParams(cardWidthPx, FrameLayout.LayoutParams.WRAP_CONTENT, gravity),
        )
        root.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                onDismiss()
                true
            } else {
                false
            }
        }
        return root
    }
}
