package me.edfork.ohoplus.engine.action

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import me.edfork.ohoplus.core.model.OhoConfig
import me.edfork.ohoplus.core.model.ShellCommandPreset
import me.edfork.ohoplus.core.shell.ShellFluidFormatter
import me.edfork.ohoplus.engine.hook.HookBridge
import me.edfork.ohoplus.ipc.IShellExecService
import me.edfork.ohoplus.rom.RomType
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Executes `CUSTOM_SHELL` action presets from `com.android.systemui` by binding on-demand
 * to `me.edfork.ohoplus/.service.ShellExecService`, with optional pure-View confirmation dialog
 * and Toast result feedback.
 */
class ShellCommandClient(
    private val context: Context,
    private val bridge: HookBridge,
    private val romType: RomType,
    private val configProvider: () -> OhoConfig,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fluidBridge = ShellFluidBridge(context, bridge, romType)
    private val executor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "OhoShellClient").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)

    @Volatile
    private var activeConfirmOverlay: View? = null

    @Volatile
    private var activeWindowManager: WindowManager? = null

    fun executeAction(argument: String, displayId: Int) {
        if (closed.get()) return
        val preset = resolvePreset(argument)
        if (preset == null || preset.command.isBlank()) {
            showToast("未找到绑定的 Shell 指令预设")
            bridge.logInfo(TAG, "CUSTOM_SHELL preset not found for argument='$argument'")
            return
        }
        if (preset.confirmBeforeRun) {
            mainHandler.post { showConfirmationOverlay(preset, displayId) }
        } else {
            runPresetAsync(preset)
        }
    }

    fun shutdown() {
        if (!closed.compareAndSet(false, true)) return
        mainHandler.post { dismissConfirmationOverlay() }
        fluidBridge.shutdown()
        executor.shutdownNow()
    }

    private fun resolvePreset(argument: String): ShellCommandPreset? {
        val trimmed = argument.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("cmd:")) {
            val inlineCmd = trimmed.removePrefix("cmd:").trim()
            if (inlineCmd.isEmpty()) return null
            return ShellCommandPreset(
                id = "inline",
                name = "Quick Shell",
                command = inlineCmd,
                useRoot = false,
                confirmBeforeRun = true,
                showOutputToast = true,
            )
        }
        return configProvider().shellPresets.firstOrNull { it.id == trimmed }
    }

    private fun showConfirmationOverlay(preset: ShellCommandPreset, displayId: Int) {
        if (closed.get()) return
        dismissConfirmationOverlay()

        val displayCtx = runCatching {
            val dm = context.getSystemService(android.hardware.display.DisplayManager::class.java)
            val disp = dm?.getDisplay(displayId)
            if (disp != null && disp.displayId != android.view.Display.DEFAULT_DISPLAY) {
                context.createDisplayContext(disp)
            } else {
                context
            }
        }.getOrDefault(context)

        val wm = displayCtx.getSystemService(WindowManager::class.java) ?: return
        val dm = displayCtx.resources.displayMetrics
        val density = dm.density
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()

        val root = object : FrameLayout(displayCtx) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismissConfirmationOverlay()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(0x55000000)
            setOnClickListener { dismissConfirmationOverlay() }
        }

        val cardWidth = (dm.widthPixels * 0.86f).toInt().coerceIn(dp(260), dp(420))
        val card = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(16))
            isClickable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(0xF51E2025.toInt())
                setStroke(dp(1), 0x33FFFFFF)
            }
        }

        val titleRow = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(displayCtx).apply {
            text = preset.name
            textSize = 17f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val badgeTv = TextView(displayCtx).apply {
            text = if (preset.useRoot) "ROOT (uid=0)" else "普通 Shell"
            textSize = 11f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(if (preset.useRoot) 0xFFD32F2F.toInt() else 0xFF1976D2.toInt())
            }
        }
        titleRow.addView(titleTv)
        titleRow.addView(badgeTv)
        card.addView(titleRow)

        val subtitleTv = TextView(displayCtx).apply {
            text = "确认执行以下 Shell 指令？"
            textSize = 12f
            setTextColor(0xAAFFFFFF.toInt())
            setPadding(0, dp(6), 0, dp(10))
        }
        card.addView(subtitleTv)

        val scroll = ScrollView(displayCtx).apply {
            isVerticalScrollBarEnabled = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(0xFF111317.toInt())
                setStroke(dp(1), 0x22FFFFFF)
            }
        }
        val cmdTv = TextView(displayCtx).apply {
            text = preset.command
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFFCCE7FF.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        scroll.addView(cmdTv)
        card.addView(
            scroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(120)).apply {
                bottomMargin = dp(14)
            },
        )

        val btnRow = LinearLayout(displayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val cancelBtn = Button(displayCtx).apply {
            text = "取消"
            isAllCaps = false
            setTextColor(0xDDFFFFFF.toInt())
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(0x28FFFFFF)
            }
            setOnClickListener { dismissConfirmationOverlay() }
        }
        val runBtn = Button(displayCtx).apply {
            text = if (preset.useRoot) "Root 执行" else "立即执行"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setPadding(dp(18), dp(8), dp(18), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(if (preset.useRoot) 0xFFD32F2F.toInt() else 0xFF1E88E5.toInt())
            }
            setOnClickListener {
                dismissConfirmationOverlay()
                runPresetAsync(preset)
            }
        }
        btnRow.addView(
            cancelBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(10)
            },
        )
        btnRow.addView(
            runBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        card.addView(btnRow)

        root.addView(
            card,
            FrameLayout.LayoutParams(cardWidth, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        root.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                dismissConfirmationOverlay()
                true
            } else {
                false
            }
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            TYPE_NAVIGATION_BAR_PANEL,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT,
        ).apply {
            dimAmount = 0.45f
            gravity = Gravity.CENTER
            title = "OHO+ Shell Confirm"
        }

        runCatching {
            wm.addView(root, lp)
            activeConfirmOverlay = root
            activeWindowManager = wm
        }.onFailure { tr ->
            bridge.logError(TAG, "Failed to show confirmation overlay", tr)
        }
    }

    private fun dismissConfirmationOverlay() {
        val overlay = activeConfirmOverlay ?: return
        val wm = activeWindowManager
        activeConfirmOverlay = null
        activeWindowManager = null
        runCatching { wm?.removeViewImmediate(overlay) }
    }

    private fun runPresetAsync(preset: ShellCommandPreset) {
        if (closed.get()) return
        executor.execute {
            val fluidActive = romType == RomType.COLOROS && preset.fluidCloudEnabled
            val fluidToken = if (fluidActive) {
                fluidBridge.postRunning(ShellFluidFormatter.formatRunning(preset))
            } else {
                0L
            }
            val startMs = SystemClock.elapsedRealtime()
            val result = executeViaService(preset)
            if (fluidActive) {
                val durationMs = result.getLong("durationMs", SystemClock.elapsedRealtime() - startMs)
                val finishedModel = ShellFluidFormatter.formatResult(
                    preset = preset,
                    exitCode = result.getInt("exitCode", -1),
                    stdout = result.getString("stdout", ""),
                    stderr = result.getString("stderr", ""),
                    timedOut = result.getBoolean("timedOut", false),
                    durationMs = durationMs,
                )
                fluidBridge.postFinished(finishedModel, fluidToken)
            }
            if (preset.showOutputToast) {
                showToast(formatToastMessage(preset, result))
            }
        }
    }

    private fun executeViaService(preset: ShellCommandPreset): Bundle {
        val latch = CountDownLatch(1)
        var service: IShellExecService? = null
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = IShellExecService.Stub.asInterface(binder)
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }

        val intent = Intent().apply {
            component = ComponentName(SERVICE_PACKAGE, SERVICE_CLASS)
        }
        val bound = runCatching {
            context.bindService(intent, conn, Context.BIND_AUTO_CREATE)
        }.getOrElse { tr ->
            bridge.logError(TAG, "bindService failed for ShellExecService", tr)
            return Bundle().apply {
                putInt("exitCode", -1)
                putString("stderr", "绑定 ShellExecService 失败: ${tr.message}")
            }
        }

        if (!bound) {
            runCatching { context.unbindService(conn) }
            return Bundle().apply {
                putInt("exitCode", -1)
                putString("stderr", "无法绑定 OHO+ ShellExecService")
            }
        }

        return try {
            val connected = latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            val remote = service
            if (!connected || remote == null) {
                Bundle().apply {
                    putInt("exitCode", -1)
                    putString("stderr", "连接 ShellExecService 超时")
                }
            } else {
                remote.execute(preset.command, preset.useRoot, preset.timeoutMs)
            }
        } catch (tr: Throwable) {
            bridge.logError(TAG, "IShellExecService.execute failed for ${preset.name}", tr)
            Bundle().apply {
                putInt("exitCode", -1)
                putString("stderr", tr.message ?: tr.javaClass.simpleName)
            }
        } finally {
            runCatching { context.unbindService(conn) }
        }
    }

    private fun formatToastMessage(preset: ShellCommandPreset, result: Bundle): String {
        val exitCode = result.getInt("exitCode", -1)
        val timedOut = result.getBoolean("timedOut", false)
        val stdout = result.getString("stdout", "").trim()
        val stderr = result.getString("stderr", "").trim()

        val body = when {
            timedOut -> stderr.ifEmpty { "执行超时" }
            stdout.isNotEmpty() -> stdout
            stderr.isNotEmpty() -> stderr
            exitCode == 0 -> "执行成功"
            else -> "执行失败"
        }.replace('\n', ' ')

        val clipped = if (body.length > MAX_TOAST_BODY_CHARS) {
            body.take(MAX_TOAST_BODY_CHARS) + "..."
        } else {
            body
        }
        return if (timedOut) {
            "[${preset.name}] 超时: $clipped"
        } else {
            "[${preset.name}] exit=$exitCode: $clipped"
        }
    }

    private fun showToast(message: String) {
        mainHandler.post {
            runCatching {
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val TAG = "OhoShellClient"
        private const val SERVICE_PACKAGE = "me.edfork.ohoplus"
        private const val SERVICE_CLASS = "me.edfork.ohoplus.service.ShellExecService"
        private const val BIND_TIMEOUT_MS = 4_000L
        private const val MAX_TOAST_BODY_CHARS = 140
        private const val TYPE_NAVIGATION_BAR_PANEL = 2024
    }
}
