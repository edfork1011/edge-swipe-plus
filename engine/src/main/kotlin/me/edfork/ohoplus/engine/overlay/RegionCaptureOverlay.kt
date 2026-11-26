package me.edfork.ohoplus.engine.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import me.edfork.ohoplus.core.gif.AnimatedGifEncoder
import me.edfork.ohoplus.engine.action.DisplayCaptureHelper
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class RegionCaptureOverlay(
    private val appContext: Context,
    private val bgHandler: Handler,
) {
    enum class CaptureMode {
        RECT,
        OVAL,
        PIN,
        GIF,
    }

    private data class PinnedWindow(
        val wm: WindowManager,
        val view: View,
        val bitmap: Bitmap,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pinnedWindows = mutableListOf<PinnedWindow>()

    private var selectionRoot: View? = null
    private var selectionWm: WindowManager? = null

    private var gifBorderView: View? = null
    private var gifHudView: View? = null
    private var gifWm: WindowManager? = null
    private var gifExecutor: ScheduledExecutorService? = null
    private val gifRecording = AtomicBoolean(false)

    fun startSelection(displayId: Int, mode: CaptureMode) {
        dismissSelection()
        if (gifRecording.get()) {
            Toast.makeText(OverlayWindowHelper.displayContext(appContext, displayId), "正在录制 GIF，请先停止当前录制", Toast.LENGTH_SHORT).show()
            return
        }

        val displayCtx = OverlayWindowHelper.displayContext(appContext, displayId)
        val wm = displayCtx.getSystemService(WindowManager::class.java) ?: return
        val dm = displayCtx.resources.displayMetrics
        val dispW = dm.widthPixels
        val dispH = dm.heightPixels
        fun dp(v: Int): Int = OverlayWindowHelper.dp(displayCtx, v)

        val initW = (dispW * 0.68f).coerceAtLeast(dp(140).toFloat())
        val initH = if (mode == CaptureMode.OVAL) {
            min(initW, dispH * 0.45f)
        } else {
            (dispH * 0.36f).coerceAtLeast(dp(120).toFloat())
        }
        val selRect = RectF(
            (dispW - initW) / 2f,
            (dispH - initH) / 2f,
            (dispW + initW) / 2f,
            (dispH + initH) / 2f,
        )

        val root = object : FrameLayout(displayCtx) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismissSelection()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }

        val bar = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = OverlayWindowHelper.createCardDrawable(
                bgColor = 0xEE181A20.toInt(),
                radiusPx = dp(20).toFloat(),
            )
        }

        val canvasView = SelectionCanvasView(
            context = displayCtx,
            mode = mode,
            rect = selRect,
            screenW = dispW.toFloat(),
            screenH = dispH.toFloat(),
        )
        root.addView(
            canvasView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )

        bar.addView(
            OverlayWindowHelper.createPillButton(displayCtx, "取消", bgColor = 0x28FFFFFF, cornerDp = 12, textSizeSp = 12.5f) {
                dismissSelection()
            },
        )

        when (mode) {
            CaptureMode.RECT,
            CaptureMode.OVAL,
            CaptureMode.PIN,
            -> {
                val pinBtn = OverlayWindowHelper.createPillButton(
                    displayCtx,
                    "钉在屏幕",
                    bgColor = if (mode == CaptureMode.PIN) 0xFF1E88E5.toInt() else 0x28FFFFFF,
                    cornerDp = 12,
                    textSizeSp = 12.5f,
                ) {
                    val crop = toClampedCropRect(selRect, dispW, dispH)
                    dismissSelection()
                    captureStaticAfterClear(displayCtx, displayId, crop, applyOval = (mode == CaptureMode.OVAL), pinToScreen = true)
                }
                val saveBtn = OverlayWindowHelper.createPillButton(
                    displayCtx,
                    if (mode == CaptureMode.OVAL) "保存椭圆" else "保存相册",
                    bgColor = if (mode == CaptureMode.PIN) 0x28FFFFFF else 0xFF1E88E5.toInt(),
                    cornerDp = 12,
                    textSizeSp = 12.5f,
                ) {
                    val crop = toClampedCropRect(selRect, dispW, dispH)
                    dismissSelection()
                    captureStaticAfterClear(displayCtx, displayId, crop, applyOval = (mode == CaptureMode.OVAL), pinToScreen = false)
                }
                bar.addView(
                    pinBtn,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginStart = dp(8) },
                )
                bar.addView(
                    saveBtn,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginStart = dp(8) },
                )
            }
            CaptureMode.GIF -> {
                val recBtn = OverlayWindowHelper.createPillButton(
                    displayCtx,
                    "开始录制 GIF",
                    bgColor = 0xFFD32F2F.toInt(),
                    cornerDp = 12,
                    textSizeSp = 12.5f,
                ) {
                    val crop = toClampedCropRect(selRect, dispW, dispH)
                    dismissSelection()
                    startGifRecording(displayCtx, displayId, crop, dispW, dispH)
                }
                bar.addView(
                    recBtn,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginStart = dp(8) },
                )
            }
        }

        root.addView(
            bar,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(44)
            },
        )

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            OverlayWindowHelper.TYPE_NAVIGATION_BAR_PANEL,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT,
        ).apply {
            title = "OHO+ Region Select"
        }

        runCatching {
            wm.addView(root, lp)
            selectionRoot = root
            selectionWm = wm
        }
    }

    fun dismissAll() {
        dismissSelection()
        cancelGifRecording()
        val snapshot = pinnedWindows.toList()
        pinnedWindows.clear()
        for (pw in snapshot) {
            runCatching { pw.wm.removeViewImmediate(pw.view) }
            runCatching {
                if (!pw.bitmap.isRecycled) pw.bitmap.recycle()
            }
        }
    }

    private fun dismissSelection() {
        val v = selectionRoot ?: return
        val wm = selectionWm
        selectionRoot = null
        selectionWm = null
        runCatching { wm?.removeViewImmediate(v) }
    }

    private fun captureStaticAfterClear(
        displayCtx: Context,
        displayId: Int,
        cropRect: Rect,
        applyOval: Boolean,
        pinToScreen: Boolean,
    ) {
        mainHandler.postDelayed({
            bgHandler.post {
                val raw = DisplayCaptureHelper.captureDisplay(displayCtx, displayId, cropRect)
                if (raw == null) {
                    mainHandler.post {
                        Toast.makeText(displayCtx, "区域截屏失败", Toast.LENGTH_SHORT).show()
                    }
                    return@post
                }
                val finalBmp = if (applyOval) {
                    val masked = DisplayCaptureHelper.applyOvalMask(raw)
                    raw.recycle()
                    masked
                } else {
                    raw
                }

                if (pinToScreen) {
                    mainHandler.post {
                        showPinnedImageWindow(displayCtx, displayId, finalBmp, cropRect)
                    }
                } else {
                    val savedName = DisplayCaptureHelper.savePngToGallery(
                        displayCtx,
                        finalBmp,
                        if (applyOval) "OHO_Oval" else "OHO_Rect",
                    )
                    finalBmp.recycle()
                    mainHandler.post {
                        val msg = if (savedName != null) "已保存至 Pictures/OHO+/$savedName" else "保存图片失败"
                        Toast.makeText(displayCtx, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }, 65L)
    }

    private fun showPinnedImageWindow(
        displayCtx: Context,
        displayId: Int,
        bitmap: Bitmap,
        initialCrop: Rect,
    ) {
        val wm = displayCtx.getSystemService(WindowManager::class.java) ?: run {
            bitmap.recycle()
            return
        }
        val dm = displayCtx.resources.displayMetrics
        fun dp(v: Int): Int = OverlayWindowHelper.dp(displayCtx, v)

        val maxInitW = (dm.widthPixels * 0.72f).toInt().coerceAtLeast(dp(120))
        val initialW = bitmap.width.coerceIn(dp(80), maxInitW)
        val aspect = bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1)
        val initialH = (initialW * aspect).toInt().coerceAtLeast(dp(60))

        var curW = initialW
        var curAlphaIndex = 0
        val alphaLevels = floatArrayOf(1.0f, 0.75f, 0.45f)

        val container = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            background = OverlayWindowHelper.createCardDrawable(
                bgColor = 0x22000000,
                radiusPx = dp(8).toFloat(),
                strokeColor = 0xAAFFFFFF.toInt(),
                strokePx = dp(1),
            )
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }

        val imageView = ImageView(displayCtx).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val imageLp = LinearLayout.LayoutParams(initialW, initialH)
        container.addView(imageView, imageLp)

        val toolbar = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = OverlayWindowHelper.createCardDrawable(
                bgColor = 0xE6181A20.toInt(),
                radiusPx = dp(10).toFloat(),
                strokeColor = 0,
                strokePx = 0,
            )
            visibility = View.GONE
        }

        val lp = OverlayWindowHelper.createFloatingLayoutParams(
            gravity = Gravity.TOP or Gravity.START,
            x = initialCrop.left.coerceIn(0, (dm.widthPixels - initialW).coerceAtLeast(0)),
            y = initialCrop.top.coerceIn(0, (dm.heightPixels - initialH).coerceAtLeast(0)),
            touchable = true,
            title = "OHO+ Pinned Capture",
        )

        lateinit var record: PinnedWindow
        fun applySize(newW: Int) {
            curW = newW.coerceIn(dp(72), (dm.widthPixels * 0.92f).toInt())
            imageLp.width = curW
            imageLp.height = (curW * aspect).toInt().coerceAtLeast(dp(50))
            imageView.layoutParams = imageLp
            runCatching { wm.updateViewLayout(container, lp) }
        }

        fun addToolBtn(label: String, bg: Int = 0x2AFFFFFF, onClick: () -> Unit) {
            val btn = OverlayWindowHelper.createPillButton(displayCtx, label, bgColor = bg, cornerDp = 8, textSizeSp = 11f, onClick = onClick)
            toolbar.addView(
                btn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply {
                    if (toolbar.childCount > 0) marginStart = dp(4)
                },
            )
        }

        addToolBtn("-") { applySize((curW * 0.85f).toInt()) }
        addToolBtn("+") { applySize((curW * 1.18f).toInt()) }
        addToolBtn("透明") {
            curAlphaIndex = (curAlphaIndex + 1) % alphaLevels.size
            imageView.alpha = alphaLevels[curAlphaIndex]
        }
        addToolBtn("保存", bg = 0xFF1E88E5.toInt()) {
            bgHandler.post {
                val saved = DisplayCaptureHelper.savePngToGallery(displayCtx, bitmap, "OHO_Pin")
                mainHandler.post {
                    val msg = if (saved != null) "已保存至 Pictures/OHO+/$saved" else "保存失败"
                    Toast.makeText(displayCtx, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
        addToolBtn("×", bg = 0xFFD32F2F.toInt()) {
            pinnedWindows.remove(record)
            runCatching { wm.removeViewImmediate(container) }
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        container.addView(toolbar)

        val slop = android.view.ViewConfiguration.get(displayCtx).scaledTouchSlop.toFloat()
        var downRawX = 0f
        var downRawY = 0f
        var origX = 0
        var origY = 0
        var moved = false
        imageView.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    origX = lp.x
                    origY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!moved && hypot(dx, dy) > slop) moved = true
                    if (moved) {
                        lp.x = (origX + dx.toInt()).coerceIn(0, (dm.widthPixels - dp(60)).coerceAtLeast(0))
                        lp.y = (origY + dy.toInt()).coerceIn(0, (dm.heightPixels - dp(60)).coerceAtLeast(0))
                        runCatching { wm.updateViewLayout(container, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        toolbar.visibility = if (toolbar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                        runCatching { wm.updateViewLayout(container, lp) }
                    }
                    true
                }
                else -> false
            }
        }

        record = PinnedWindow(wm, container, bitmap)
        runCatching {
            wm.addView(container, lp)
            pinnedWindows += record
        }.onFailure {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun startGifRecording(
        displayCtx: Context,
        displayId: Int,
        cropRect: Rect,
        dispW: Int,
        dispH: Int,
    ) {
        if (!gifRecording.compareAndSet(false, true)) return
        val wm = displayCtx.getSystemService(WindowManager::class.java) ?: run {
            gifRecording.set(false)
            return
        }
        fun dp(v: Int): Int = OverlayWindowHelper.dp(displayCtx, v)

        val borderView = GifBorderOverlayView(displayCtx, cropRect)
        val borderLp = OverlayWindowHelper.createFloatingLayoutParams(
            width = WindowManager.LayoutParams.MATCH_PARENT,
            height = WindowManager.LayoutParams.MATCH_PARENT,
            gravity = Gravity.TOP or Gravity.START,
            touchable = false,
            title = "OHO+ GIF Border",
        )

        val statusTv = TextView(displayCtx).apply {
            text = "● 0.0s / 10s"
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
        }
        val hud = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(10), dp(7))
            background = OverlayWindowHelper.createCardDrawable(
                bgColor = 0xEE181A20.toInt(),
                radiusPx = dp(18).toFloat(),
                strokeColor = 0xFFD32F2F.toInt(),
                strokePx = dp(1),
            )
            addView(statusTv)
        }

        val maxEdge = max(cropRect.width(), cropRect.height()).coerceAtLeast(1)
        val scale = if (maxEdge > MAX_GIF_DIM_PX) MAX_GIF_DIM_PX.toFloat() / maxEdge.toFloat() else 1f
        val targetW = (cropRect.width() * scale).toInt().coerceAtLeast(16)
        val targetH = (cropRect.height() * scale).toInt().coerceAtLeast(16)

        val gifStream = ByteArrayOutputStream()
        val encoder = AnimatedGifEncoder().apply {
            start(gifStream, targetW, targetH, loopCount = 0)
        }
        var frameCount = 0
        val startMs = SystemClock.elapsedRealtime()
        val finishLock = AtomicBoolean(false)

        fun stopAndSave(save: Boolean) {
            if (!finishLock.compareAndSet(false, true)) return
            gifRecording.set(false)
            gifExecutor?.shutdown()
            cleanupGifWindows()
            bgHandler.post {
                val count = frameCount
                val savedName = if (save && count > 0) {
                    runCatching {
                        encoder.finish()
                        val bytes = gifStream.toByteArray()
                        DisplayCaptureHelper.saveGifToGallery(displayCtx, bytes, "OHO_GIF") to (bytes.size / 1024)
                    }.getOrNull()
                } else {
                    null
                }
                mainHandler.post {
                    val msg = when {
                        !save -> "已取消 GIF 录制"
                        count == 0 -> "未采集到有效帧"
                        savedName?.first != null -> "GIF 已保存 ($count 帧, ${savedName.second} KB): Pictures/OHO+/${savedName.first}"
                        else -> "GIF 保存失败"
                    }
                    Toast.makeText(displayCtx, msg, Toast.LENGTH_LONG).show()
                }
            }
        }

        hud.addView(
            OverlayWindowHelper.createPillButton(displayCtx, "停止并保存", bgColor = 0xFFD32F2F.toInt(), cornerDp = 12, textSizeSp = 12f) {
                stopAndSave(save = true)
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginStart = dp(8) },
        )
        hud.addView(
            OverlayWindowHelper.createPillButton(displayCtx, "×", bgColor = 0x28FFFFFF, cornerDp = 12, textSizeSp = 12f) {
                stopAndSave(save = false)
            },
            LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(6) },
        )

        val hudY = if (cropRect.bottom + dp(66) < dispH) {
            cropRect.bottom + dp(12)
        } else {
            (cropRect.top - dp(56)).coerceAtLeast(dp(36))
        }
        val hudLp = OverlayWindowHelper.createFloatingLayoutParams(
            gravity = Gravity.TOP or Gravity.START,
            x = cropRect.left.coerceIn(dp(12), (dispW - dp(210)).coerceAtLeast(dp(12))),
            y = hudY,
            touchable = true,
            title = "OHO+ GIF HUD",
        )

        runCatching {
            wm.addView(borderView, borderLp)
            wm.addView(hud, hudLp)
            gifBorderView = borderView
            gifHudView = hud
            gifWm = wm
        }.onFailure {
            gifRecording.set(false)
            runCatching { wm.removeViewImmediate(borderView) }
            runCatching { wm.removeViewImmediate(hud) }
            return
        }

        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "OhoGifRecorder").apply { isDaemon = true }
        }
        gifExecutor = exec
        val pixels = IntArray(targetW * targetH)
        exec.scheduleWithFixedDelay(
            {
                if (!gifRecording.get() || finishLock.get()) return@scheduleWithFixedDelay
                if (frameCount >= MAX_GIF_FRAMES) {
                    mainHandler.post { stopAndSave(save = true) }
                    return@scheduleWithFixedDelay
                }

                val captured = DisplayCaptureHelper.captureDisplay(
                    context = displayCtx,
                    displayId = displayId,
                    cropRect = cropRect,
                    frameScale = if (scale < 0.99f) scale else null,
                    excludeViews = listOf(borderView, hud),
                ) ?: return@scheduleWithFixedDelay

                val frameBmp = if (captured.width != targetW || captured.height != targetH) {
                    val scaled = Bitmap.createScaledBitmap(captured, targetW, targetH, true)
                    captured.recycle()
                    scaled
                } else {
                    captured
                }

                frameBmp.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
                frameBmp.recycle()

                synchronized(encoder) {
                    if (gifRecording.get() && !finishLock.get()) {
                        encoder.addFrame(pixels, GIF_FRAME_DELAY_MS)
                        frameCount++
                    }
                }

                val elapsedSec = (SystemClock.elapsedRealtime() - startMs) / 1000f
                mainHandler.post {
                    statusTv.text = "● %.1fs / 10s".format(elapsedSec)
                }
            },
            80L,
            GIF_FRAME_DELAY_MS.toLong(),
            TimeUnit.MILLISECONDS,
        )
    }

    private fun cancelGifRecording() {
        gifRecording.set(false)
        gifExecutor?.shutdownNow()
        gifExecutor = null
        cleanupGifWindows()
    }

    private fun cleanupGifWindows() {
        val wm = gifWm
        val b = gifBorderView
        val h = gifHudView
        gifBorderView = null
        gifHudView = null
        gifWm = null
        runCatching { if (h != null) wm?.removeViewImmediate(h) }
        runCatching { if (b != null) wm?.removeViewImmediate(b) }
    }

    private fun toClampedCropRect(sel: RectF, dispW: Int, dispH: Int): Rect {
        val l = sel.left.toInt().coerceIn(0, dispW - 8)
        val t = sel.top.toInt().coerceIn(0, dispH - 8)
        val r = sel.right.toInt().coerceIn(l + 8, dispW)
        val b = sel.bottom.toInt().coerceIn(t + 8, dispH)
        return Rect(l, t, r, b)
    }

    private class SelectionCanvasView(
        context: Context,
        private val mode: CaptureMode,
        private val rect: RectF,
        private val screenW: Float,
        private val screenH: Float,
    ) : View(context) {

        private enum class DragMode {
            NONE,
            MOVE,
            RESIZE_TL,
            RESIZE_TR,
            RESIZE_BL,
            RESIZE_BR,
            NEW_BOX,
        }

        private val density = context.resources.displayMetrics.density
        private val minBoxPx = 64f * density
        private val handleHitRadius = 28f * density

        private val scrimPaint = Paint().apply {
            color = 0x88000000.toInt()
            style = Paint.Style.FILL
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (mode == CaptureMode.GIF) 0xFFFF5252.toInt() else Color.WHITE
            strokeWidth = 2f * density
            style = Paint.Style.STROKE
        }
        private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC181A20.toInt()
            style = Paint.Style.FILL
        }
        private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 12f * density
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        private val scrimPath = Path().apply { fillType = Path.FillType.EVEN_ODD }

        private var dragMode = DragMode.NONE
        private var startX = 0f
        private var startY = 0f
        private var origRect = RectF()

        override fun onDraw(canvas: Canvas) {
            scrimPath.reset()
            scrimPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            if (mode == CaptureMode.OVAL) {
                scrimPath.addOval(rect, Path.Direction.CW)
            } else {
                scrimPath.addRect(rect, Path.Direction.CW)
            }
            canvas.drawPath(scrimPath, scrimPaint)

            if (mode == CaptureMode.OVAL) {
                canvas.drawOval(rect, borderPaint)
            } else {
                canvas.drawRect(rect, borderPaint)
            }

            val r = 6f * density
            canvas.drawCircle(rect.left, rect.top, r, handleFill)
            canvas.drawCircle(rect.right, rect.top, r, handleFill)
            canvas.drawCircle(rect.left, rect.bottom, r, handleFill)
            canvas.drawCircle(rect.right, rect.bottom, r, handleFill)

            val sizeText = "${rect.width().toInt()} × ${rect.height().toInt()}"
            val tw = labelText.measureText(sizeText) + 18f * density
            val th = 22f * density
            val labelY = (rect.top - 10f * density).coerceAtLeast(th + 8f * density)
            val labelX = rect.centerX().coerceIn(tw / 2f + 8f, width - tw / 2f - 8f)
            val pill = RectF(labelX - tw / 2f, labelY - th, labelX + tw / 2f, labelY)
            canvas.drawRoundRect(pill, 10f * density, 10f * density, labelBg)
            canvas.drawText(sizeText, labelX, pill.centerY() + 4f * density, labelText)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val x = event.x.coerceIn(0f, screenW)
            val y = event.y.coerceIn(0f, screenH)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = x
                    startY = y
                    origRect = RectF(rect)
                    dragMode = when {
                        hypot(x - rect.left, y - rect.top) <= handleHitRadius -> DragMode.RESIZE_TL
                        hypot(x - rect.right, y - rect.top) <= handleHitRadius -> DragMode.RESIZE_TR
                        hypot(x - rect.left, y - rect.bottom) <= handleHitRadius -> DragMode.RESIZE_BL
                        hypot(x - rect.right, y - rect.bottom) <= handleHitRadius -> DragMode.RESIZE_BR
                        rect.contains(x, y) -> DragMode.MOVE
                        else -> DragMode.NEW_BOX
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = x - startX
                    val dy = y - startY
                    when (dragMode) {
                        DragMode.MOVE -> {
                            val w = origRect.width()
                            val h = origRect.height()
                            val nl = (origRect.left + dx).coerceIn(0f, screenW - w)
                            val nt = (origRect.top + dy).coerceIn(0f, screenH - h)
                            rect.set(nl, nt, nl + w, nt + h)
                        }
                        DragMode.RESIZE_TL -> {
                            rect.left = min(x, origRect.right - minBoxPx).coerceAtLeast(0f)
                            rect.top = min(y, origRect.bottom - minBoxPx).coerceAtLeast(0f)
                        }
                        DragMode.RESIZE_TR -> {
                            rect.right = max(x, origRect.left + minBoxPx).coerceAtMost(screenW)
                            rect.top = min(y, origRect.bottom - minBoxPx).coerceAtLeast(0f)
                        }
                        DragMode.RESIZE_BL -> {
                            rect.left = min(x, origRect.right - minBoxPx).coerceAtLeast(0f)
                            rect.bottom = max(y, origRect.top + minBoxPx).coerceAtMost(screenH)
                        }
                        DragMode.RESIZE_BR -> {
                            rect.right = max(x, origRect.left + minBoxPx).coerceAtMost(screenW)
                            rect.bottom = max(y, origRect.top + minBoxPx).coerceAtMost(screenH)
                        }
                        DragMode.NEW_BOX -> {
                            if (hypot(dx, dy) > 14f * density) {
                                val l = min(startX, x)
                                val r = max(startX, x)
                                val t = min(startY, y)
                                val b = max(startY, y)
                                rect.set(
                                    l,
                                    t,
                                    max(r, l + minBoxPx).coerceAtMost(screenW),
                                    max(b, t + minBoxPx).coerceAtMost(screenH),
                                )
                            }
                        }
                        DragMode.NONE -> Unit
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragMode = DragMode.NONE
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    private class GifBorderOverlayView(
        context: Context,
        private val cropRect: Rect,
    ) : View(context) {
        private val density = context.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE6FF5252.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
        }
        private val outerRect = RectF(
            cropRect.left - 3f * density,
            cropRect.top - 3f * density,
            cropRect.right + 3f * density,
            cropRect.bottom + 3f * density,
        )

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(outerRect, paint)
        }
    }

    companion object {
        private const val GIF_FRAME_DELAY_MS = 125
        private const val MAX_GIF_FRAMES = 80
        private const val MAX_GIF_DIM_PX = 420
    }
}
