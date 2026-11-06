package com.gamelingo.ai.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.gamelingo.ai.access.GameLingoAccessibilityService

/** Helpers to create overlay windows of the right type. */
object OverlayWindows {

    /**
     * Window manager + type for non-interactive translation boxes.
     * The accessibility overlay is preferred because Android treats it as trusted: it may be fully opaque
     * and taps still reach the game underneath.
     */
    fun boxHost(fallback: Context): Pair<WindowManager, Int> {
        val a11y = GameLingoAccessibilityService.instance
        return if (a11y != null) {
            a11y.getSystemService(WindowManager::class.java) to WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            fallback.getSystemService(WindowManager::class.java) to WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }
    }

    fun params(type: Int, x: Int, y: Int, w: Int, h: Int, touchable: Boolean, focusable: Boolean = false): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (!focusable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        return WindowManager.LayoutParams(w, h, type, flags, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
        }
    }

    fun safeRemove(wm: WindowManager, v: View) {
        runCatching { if (v.isAttachedToWindow) wm.removeViewImmediate(v) else wm.removeView(v) }
    }
}
