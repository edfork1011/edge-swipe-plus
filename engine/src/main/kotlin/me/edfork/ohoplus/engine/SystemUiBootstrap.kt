package me.edfork.ohoplus.engine

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import me.edfork.ohoplus.engine.hook.HookBridge
import me.edfork.ohoplus.engine.hook.WmShellBridge
import me.edfork.ohoplus.rom.RomDetector
import me.edfork.ohoplus.rom.SideGestureHookSpec
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object SystemUiBootstrap {
    const val SYSTEMUI_PACKAGE = "com.android.systemui"
    private const val TAG = "OhoEngineBootstrap"
    private const val MAX_CONSECUTIVE_CRASHES = 3

    private val installed = AtomicBoolean(false)
    private val runtimeInitialized = AtomicBoolean(false)
    private val crashCount = AtomicInteger(0)

    @Volatile
    private var circuitBroken = false

    val isCircuitBroken: Boolean get() = circuitBroken

    @Volatile
    private var controller: OhoEngineController? = null

    fun install(bridge: HookBridge, classLoader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return

        bridge.logInfo(
            TAG,
            "Installing OHO+ engine hook via ${bridge.frameworkName} (api=${bridge.apiVersion})",
        )

        runGuarded(bridge, "installWmShellBridge") {
            WmShellBridge.install(bridge, classLoader)
        }

        val onCreateMethod = runCatching {
            Application::class.java.getDeclaredMethod("onCreate")
        }.getOrElse {
            bridge.logError(TAG, "Failed to locate Application.onCreate", it)
            return
        }

        bridge.hookMethod(onCreateMethod) { invocation ->
            val result = invocation.proceed()
            val app = invocation.thisObject as? Application
            if (app != null && runtimeInitialized.compareAndSet(false, true)) {
                runGuarded(bridge, "onSystemUiCreated") {
                    onSystemUiCreated(bridge, app.applicationContext, classLoader)
                }
            }
            result
        }
    }

    private fun onSystemUiCreated(
        bridge: HookBridge,
        context: Context,
        classLoader: ClassLoader,
    ) {
        val rom = RomDetector.detect()
        val hookSpec = SideGestureHookSpec.forRom(rom)
        bridge.logInfo(
            TAG,
            "SystemUI ready: pkg=${context.packageName}, rom=$rom, targetHook=${hookSpec.className}#${hookSpec.methodName}",
        )

        Handler(Looper.getMainLooper()).post {
            runGuarded(bridge, "startEngineController") {
                if (controller == null && !circuitBroken) {
                    val engine = OhoEngineController(
                        appContext = context,
                        classLoader = classLoader,
                        bridge = bridge,
                        romType = rom,
                    )
                    controller = engine
                    engine.start()
                }
            }
        }
    }

    fun runGuarded(bridge: HookBridge, phase: String, block: () -> Unit) {
        if (circuitBroken) return
        try {
            block()
            crashCount.set(0)
        } catch (t: Throwable) {
            recordError(bridge, phase, t)
        }
    }

    fun recordError(bridge: HookBridge, phase: String, t: Throwable) {
        val count = crashCount.incrementAndGet()
        bridge.logError(TAG, "Engine error in $phase (consecutive=$count/$MAX_CONSECUTIVE_CRASHES)", t)
        if (count >= MAX_CONSECUTIVE_CRASHES) {
            circuitBroken = true
            bridge.logError(TAG, "Engine circuit breaker tripped; disabling engine for this SystemUI session")
            runCatching { controller?.shutdown() }
            controller = null
        }
    }
}
