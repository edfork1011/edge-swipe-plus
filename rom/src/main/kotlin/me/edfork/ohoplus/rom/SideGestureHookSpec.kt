package me.edfork.ohoplus.rom

data class HookMethodCandidate(
    val className: String,
    val methodName: String,
    val parameterTypes: List<String>,
)

data class SideGestureHookSpec(
    val className: String,
    val methodName: String,
    val displaySpecificNote: String,
    val primaryCandidate: HookMethodCandidate,
    val fallbackCandidates: List<HookMethodCandidate>,
) {
    val allCandidates: List<HookMethodCandidate>
        get() = listOf(primaryCandidate) + fallbackCandidates

    companion object {
        fun forRom(romType: RomType): SideGestureHookSpec = when (romType) {
            RomType.COLOROS -> {
                val primary = HookMethodCandidate(
                    className = "com.oplus.systemui.navigationbar.gesture.sidegesture.SideGestureDetector",
                    methodName = "onMotionEventImpl",
                    parameterTypes = listOf("android.view.MotionEvent", "java.util.Map"),
                )
                val fallback = HookMethodCandidate(
                    className = "com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler",
                    methodName = "onMotionEvent",
                    parameterTypes = listOf("android.view.MotionEvent"),
                )
                SideGestureHookSpec(
                    className = primary.className,
                    methodName = primary.methodName,
                    displaySpecificNote = "ColorOS 14-17 SystemUI edge-swipe gesture detector",
                    primaryCandidate = primary,
                    fallbackCandidates = listOf(fallback),
                )
            }
            RomType.AOSP -> {
                val primary = HookMethodCandidate(
                    className = "com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler",
                    methodName = "onMotionEvent",
                    parameterTypes = listOf("android.view.MotionEvent"),
                )
                val fallback = HookMethodCandidate(
                    className = "com.android.systemui.navigationbar.gestural.DisplayBackGestureHandlerImpl",
                    methodName = "onMotionEvent",
                    parameterTypes = listOf("android.view.MotionEvent"),
                )
                SideGestureHookSpec(
                    className = primary.className,
                    methodName = primary.methodName,
                    displaySpecificNote = "AOSP EdgeBackGestureHandler fallback",
                    primaryCandidate = primary,
                    fallbackCandidates = listOf(fallback),
                )
            }
        }
    }
}
