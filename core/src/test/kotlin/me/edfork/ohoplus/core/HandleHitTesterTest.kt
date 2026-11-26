package me.edfork.ohoplus.core.gesture

import me.edfork.ohoplus.core.model.ActionBinding
import me.edfork.ohoplus.core.model.ActionId
import me.edfork.ohoplus.core.model.DisplayProfile
import me.edfork.ohoplus.core.model.HandleConfig
import me.edfork.ohoplus.core.model.HandleSide
import me.edfork.ohoplus.core.model.OhoConfig
import me.edfork.ohoplus.core.model.SceneRulesConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandleHitTesterTest {

    private fun coverParams(
        isLandscape: Boolean = false,
        isKeyguardLocked: Boolean = false,
    ): DisplayLayoutParams = DisplayLayoutParams(
        screenWidth = if (isLandscape) 2616 else 1140,
        screenHeight = if (isLandscape) 1140 else 2616,
        density = 3.25f,
        touchSlopPx = 26,
        topInsetPx = 107,
        bottomMarginPx = 64,
        profile = DisplayProfile.COVER,
        isLandscape = isLandscape,
        isUnfolded = false,
        isKeyguardLocked = isKeyguardLocked,
    )

    @Test
    fun resolvesEnabledHandlesAndSyncsActionsFromMainToCover() {
        val base = OhoConfig()
        val updatedMainHandles = base.mainProfile.handles.map { h ->
            if (h.index == 0) {
                h.copy(shortHorizontal = ActionBinding(ActionId.SCREENSHOT))
            } else {
                h
            }
        }
        val config = base.copy(
            syncActionsAcrossProfiles = true,
            mainProfile = base.mainProfile.copy(handles = updatedMainHandles),
        )

        val resolved = HandleHitTester.resolveHandles(config, coverParams())
        assertEquals(2, resolved.size)
        assertEquals(0, resolved[0].config.index)
        assertEquals(1, resolved[1].config.index)
        assertEquals(ActionId.SCREENSHOT, resolved[0].config.shortHorizontal.action)
        assertEquals(HandleSide.LEFT, resolved[0].config.side)
        assertEquals(HandleSide.RIGHT, resolved[1].config.side)

        val noSyncConfig = config.copy(syncActionsAcrossProfiles = false)
        val unsynced = HandleHitTester.resolveHandles(noSyncConfig, coverParams())
        assertEquals(ActionId.KEY_BACK, unsynced[0].config.shortHorizontal.action)
    }

    @Test
    fun respectsSceneVisibilityFlags() {
        val base = OhoConfig()
        val params = coverParams()

        assertTrue(HandleHitTester.resolveHandles(base.copy(enabled = false), params).isEmpty())
        assertTrue(HandleHitTester.resolveHandles(base, params, temporarilyHidden = true).isEmpty())
        assertTrue(
            HandleHitTester.resolveHandles(
                base.copy(sceneRules = SceneRulesConfig(hideOnCoverScreen = true)),
                params,
            ).isEmpty(),
        )
        assertTrue(
            HandleHitTester.resolveHandles(
                base.copy(sceneRules = SceneRulesConfig(useLandscapeMode = false)),
                coverParams(isLandscape = true),
            ).isEmpty(),
        )
        assertTrue(
            HandleHitTester.resolveHandles(
                base.copy(sceneRules = SceneRulesConfig(hideOnLockScreen = true)),
                coverParams(isKeyguardLocked = true),
            ).isEmpty(),
        )
    }

    @Test
    fun findHandleAtAndSuppressSystemBackRespectsKeepOutsideSetting() {
        val configKeep = OhoConfig()
        val params = coverParams()
        val handles = HandleHitTester.resolveHandles(configKeep, params)
        val left = handles.first { it.config.side == HandleSide.LEFT }
        val midY = (left.rect.top + left.rect.bottom) / 2

        val hit = HandleHitTester.findHandleAt(handles, 10, midY)
        assertNotNull(hit)
        assertEquals(left.config.index, hit!!.config.index)

        // Inside handle -> suppress native back
        assertTrue(HandleHitTester.shouldSuppressSystemBack(handles, 10, midY, params.screenWidth, 80, configKeep))
        // Outside handle at top-left edge -> keep native back when keepSystemBackOutsideHandles=true
        assertNull(HandleHitTester.findHandleAt(handles, 10, 120))
        assertFalse(HandleHitTester.shouldSuppressSystemBack(handles, 10, 120, params.screenWidth, 80, configKeep))

        // When keepSystemBackOutsideHandles=false -> suppress along entire active side edge band
        val configFullEdge = configKeep.copy(
            sceneRules = configKeep.sceneRules.copy(keepSystemBackOutsideHandles = false),
        )
        assertTrue(HandleHitTester.shouldSuppressSystemBack(handles, 10, 120, params.screenWidth, 80, configFullEdge))
        assertFalse(HandleHitTester.shouldSuppressSystemBack(handles, 300, 120, params.screenWidth, 80, configFullEdge))
    }

    @Test
    fun enforcesHomeQuickPanelExceptionAppsAndImeShift() {
        val base = OhoConfig()
        val params = coverParams()

        // Home screen hide
        assertTrue(
            HandleHitTester.resolveHandles(
                base.copy(sceneRules = SceneRulesConfig(hideOnHomeScreen = true)),
                params,
                RuntimeSceneState(isOnHomeScreen = true),
            ).isEmpty(),
        )
        assertEquals(
            2,
            HandleHitTester.resolveHandles(
                base.copy(sceneRules = SceneRulesConfig(hideOnHomeScreen = true)),
                params,
                RuntimeSceneState(isOnHomeScreen = false),
            ).size,
        )

        // Quick panel expanded hide
        assertTrue(
            HandleHitTester.resolveHandles(
                base.copy(sceneRules = SceneRulesConfig(hideOnQuickPanel = true)),
                params,
                RuntimeSceneState(isQuickPanelExpanded = true),
            ).isEmpty(),
        )

        // Exception packages
        assertTrue(
            HandleHitTester.resolveHandles(
                base.copy(sceneRules = SceneRulesConfig(exceptionPackages = listOf("com.example.game"))),
                params,
                RuntimeSceneState(foregroundPackage = "com.example.game"),
            ).isEmpty(),
        )
        assertEquals(
            2,
            HandleHitTester.resolveHandles(
                base.copy(sceneRules = SceneRulesConfig(exceptionPackages = listOf("com.example.game"))),
                params,
                RuntimeSceneState(foregroundPackage = "com.android.settings"),
            ).size,
        )

        // IME keyboard shift pushes bottom handle above IME (2616 - 900 = 1716)
        val shifted = HandleHitTester.resolveHandles(
            base.copy(sceneRules = SceneRulesConfig(adjustForKeyboard = true)),
            params,
            RuntimeSceneState(imeVisible = true, imeHeightPx = 900),
        )
        assertEquals(2, shifted.size)
        for (h in shifted) {
            assertTrue("Expected bottom <= 1716, got ${h.rect.bottom}", h.rect.bottom <= params.screenHeight - 900)
        }
    }

    @Test
    fun unifyCoverAndMainUsesMainProfileAcrossBothDisplays() {
        val base = OhoConfig()
        val unifiedMainHandles = base.mainProfile.handles.map { h ->
            if (h.index == 0) {
                h.copy(
                    sizePercent = 72,
                    positionPercent = 25,
                    shortHorizontal = ActionBinding(ActionId.QUICK_TOOLS),
                )
            } else {
                h
            }
        }
        val config = base.copy(
            unifyCoverAndMain = true,
            mainProfile = base.mainProfile.copy(leftSensitivity = 80, handles = unifiedMainHandles),
            coverProfile = base.coverProfile.copy(leftSensitivity = 20),
        )

        val coverResolved = HandleHitTester.resolveHandles(config, coverParams())
        val mainResolved = HandleHitTester.resolveHandles(
            config,
            coverParams().copy(profile = DisplayProfile.MAIN, isUnfolded = true),
        )
        assertEquals(coverResolved.size, mainResolved.size)
        assertEquals(ActionId.QUICK_TOOLS, coverResolved[0].config.shortHorizontal.action)
        assertEquals(72, coverResolved[0].config.sizePercent)
        assertEquals(25, coverResolved[0].config.positionPercent)
    }

    @Test
    fun defaultConfigKeepsCoverAndMainCompletelyIndependent() {
        val base = OhoConfig()
        assertEquals(5, base.version)
        assertFalse(base.unifyCoverAndMain)
        assertFalse(base.syncActionsAcrossProfiles)

        val customCoverHandles = base.coverProfile.handles.map { h ->
            if (h.index == 0) {
                h.copy(
                    sizePercent = 35,
                    shortHorizontal = ActionBinding(ActionId.FLASHLIGHT),
                )
            } else {
                h
            }
        }
        val customMainHandles = base.mainProfile.handles.map { h ->
            if (h.index == 0) {
                h.copy(
                    sizePercent = 70,
                    shortHorizontal = ActionBinding(ActionId.SPLIT_SCREEN),
                )
            } else {
                h
            }
        }
        val splitConfig = base.copy(
            coverProfile = base.coverProfile.copy(handles = customCoverHandles),
            mainProfile = base.mainProfile.copy(handles = customMainHandles),
        )

        val coverParams = coverParams()
        val mainParams = coverParams.copy(profile = DisplayProfile.MAIN, isUnfolded = true)

        val coverOnly = HandleHitTester.resolveHandles(splitConfig, coverParams)
        val mainOnly = HandleHitTester.resolveHandles(splitConfig, mainParams)
        assertEquals(ActionId.FLASHLIGHT, coverOnly[0].config.shortHorizontal.action)
        assertEquals(35, coverOnly[0].config.sizePercent)
        assertEquals(ActionId.SPLIT_SCREEN, mainOnly[0].config.shortHorizontal.action)
        assertEquals(70, mainOnly[0].config.sizePercent)

        val unified = splitConfig.copy(unifyCoverAndMain = true)
        val coverUnified = HandleHitTester.resolveHandles(unified, coverParams)
        assertEquals(ActionId.SPLIT_SCREEN, coverUnified[0].config.shortHorizontal.action)
        assertEquals(70, coverUnified[0].config.sizePercent)

        val splitAgain = unified.copy(unifyCoverAndMain = false)
        val coverRestored = HandleHitTester.resolveHandles(splitAgain, coverParams)
        assertEquals(ActionId.FLASHLIGHT, coverRestored[0].config.shortHorizontal.action)
        assertEquals(35, coverRestored[0].config.sizePercent)
    }
}
