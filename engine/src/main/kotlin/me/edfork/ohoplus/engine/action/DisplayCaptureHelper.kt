package me.edfork.ohoplus.engine.action

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Environment
import android.os.ServiceManager
import android.provider.MediaStore
import android.view.IWindowManager
import android.view.SurfaceControl
import android.view.View
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.Method
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Android 14–17 hardware screen capture + MediaStore gallery export helpers.
 * Uses cached reflection over `android.window.ScreenCaptureInternal` (Android 17+)
 * and `android.window.ScreenCapture` (Android 14–16), returning software ARGB_8888 bitmaps.
 */
object DisplayCaptureHelper {

    private data class CaptureReflect(
        val screenCaptureClass: Class<*>,
        val builderClass: Class<*>,
        val listenerBaseClass: Class<*>,
        val createSyncListenerMethod: Method,
        val setSourceCropMethod: Method,
        val setFrameScaleMethod: Method?,
        val setExcludeLayersMethod: Method?,
        val buildArgsMethod: Method,
        val captureDisplayMethod: Method,
        val getBufferMethod: Method,
        val asBitmapMethod: Method,
    )

    @Volatile
    private var cachedReflect: CaptureReflect? = null

    fun captureDisplay(
        context: Context,
        displayId: Int,
        cropRect: Rect? = null,
        frameScale: Float? = null,
        excludeViews: List<View> = emptyList(),
    ): Bitmap? {
        val wm = runCatching {
            IWindowManager.Stub.asInterface(ServiceManager.getService("window"))
        }.getOrNull() ?: return null

        val reflect = resolveReflect(wm, context.classLoader) ?: return null

        return runCatching {
            val builder = reflect.builderClass.getConstructor().newInstance()
            if (cropRect != null && !cropRect.isEmpty) {
                reflect.setSourceCropMethod.invoke(builder, cropRect)
            }
            if (frameScale != null && frameScale in 0.05f..0.99f && reflect.setFrameScaleMethod != null) {
                runCatching { reflect.setFrameScaleMethod.invoke(builder, frameScale) }
            }
            if (excludeViews.isNotEmpty() && reflect.setExcludeLayersMethod != null) {
                val controls = excludeViews.mapNotNull { extractSurfaceControl(it) }
                if (controls.isNotEmpty()) {
                    val arr = ReflectArray.newInstance(SurfaceControl::class.java, controls.size)
                    for (i in controls.indices) {
                        ReflectArray.set(arr, i, controls[i])
                    }
                    runCatching { reflect.setExcludeLayersMethod.invoke(builder, arr) }
                }
            }

            val captureArgs = reflect.buildArgsMethod.invoke(builder)
            val syncListener = reflect.createSyncListenerMethod.invoke(null) ?: return@runCatching null
            reflect.captureDisplayMethod.invoke(wm, displayId, captureArgs, syncListener)

            val hwBuffer = reflect.getBufferMethod.invoke(syncListener) ?: return@runCatching null
            val rawBmp = reflect.asBitmapMethod.invoke(hwBuffer) as? Bitmap ?: return@runCatching null

            if (rawBmp.config == Bitmap.Config.HARDWARE) {
                val swBmp = rawBmp.copy(Bitmap.Config.ARGB_8888, false)
                rawBmp.recycle()
                swBmp
            } else if (rawBmp.config != Bitmap.Config.ARGB_8888) {
                val swBmp = rawBmp.copy(Bitmap.Config.ARGB_8888, false)
                rawBmp.recycle()
                swBmp
            } else {
                rawBmp
            }
        }.getOrNull()
    }

    fun applyOvalMask(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
        canvas.drawOval(rect, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    fun savePngToGallery(context: Context, bitmap: Bitmap, prefix: String = "OHO_Region"): String? {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "${prefix}_$timestamp.png"
        return saveToMediaStore(context, fileName, "image/png") { os ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, os)
        }
    }

    fun saveGifToGallery(context: Context, gifBytes: ByteArray, prefix: String = "OHO_GIF"): String? {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "${prefix}_$timestamp.gif"
        return saveToMediaStore(context, fileName, "image/gif") { os ->
            os.write(gifBytes)
            os.flush()
            true
        }
    }

    private inline fun saveToMediaStore(
        context: Context,
        displayName: String,
        mimeType: String,
        writer: (java.io.OutputStream) -> Boolean,
    ): String? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                "${Environment.DIRECTORY_PICTURES}/OHO+",
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = runCatching {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        }.getOrNull() ?: return null

        val ok = runCatching {
            resolver.openOutputStream(uri)?.use { os -> writer(os) } == true
        }.getOrDefault(false)

        if (!ok) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }

        val done = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        runCatching { resolver.update(uri, done, null, null) }
        return displayName
    }

    private fun extractSurfaceControl(view: View): SurfaceControl? = runCatching {
        val vri = view.javaClass.getMethod("getViewRootImpl").invoke(view) ?: return@runCatching null
        val sc = vri.javaClass.getMethod("getSurfaceControl").invoke(vri) as? SurfaceControl
        if (sc != null && sc.isValid) sc else null
    }.getOrNull()

    private fun resolveReflect(wm: IWindowManager, classLoader: ClassLoader): CaptureReflect? {
        cachedReflect?.let { return it }
        val candidates = arrayOf(
            "android.window.ScreenCaptureInternal",
            "android.window.ScreenCapture",
        )
        for (baseName in candidates) {
            val resolved = runCatching {
                val scClass = Class.forName(baseName, false, classLoader)
                val argsClass = Class.forName("$baseName\$CaptureArgs", false, classLoader)
                val builderClass = Class.forName("$baseName\$CaptureArgs\$Builder", false, classLoader)
                val listenerBaseClass = Class.forName("$baseName\$ScreenCaptureListener", false, classLoader)
                val syncListenerClass = Class.forName("$baseName\$SynchronousScreenCaptureListener", false, classLoader)
                val bufferClass = Class.forName("$baseName\$ScreenshotHardwareBuffer", false, classLoader)

                val createSync = scClass.getMethod("createSyncCaptureListener")
                val setCrop = builderClass.getMethod("setSourceCrop", Rect::class.java)
                val setScale = runCatching {
                    builderClass.getMethod("setFrameScale", Float::class.javaPrimitiveType)
                }.getOrNull()
                val setExclude = runCatching {
                    builderClass.getMethod("setExcludeLayers", Array<SurfaceControl>::class.java)
                }.getOrNull()
                val buildArgs = builderClass.getMethod("build")
                val captureDisplay = wm.javaClass.getMethod(
                    "captureDisplay",
                    Int::class.javaPrimitiveType,
                    argsClass,
                    listenerBaseClass,
                )
                val getBuffer = syncListenerClass.getMethod("getBuffer")
                val asBitmap = bufferClass.getMethod("asBitmap")

                CaptureReflect(
                    screenCaptureClass = scClass,
                    builderClass = builderClass,
                    listenerBaseClass = listenerBaseClass,
                    createSyncListenerMethod = createSync,
                    setSourceCropMethod = setCrop,
                    setFrameScaleMethod = setScale,
                    setExcludeLayersMethod = setExclude,
                    buildArgsMethod = buildArgs,
                    captureDisplayMethod = captureDisplay,
                    getBufferMethod = getBuffer,
                    asBitmapMethod = asBitmap,
                )
            }.getOrNull()

            if (resolved != null) {
                cachedReflect = resolved
                return resolved
            }
        }
        return null
    }
}
