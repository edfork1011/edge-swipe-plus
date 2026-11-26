package me.edfork.ohoplus.rom

import android.os.SystemProperties

enum class RomType {
    COLOROS,
    AOSP,
}

object RomDetector {
    fun detect(): RomType {
        val oplusVer = runCatching { SystemProperties.get("ro.build.version.oplusrom", "") }.getOrDefault("")
        if (oplusVer.isNotEmpty()) {
            return RomType.COLOROS
        }
        val hasZoomClass = runCatching {
            Class.forName("com.oplus.zoomwindow.OplusZoomWindowManager")
            true
        }.getOrDefault(false)
        return if (hasZoomClass) RomType.COLOROS else RomType.AOSP
    }
}
