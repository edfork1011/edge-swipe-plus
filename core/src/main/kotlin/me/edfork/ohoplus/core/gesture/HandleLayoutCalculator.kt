package me.edfork.ohoplus.core.gesture

import me.edfork.ohoplus.core.model.DisplayProfile
import me.edfork.ohoplus.core.model.HandleConfig
import me.edfork.ohoplus.core.model.HandleSide
import me.edfork.ohoplus.core.model.ProfileGeometryConfig
import kotlin.math.max
import kotlin.math.min

data class HandleRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
}

data class DisplayLayoutParams(
    val screenWidth: Int,
    val screenHeight: Int,
    val density: Float,
    val touchSlopPx: Int,
    val topInsetPx: Int,
    val bottomMarginPx: Int,
    val profile: DisplayProfile,
    val isLandscape: Boolean,
    val isUnfolded: Boolean,
    val imeHeightPx: Int = 0,
    val isKeyguardLocked: Boolean = false,
    val isDeadZoneApp: Boolean = false,
    val adjustForKeyboard: Boolean = true,
)

object HandleLayoutCalculator {
    const val BASE_WIDTH_DP = 12f
    const val VISIBLE_BAR_WIDTH_DP = 4.5f

    fun calculateTouchWidthPx(
        side: HandleSide,
        profileConfig: ProfileGeometryConfig,
        params: DisplayLayoutParams,
    ): Int {
        val rawSensitivity = when {
            params.isLandscape -> if (side == HandleSide.LEFT) {
                profileConfig.landLeftSensitivity
            } else {
                profileConfig.landRightSensitivity
            }
            side == HandleSide.LEFT -> profileConfig.leftSensitivity
            else -> profileConfig.rightSensitivity
        }.coerceIn(0, 100)

        var effectiveSensitivity = rawSensitivity
        if (params.imeHeightPx > 0 || params.isKeyguardLocked) {
            effectiveSensitivity = max(effectiveSensitivity, 40)
        }
        if (params.isDeadZoneApp) {
            effectiveSensitivity = max(effectiveSensitivity, 50)
        }

        val basePx = (BASE_WIDTH_DP * params.density).toInt().coerceAtLeast(1)
        var widthPx = basePx + (3 * basePx * effectiveSensitivity) / 100
        if (params.profile == DisplayProfile.COVER) {
            widthPx = (widthPx * 1.5f).toInt()
        }
        return max(widthPx, params.touchSlopPx)
    }

    fun calculateHandleRect(
        handle: HandleConfig,
        profileConfig: ProfileGeometryConfig,
        params: DisplayLayoutParams,
    ): HandleRect {
        val screenH = params.screenHeight.coerceAtLeast(1)
        val screenW = params.screenWidth.coerceAtLeast(1)
        val topInset = params.topInsetPx.coerceAtLeast(0)
        val bottomMargin = params.bottomMarginPx.coerceAtLeast(0)

        val sizePct = (if (params.isLandscape) handle.landSizePercent else handle.sizePercent).coerceIn(0, 100)
        val posPct = (if (params.isLandscape) handle.landPositionPercent else handle.positionPercent).coerceIn(0, 100)

        val minH = screenH / 10
        val maxAvailableH = max(minH, screenH - topInset - bottomMargin)
        val rawH = minH + ((screenH - topInset + bottomMargin - minH) * sizePct) / 100
        var heightPx = min(rawH, maxAvailableH)

        val movableRange = max(0, screenH - heightPx - bottomMargin - topInset)
        var topY = topInset + (((100 - posPct) / 100f) * movableRange).toInt()

        val shouldShiftForIme = params.adjustForKeyboard &&
            params.imeHeightPx > 0 &&
            (params.profile == DisplayProfile.COVER || !params.isUnfolded)

        if (shouldShiftForIme) {
            val limitBottom = if (params.imeHeightPx > screenH / 2) {
                (screenH * 3) / 5 - bottomMargin
            } else {
                screenH - params.imeHeightPx
            }
            if (topY + heightPx > limitBottom) {
                topY = limitBottom - heightPx
                if (topY < 0) {
                    topY = 0
                    heightPx = max(1, limitBottom)
                }
            }
        }

        val widthPx = calculateTouchWidthPx(handle.side, profileConfig, params)
        val left = if (handle.side == HandleSide.LEFT) 0 else max(0, screenW - widthPx)
        val right = if (handle.side == HandleSide.LEFT) min(screenW, widthPx) else screenW
        val clampedTop = topY.coerceIn(0, max(0, screenH - 1))
        val bottom = min(screenH, clampedTop + heightPx)

        return HandleRect(left = left, top = clampedTop, right = right, bottom = bottom)
    }
}
