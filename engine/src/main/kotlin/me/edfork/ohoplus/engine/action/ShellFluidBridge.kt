package me.edfork.ohoplus.engine.action

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import me.edfork.ohoplus.core.shell.ShellFluidContract
import me.edfork.ohoplus.core.shell.ShellFluidRenderModel
import me.edfork.ohoplus.engine.hook.HookBridge
import me.edfork.ohoplus.rom.RomType
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Sends custom shell live notification updates from hooked SystemUI to `me.edfork.ohoplus`
 * on ColorOS devices using sequential single-threaded Binder IPC.
 */
class ShellFluidBridge(
    private val context: Context,
    private val bridge: HookBridge,
    private val romType: RomType,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val tokenSeq = AtomicLong(0L)
    private val ipcExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OhoShellFluidBridge").apply { isDaemon = true }
    }
    private val lock = Any()
    private var pendingDismiss: Runnable? = null

    fun postRunning(model: ShellFluidRenderModel): Long {
        if (romType != RomType.COLOROS) return 0L
        cancelPendingDismiss()
        val token = nextToken()
        val bundle = model.toBundle(token)
        submitPost(bundle)
        return token
    }

    fun postFinished(model: ShellFluidRenderModel, token: Long) {
        if (romType != RomType.COLOROS) return
        cancelPendingDismiss()
        val effectiveToken = if (token != 0L) token else nextToken()
        submitPost(model.toBundle(effectiveToken))

        if (model.autoDismissMs > 0L) {
            val task = Runnable {
                synchronized(lock) {
                    pendingDismiss = null
                }
                submitDismiss(effectiveToken)
            }
            synchronized(lock) {
                pendingDismiss = task
            }
            mainHandler.postDelayed(task, model.autoDismissMs + 150L)
        }
    }

    fun shutdown() {
        cancelPendingDismiss()
        ipcExecutor.shutdownNow()
    }

    private fun submitPost(bundle: Bundle) {
        if (ipcExecutor.isShutdown) return
        ipcExecutor.execute {
            runCatching {
                context.contentResolver.call(CONTENT_URI, ShellFluidContract.METHOD_POST, null, bundle)
            }.onFailure { tr ->
                bridge.logError(TAG, "FluidCloud POST IPC failed", tr)
            }
        }
    }

    private fun submitDismiss(token: Long) {
        if (ipcExecutor.isShutdown) return
        val bundle = Bundle().apply {
            putLong(ShellFluidContract.KEY_TOKEN, token)
        }
        ipcExecutor.execute {
            runCatching {
                context.contentResolver.call(CONTENT_URI, ShellFluidContract.METHOD_DISMISS, null, bundle)
            }.onFailure { tr ->
                bridge.logError(TAG, "FluidCloud DISMISS IPC failed", tr)
            }
        }
    }

    private fun cancelPendingDismiss() {
        val task = synchronized(lock) {
            pendingDismiss.also { pendingDismiss = null }
        }
        if (task != null) {
            mainHandler.removeCallbacks(task)
        }
    }

    private fun nextToken(): Long {
        val next = (System.nanoTime() shl 12) xor tokenSeq.incrementAndGet()
        return if (next == 0L) 1L else next
    }

    private fun ShellFluidRenderModel.toBundle(token: Long): Bundle = Bundle().apply {
        putString(ShellFluidContract.KEY_PHASE, phase.name)
        putString(ShellFluidContract.KEY_CAPSULE, capsuleText)
        putString(ShellFluidContract.KEY_TITLE, title)
        putString(ShellFluidContract.KEY_DETAIL, detail)
        putLong(ShellFluidContract.KEY_AUTO_DISMISS_MS, autoDismissMs)
        putLong(ShellFluidContract.KEY_STALE_TIMEOUT_MS, staleTimeoutMs)
        putLong(ShellFluidContract.KEY_TOKEN, token)
    }

    companion object {
        private const val TAG = "OhoShellFluidBridge"
        private val CONTENT_URI: Uri = Uri.parse("content://${ShellFluidContract.AUTHORITY}")
    }
}
