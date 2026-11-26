package me.edfork.ohoplus

import android.app.Application
import com.topjohnwu.superuser.Shell
import me.edfork.ohoplus.fluidcloud.FluidCloudController

class OhoApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        FluidCloudController.ensureChannel(this)
        Shell.enableVerboseLogging = BuildConfig.DEBUG
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setFlags(Shell.FLAG_MOUNT_MASTER)
                .setTimeout(10),
        )
    }
}
