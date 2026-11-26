package me.edfork.ohoplus.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class HandleSide {
    LEFT,
    RIGHT,
}

@Serializable
enum class DisplayProfile {
    COVER,
    MAIN,
}

@Serializable
enum class AnimationStyle(val id: String) {
    ARROW_1("small_arrow"),
    ARROW_2("big_arrow"),
    ARROW_3("oneui_style"),
    CURVE("curve_style"),
}

@Serializable
enum class GestureDirection(val isLong: Boolean) {
    SHORT_HORIZONTAL(false),
    SHORT_DIAG_UP(false),
    SHORT_DIAG_DOWN(false),
    LONG_HORIZONTAL(true),
    LONG_DIAG_UP(true),
    LONG_DIAG_DOWN(true),
}

@Serializable
data class ActionBinding(
    val action: ActionId = ActionId.NONE,
    val argument: String = "",
)

@Serializable
data class HandleConfig(
    val index: Int,
    val side: HandleSide,
    val enabled: Boolean = false,
    val sizePercent: Int = 45,
    val positionPercent: Int = 50,
    val landSizePercent: Int = 55,
    val landPositionPercent: Int = 50,
    val colorArgb: Int = 0x55808080,
    val shortHorizontal: ActionBinding = ActionBinding(),
    val shortDiagUp: ActionBinding = ActionBinding(),
    val shortDiagDown: ActionBinding = ActionBinding(),
    val longSwipeEnabled: Boolean = false,
    val longHorizontal: ActionBinding = ActionBinding(),
    val longDiagUp: ActionBinding = ActionBinding(),
    val longDiagDown: ActionBinding = ActionBinding(),
) {
    fun bindingFor(direction: GestureDirection): ActionBinding = when (direction) {
        GestureDirection.SHORT_HORIZONTAL -> shortHorizontal
        GestureDirection.SHORT_DIAG_UP -> shortDiagUp
        GestureDirection.SHORT_DIAG_DOWN -> shortDiagDown
        GestureDirection.LONG_HORIZONTAL -> longHorizontal
        GestureDirection.LONG_DIAG_UP -> longDiagUp
        GestureDirection.LONG_DIAG_DOWN -> longDiagDown
    }
}

@Serializable
data class ProfileGeometryConfig(
    val leftSensitivity: Int,
    val rightSensitivity: Int,
    val landLeftSensitivity: Int = 50,
    val landRightSensitivity: Int = 50,
    val handles: List<HandleConfig>,
) {
    companion object {
        fun defaultFor(profile: DisplayProfile): ProfileGeometryConfig {
            val defaultSens = if (profile == DisplayProfile.COVER) 50 else 40
            val defaultHandles = (0..5).map { idx ->
                val side = if (idx % 2 == 0) HandleSide.LEFT else HandleSide.RIGHT
                val isPrimary = idx < 2
                val posPct = when (idx) {
                    0, 1 -> 40
                    2, 3 -> 70
                    else -> 15
                }
                HandleConfig(
                    index = idx,
                    side = side,
                    enabled = isPrimary,
                    sizePercent = if (isPrimary) 45 else 25,
                    positionPercent = posPct,
                    shortHorizontal = if (isPrimary) ActionBinding(ActionId.KEY_BACK) else ActionBinding(),
                    shortDiagUp = if (isPrimary) ActionBinding(ActionId.KEY_RECENTS) else ActionBinding(),
                    shortDiagDown = if (isPrimary) ActionBinding(ActionId.KEY_HOME) else ActionBinding(),
                    longHorizontal = if (isPrimary) ActionBinding(ActionId.QUICK_PANEL) else ActionBinding(),
                    longDiagUp = if (isPrimary) ActionBinding(ActionId.SCREENSHOT) else ActionBinding(),
                    longDiagDown = if (isPrimary) ActionBinding(ActionId.NOTIFICATION_PANEL) else ActionBinding(),
                )
            }
            return ProfileGeometryConfig(
                leftSensitivity = defaultSens,
                rightSensitivity = defaultSens,
                handles = defaultHandles,
            )
        }
    }
}

