package me.edfork.ohoplus.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OhoConfigSerializationTest {
    @Test
    fun roundTripsFullConfigAndAll56Actions() {
        assertEquals(57, ActionId.entries.size) // NONE + 56 actions

        val original = OhoConfig(
            enabled = true,
            syncActionsAcrossProfiles = false,
            shellPresets = listOf(
                ShellCommandPreset(
                    id = "reboot_ui",
                    name = "Restart SystemUI",
                    command = "pkill -f com.android.systemui",
                    useRoot = true,
                    confirmBeforeRun = true,
                    showOutputToast = true,
                    timeoutMs = 15_000,
                ),
            ),
        )

        val json = OhoConfigJson.encode(original)
        val decoded = OhoConfigJson.decode(json)

        assertEquals(original, decoded)
        assertEquals(6, decoded.coverProfile.handles.size)
        assertEquals(6, decoded.mainProfile.handles.size)
        assertTrue(decoded.coverProfile.handles[0].enabled)
        assertTrue(decoded.coverProfile.handles[1].enabled)
        assertEquals(ActionId.CUSTOM_SHELL, ActionId.fromId("custom_shell"))
    }

    @Test
    fun roundTripsMultiWindowAndShellActionArguments() {
        val presets = listOf(
            ShellCommandPreset(
                id = "preset_user",
                name = "IP Check",
                command = "ip addr show wlan0",
                useRoot = false,
                confirmBeforeRun = false,
                showOutputToast = true,
                timeoutMs = 5_000,
            ),
            ShellCommandPreset(
                id = "preset_root",
                name = "Restart SystemUI",
                command = "killall com.android.systemui",
                useRoot = true,
                confirmBeforeRun = true,
                showOutputToast = false,
                timeoutMs = 12_000,
            ),
        )
        val defaultHandles = ProfileGeometryConfig.defaultFor(DisplayProfile.COVER).handles.map { h ->
            if (h.index == 0) {
                h.copy(
                    shortHorizontal = ActionBinding(ActionId.SPLIT_SCREEN),
                    shortDiagUp = ActionBinding(ActionId.LAUNCH_IN_POPUP, "com.tencent.mm/.ui.LauncherUI"),
                    shortDiagDown = ActionBinding(ActionId.LAUNCH_APP, "com.android.settings/.Settings"),
                    longSwipeEnabled = true,
                    longHorizontal = ActionBinding(ActionId.POPUP_VIEW),
                    longDiagUp = ActionBinding(ActionId.MINIMIZE_POPUP_VIEW),
                    longDiagDown = ActionBinding(ActionId.CUSTOM_SHELL, "preset_root"),
                )
            } else {
                h
            }
        }
        val original = OhoConfig(
            coverProfile = ProfileGeometryConfig.defaultFor(DisplayProfile.COVER).copy(handles = defaultHandles),
            shellPresets = presets,
        )

        val decoded = OhoConfigJson.decode(OhoConfigJson.encode(original))
        assertEquals(original, decoded)

        val left0 = decoded.coverProfile.handles.first { it.index == 0 }
        assertEquals(ActionId.SPLIT_SCREEN, left0.bindingFor(GestureDirection.SHORT_HORIZONTAL).action)
        assertEquals("com.tencent.mm/.ui.LauncherUI", left0.bindingFor(GestureDirection.SHORT_DIAG_UP).argument)
        assertEquals("com.android.settings/.Settings", left0.bindingFor(GestureDirection.SHORT_DIAG_DOWN).argument)
        assertEquals(ActionId.POPUP_VIEW, left0.bindingFor(GestureDirection.LONG_HORIZONTAL).action)
        assertEquals(ActionId.MINIMIZE_POPUP_VIEW, left0.bindingFor(GestureDirection.LONG_DIAG_UP).action)
        assertEquals("preset_root", left0.bindingFor(GestureDirection.LONG_DIAG_DOWN).argument)

        val resolvedRoot = decoded.shellPresets.firstOrNull { it.id == left0.bindingFor(GestureDirection.LONG_DIAG_DOWN).argument }
        assertNotNull(resolvedRoot)
        assertTrue(resolvedRoot!!.useRoot)
        assertTrue(resolvedRoot.confirmBeforeRun)
        assertFalse(resolvedRoot.showOutputToast)
        assertEquals(12_000, resolvedRoot.timeoutMs)

        assertEquals(ActionId.SPLIT_SCREEN, ActionId.fromId("run_split_view"))
        assertEquals(ActionId.POPUP_VIEW, ActionId.fromId("run_popup_view"))
        assertEquals(ActionId.MINIMIZE_POPUP_VIEW, ActionId.fromId("min_popup_view"))
        assertEquals(ActionId.LAUNCH_IN_POPUP, ActionId.fromId("launch_popup"))
        assertEquals(ActionId.CUSTOM_SHELL, ActionId.fromId("custom_shell"))
    }

    @Test
    fun roundTripsQuickLauncherAndWidgetPopupFields() {
        val original = OhoConfig(
            quickLauncherPackages = listOf("com.android.settings/.Settings", "com.android.chrome"),
            widgetPopupIds = listOf(101, 205),
        )
        val decoded = OhoConfigJson.decode(OhoConfigJson.encode(original))
        assertEquals(original, decoded)
        assertEquals(2, decoded.quickLauncherPackages.size)
        assertEquals(listOf(101, 205), decoded.widgetPopupIds)

        // Verify backward compatibility when P5 fields are absent
        val legacyDecoded = OhoConfigJson.decode("""{"version":4,"enabled":true}""")
        assertTrue(legacyDecoded.quickLauncherPackages.isEmpty())
        assertTrue(legacyDecoded.widgetPopupIds.isEmpty())
    }

    @Test
    fun roundTripsSixHandleSlotsAnglesColorsAndExceptionApps() {
        val customAngles = AngleConfig(
            shortScrollUpSlope = 2.747,
            shortDiagUpSlope = 0.577,
            shortDiagDownSlope = -0.700,
            shortScrollDownSlope = -2.747,
            longScrollUpSlope = 2.747,
            longDiagUpSlope = 0.577,
            longDiagDownSlope = -0.700,
            longScrollDownSlope = -2.747,
        )
        val customHandles = ProfileGeometryConfig.defaultFor(DisplayProfile.MAIN).handles.map { h ->
            if (h.index in listOf(2, 4, 5)) {
                h.copy(enabled = true, colorArgb = 0xAA1A73E8.toInt(), sizePercent = 30, positionPercent = 82)
            } else {
                h
            }
        }
        val original = OhoConfig(
            syncActionsAcrossProfiles = false,
            mainProfile = ProfileGeometryConfig.defaultFor(DisplayProfile.MAIN).copy(handles = customHandles),
            gesture = GestureBehaviorConfig(angles = customAngles),
            animation = AnimationConfig(
                fluidFillColor = 0xE6121212.toInt(),
                fluidStrokeColor = 0x80FFFFFF.toInt(),
                fluidArrowColor = 0xFF8AB4F8.toInt(),
            ),
            sceneRules = SceneRulesConfig(
                useLandscapeMode = false,
                hideOnCoverScreen = true,
                exceptionPackages = listOf("com.example.game", "com.example.video"),
            ),
        )

        val decoded = OhoConfigJson.decode(OhoConfigJson.encode(original))
        assertEquals(original, decoded)
        assertFalse(decoded.syncActionsAcrossProfiles)
        assertTrue(decoded.mainProfile.handles[2].enabled)
        assertTrue(decoded.mainProfile.handles[4].enabled)
        assertTrue(decoded.mainProfile.handles[5].enabled)
        assertEquals(0xAA1A73E8.toInt(), decoded.mainProfile.handles[4].colorArgb)
        assertEquals(0.577, decoded.gesture.angles.shortDiagUpSlope, 0.0001)
        assertEquals(listOf("com.example.game", "com.example.video"), decoded.sceneRules.exceptionPackages)
        assertTrue(decoded.sceneRules.hideOnCoverScreen)
        assertFalse(decoded.sceneRules.useLandscapeMode)
    }

    @Test
    fun roundTripsCompletelyHideHandlesAndUnifyCoverMain() {
        val defaults = OhoConfig()
        assertEquals(5, defaults.version)
        assertFalse(defaults.syncActionsAcrossProfiles)

        val original = OhoConfig(
            unifyCoverAndMain = true,
            sceneRules = SceneRulesConfig(completelyHideHandles = true),
        )
        val decoded = OhoConfigJson.decode(OhoConfigJson.encode(original))
        assertTrue(decoded.unifyCoverAndMain)
        assertTrue(decoded.sceneRules.completelyHideHandles)

        val legacy = OhoConfigJson.decode("""{"version":4,"enabled":true}""")
        assertFalse(legacy.unifyCoverAndMain)
        assertFalse(legacy.sceneRules.completelyHideHandles)
    }

    @Test
    fun roundTripsShellPresetFluidCloudFieldsAndBackwardCompatDefaults() {
        val fluidPreset = ShellCommandPreset(
            id = "clip_push",
            name = "推送剪贴板",
            command = "workspaced clip push",
            useRoot = true,
            confirmBeforeRun = false,
            showOutputToast = false,
            timeoutMs = 8_000,
            fluidCloudEnabled = true,
            fluidRunningCapsule = "推送中",
            fluidRunningTitle = "正在推送剪贴板",
            fluidRunningDetail = "同步到电脑…",
            fluidDoneCapsule = "已推送",
            fluidDoneTitle = "剪贴板已推送",
            fluidDoneDetail = "{stdout}",
            fluidErrorCapsule = "推送失败",
            fluidErrorTitle = "推送失败",
            fluidErrorDetail = "{error}",
        )
        val original = OhoConfig(shellPresets = listOf(fluidPreset))
        val decoded = OhoConfigJson.decode(OhoConfigJson.encode(original))
        assertEquals(original, decoded)
        assertTrue(decoded.shellPresets.first().fluidCloudEnabled)
        assertEquals("推送中", decoded.shellPresets.first().fluidRunningCapsule)
        assertEquals("已推送", decoded.shellPresets.first().fluidDoneCapsule)

        val legacyPreset = OhoConfigJson.decode(
            """{"version":5,"shellPresets":[{"id":"legacy","name":"Echo","command":"echo hi"}]}""",
        )
        assertFalse(legacyPreset.shellPresets.first().fluidCloudEnabled)
        assertEquals("", legacyPreset.shellPresets.first().fluidDoneCapsule)
    }
}
