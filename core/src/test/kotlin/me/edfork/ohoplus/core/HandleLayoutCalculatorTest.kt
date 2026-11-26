package me.edfork.ohoplus.core.gesture

import me.edfork.ohoplus.core.model.DisplayProfile
import me.edfork.ohoplus.core.model.HandleConfig
import me.edfork.ohoplus.core.model.HandleSide
import me.edfork.ohoplus.core.model.ProfileGeometryConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandleLayoutCalculatorTest {
    @Test
    fun widthRespectsSensitivityCoverMultiplierAndDynamicFloors() {
        val coverProfile = ProfileGeometryConfig(
            leftSensitivity = 0,
            rightSensitivity = 100,
            handles = emptyList(),
        )
        val mainProfile = ProfileGeometryConfig(
            leftSensitivity = 40,
            rightSensitivity = 10,
            handles = emptyList(),
        )

        val mainParams = DisplayLayoutParams(
            screenWidth = 2248,
            screenHeight = 2480,
            density = 3.0f,
            touchSlopPx = 24,
            topInsetPx = 100,
            bottomMarginPx = 60,
            profile = DisplayProfile.MAIN,
            isLandscape = false,
            isUnfolded = true,
        )
        // 12dp * 3 = 36px; S=40 -> 36 + (108*40)/100 = 79px
        assertEquals(79, HandleLayoutCalculator.calculateTouchWidthPx(HandleSide.LEFT, mainProfile, mainParams))

        // IME shown forces min sensitivity 40 for right side (was 10)
        val imeParams = mainParams.copy(imeHeightPx = 800)
        assertEquals(79, HandleLayoutCalculator.calculateTouchWidthPx(HandleSide.RIGHT, mainProfile, imeParams))

        // Cover profile scales width by 1.5x; S=0 -> 36 * 1.5 = 54px
        val coverParams = mainParams.copy(
            screenWidth = 1140,
            screenHeight = 2616,
            profile = DisplayProfile.COVER,
            isUnfolded = false,
        )
        assertEquals(54, HandleLayoutCalculator.calculateTouchWidthPx(HandleSide.LEFT, coverProfile, coverParams))
    }

    @Test
    fun handleShiftsUpWhenImeOverlapsCoverScreen() {
        val profile = ProfileGeometryConfig.defaultFor(DisplayProfile.COVER)
        val bottomHandle = HandleConfig(
            index = 1,
            side = HandleSide.RIGHT,
            enabled = true,
            sizePercent = 30,
            positionPercent = 0,
        )
        val params = DisplayLayoutParams(
            screenWidth = 1140,
            screenHeight = 2616,
            density = 3.25f,
            touchSlopPx = 26,
            topInsetPx = 107,
            bottomMarginPx = 80,
            profile = DisplayProfile.COVER,
            isLandscape = false,
            isUnfolded = false,
            imeHeightPx = 900,
            adjustForKeyboard = true,
        )

        val rect = HandleLayoutCalculator.calculateHandleRect(bottomHandle, profile, params)
        assertEquals(1140, rect.right)
        assertTrue("Handle bottom (${rect.bottom}) must sit above IME top (${2616 - 900})", rect.bottom <= 2616 - 900)
        assertTrue(rect.top >= 0)
        assertTrue(rect.height > 0)
    }
}
