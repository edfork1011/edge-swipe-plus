package me.edfork.ohoplus.fluidcloud

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import me.edfork.ohoplus.R
import me.edfork.ohoplus.core.shell.ShellFluidFormatter
import me.edfork.ohoplus.core.shell.ShellFluidPhase
import me.edfork.ohoplus.core.shell.ShellFluidRenderModel
import me.edfork.ohoplus.rom.RomDetector
import me.edfork.ohoplus.rom.RomType
import me.edfork.ohoplus.ui.MainActivity
import java.util.concurrent.atomic.AtomicLong

/**
 * Posts Android 16/17 Promoted Live Updates notifications inside `me.edfork.ohoplus`
 * so ColorOS devices render custom Shell command execution states on Fluid Cloud (流体云).
 */
object FluidCloudController {
    const val CHANNEL_ID = "oho_shell_fluid_cloud"
    private const val CHANNEL_NAME = "EdgeSwipe+ 指令流体云"
    private const val NOTIFICATION_TAG = "oho_shell"
    private const val NOTIFICATION_ID = 46101
    const val EXTRA_DISMISS_SHELL_FLUID = "me.edfork.ohoplus.EXTRA_DISMISS_SHELL_FLUID"

    private const val COLOR_PROGRESS = 0xFF0369E8.toInt()
    private const val COLOR_DONE = 0xFF1B8A5A.toInt()
    private const val COLOR_ERROR = 0xFFBA1A1A.toInt()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val generation = AtomicLong(0L)
    private val lock = Any()

    @Volatile
    private var activeToken: Long = 0L

    @Volatile
    private var activePhase: ShellFluidPhase? = null

    private var pendingDismiss: Runnable? = null

    fun isSupportedDevice(): Boolean = RomDetector.detect() == RomType.COLOROS

