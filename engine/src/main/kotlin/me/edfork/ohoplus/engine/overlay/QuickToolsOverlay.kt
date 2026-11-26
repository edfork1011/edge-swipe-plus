package me.edfork.ohoplus.engine.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import me.edfork.ohoplus.engine.action.SystemToggleActions
import me.edfork.ohoplus.engine.action.TaskAndPanelActions

class QuickToolsOverlay(
    private val appContext: Context,
    private val bgHandler: Handler,
    private val toggleActions: SystemToggleActions,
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
        val audioManager = displayCtx.getSystemService(AudioManager::class.java)
        val dm = displayCtx.resources.displayMetrics
        fun dp(v: Int): Int = OverlayWindowHelper.dp(displayCtx, v)

        val cardWidth = (dm.widthPixels * 0.88f).toInt().coerceIn(dp(270), dp(420))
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
            text = "快捷工具面板"
            textSize = 16f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(titleTv)
        header.addView(
            OverlayWindowHelper.createPillButton(displayCtx, "关闭", cornerDp = 10, textSizeSp = 12f) {
                dismiss()
            },
        )
        card.addView(header)

        // Brightness slider
        addSeekRow(
            ctx = displayCtx,
            parent = card,
            title = "屏幕亮度",
            max = 255,
            current = toggleActions.getScreenBrightness(),
            dp = ::dp,
        ) { progress ->
            val v = progress.coerceAtLeast(1)
            bgHandler.post { toggleActions.setScreenBrightness(v) }
        }

        // Media volume slider
        if (audioManager != null) {
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
            addSeekRow(
                ctx = displayCtx,
                parent = card,
                title = "媒体音量",
                max = maxVol,
                current = curVol,
                dp = ::dp,
            ) { progress ->
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
            }
        }

        val tileStates = mutableListOf<Pair<Button, () -> Pair<String, Boolean>>>()
        fun addTileRow(specs: List<Triple<() -> Pair<String, Boolean>, () -> Unit, Boolean>>) {
            val row = LinearLayout(displayCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, 0)
            }
            for ((index, spec) in specs.withIndex()) {
                val (stateFn, actionFn, closeOnTap) = spec
                val (label, active) = stateFn()
                val btn = OverlayWindowHelper.createPillButton(
                    displayCtx,
                    label,
                    bgColor = if (active) ACTIVE_BG else INACTIVE_BG,
                    cornerDp = 12,
                    textSizeSp = 12.5f,
                ) {
                    if (closeOnTap) {
                        dismiss()
                        actionFn()
                    } else {
                        bgHandler.post {
                            actionFn()
                            mainHandler.postDelayed({
                                for ((b, sFn) in tileStates) {
                                    val (txt, isOn) = sFn()
                                    b.text = txt
                                    b.background = OverlayWindowHelper.createCardDrawable(
                                        bgColor = if (isOn) ACTIVE_BG else INACTIVE_BG,
                                        radiusPx = dp(12).toFloat(),
                                        strokeColor = 0,
                                        strokePx = 0,
                                    )
                                }
                            }, 180L)
                        }
                    }
                }
                val lp = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    if (index > 0) marginStart = dp(6)
                }
                row.addView(btn, lp)
                tileStates += btn to stateFn
            }
            card.addView(row)
        }

        addTileRow(
            listOf(
                Triple({ "WLAN" to toggleActions.isWifiEnabled() }, { toggleActions.toggleWifi() }, false),
                Triple({ "蓝牙" to toggleActions.isBluetoothEnabled() }, { toggleActions.toggleBluetooth() }, false),
                Triple({ "手电筒" to toggleActions.isFlashlightEnabled() }, { toggleActions.toggleFlashlight() }, false),
            ),
        )
        addTileRow(
            listOf(
                Triple({ "自动旋转" to toggleActions.isAutoRotationEnabled() }, { toggleActions.toggleAutoRotation() }, false),
                Triple({ toggleActions.ringerModeLabel() to false }, { toggleActions.cycleSoundMode() }, false),
                Triple({ "勿扰" to toggleActions.isDndEnabled() }, { toggleActions.toggleDndMode() }, false),
            ),
        )
        addTileRow(
            listOf(
                Triple({ "深色模式" to toggleActions.isDarkModeEnabled() }, { toggleActions.toggleDarkMode() }, false),
                Triple(
                    { "截屏" to false },
                    { mainHandler.postDelayed({ bgHandler.post { taskActions.takeScreenshot(displayId) } }, 90L) },
                    true,
                ),
                Triple({ "熄屏" to false }, { bgHandler.post { taskActions.screenOff(displayId) } }, true),
            ),
        )

        val root = OverlayWindowHelper.wrapDismissibleBackdrop(
            displayCtx = displayCtx,
            cardView = card,
            cardWidthPx = cardWidth,
            onDismiss = ::dismiss,
        )
        runCatching {
            wm.addView(root, OverlayWindowHelper.createModalLayoutParams("OHO+ Quick Tools"))
            rootView = root
            windowManager = wm
        }
    }

    private fun addSeekRow(
        ctx: Context,
        parent: LinearLayout,
        title: String,
        max: Int,
        current: Int,
        dp: (Int) -> Int,
        onChange: (Int) -> Unit,
    ) {
        val label = TextView(ctx).apply {
            text = "$title：$current / $max"
            textSize = 12f
            setTextColor(0xCCFFFFFF.toInt())
            setPadding(0, dp(10), 0, dp(2))
        }
        val sb = SeekBar(ctx).apply {
            this.max = max
            progress = current.coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    label.text = "$title：$progress / $max"
                    if (fromUser) onChange(progress)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        parent.addView(label)
        parent.addView(sb)
    }

    private companion object {
        const val ACTIVE_BG = 0xFF1E88E5.toInt()
        const val INACTIVE_BG = 0x28FFFFFF
    }
}
