package me.edfork.ohoplus.engine.config

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import me.edfork.ohoplus.core.model.OhoConfig
import me.edfork.ohoplus.core.model.OhoConfigJson
import me.edfork.ohoplus.engine.SystemUiBootstrap
import me.edfork.ohoplus.engine.hook.HookBridge
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class EngineConfigStore(
    private val context: Context,
    private val bridge: HookBridge,
) {
    private val handlerThread = HandlerThread("OhoEngineBg").apply { start() }
    val backgroundHandler: Handler = Handler(handlerThread.looper)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val stopped = AtomicBoolean(false)
    private val hasLoadedOnce = AtomicBoolean(false)
    private val latestConfig = AtomicReference(OhoConfig())
    private val pendingStatus = AtomicReference<Bundle?>(null)
    private var lastStatusReportMs = 0L

    private var listener: ((OhoConfig) -> Unit)? = null
    private var contentObserver: ContentObserver? = null
    private var appEventsReceiver: BroadcastReceiver? = null

    private val reportRunnable = Runnable {
        if (stopped.get()) return@Runnable
        val bundle = pendingStatus.getAndSet(null) ?: return@Runnable
        runCatching {
            context.contentResolver.call(CONTENT_URI, METHOD_REPORT_ENGINE_STATUS, null, bundle)
        }
    }

    fun currentConfig(): OhoConfig = latestConfig.get()

    fun start(onConfigUpdated: (OhoConfig) -> Unit) {
        listener = onConfigUpdated
        registerObserver()
        registerReceivers()
        // Emit default immediately so handles can attach even before Direct Boot unlock, then fetch live config.
        mainHandler.post {
            if (!stopped.get()) {
                listener?.invoke(latestConfig.get())
            }
        }
        scheduleLoad(delayMs = 0L, attempt = 0)
    }

    fun requestReload() {
        scheduleLoad(delayMs = 0L, attempt = 0)
    }

    fun reportStatus(statusBundle: Bundle) {
        if (stopped.get()) return
        pendingStatus.set(Bundle(statusBundle))
        backgroundHandler.removeCallbacks(reportRunnable)
        val now = android.os.SystemClock.uptimeMillis()
        val delay = if (now - lastStatusReportMs < STATUS_THROTTLE_MS) 150L else 0L
        lastStatusReportMs = now
        backgroundHandler.postDelayed(reportRunnable, delay)
    }

    fun shutdown() {
        if (!stopped.compareAndSet(false, true)) return
        backgroundHandler.removeCallbacksAndMessages(null)
        mainHandler.removeCallbacksAndMessages(null)
        contentObserver?.let { observer ->
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
        contentObserver = null
        appEventsReceiver?.let { receiver ->
            runCatching { context.unregisterReceiver(receiver) }
        }
        appEventsReceiver = null
        listener = null
        handlerThread.quitSafely()
    }

    private fun registerObserver() {
        contentObserver?.let { existing ->
            runCatching { context.contentResolver.unregisterContentObserver(existing) }
        }
        val observer = object : ContentObserver(backgroundHandler) {
            override fun onChange(selfChange: Boolean) {
                loadAsync(attempt = 0)
            }

            override fun onChange(selfChange: Boolean, uri: Uri?) {
                if (uri != null && uri.path?.startsWith("/status") == true) return
                loadAsync(attempt = 0)
            }
        }
        contentObserver = observer
        runCatching {
            context.contentResolver.registerContentObserver(CONTENT_URI, false, observer)
        }.onFailure {
            bridge.logError(TAG, "Failed to register ConfigProvider observer", it)
        }
    }

    private fun registerReceivers() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (stopped.get() || intent == null) return
                when (intent.action) {
                    Intent.ACTION_USER_UNLOCKED -> {
                        bridge.logInfo(TAG, "User unlocked; reloading OHO+ config")
                        registerObserver()
                        scheduleLoad(delayMs = 200L, attempt = 0)
                    }
                    Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REPLACED -> {
                        if (intent.data?.schemeSpecificPart == APP_PACKAGE) {
                            bridge.logInfo(TAG, "OHO+ Rebuild package event; reloading config")
                            registerObserver()
                            scheduleLoad(delayMs = 300L, attempt = 0)
                        }
                    }
                }
            }
        }
        appEventsReceiver = receiver

        val unlockFilter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
        val pkgFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Context.RECEIVER_EXPORTED
        } else {
            0
        }
        runCatching { context.registerReceiver(receiver, unlockFilter, flags) }
        runCatching { context.registerReceiver(receiver, pkgFilter, flags) }
    }

    private fun scheduleLoad(delayMs: Long, attempt: Int) {
        if (stopped.get()) return
        backgroundHandler.postDelayed({ loadAsync(attempt) }, delayMs)
    }

    private fun loadAsync(attempt: Int) {
        if (stopped.get()) return
        SystemUiBootstrap.runGuarded(bridge, "loadConfig") {
            val result = runCatching {
                context.contentResolver.call(CONTENT_URI, METHOD_GET_CONFIG, null, null)
            }.getOrNull()
            val rawJson = result?.getString(KEY_CONFIG_JSON)
            if (!rawJson.isNullOrBlank()) {
                val decoded = runCatching { OhoConfigJson.decode(rawJson) }.getOrElse {
                    bridge.logError(TAG, "Failed to decode OhoConfig JSON; keeping previous", it)
                    return@runGuarded
                }
                val prev = latestConfig.getAndSet(decoded)
                val first = !hasLoadedOnce.getAndSet(true)
                if (first || prev != decoded) {
                    mainHandler.post {
                        if (!stopped.get()) {
                            listener?.invoke(decoded)
                        }
                    }
                }
            } else if (attempt < RETRY_DELAYS_MS.size) {
                val nextDelay = RETRY_DELAYS_MS[attempt]
                bridge.logInfo(TAG, "ConfigProvider not ready (attempt=${attempt + 1}); retrying in ${nextDelay}ms")
                scheduleLoad(nextDelay, attempt + 1)
            }
        }
    }

    companion object {
        private const val TAG = "OhoConfigStore"
        private const val APP_PACKAGE = "me.edfork.ohoplus"
        private const val AUTHORITY = "me.edfork.ohoplus.config"
        val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY")
        private const val METHOD_GET_CONFIG = "get_config"
        private const val METHOD_REPORT_ENGINE_STATUS = "report_engine_status"
        private const val KEY_CONFIG_JSON = "config_json"
        private const val STATUS_THROTTLE_MS = 120L
        private val RETRY_DELAYS_MS = longArrayOf(2_000L, 5_000L, 15_000L)
    }
}
