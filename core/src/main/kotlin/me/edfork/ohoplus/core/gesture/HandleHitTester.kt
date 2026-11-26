package me.edfork.ohoplus.core.gesture

import me.edfork.ohoplus.core.model.DisplayProfile
import me.edfork.ohoplus.core.model.HandleConfig
import me.edfork.ohoplus.core.model.HandleSide
import me.edfork.ohoplus.core.model.OhoConfig
import kotlin.math.max

data class ResolvedHandle(
    val config: HandleConfig,
    val rect: HandleRect,
)

data class RuntimeSceneState(
    val foregroundPackage: String? = null,
    val isOnHomeScreen: Boolean = false,
    val isQuickPanelExpanded: Boolean = false,
    val isKeyguardLocked: Boolean = false,
    val imeVisible: Boolean = false,
    val imeHeightPx: Int = 0,
    val temporarilyHidden: Boolean = false,
)

object HandleHitTester {

    fun resolveHandles(
        config: OhoConfig,
        params: DisplayLayoutParams,
        temporarilyHidden: Boolean = false,
    ): List<ResolvedHandle> = resolveHandles(
        config = config,
        params = params,
        scene = RuntimeSceneState(temporarilyHidden = temporarilyHidden),
    )

    fun resolveHandles(
        config: OhoConfig,
        params: DisplayLayoutParams,
        scene: RuntimeSceneState,
    ): List<ResolvedHandle> {
        if (!config.enabled || scene.temporarilyHidden) return emptyList()
        if (params.isLandscape && !config.sceneRules.useLandscapeMode) return emptyList()
        if (params.profile == DisplayProfile.COVER && config.sceneRules.hideOnCoverScreen) return emptyList()
        val keyguardLocked = params.isKeyguardLocked || scene.isKeyguardLocked
        if (keyguardLocked && config.sceneRules.hideOnLockScreen) return emptyList()
        if (scene.isOnHomeScreen && config.sceneRules.hideOnHomeScreen) return emptyList()
        if (scene.isQuickPanelExpanded && config.sceneRules.hideOnQuickPanel) return emptyList()
        val fgPkg = scene.foregroundPackage
        if (fgPkg != null && fgPkg in config.sceneRules.exceptionPackages) return emptyList()

        val effectiveParams = params.copy(
            imeHeightPx = max(params.imeHeightPx, if (scene.imeVisible) scene.imeHeightPx else 0),
            isKeyguardLocked = keyguardLocked,
        )

        val profileConfig = config.profileFor(effectiveParams.profile)
        val syncFromMain = !config.unifyCoverAndMain &&
            config.syncActionsAcrossProfiles &&
            effectiveParams.profile == DisplayProfile.COVER
        val mainByIndex = if (syncFromMain) {
            config.mainProfile.handles.associateBy { it.index }
        } else {
            emptyMap()
        }

        return profileConfig.handles
            .asSequence()
            .filter { it.enabled }
            .sortedBy { it.index }
            .map { handle ->
                val effective = if (syncFromMain) {
                    val mainHandle = mainByIndex[handle.index]
                    if (mainHandle != null) {
                        handle.copy(
                            shortHorizontal = mainHandle.shortHorizontal,
                            shortDiagUp = mainHandle.shortDiagUp,
                            shortDiagDown = mainHandle.shortDiagDown,
                            longSwipeEnabled = mainHandle.longSwipeEnabled,
                            longHorizontal = mainHandle.longHorizontal,
                            longDiagUp = mainHandle.longDiagUp,
                            longDiagDown = mainHandle.longDiagDown,
                        )
                    } else {
                        handle
                    }
                } else {
                    handle
                }
                val rect = HandleLayoutCalculator.calculateHandleRect(effective, profileConfig, effectiveParams)
                ResolvedHandle(config = effective, rect = rect)
            }
            .toList()
    }

    fun findHandleAt(handles: List<ResolvedHandle>, x: Int, y: Int): ResolvedHandle? =
        handles.firstOrNull { it.rect.contains(x, y) }

    fun shouldSuppressSystemBack(
        handles: List<ResolvedHandle>,
        x: Int,
        y: Int,
        screenWidth: Int,
        edgeBandPx: Int,
        config: OhoConfig,
    ): Boolean {
        if (!config.enabled || handles.isEmpty()) return false
        if (findHandleAt(handles, x, y) != null) return true
        if (!config.sceneRules.keepSystemBackOutsideHandles) {
            val hasLeft = handles.any { it.config.side == HandleSide.LEFT }
            val hasRight = handles.any { it.config.side == HandleSide.RIGHT }
            if (hasLeft && x <= edgeBandPx) return true
            if (hasRight && x >= screenWidth - edgeBandPx) return true
        }
        return false
    }
}
