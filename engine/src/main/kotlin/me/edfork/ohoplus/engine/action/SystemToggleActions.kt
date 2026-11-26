package me.edfork.ohoplus.engine.action

import android.app.NotificationManager
import android.app.UiModeManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Handler
import android.os.Looper
import android.os.ServiceManager
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.IWindowManager
import android.view.WindowManager
import android.widget.Toast
import me.edfork.ohoplus.engine.hook.HookBridge
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

class SystemToggleActions(
    private val context: Context,
    private val bgHandler: Handler,
    private val bridge: HookBridge,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cameraManager: CameraManager? by lazy {
        context.getSystemService(CameraManager::class.java)
    }

    @Volatile
    private var torchEnabled: Boolean = false
    private var torchCameraId: String? = null
    private var torchCallbackRegistered = false

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (torchCameraId == null || cameraId == torchCameraId) {
                torchEnabled = enabled
            }
        }
    }

    fun start() {
        val cm = cameraManager ?: return
        torchCameraId = findTorchCameraId(cm)
        if (!torchCallbackRegistered) {
            runCatching {
                cm.registerTorchCallback(torchCallback, bgHandler)
                torchCallbackRegistered = true
            }
        }
    }

    fun shutdown() {
        if (torchCallbackRegistered) {
            runCatching { cameraManager?.unregisterTorchCallback(torchCallback) }
            torchCallbackRegistered = false
        }
    }

    fun toggleFlashlight() {
        val cm = cameraManager ?: return
        val camId = torchCameraId ?: findTorchCameraId(cm) ?: return
        torchCameraId = camId
        val next = !torchEnabled
        runCatching {
            cm.setTorchMode(camId, next)
            torchEnabled = next
        }.onFailure {
            bridge.logError(TAG, "setTorchMode($next) failed", it)
        }
    }

    fun toggleAutoRotation() {
        val cr = context.contentResolver
        val current = Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
        val next = if (current == 0) 1 else 0
        runCatching {
            Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, next)
            val wm = getWindowManagerService()
            if (next == 1) {
                wm?.thawRotation()
            } else {
                val rot = currentRotation()
                wm?.freezeRotation(rot)
            }
        }.onFailure {
            bridge.logError(TAG, "toggleAutoRotation failed", it)
        }
    }

    fun rotateRelative(step: Int) {
        val cr = context.contentResolver
        val nextRotation = (currentRotation() + step + 4) % 4
        runCatching {
            Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
            Settings.System.putInt(cr, Settings.System.USER_ROTATION, nextRotation)
            getWindowManagerService()?.freezeRotation(nextRotation)
        }.onFailure {
            bridge.logError(TAG, "rotateRelative($step) failed", it)
        }
    }

    fun toggleBluetooth() {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        runCatching {
            val enabled = adapter.isEnabled
            val methodName = if (enabled) "disable" else "enable"
            adapter.javaClass.getMethod(methodName).invoke(adapter)
        }.onFailure {
            bridge.logError(TAG, "toggleBluetooth failed", it)
        }
    }

    fun toggleWifi() {
        val wm = context.getSystemService(WifiManager::class.java) ?: return
        runCatching {
            val enabled = wm.isWifiEnabled
            val method = wm.javaClass.getMethod("setWifiEnabled", Boolean::class.javaPrimitiveType)
            method.invoke(wm, !enabled)
        }.onFailure {
            bridge.logError(TAG, "toggleWifi failed", it)
        }
    }

    fun toggleHotspot() {
        val wm = context.getSystemService(WifiManager::class.java)
        val apEnabled = runCatching {
            val m = wm?.javaClass?.getMethod("isWifiApEnabled")
            (m?.invoke(wm) as? Boolean) == true
        }.getOrDefault(false)

        val tetheringSvc = context.getSystemService("tethering")
        if (tetheringSvc != null) {
            val tetheringCls = tetheringSvc.javaClass
            if (apEnabled) {
                val stopped = runCatching {
                    tetheringCls.getMethod("stopTethering", Int::class.javaPrimitiveType)
                        .invoke(tetheringSvc, TETHERING_WIFI)
                    true
                }.getOrDefault(false)
                if (stopped) return
            } else {
                val started = runCatching {
                    val reqClass = Class.forName("android.net.TetheringManager\$TetheringRequest", false, context.classLoader)
                    val builderClass = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder", false, context.classLoader)
                    val builder = builderClass.getConstructor(Int::class.javaPrimitiveType).newInstance(TETHERING_WIFI)
                    val request = builderClass.getMethod("build").invoke(builder)
                    val cbInterface = Class.forName("android.net.TetheringManager\$StartTetheringCallback", false, context.classLoader)
                    val cbProxy = Proxy.newProxyInstance(
                        context.classLoader,
                        arrayOf(cbInterface),
                    ) { _, _, _ -> null }
                    val executor = Executor { r -> bgHandler.post(r) }
                    tetheringCls.getMethod(
                        "startTethering",
                        reqClass,
                        Executor::class.java,
                        cbInterface,
                    ).invoke(tetheringSvc, request, executor, cbProxy)
                    true
                }.getOrDefault(false)
                if (started) return
            }
        }

        // ConnectivityManager fallback for older frameworks
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (cm != null) {
            runCatching {
                if (apEnabled) {
                    cm.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType)
                        .invoke(cm, TETHERING_WIFI)
                }
            }
        }
    }

    fun toggleMobileData() {
        val tm = context.getSystemService(TelephonyManager::class.java) ?: return
        runCatching {
            val isEnabled = (tm.javaClass.getMethod("isDataEnabled").invoke(tm) as? Boolean) == true
            val reasonMethod = runCatching {
                tm.javaClass.getMethod(
                    "setDataEnabledForReason",
                    Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType,
                )
            }.getOrNull()
            if (reasonMethod != null) {
                reasonMethod.invoke(tm, DATA_ENABLED_REASON_USER, !isEnabled)
            } else {
                tm.javaClass.getMethod("setDataEnabled", Boolean::class.javaPrimitiveType)
                    .invoke(tm, !isEnabled)
            }
        }.onFailure {
            bridge.logError(TAG, "toggleMobileData failed", it)
        }
    }

    fun toggleAirplaneMode() {
        val cr = context.contentResolver
        val isOn = Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        val next = !isOn

        val cm = context.getSystemService(ConnectivityManager::class.java)
        val cmHandled = runCatching {
            cm?.javaClass?.getMethod("setAirplaneMode", Boolean::class.javaPrimitiveType)
                ?.invoke(cm, next)
            true
        }.getOrDefault(false)
        if (cmHandled) return

        runCatching {
            Settings.Global.putInt(cr, Settings.Global.AIRPLANE_MODE_ON, if (next) 1 else 0)
            val intent = Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED).apply {
                putExtra("state", next)
            }
            context.sendBroadcast(intent)
        }.onFailure {
            bridge.logError(TAG, "toggleAirplaneMode fallback failed", it)
        }
    }

    fun toggleNfc() {
        val nfc = runCatching { NfcAdapter.getDefaultAdapter(context) }.getOrNull() ?: return
        runCatching {
            val enabled = nfc.isEnabled
            val methodName = if (enabled) "disable" else "enable"
            nfc.javaClass.getMethod(methodName).invoke(nfc)
        }.onFailure {
            bridge.logError(TAG, "toggleNfc failed", it)
        }
    }

    fun cycleSoundMode() {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val nextMode = when (am.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        runCatching {
            am.ringerMode = nextMode
        }.onFailure {
            bridge.logError(TAG, "cycleSoundMode failed", it)
        }
    }

    fun toggleDarkMode() {
        val uiMode = context.getSystemService(UiModeManager::class.java) ?: return
        runCatching {
            val isNight = (context.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            val next = !isNight
            val setActivated = runCatching {
                uiMode.javaClass.getMethod("setNightModeActivated", Boolean::class.javaPrimitiveType)
            }.getOrNull()
            if (setActivated != null) {
                setActivated.invoke(uiMode, next)
            } else {
                uiMode.nightMode = if (next) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO
            }
        }.onFailure {
            bridge.logError(TAG, "toggleDarkMode failed", it)
        }
    }

    fun toggleDndMode() {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            val next = if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL) {
                NotificationManager.INTERRUPTION_FILTER_PRIORITY
            } else {
                NotificationManager.INTERRUPTION_FILTER_ALL
            }
            nm.setInterruptionFilter(next)
        }.onFailure {
            bridge.logError(TAG, "toggleDndMode failed", it)
        }
    }

    fun toggleColorInversion() {
        val cr = context.contentResolver
        runCatching {
            val current = Settings.Secure.getInt(cr, KEY_ACCESSIBILITY_DISPLAY_INVERSION_ENABLED, 0)
            Settings.Secure.putInt(cr, KEY_ACCESSIBILITY_DISPLAY_INVERSION_ENABLED, if (current == 0) 1 else 0)
        }.onFailure {
            bridge.logError(TAG, "toggleColorInversion failed", it)
        }
    }

    fun getScreenTimeoutMs(): Int = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 60_000)
    }.getOrDefault(60_000)

    fun setScreenTimeoutMs(timeoutMs: Int): Boolean = runCatching {
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, timeoutMs)
        true
    }.getOrDefault(false)

    fun getScreenBrightness(): Int = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
    }.getOrDefault(128).coerceIn(1, 255)

    fun setScreenBrightness(value: Int) {
        val clamped = value.coerceIn(1, 255)
        runCatching {
            val cr = context.contentResolver
            Settings.System.putInt(
                cr,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
            )
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, clamped)
        }.onFailure {
            bridge.logError(TAG, "setScreenBrightness($clamped) failed", it)
        }
    }

    fun isWifiEnabled(): Boolean = runCatching {
        context.getSystemService(WifiManager::class.java)?.isWifiEnabled == true
    }.getOrDefault(false)

    fun isBluetoothEnabled(): Boolean = runCatching {
        context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    }.getOrDefault(false)

    fun isFlashlightEnabled(): Boolean = torchEnabled

    fun isAutoRotationEnabled(): Boolean = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
    }.getOrDefault(false)

    fun isDarkModeEnabled(): Boolean =
        (context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    fun isDndEnabled(): Boolean = runCatching {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return@runCatching false
        nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
    }.getOrDefault(false)

    fun ringerModeLabel(): String = runCatching {
        val am = context.getSystemService(AudioManager::class.java) ?: return@runCatching "声音"
        when (am.ringerMode) {
            AudioManager.RINGER_MODE_VIBRATE -> "振动"
            AudioManager.RINGER_MODE_SILENT -> "静音"
            else -> "响铃"
        }
    }.getOrDefault("声音")

    fun cycleScreenTimeout() {
        val cr = context.contentResolver
        runCatching {
            val cur = Settings.System.getInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, 60_000)
            val idx = TIMEOUT_PRESETS_MS.indexOfFirst { it > cur }
            val next = if (idx >= 0) TIMEOUT_PRESETS_MS[idx] else TIMEOUT_PRESETS_MS.first()
            Settings.System.putInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, next)
            val label = if (next >= 60_000) "${next / 60_000} min" else "${next / 1_000} sec"
            mainHandler.post {
                Toast.makeText(context, "Screen timeout: $label", Toast.LENGTH_SHORT).show()
            }
        }.onFailure {
            bridge.logError(TAG, "cycleScreenTimeout failed", it)
        }
    }

    private fun currentRotation(): Int {
        val displayRot = runCatching {
            context.getSystemService(android.hardware.display.DisplayManager::class.java)
                ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
                ?.rotation
        }.getOrNull()
        return displayRot ?: Settings.System.getInt(context.contentResolver, Settings.System.USER_ROTATION, 0)
    }

    private fun findTorchCameraId(cm: CameraManager): String? = runCatching {
        for (id in cm.cameraIdList) {
            val chars = cm.getCameraCharacteristics(id)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            if (hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK) {
                return id
            }
        }
        cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }.getOrNull()

    private fun getWindowManagerService(): IWindowManager? = runCatching {
        IWindowManager.Stub.asInterface(ServiceManager.getService("window"))
    }.getOrNull()

    companion object {
        private const val TAG = "OhoSystemToggles"
        private const val TETHERING_WIFI = 0
        private const val DATA_ENABLED_REASON_USER = 0
        private const val KEY_ACCESSIBILITY_DISPLAY_INVERSION_ENABLED = "accessibility_display_inversion_enabled"
        private val TIMEOUT_PRESETS_MS = intArrayOf(30_000, 60_000, 120_000, 300_000, 600_000, 1_800_000)
    }
}
