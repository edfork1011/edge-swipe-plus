package me.edfork.ohoplus.fluidcloud

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import me.edfork.ohoplus.core.shell.ShellFluidContract
import me.edfork.ohoplus.core.shell.ShellFluidPhase
import me.edfork.ohoplus.core.shell.ShellFluidRenderModel

/**
 * Secured ContentProvider endpoint allowing hooked `com.android.systemui` to trigger and dismiss
 * ColorOS Fluid Cloud Live Updates through `me.edfork.ohoplus` via Binder IPC.
 */
class FluidCloudProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        enforceAllowedCaller()
        val ctx = context ?: return Bundle().apply { putBoolean("ok", false) }

        return when (method) {
            ShellFluidContract.METHOD_POST -> {
                if (!FluidCloudController.isSupportedDevice()) {
                    return Bundle().apply { putBoolean("ok", false) }
                }
                val model = modelFromBundle(extras)
                if (model == null) {
                    Bundle().apply { putBoolean("ok", false) }
                } else {
                    val token = extras?.getLong(ShellFluidContract.KEY_TOKEN, 0L) ?: 0L
                    FluidCloudController.postOrUpdate(ctx, model, token)
                    Bundle().apply { putBoolean("ok", true) }
                }
            }
            ShellFluidContract.METHOD_DISMISS -> {
                val expectedToken = extras?.getLong(ShellFluidContract.KEY_TOKEN, 0L) ?: 0L
                FluidCloudController.dismiss(ctx, expectedToken)
                Bundle().apply { putBoolean("ok", true) }
            }
            ShellFluidContract.METHOD_STATUS -> Bundle().apply {
                putBoolean("ok", true)
                putBoolean("supported", FluidCloudController.isSupportedDevice())
                putBoolean("notifications_enabled", FluidCloudController.areNotificationsEnabled(ctx))
                putBoolean("can_post_promoted", FluidCloudController.canPostPromoted(ctx))
            }
            else -> Bundle().apply {
                putBoolean("ok", false)
                putString("error", "Unknown method: $method")
            }
        }
    }

    private fun modelFromBundle(bundle: Bundle?): ShellFluidRenderModel? {
        if (bundle == null) return null
        val title = bundle.getString(ShellFluidContract.KEY_TITLE)?.takeIf { it.isNotBlank() } ?: return null
        val capsule = bundle.getString(ShellFluidContract.KEY_CAPSULE).orEmpty().ifBlank { title }
        return ShellFluidRenderModel(
            phase = ShellFluidPhase.fromName(bundle.getString(ShellFluidContract.KEY_PHASE)),
            capsuleText = capsule,
            title = title,
            detail = bundle.getString(ShellFluidContract.KEY_DETAIL).orEmpty(),
            autoDismissMs = bundle.getLong(ShellFluidContract.KEY_AUTO_DISMISS_MS, 0L),
            staleTimeoutMs = bundle.getLong(ShellFluidContract.KEY_STALE_TIMEOUT_MS, 0L),
        )
    }

    private fun enforceAllowedCaller() {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid() || uid == 0 || uid == Process.SYSTEM_UID || uid == 2000) {
            return
        }
        val callerPkg = callingPackage
        if (callerPkg != null && callerPkg in ALLOWED_PACKAGES) {
            return
        }
        val pkgs = context?.packageManager?.getPackagesForUid(uid)
        if (pkgs != null && pkgs.any { it in ALLOWED_PACKAGES }) {
            return
        }
        throw SecurityException("Unauthorized FluidCloud caller: pkg=$callerPkg uid=$uid")
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        private val ALLOWED_PACKAGES = setOf(
            "me.edfork.ohoplus",
            "com.android.systemui",
        )
    }
}
