package com.gamelingo.ai.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.gamelingo.ai.R
import kotlin.math.max
import kotlin.math.min

/** Full-screen overlay where the user drags a rectangle around the game's dialogue box. */
class RegionSelector(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private var root: FrameLayout? = null

    val isShowing get() = root != null

    @SuppressLint("ClickableViewAccessibility")
    fun show(initial: Rect?, onDone: (Rect?) -> Unit) {
        dismiss()
        val canvasView = SelectView(context, initial?.let { RectF(it) })
        val frame = FrameLayout(context)
        frame.addView(canvasView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val pad = (10 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply { cornerRadius = 18 * density; setColor(0xE6141A22.toInt()) }
        }
        bar.addView(TextView(context).apply {
            text = context.getString(R.string.region_hint)
            setTextColor(Color.WHITE); textSize = 13f
            setPadding(0, 0, (12 * density).toInt(), 0)
        })
        fun btn(label: Int, click: () -> Unit) = Button(context).apply {
            text = context.getString(label); isAllCaps = false
            setOnClickListener { click() }
        }
        bar.addView(btn(R.string.region_save) {
            val r = canvasView.selection()
            dismiss(); onDone(r)
        })
        bar.addView(btn(R.string.region_clear) { dismiss(); onDone(null) })
        bar.addView(btn(R.string.panel_close) { dismiss() })
        frame.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = (24 * density).toInt()
        })

        val screen = wm.maximumWindowMetrics.bounds
        val p = OverlayWindows.params(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, 0, 0, screen.width(), screen.height(), touchable = true)
        if (runCatching { wm.addView(frame, p) }.isSuccess) root = frame
    }

    fun dismiss() {
        root?.let { OverlayWindows.safeRemove(wm, it) }
        root = null
    }

    @SuppressLint("ViewConstructor")
    private class SelectView(ctx: Context, initial: RectF?) : View(ctx) {
        private var sel: RectF? = initial
        private var sx = 0f; private var sy = 0f
        private val dim = Paint().apply { color = 0x99000000.toInt() }
        private val clear = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3 * ctx.resources.displayMetrics.density
            color = 0xFF4DD0E1.toInt(); pathEffect = DashPathEffect(floatArrayOf(18f, 10f), 0f)
        }

        init { setLayerType(LAYER_TYPE_HARDWARE, null) }

        fun selection(): Rect? = sel?.takeIf { it.width() > 20 && it.height() > 10 }?.let {
            Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt())
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
            sel?.let { canvas.drawRect(it, clear); canvas.drawRect(it, border) }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.x; sy = e.y; sel = RectF(sx, sy, sx, sy) }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    sel = RectF(min(sx, e.x), min(sy, e.y), max(sx, e.x), max(sy, e.y))
                }
            }
            invalidate()
            return true
        }
    }
}
