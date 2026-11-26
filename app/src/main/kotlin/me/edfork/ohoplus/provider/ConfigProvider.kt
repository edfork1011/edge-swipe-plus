package me.edfork.ohoplus.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.edfork.ohoplus.core.model.ActionBinding
import me.edfork.ohoplus.core.model.ActionId
import me.edfork.ohoplus.core.model.AnimationConfig
import me.edfork.ohoplus.core.model.OhoConfig
import me.edfork.ohoplus.core.model.OhoConfigJson
import me.edfork.ohoplus.core.model.ProfileGeometryConfig

@Serializable
data class EngineStatusSnapshot(
    val reported: Boolean = false,
    val active: Boolean = false,
    val framework: String = "Waiting for SystemUI",
    val rom: String = "Unknown",
    val hooked: Boolean = false,
    val hookTarget: String = "None",
    val inputMonitor: String = "Inactive",
    val displaysSummary: String = "None",
    val handleCount: Int = 0,
    val temporarilyHidden: Boolean = false,
    val lastGesture: String = "None",
    val circuitBroken: Boolean = false,
    val foregroundPackage: String = "Unknown",
    val sceneSummary: String = "None",
    val updatedAtMs: Long = 0L,
)

class ConfigProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return Bundle.EMPTY
        if (!isAuthorizedCaller(ctx)) {
            throw SecurityException("Unauthorized caller UID=${Binder.getCallingUid()}")
        }
        val result = Bundle()
        when (method) {
            METHOD_GET_CONFIG -> {
                result.putString(KEY_CONFIG_JSON, loadConfigJson(ctx))
            }
            METHOD_SAVE_CONFIG -> {
                val json = extras?.getString(KEY_CONFIG_JSON) ?: arg
                if (!json.isNullOrBlank()) {
                    val validated = OhoConfigJson.decode(json)
                    saveConfig(ctx, validated)
                    result.putBoolean(KEY_OK, true)
                }
            }
            METHOD_REPORT_ENGINE_STATUS -> {
                if (extras != null) {
                    val snapshot = EngineStatusSnapshot(
                        reported = true,
                        active = extras.getBoolean("active", false),
                        framework = extras.getString("framework", "Unknown"),
                        rom = extras.getString("rom", "Unknown"),
                        hooked = extras.getBoolean("hooked", false),
                        hookTarget = extras.getString("hook_target", "None"),
                        inputMonitor = extras.getString("input_monitor", "Inactive"),
                        displaysSummary = extras.getString("displays_summary", "None"),
                        handleCount = extras.getInt("handle_count", 0),
                        temporarilyHidden = extras.getBoolean("temporarily_hidden", false),
                        lastGesture = extras.getString("last_gesture", "None"),
                        circuitBroken = extras.getBoolean("circuit_broken", false),
                        foregroundPackage = extras.getString("fg_pkg", "Unknown"),
                        sceneSummary = extras.getString("scene_summary", "None"),
                        updatedAtMs = System.currentTimeMillis(),
                    )
                    saveEngineStatus(ctx, snapshot)
                    result.putBoolean(KEY_OK, true)
                }
            }
            METHOD_GET_ENGINE_STATUS -> {
                result.putString(
                    KEY_STATUS_JSON,
                    statusJson.encodeToString(EngineStatusSnapshot.serializer(), loadEngineStatus(ctx)),
                )
            }
        }
        return result
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String = "application/json"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    private fun isAuthorizedCaller(ctx: Context): Boolean {
        val callingUid = Binder.getCallingUid()
        if (callingUid == Process.myUid() || callingUid == Process.SYSTEM_UID) {
            return true
        }
        val sysUiUid = runCatching {
            ctx.packageManager.getPackageUid("com.android.systemui", 0)
        }.getOrDefault(-1)
        return sysUiUid != -1 && callingUid == sysUiUid
    }

    companion object {
        const val AUTHORITY = "me.edfork.ohoplus.config"
        val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY")
        val CONTENT_URI_STATUS: Uri = Uri.parse("content://$AUTHORITY/status")
        const val METHOD_GET_CONFIG = "get_config"
        const val METHOD_SAVE_CONFIG = "save_config"
        const val METHOD_REPORT_ENGINE_STATUS = "report_engine_status"
        const val METHOD_GET_ENGINE_STATUS = "get_engine_status"
        const val KEY_CONFIG_JSON = "config_json"
        const val KEY_STATUS_JSON = "status_json"
        const val KEY_OK = "ok"
        private const val PREFS_NAME = "oho_config_prefs"
        private const val KEY_STORED_JSON = "oho_config_v1"
        private const val KEY_STORED_STATUS_JSON = "oho_engine_status_v1"

        private val statusJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        @Volatile
        private var cachedStatus: EngineStatusSnapshot? = null

        fun loadConfig(context: Context): OhoConfig {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_STORED_JSON, null)
            if (raw.isNullOrBlank()) {
                return OhoConfig()
            }
            val decoded = runCatching { OhoConfigJson.decode(raw) }.getOrDefault(OhoConfig())
            if (decoded.version < 5) {
                val migrated = if (decoded.version < 4) {
                    val baseAnimation = if (decoded.version < 2) {
                        AnimationConfig(enabled = decoded.animation.enabled)
                    } else {
                        decoded.animation
                    }
                    val migratedAnimation = baseAnimation.copy(
                        curveRootHeightDp = baseAnimation.curveRootHeightDp.coerceIn(60, 240),
                        curveMaxDepthDp = baseAnimation.curveMaxDepthDp.coerceIn(16, 72),
                    )
                    val migratedGesture = if (decoded.gesture.longHoldStep == 6) {
                        decoded.gesture.copy(longHoldStep = 4)
                    } else {
                        decoded.gesture
                    }
                    decoded.copy(
                        version = 5,
                        syncActionsAcrossProfiles = if (!decoded.unifyCoverAndMain) false else decoded.syncActionsAcrossProfiles,
                        animation = migratedAnimation,
                        gesture = migratedGesture,
                        coverProfile = if (decoded.version < 2) migratePrimaryLongDefaults(decoded.coverProfile) else decoded.coverProfile,
                        mainProfile = if (decoded.version < 2) migratePrimaryLongDefaults(decoded.mainProfile) else decoded.mainProfile,
                    )
                } else {
                    decoded.copy(
                        version = 5,
                        syncActionsAcrossProfiles = if (!decoded.unifyCoverAndMain) false else decoded.syncActionsAcrossProfiles,
                    )
                }
                saveConfig(context, migrated)
                return migrated
            }
            return decoded
        }

        private fun migratePrimaryLongDefaults(profile: ProfileGeometryConfig): ProfileGeometryConfig {
            val updatedHandles = profile.handles.map { h ->
                val allLongNone = h.longHorizontal.action == ActionId.NONE &&
                    h.longDiagUp.action == ActionId.NONE &&
                    h.longDiagDown.action == ActionId.NONE
                if (h.index < 2 && allLongNone) {
                    h.copy(
                        longHorizontal = ActionBinding(ActionId.QUICK_PANEL),
                        longDiagUp = ActionBinding(ActionId.SCREENSHOT),
                        longDiagDown = ActionBinding(ActionId.NOTIFICATION_PANEL),
                    )
                } else {
                    h
                }
            }
            return profile.copy(handles = updatedHandles)
        }

        fun loadConfigJson(context: Context): String {
            val cfg = loadConfig(context)
            return OhoConfigJson.encode(cfg)
        }

        fun saveConfig(context: Context, config: OhoConfig) {
            val json = OhoConfigJson.encode(config)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STORED_JSON, json)
                .apply()
            context.contentResolver.notifyChange(CONTENT_URI, null)
        }

        fun saveEngineStatus(context: Context, snapshot: EngineStatusSnapshot) {
            val prev = cachedStatus
            cachedStatus = snapshot
            if (prev != null && prev.copy(updatedAtMs = 0L) == snapshot.copy(updatedAtMs = 0L)) {
                return
            }
            val json = statusJson.encodeToString(EngineStatusSnapshot.serializer(), snapshot)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STORED_STATUS_JSON, json)
                .apply()
            context.contentResolver.notifyChange(CONTENT_URI_STATUS, null)
        }

        fun loadEngineStatus(context: Context): EngineStatusSnapshot {
            cachedStatus?.let { return it }
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_STORED_STATUS_JSON, null)
            val decoded = if (raw.isNullOrBlank()) {
                EngineStatusSnapshot()
            } else {
                runCatching {
                    statusJson.decodeFromString(EngineStatusSnapshot.serializer(), raw)
                }.getOrDefault(EngineStatusSnapshot())
            }
            cachedStatus = decoded
            return decoded
        }
    }
}
