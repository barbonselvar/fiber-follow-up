package com.gamelingo.ai.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.gamelingo.ai.R
import com.gamelingo.ai.data.Behavior
import com.gamelingo.ai.data.TranslationMode

/** Compact control panel opened by long-pressing the floating button. */
class ControlPanel(private val context: Context, private val actions: Actions) {

    interface Actions {
        fun translateNow()
        fun setMode(mode: TranslationMode)
        fun setBehavior(behavior: Behavior)
        fun selectRegion()
        fun toggleHidden()
        fun togglePaused()
        fun openApp()
        fun stop()
    }

    data class Status(
        val mode: TranslationMode,
        val behavior: Behavior,
        val hidden: Boolean,
        val paused: Boolean,
        val statusLine: String,
    )

    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private var root: LinearLayout? = null

    val isShowing get() = root != null

    @SuppressLint("ClickableViewAccessibility")
    fun show(st: Status) {
        dismiss()
        val pad = (14 * density).toInt()
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = 20 * density
                setColor(0xF2141A22.toInt())
                setStroke((1 * density).toInt(), 0x330E7C86)
            }
            elevation = 12 * density
        }
        panel.addView(TextView(context).apply {
            text = context.getString(R.string.app_name)
            setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER
        })
        panel.addView(TextView(context).apply {
            text = st.statusLine
            setTextColor(0xFFB0BEC5.toInt()); textSize = 12f; gravity = Gravity.CENTER
            setPadding(0, 0, 0, (8 * density).toInt())
        })

        fun row(vararg buttons: Button) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            buttons.forEach { addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 4, 4, 4) }) }
        }

        fun btn(label: String, selected: Boolean = false, action: () -> Unit) = Button(context).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            setTextColor(if (selected) Color.BLACK else Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = 12 * density
                setColor(if (selected) 0xFF4DD0E1.toInt() else 0xFF263238.toInt())
            }
            minHeight = (40 * density).toInt(); minimumHeight = (40 * density).toInt()
            setOnClickListener { action() }
        }

        panel.addView(row(btn(context.getString(R.string.panel_translate_now)) { dismiss(); actions.translateNow() }))
        panel.addView(row(
            btn(context.getString(R.string.mode_ocr_short), st.mode == TranslationMode.OCR_BLACK) { actions.setMode(TranslationMode.OCR_BLACK); dismiss() },
            btn(context.getString(R.string.mode_ai_short), st.mode == TranslationMode.ADVANCED_AI) { actions.setMode(TranslationMode.ADVANCED_AI); dismiss() },
        ))
        panel.addView(row(
            btn(context.getString(R.string.behavior_manual), st.behavior == Behavior.MANUAL) { actions.setBehavior(Behavior.MANUAL); dismiss() },
            btn(context.getString(R.string.behavior_auto), st.behavior == Behavior.AUTOMATIC) { actions.setBehavior(Behavior.AUTOMATIC); dismiss() },
            btn(context.getString(R.string.behavior_dialogue), st.behavior == Behavior.DIALOGUE_FOCUS) { actions.setBehavior(Behavior.DIALOGUE_FOCUS); dismiss() },
        ))
        panel.addView(row(btn(context.getString(R.string.panel_select_region)) { dismiss(); actions.selectRegion() }))
        panel.addView(row(
            btn(context.getString(if (st.hidden) R.string.panel_show else R.string.panel_hide)) { actions.toggleHidden(); dismiss() },
            btn(context.getString(if (st.paused) R.string.panel_resume else R.string.panel_pause)) { actions.togglePaused(); dismiss() },
        ))
        panel.addView(row(
            btn(context.getString(R.string.panel_open_app)) { dismiss(); actions.openApp() },
            btn(context.getString(R.string.panel_stop)) { dismiss(); actions.stop() },
        ))
        panel.addView(row(btn(context.getString(R.string.panel_close)) { dismiss() }))

        val screen = wm.maximumWindowMetrics.bounds
        val w = minOf((340 * density).toInt(), screen.width() - (24 * density).toInt())
        val p = OverlayWindows.params(
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, 0, 0, w,
            WindowManager.LayoutParams.WRAP_CONTENT, touchable = true,
        ).apply {
            gravity = Gravity.CENTER
            flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        }
        panel.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { dismiss(); true } else false }
        if (runCatching { wm.addView(panel, p) }.isSuccess) root = panel
    }

    fun dismiss() {
        root?.let { OverlayWindows.safeRemove(wm, it) }
        root = null
    }
}