    fun ensureChannel(context: Context) {
        if (!isSupportedDevice()) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null && existing.importance >= NotificationManager.IMPORTANCE_DEFAULT) {
            return
        }
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "显示自定义 Shell 指令执行中与完成后的 ColorOS 流体云状态"
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            setBypassDnd(false)
        }
        nm.createNotificationChannel(channel)
    }

    fun areNotificationsEnabled(context: Context): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("NewApi")
    fun canPostPromoted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { nm.canPostPromotedNotifications() }.getOrDefault(false)
    }

    fun isReady(context: Context): Boolean =
        isSupportedDevice() &&
            areNotificationsEnabled(context) &&
            (Build.VERSION.SDK_INT < 36 || canPostPromoted(context))

    @SuppressLint("NewApi")
    fun postOrUpdate(context: Context, model: ShellFluidRenderModel, token: Long = 0L) {
        val appCtx = context.applicationContext ?: context
        if (!isSupportedDevice() || !areNotificationsEnabled(appCtx)) {
            return
        }

        ensureChannel(appCtx)
        val nm = appCtx.getSystemService(NotificationManager::class.java) ?: return

        val gen = generation.incrementAndGet()
        activeToken = token
        activePhase = model.phase
        cancelPendingDismiss()

        val dismissDelayMs = if (model.autoDismissMs > 0L) model.autoDismissMs else model.staleTimeoutMs

        val launchIntent = Intent(appCtx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_DISMISS_SHELL_FLUID, true)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            appCtx,
            NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val accentColor = when (model.phase) {
            ShellFluidPhase.PROGRESS -> COLOR_PROGRESS
            ShellFluidPhase.DONE -> COLOR_DONE
            ShellFluidPhase.ERROR -> COLOR_ERROR
        }

        val smallIconRes = when (model.phase) {
            ShellFluidPhase.PROGRESS -> R.drawable.ic_fluid_shell_running
            ShellFluidPhase.DONE -> R.drawable.ic_fluid_shell_done
            ShellFluidPhase.ERROR -> R.drawable.ic_fluid_shell_error
        }

        val builder = Notification.Builder(appCtx, CHANNEL_ID)
            .setSmallIcon(smallIconRes)
            .setContentTitle(model.title.ifBlank { "EdgeSwipe +" })
            .setContentText(model.detail.ifBlank { model.capsuleText })
            .setSubText("EdgeSwipe +")
            // Keep ongoing=true on DONE/ERROR so ColorOS 17 keeps FLAG_PROMOTED_ONGOING during the 3s display window.
            .setOngoing(true)
            .setOnlyAlertOnce(false)
            .setColor(accentColor)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(contentPendingIntent)

        if (dismissDelayMs > 0L) {
            builder.setTimeoutAfter(dismissDelayMs)
        }

        if (Build.VERSION.SDK_INT >= 36) {
            builder.setRequestPromotedOngoing(true)
            builder.setShortCriticalText(model.capsuleText)
            builder.addExtras(
                Bundle().apply {
                    putString("oplusLiveAlertOptions", "{\"isMilestone\":true}")
                },
            )
            when (model.phase) {
                ShellFluidPhase.PROGRESS -> {
                    builder.setStyle(Notification.ProgressStyle().setProgressIndeterminate(true))
                }
                ShellFluidPhase.DONE -> {
                    builder.setStyle(
                        Notification.ProgressStyle()
                            .setProgress(100)
                            .setStyledByProgress(true)
                            .addProgressSegment(
                                Notification.ProgressStyle.Segment(100).setColor(COLOR_DONE),
                            ),
                    )
                }
                ShellFluidPhase.ERROR -> {
                    // StandardStyle ensures ColorOS 17 promotes errors cleanly without requiring ProgressStyle.
                }
            }
        } else {
            when (model.phase) {
                ShellFluidPhase.PROGRESS -> builder.setProgress(100, 0, true)
                ShellFluidPhase.DONE -> builder.setProgress(100, 100, false)
                ShellFluidPhase.ERROR -> builder.setProgress(0, 0, false)
            }
        }

        nm.notify(NOTIFICATION_TAG, NOTIFICATION_ID, builder.build())

        if (dismissDelayMs > 0L) {
            scheduleDismiss(appCtx, gen, dismissDelayMs)
        }
    }

    fun dismiss(context: Context, expectedToken: Long = 0L) {
        val appCtx = context.applicationContext ?: context
        if (expectedToken != 0L && activeToken != expectedToken) {
            return
        }
        generation.incrementAndGet()
        activeToken = 0L
        activePhase = null
        cancelPendingDismiss()
        appCtx.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_TAG, NOTIFICATION_ID)
    }

    fun dismissIfCompleted(context: Context) {
        val phase = activePhase ?: return
        if (phase == ShellFluidPhase.DONE || phase == ShellFluidPhase.ERROR) {
            dismiss(context, expectedToken = 0L)
        }
    }

    fun sendDemoSequence(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (!isSupportedDevice() || !areNotificationsEnabled(appCtx)) return
        val demoToken = System.nanoTime().let { if (it == 0L) 1L else it }
        postOrUpdate(
            appCtx,
            ShellFluidRenderModel(
                phase = ShellFluidPhase.PROGRESS,
                capsuleText = "演示执行中",
                title = "ColorOS 流体云演示",
                detail = "正在模拟执行自定义 Shell 指令…",
                autoDismissMs = 0L,
                staleTimeoutMs = 10_000L,
            ),
            token = demoToken,
        )
        mainHandler.postDelayed(
            {
                if (activeToken == demoToken) {
                    postOrUpdate(
                        appCtx,
                        ShellFluidRenderModel(
                            phase = ShellFluidPhase.DONE,
                            capsuleText = "演示完成",
                            title = "指令执行完成",
                            detail = "模拟输出 · 3 秒后无操作自动消失",
                            autoDismissMs = ShellFluidFormatter.DONE_DISMISS_MS,
                            staleTimeoutMs = 0L,
                        ),
                        token = demoToken,
                    )
                }
            },
            1_400L,
        )
    }

    private fun cancelPendingDismiss() {
        val task = synchronized(lock) {
            pendingDismiss.also { pendingDismiss = null }
        }
        if (task != null) {
            mainHandler.removeCallbacks(task)
        }
    }

    private fun scheduleDismiss(context: Context, expectedGen: Long, delayMs: Long) {
        val task = Runnable {
            if (generation.get() == expectedGen) {
                synchronized(lock) {
                    pendingDismiss = null
                }
                activeToken = 0L
                activePhase = null
                context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_TAG, NOTIFICATION_ID)
            }
        }
        synchronized(lock) {
            pendingDismiss = task
        }
        mainHandler.postDelayed(task, delayMs)
    }
}
