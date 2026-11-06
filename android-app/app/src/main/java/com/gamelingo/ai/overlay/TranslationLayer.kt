package com.gamelingo.ai.overlay

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import com.gamelingo.ai.render.RenderItem

/**
 * Shows each translated region in its own small, non-touchable window.
 * Updates are double-buffered: new windows are added before old ones are removed, and regions whose
 * text and position did not change are left untouched, so a stable dialogue never flickers.
 */
class TranslationLayer(private val context: Context) {

    private class Shown(val item: RenderItem, val view: ImageView, val wm: WindowManager, val params: WindowManager.LayoutParams)

    private val shown = LinkedHashMap<String, Shown>()
    var userHidden = false
        private set
    private var captureHidden = false

    val isEmpty get() = shown.isEmpty()
    val trusted get() = shown.values.firstOrNull()?.params?.type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY

    fun screenRects(): List<Rect> = shown.values.map { it.item.rect }

    fun show(items: List<RenderItem>, tapThrough: Boolean) {
        val incoming = items.associateBy { it.key }
        val (wm, type) = OverlayWindows.boxHost(context)
        val stale = ArrayList<Shown>()
        // Replace windows whose host type changed (accessibility helper switched on/off).
        shown.values.filter { it.params.type != type }.forEach { stale += it }
        stale.forEach { shown.remove(it.item.key) }

        for ((key, item) in incoming) {
            val cur = shown[key]
            if (cur != null && cur.item.rect == item.rect && cur.item.translated == item.translated) {
                item.bitmap.recycle(); continue
            }
            val view = ImageView(context).apply {
                setImageBitmap(item.bitmap)
                scaleType = ImageView.ScaleType.FIT_XY
                visibility = if (userHidden || captureHidden) View.INVISIBLE else View.VISIBLE
            }
            val p = OverlayWindows.params(type, item.rect.left, item.rect.top, item.rect.width(), item.rect.height(), touchable = false)
            // Android 12+ blocks taps through ordinary overlays that are more than 80% opaque.
            if (type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY && tapThrough) p.alpha = 0.8f
            val added = runCatching { wm.addView(view, p) }.isSuccess
            if (added) {
                cur?.let { stale += it }
                shown[key] = Shown(item, view, wm, p)
            }
        }
        shown.keys.filter { it !in incoming }.forEach { k -> shown.remove(k)?.let { stale += it } }
        // Remove old windows only after the new ones are attached (no gap where English is visible).
        stale.forEach { OverlayWindows.safeRemove(it.wm, it.view); recycleLater(it) }
    }

    private fun recycleLater(s: Shown) {
        // The window was removed with removeViewImmediate, so the bitmap is no longer drawn.
        s.view.setImageDrawable(null)
        if (!s.item.bitmap.isRecycled) s.item.bitmap.recycle()
    }

    /** Window state of every shown region (used by Diagnostics and the device tests). */
    fun debugStates(): List<String> = shown.values.map {
        "${it.item.rect.flattenToString()} attached=${it.view.isAttachedToWindow} shown=${it.view.isShown} " +
            "drawn=${it.view.width}x${it.view.height} type=${it.params.type}"
    }

    fun clear() {
        shown.values.forEach { OverlayWindows.safeRemove(it.wm, it.view); it.view.setImageDrawable(null) }
        shown.clear()
    }

    fun setUserHidden(hidden: Boolean) {
        userHidden = hidden
        applyVisibility()
    }

    /** Temporarily hides boxes while a frame is captured (only needed when the capture includes overlays). */
    fun setCaptureHidden(hidden: Boolean) {
        captureHidden = hidden
        applyVisibility()
    }

    private fun applyVisibility() {
        val v = if (userHidden || captureHidden) View.INVISIBLE else View.VISIBLE
        shown.values.forEach { it.view.visibility = v }
    }
}
