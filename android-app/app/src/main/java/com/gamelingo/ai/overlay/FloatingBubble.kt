package com.gamelingo.ai.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.min

/** Small round floating button: tap = translate, long-press = control panel, drag = move (snaps to edge). */
class FloatingBubble(
    private val context: Context,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit,
) {
    enum class State { IDLE, BUSY, NEED_CAPTURE, ERROR, PAUSED }

    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private var sizePx = (52 * density).toInt()
    private val view = BubbleView(context)
    private var params: WindowManager.LayoutParams? = null
    var attached = false
        private set

    fun show(sizeDp: Int, opacityPercent: Int) {
        sizePx = (sizeDp * density).toInt()
        view.alpha = opacityPercent.coerceIn(30, 100) / 100f
        if (attached) {
            params?.let { it.width = sizePx; it.height = sizePx; runCatching { wm.updateViewLayout(view, it) } }
            return
        }
        val screen = wm.maximumWindowMetrics.bounds
        val p = OverlayWindows.params(
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            screen.width() - sizePx - (8 * density).toInt(), screen.height() / 3, sizePx, sizePx, touchable = true,
        )
        params = p
        attached = runCatching { wm.addView(view, p) }.isSuccess
    }

    fun remove() {
        if (attached) OverlayWindows.safeRemove(wm, view)
        attached = false
    }

    fun setState(s: State) { view.state = s; view.invalidate() }
    fun setBadge(text: String) { view.badge = text; view.invalidate() }
    fun setCaptureHidden(hidden: Boolean) { view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE }
    fun setVisible(v: Boolean) { view.visibility = if (v) View.VISIBLE else View.GONE }

    /** Screen rect of the bubble (excluded from OCR when the capture contains overlays). */
    fun screenRect(): Rect? = params?.let { Rect(it.x, it.y, it.x + sizePx, it.y + sizePx) }

    private fun snapToEdge() {
        val p = params ?: return
        val w = wm.maximumWindowMetrics.bounds.width()
        val target = if (p.x + sizePx / 2 < w / 2) (4 * density).toInt() else w - sizePx - (4 * density).toInt()
        ValueAnimator.ofInt(p.x, target).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener { a -> p.x = a.animatedValue as Int; runCatching { wm.updateViewLayout(view, p) } }
            start()
        }
    }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private inner class BubbleView(ctx: Context) : View(ctx) {
        var state = State.NEED_CAPTURE
        var badge = "OCR"
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xCCFFFFFF.toInt() }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
        }
        private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
        }
        private val uiHandler = Handler(Looper.getMainLooper())
        private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop
        private var downX = 0f; private var downY = 0f
        private var startX = 0; private var startY = 0
        private var dragging = false
        private var longPressed = false
        private val longPress = Runnable { longPressed = true; performHapticFeedback(0); onLongPress() }

        override fun onDraw(canvas: Canvas) {
            val r = min(width, height) / 2f
            fill.color = when (state) {
                State.IDLE -> 0xFF0E7C86.toInt()
                State.BUSY -> 0xFFF5A623.toInt()
                State.NEED_CAPTURE -> 0xFF546E7A.toInt()
                State.ERROR -> 0xFFD32F2F.toInt()
                State.PAUSED -> 0xFF37474F.toInt()
            }
            canvas.drawCircle(r, r, r - 1, fill)
            ring.strokeWidth = r * 0.08f
            canvas.drawCircle(r, r, r - ring.strokeWidth, ring)
            glyph.textSize = r * 0.78f
            val g = when (state) { State.NEED_CAPTURE -> "!"; State.PAUSED -> "II"; else -> "ع" }
            canvas.drawText(g, r, r + glyph.textSize * 0.2f, glyph)
            text.textSize = r * 0.34f
            canvas.drawText(badge, r, r * 1.72f, text)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val p = params ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y
                    dragging = false; longPressed = false
                    uiHandler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true; uiHandler.removeCallbacks(longPress)
                    }
                    if (dragging) {
                        p.x = startX + dx.toInt(); p.y = startY + dy.toInt()
                        runCatching { wm.updateViewLayout(this, p) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    uiHandler.removeCallbacks(longPress)
                    if (dragging) snapToEdge() else if (!longPressed) { performClick(); onTap() }
                }
                MotionEvent.ACTION_CANCEL -> uiHandler.removeCallbacks(longPress)
            }
            return true
        }

        override fun performClick(): Boolean { super.performClick(); return true }
    }
}