@Serializable
data class AngleConfig(
    val shortScrollUpSlope: Double = 3.732,
    val shortDiagUpSlope: Double = 0.466,
    val shortDiagDownSlope: Double = -1.0,
    val shortScrollDownSlope: Double = -3.732,
    val longScrollUpSlope: Double = 3.732,
    val longDiagUpSlope: Double = 0.364,
    val longDiagDownSlope: Double = -0.577,
    val longScrollDownSlope: Double = -3.732,
)

@Serializable
data class GestureBehaviorConfig(
    val shortDistancePercent: Int = 20,
    val longDistancePercent: Int = 50,
    val longHoldStep: Int = 4,
    val quickAction: Boolean = false,
    val quickLongAction: Boolean = true,
    val quickVibration: Boolean = false,
    val customVibrationEnabled: Boolean = true,
    val vibrationLevel: Int = 5,
    val angles: AngleConfig = AngleConfig(),
)

@Serializable
data class AnimationConfig(
    val enabled: Boolean = true,
    val style: AnimationStyle = AnimationStyle.CURVE,
    val iconScalePercent: Int = 50,
    val curveRootHeightDp: Int = 128,
    val curveMaxDepthDp: Int = 34,
    val arrowFillColor: Int = 0xCCFFFFFF.toInt(),
    val arrowIconColor: Int = 0xFF1A1A1A.toInt(),
    val fluidFillColor: Int = 0xCC2C2C2C.toInt(),
    val fluidStrokeColor: Int = 0x00000000,
    val fluidArrowColor: Int = 0xFFFFFFFF.toInt(),
)

@Serializable
data class SceneRulesConfig(
    val adjustForKeyboard: Boolean = true,
    val useLandscapeMode: Boolean = true,
    val hideOnCoverScreen: Boolean = false,
    val hideOnLockScreen: Boolean = false,
    val hideOnHomeScreen: Boolean = false,
    val hideOnQuickPanel: Boolean = false,
    val keepSystemBackOutsideHandles: Boolean = true,
    val completelyHideHandles: Boolean = false,
    val exceptionPackages: List<String> = emptyList(),
)

@Serializable
data class ShellCommandPreset(
    val id: String,
    val name: String,
    val command: String,
    val useRoot: Boolean = false,
    val confirmBeforeRun: Boolean = false,
    val showOutputToast: Boolean = true,
    val timeoutMs: Int = 10_000,
    val fluidCloudEnabled: Boolean = false,
    val fluidRunningCapsule: String = "",
    val fluidRunningTitle: String = "",
    val fluidRunningDetail: String = "",
    val fluidDoneCapsule: String = "",
    val fluidDoneTitle: String = "",
    val fluidDoneDetail: String = "",
    val fluidErrorCapsule: String = "",
    val fluidErrorTitle: String = "",
    val fluidErrorDetail: String = "",
)

@Serializable
data class OhoConfig(
    val version: Int = 5,
    val enabled: Boolean = true,
    val unifyCoverAndMain: Boolean = false,
    val syncActionsAcrossProfiles: Boolean = false,
    val coverProfile: ProfileGeometryConfig = ProfileGeometryConfig.defaultFor(DisplayProfile.COVER),
    val mainProfile: ProfileGeometryConfig = ProfileGeometryConfig.defaultFor(DisplayProfile.MAIN),
    val gesture: GestureBehaviorConfig = GestureBehaviorConfig(),
    val animation: AnimationConfig = AnimationConfig(),
    val sceneRules: SceneRulesConfig = SceneRulesConfig(),
    val shellPresets: List<ShellCommandPreset> = emptyList(),
    val quickLauncherPackages: List<String> = emptyList(),
    val widgetPopupIds: List<Int> = emptyList(),
) {
    fun profileFor(displayProfile: DisplayProfile): ProfileGeometryConfig = when {
        unifyCoverAndMain -> mainProfile
        displayProfile == DisplayProfile.COVER -> coverProfile
        else -> mainProfile
    }
}

object OhoConfigJson {
    val codec: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encode(config: OhoConfig): String = codec.encodeToString(OhoConfig.serializer(), config)

    fun decode(raw: String): OhoConfig = codec.decodeFromString(OhoConfig.serializer(), raw)
}
