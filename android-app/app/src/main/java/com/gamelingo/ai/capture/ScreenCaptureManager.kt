package com.gamelingo.ai.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.WindowInsets
import android.view.WindowManager
import com.gamelingo.ai.render.CaptureGeometry
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Owns the MediaProjection session. One VirtualDisplay is kept for the whole session (Android 14+
 * only allows one per consent). Frames land in an ImageReader; only the newest frame is kept and it
 * is converted to a Bitmap on demand, so idle capture costs almost nothing on the CPU.
 */
class ScreenCaptureManager(private val context: Context) {

    interface Listener {
        fun onProjectionStopped()
    }

    private val tag = "GL/Capture"
    private val wm = context.getSystemService(WindowManager::class.java)
    private val thread = HandlerThread("gl-capture").apply { start() }
    private val handler = Handler(thread.looper)

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val lock = Any()
    private var latest: Image? = null
    @Volatile var latestTimestampMs: Long = 0L
        private set

    private var scale = 0.75f
    /** Size of the captured content in screen pixels (whole display, or the single shared app). */
    private var contentW = 0
    private var contentH = 0
    @Volatile var singleAppContentSize: Pair<Int, Int>? = null
        private set

    var listener: Listener? = null
    val isActive get() = projection != null && display != null

    fun start(resultCode: Int, data: Intent, captureScale: Float) {
        stop()
        scale = captureScale.coerceIn(0.4f, 1f)
        val mpm = context.getSystemService(MediaProjectionManager::class.java)
        val mp = mpm.getMediaProjection(resultCode, data) ?: throw IllegalStateException("Screen capture permission was not granted")
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                Log.i(tag, "projection stopped by system/user")
                releaseDisplay()
                projection = null
                listener?.onProjectionStopped()
            }

            override fun onCapturedContentResize(width: Int, height: Int) {
                // Called on Android 14+; for single-app capture this is the shared app's window size.
                singleAppContentSize = width to height
                handler.post { resize(width, height) }
            }
        }, handler)
        val (w, h) = screenSize()
        createDisplay(w, h)
    }

    private fun screenSize(): Pair<Int, Int> {
        val b = wm.maximumWindowMetrics.bounds
        return b.width() to b.height()
    }

    private fun createDisplay(w: Int, h: Int) {
        contentW = w; contentH = h
        val iw = max(2, (w * scale).roundToInt()); val ih = max(2, (h * scale).roundToInt())
        val r = ImageReader.newInstance(iw, ih, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ rd ->
            val img = runCatching { rd.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            synchronized(lock) {
                latest?.close()
                latest = img
                latestTimestampMs = SystemClock.uptimeMillis()
            }
        }, handler)
        reader = r
        val dpi = context.resources.displayMetrics.densityDpi
        display = projection?.createVirtualDisplay(
            "GameLingoCapture", iw, ih, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler
        )
    }

    /** Re-sizes the capture after rotation or when the shared app's window changes size. */
    fun resize(w: Int, h: Int) {
        val vd = display ?: return
        if (w == contentW && h == contentH) return
        contentW = w; contentH = h
        val iw = max(2, (w * scale).roundToInt()); val ih = max(2, (h * scale).roundToInt())
        val old = reader
        val r = ImageReader.newInstance(iw, ih, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ rd ->
            val img = runCatching { rd.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            synchronized(lock) { latest?.close(); latest = img; latestTimestampMs = SystemClock.uptimeMillis() }
        }, handler)
        vd.resize(iw, ih, context.resources.displayMetrics.densityDpi)
        vd.surface = r.surface
        reader = r
        synchronized(lock) { latest?.close(); latest = null }
        old?.close()
    }

    /** Call on configuration change (rotation) when capturing the whole screen. */
    fun onScreenChanged() {
        if (singleAppContentSize != null) return
        val (w, h) = screenSize()
        handler.post { resize(w, h) }
    }

    /** Geometry that maps capture pixels back to screen pixels. */
    fun geometry(): CaptureGeometry {
        val (sw, sh) = screenSize()
        var ox = 0; var oy = 0
        if (contentW in 1 until sw || contentH in 1 until sh) {
            // The shared app is smaller than the display (letterboxed around a camera cut-out).
            val insets = wm.maximumWindowMetrics.windowInsets.getInsets(WindowInsets.Type.displayCutout())
            ox = if (contentW < sw) (if (insets.left > 0) insets.left else (sw - contentW - insets.right).coerceAtLeast(0)) else 0
            oy = if (contentH < sh) (if (insets.top > 0) insets.top else (sh - contentH - insets.bottom).coerceAtLeast(0)) else 0
        }
        val imgW = reader?.width ?: (contentW * scale).roundToInt()
        val s = if (contentW > 0) imgW.toFloat() / contentW else scale
        return CaptureGeometry(s, ox, oy, sw, sh)
    }

    /** Converts the newest frame to a Bitmap (or null if no frame has arrived yet). */
    fun latestBitmap(): Bitmap? = synchronized(lock) {
        val img = latest ?: return null
        toBitmap(img)
    }

    /** Waits for a frame newer than [afterMs] (uptime), e.g. after hiding our overlay. */
    suspend fun freshBitmap(afterMs: Long, timeoutMs: Long = 400): Bitmap? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (latestTimestampMs > afterMs) return latestBitmap()
            delay(8)
        }
        return latestBitmap()
    }

    private fun toBitmap(img: Image): Bitmap? = runCatching {
        val plane = img.planes[0]
        val buf = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * img.width
        val full = Bitmap.createBitmap(img.width + rowPadding / pixelStride, img.height, Bitmap.Config.ARGB_8888)
        buf.rewind()
        full.copyPixelsFromBuffer(buf)
        if (full.width == img.width) full else Bitmap.createBitmap(full, 0, 0, img.width, img.height).also { full.recycle() }
    }.onFailure { Log.w(tag, "frame conversion failed", it) }.getOrNull()

    private fun releaseDisplay() {
        runCatching { display?.release() }
        display = null
        synchronized(lock) { latest?.close(); latest = null }
        runCatching { reader?.close() }
        reader = null
    }

    fun stop() {
        releaseDisplay()
        runCatching { projection?.stop() }
        projection = null
        singleAppContentSize = null
    }

    fun shutdown() {
        stop()
        thread.quitSafely()
    }

    companion object {
        val supportsAppCapture = Build.VERSION.SDK_INT >= 34
    }
}
