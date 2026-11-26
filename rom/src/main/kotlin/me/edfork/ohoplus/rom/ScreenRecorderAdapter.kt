package me.edfork.ohoplus.rom

import android.content.ComponentName
import android.content.Context
import android.content.Intent

interface ScreenRecorderAdapter {
    fun toggleOrLaunch(context: Context): Boolean

    companion object {
        fun forRom(romType: RomType): ScreenRecorderAdapter = when (romType) {
            RomType.COLOROS -> ColorOsScreenRecorderAdapter()
            RomType.AOSP -> AospScreenRecorderAdapter()
        }
    }
}

class ColorOsScreenRecorderAdapter : ScreenRecorderAdapter {
    override fun toggleOrLaunch(context: Context): Boolean = runCatching {
        val intent = Intent().apply {
            component = ComponentName("com.oplus.screenrecorder", "com.oplus.screenrecorder.MainActivity")
            putExtra("recorder_entrance", "SystemUIControl")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

class AospScreenRecorderAdapter : ScreenRecorderAdapter {
    override fun toggleOrLaunch(context: Context): Boolean = false
}
