package me.edfork.ohoplus.core.gesture

import me.edfork.ohoplus.core.model.ActionBinding
import me.edfork.ohoplus.core.model.ActionId
import me.edfork.ohoplus.core.model.GestureBehaviorConfig
import me.edfork.ohoplus.core.model.GestureDirection
import me.edfork.ohoplus.core.model.HandleConfig
import me.edfork.ohoplus.core.model.HandleSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureRecognizerTest {

    private class RecordingCallbacks : GestureCallbacks {
        val triggered = mutableListOf<Pair<GestureDirection, ActionId>>()
        val zonesSeen = mutableListOf<ZoneClassification>()
        var animStarted = 0
        var animCancelled = 0
        var quickVibrated = 0

        override fun onAnimationStart(side: HandleSide, downPoint: GesturePoint, zone: ZoneClassification) {
            animStarted++
            zonesSeen += zone
        }

        override fun onAnimationUpdate(x: Float, y: Float, zone: ZoneClassification) {
            zonesSeen += zone
        }

        override fun onAnimationCancel() {
            animCancelled++
        }

        override fun onQuickVibrate() {
            quickVibrated++
        }

        override fun onActionTriggered(
            handleIndex: Int,
            side: HandleSide,
            direction: GestureDirection,
            binding: ActionBinding,
            downPoint: GesturePoint,
            endPoint: GesturePoint,
        ) {
            triggered += direction to binding.action
        }
    }

    private fun sampleHandle(side: HandleSide = HandleSide.RIGHT, longEnabled: Boolean = true): HandleConfig =
        HandleConfig(
            index = if (side == HandleSide.LEFT) 0 else 1,
            side = side,
            enabled = true,
            shortHorizontal = ActionBinding(ActionId.KEY_BACK),
            shortDiagUp = ActionBinding(ActionId.KEY_RECENTS),
            shortDiagDown = ActionBinding(ActionId.KEY_HOME),
            longSwipeEnabled = longEnabled,
            longHorizontal = ActionBinding(ActionId.SPLIT_SCREEN),
            longDiagUp = ActionBinding(ActionId.POPUP_VIEW),
            longDiagDown = ActionBinding(ActionId.MINIMIZE_POPUP_VIEW),
        )

    @Test
    fun triggersShortHorizontalAndDiagonalsFromRightEdge() {
        val cb = RecordingCallbacks()
        val recognizer = GestureRecognizer(HandleSide.RIGHT, cb)
        val handle = sampleHandle(HandleSide.RIGHT)
        val cfg = GestureBehaviorConfig()

        assertTrue(recognizer.onDown(990f, 1000f, 0L, 0, handle, cfg, 1000, 2000, 20, 3.0f))
        recognizer.onMove(790f, 1000f, 40L) // dxIn=200 -> horizontal
        assertTrue(recognizer.onUp(790f, 1000f, 80L))
        assertEquals(listOf(GestureDirection.SHORT_HORIZONTAL to ActionId.KEY_BACK), cb.triggered)

        // Diagonal up: dxIn=200, dyUp=200 (slope=1.0 > 0.466 and < 3.732)
        cb.triggered.clear()
        assertTrue(recognizer.onDown(990f, 1000f, 1000L, 0, handle, cfg, 1000, 2000, 20, 3.0f))
        recognizer.onMove(790f, 800f, 1040L)
        assertTrue(recognizer.onUp(790f, 800f, 1080L))
        assertEquals(listOf(GestureDirection.SHORT_DIAG_UP to ActionId.KEY_RECENTS), cb.triggered)

        // Diagonal down: dxIn=150, dyUp=-250 (slope=1.67 > 1.0 and < 3.732)
        cb.triggered.clear()
        assertTrue(recognizer.onDown(990f, 1000f, 2000L, 0, handle, cfg, 1000, 2000, 20, 3.0f))
        recognizer.onMove(840f, 1250f, 2040L)
        assertTrue(recognizer.onUp(840f, 1250f, 2080L))
        assertEquals(listOf(GestureDirection.SHORT_DIAG_DOWN to ActionId.KEY_HOME), cb.triggered)
    }

    @Test
    fun farSwipeWithoutHoverExecutesShortActionOnly() {
        val cb = RecordingCallbacks()
        val recognizer = GestureRecognizer(HandleSide.RIGHT, cb)
        val handle = sampleHandle(HandleSide.RIGHT, longEnabled = true)
        val cfg = GestureBehaviorConfig(quickLongAction = true, longHoldStep = 4)

        assertTrue(recognizer.onDown(990f, 1000f, 0L, 0, handle, cfg, 1000, 2000, 20, 3.0f))
        // Rapidly drag 600px across screen -> resets hover timer while moving, then release immediately
        assertEquals(HoldTimerAction.SCHEDULE_OR_RESET, recognizer.onMove(750f, 1000f, 30L))
        assertEquals(HoldTimerAction.SCHEDULE_OR_RESET, recognizer.onMove(550f, 1000f, 60L))
        assertEquals(HoldTimerAction.SCHEDULE_OR_RESET, recognizer.onMove(390f, 1000f, 90L))
        assertTrue(recognizer.onUp(390f, 1000f, 110L))
        assertEquals(listOf(GestureDirection.SHORT_HORIZONTAL to ActionId.KEY_BACK), cb.triggered)
    }

    @Test
    fun shortDepthHoverTriggersHoverActionImmediatelyWhenQuickLongEnabled() {
        val cb = RecordingCallbacks()
        val recognizer = GestureRecognizer(HandleSide.RIGHT, cb)
        val handle = sampleHandle(HandleSide.RIGHT, longEnabled = true)
        val cfg = GestureBehaviorConfig(quickLongAction = true, longHoldStep = 4, quickVibration = true)

        assertTrue(recognizer.onDown(990f, 1000f, 0L, 0, handle, cfg, 1000, 2000, 20, 3.0f))
        // Just past shortThreshold (~98px -> dx=150px), no extra long distance needed
        assertEquals(HoldTimerAction.SCHEDULE_OR_RESET, recognizer.onMove(840f, 1000f, 50L))
        assertEquals(1, cb.quickVibrated)
        // Micro-jitter keeps running timer
        assertEquals(HoldTimerAction.KEEP, recognizer.onMove(835f, 1003f, 120L))
        assertTrue(recognizer.onHoldTimerExpired(250L))
        assertEquals(listOf(GestureDirection.LONG_HORIZONTAL to ActionId.SPLIT_SCREEN), cb.triggered)
    }

    @Test
    fun shortDepthHoverArmsDoubleChevronAndTriggersOnReleaseWhenQuickLongDisabled() {
        val cb = RecordingCallbacks()
        val recognizer = GestureRecognizer(HandleSide.RIGHT, cb)
        val handle = sampleHandle(HandleSide.RIGHT, longEnabled = true)
        val cfg = GestureBehaviorConfig(quickLongAction = false, longHoldStep = 4)

        assertTrue(recognizer.onDown(990f, 1000f, 0L, 0, handle, cfg, 1000, 2000, 20, 3.0f))
        assertEquals(HoldTimerAction.SCHEDULE_OR_RESET, recognizer.onMove(840f, 1000f, 50L))
        // When quickLongAction=false, expiry arms LONG_* and vibrates instead of firing prematurely
        assertFalse(recognizer.onHoldTimerExpired(250L))
        assertEquals(1, cb.quickVibrated)
        assertTrue(cb.zonesSeen.last() == ZoneClassification.LONG_HORIZONTAL)
        // Finger stays down, slides upward into diag-up, then releases -> triggers LONG_DIAG_UP
        assertEquals(HoldTimerAction.NONE, recognizer.onMove(840f, 800f, 350L))
        assertTrue(cb.zonesSeen.last() == ZoneClassification.LONG_DIAG_UP)
        assertTrue(recognizer.onUp(840f, 800f, 400L))
        assertEquals(listOf(GestureDirection.LONG_DIAG_UP to ActionId.POPUP_VIEW), cb.triggered)
    }

    @Test
    fun distinguishesShallowAndSteepShortDownwardSwipes() {
        val cb = RecordingCallbacks()
        val recognizer = GestureRecognizer(HandleSide.LEFT, cb)
        val handle = sampleHandle(HandleSide.LEFT, longEnabled = true)
        val cfg = GestureBehaviorConfig()

        // -35 deg approx (dxIn=200, dyDown=140, slope=0.7 < shortDiagDownSlope 1.0) -> SHORT_HORIZONTAL
        assertTrue(recognizer.onDown(10f, 1000f, 0L, 0, handle, cfg, 1000, 2000, 20, 3.0f))
        recognizer.onMove(210f, 1140f, 40L)
        assertTrue(recognizer.onUp(210f, 1140f, 80L))
        assertEquals(listOf(GestureDirection.SHORT_HORIZONTAL to ActionId.KEY_BACK), cb.triggered)

        // -51 deg approx (dxIn=160, dyDown=200, slope=1.25 > shortDiagDownSlope 1.0) -> SHORT_DIAG_DOWN
        cb.triggered.clear()
        assertTrue(recognizer.onDown(10f, 1000f, 1000L, 0, handle, cfg, 1000, 2000, 20, 3.0f))
        recognizer.onMove(170f, 1200f, 1040L)
        assertTrue(recognizer.onUp(170f, 1200f, 1080L))
        assertEquals(listOf(GestureDirection.SHORT_DIAG_DOWN to ActionId.KEY_HOME), cb.triggered)
    }

    @Test
    fun keepsFoldableInnerScreenShortDistanceThumbFriendly() {
        val cb = RecordingCallbacks()
        val recognizer = GestureRecognizer(HandleSide.LEFT, cb)
        val handle = sampleHandle(HandleSide.LEFT, longEnabled = false)
        val cfg = GestureBehaviorConfig(shortDistancePercent = 20)

        // Unfolded inner screen: 2248x2480 @ density=3.25 -> refWidth = 1170px, shortThreshold ~= 114px (~35dp)
        assertTrue(recognizer.onDown(10f, 1200f, 0L, 0, handle, cfg, 2248, 2480, 26, 3.25f))
        recognizer.onMove(150f, 1200f, 40L)
        assertTrue(recognizer.onUp(150f, 1200f, 80L))
        assertEquals(listOf(GestureDirection.SHORT_HORIZONTAL to ActionId.KEY_BACK), cb.triggered)
    }

    @Test
    fun cancelsOnScrollAndPullBack() {
        val cb = RecordingCallbacks()
        val recognizer = GestureRecognizer(HandleSide.LEFT, cb)
        val handle = sampleHandle(HandleSide.LEFT)
        val cfg = GestureBehaviorConfig()

        // Vertical scroll > 75 deg before committing (dx=20, dy=300)
        assertTrue(recognizer.onDown(10f, 1000f, 0L, 0, handle, cfg, 1000, 2000, 20, 3.0f))
        recognizer.onMove(30f, 700f, 40L)
        assertFalse(recognizer.onUp(30f, 700f, 80L))
        assertTrue(cb.triggered.isEmpty())

        // Pull-back cancellation after passing short threshold
        assertTrue(recognizer.onDown(10f, 1000f, 1000L, 0, handle, cfg, 1000, 2000, 20, 3.0f))
        recognizer.onMove(350f, 1000f, 1040L)
        assertFalse(recognizer.onUp(60f, 1000f, 1080L))
        assertTrue(cb.triggered.isEmpty())
    }

    @Test
    fun steepVerticalDragAfterCrossingShortThresholdTriggersDiagonalInsteadOfCancel() {
        val cb = RecordingCallbacks()
        val recognizer = GestureRecognizer(HandleSide.LEFT, cb)
        val handle = sampleHandle(HandleSide.LEFT, longEnabled = false)
        val cfg = GestureBehaviorConfig()

        assertTrue(recognizer.onDown(10f, 1000f, 0L, 0, handle, cfg, 1000, 2000, 20, 3.0f))
        // Pull inward past shortThreshold -> gesture is committed
        recognizer.onMove(130f, 1000f, 40L)
        // Steep upward drag (> 75 deg slope from origin): dxIn=120, dyUp=700
        recognizer.onMove(130f, 300f, 120L)
        assertTrue(recognizer.isActive)
        assertTrue(recognizer.onUp(130f, 300f, 180L))
        assertEquals(listOf(GestureDirection.SHORT_DIAG_UP to ActionId.KEY_RECENTS), cb.triggered)
    }

    @Test
    fun ignoresSecondaryPointer() {
        val cb = RecordingCallbacks()
        val recognizer = GestureRecognizer(HandleSide.LEFT, cb)
        assertFalse(recognizer.onDown(10f, 500f, 0L, 1, sampleHandle(HandleSide.LEFT), GestureBehaviorConfig(), 1000, 2000, 20, 3.0f))
    }
}
