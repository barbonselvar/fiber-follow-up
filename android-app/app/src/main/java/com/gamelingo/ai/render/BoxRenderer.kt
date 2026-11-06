package com.gamelingo.ai.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import com.gamelingo.ai.data.AppSettings
import com.gamelingo.ai.data.TextAlignment
import com.gamelingo.ai.ocr.TextRegion
import com.gamelingo.ai.vision.Patch
import com.gamelingo.ai.vision.PatchMethod
import kotlin.math.max
import kotlin.math.roundToInt

/** Maps capture-image coordinates to screen coordinates. */
data class CaptureGeometry(
    val scale: Float,          // image pixels per screen pixel
    val offsetX: Int,          // screen position of the captured content's left edge
    val offsetY: Int,
    val screenWidth: Int,
    val screenHeight: Int,
) {
    fun toScreen(r: Rect) = Rect(
        (r.left / scale).roundToInt() + offsetX,
        (r.top / scale).roundToInt() + offsetY,
        (r.right / scale).roundToInt() + offsetX,
        (r.bottom / scale).roundToInt() + offsetY,
    )

    fun toImage(r: Rect) = Rect(
        ((r.left - offsetX) * scale).roundToInt(),
        ((r.top - offsetY) * scale).roundToInt(),
        ((r.right - offsetX) * scale).roundToInt(),
        ((r.bottom - offsetY) * scale).roundToInt(),
    )

    companion object {
        fun identity(w: Int, h: Int) = CaptureGeometry(1f, 0, 0, w, h)
    }
}

/** How a translated region is shown. Surfaced on the floating button so fallbacks are never hidden. */
enum class ModeUsed(val badge: String) {
    OCR_PANEL("OCR"),
    AI_SOLID("AI"),
    AI_TEMPORAL("AI"),
    AI_INPAINT("AI"),
    AI_PANEL_FALLBACK("AI↓"),
    AI_FALLBACK_OCR("OCR↓"),
}

data class RenderItem(
    val key: String,
    val rect: Rect,          // screen coordinates
    val bitmap: Bitmap,
    val mode: ModeUsed,
    val source: String,
    val translated: String,
)

class BoxRenderer(private val density: Float, private val scaledDensity: Float) {

    private fun alignment(a: TextAlignment) = when (a) {
        TextAlignment.START -> Layout.Alignment.ALIGN_NORMAL
        TextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
        TextAlignment.END -> Layout.Alignment.ALIGN_OPPOSITE
    }

    private fun layout(text: String, paint: TextPaint, width: Int, align: Layout.Alignment): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, max(1, width))
            .setAlignment(align)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setLineSpacing(0f, 1.08f)
            .setIncludePad(true)
            .setBreakStrategy(LineBreaker.BREAK_STRATEGY_HIGH_QUALITY)
            .build()

    private fun basePaint(sizePx: Float, color: Int, bold: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = sizePx
        this.color = color
        typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun autoTextSize(lineHeightScreen: Float, factor: Float) =
        (lineHeightScreen * factor).coerceIn(11f * scaledDensity, 40f * scaledDensity)

    /** Mode 1: opaque panel that fully covers the original text, translation drawn on top. */
    fun renderOcrBox(region: TextRegion, translated: String, s: AppSettings, geo: CaptureGeometry, mode: ModeUsed = ModeUsed.OCR_PANEL): RenderItem {
        val orig = geo.toScreen(region.box)
        val lh = region.lineHeight / geo.scale
        val pad = (s.paddingDp * density + lh * 0.18f).roundToInt()
        val cover = Rect(orig).apply { inset(-pad, -pad) }

        val sizePx = if (s.fontSizeSp > 0f) s.fontSizeSp * scaledDensity else autoTextSize(lh, 0.86f)
        val paint = basePaint(sizePx, s.textColor, s.boldText)
        val innerW = max(cover.width() - 2 * pad, (sizePx * 6).roundToInt()).coerceAtMost(geo.screenWidth - 2 * pad)
        var lay = layout(translated, paint, innerW, alignment(s.alignment))
        // Shrink a little if the translation is far taller than the original box.
        if (s.fontSizeSp <= 0f && lay.height > cover.height() * 2.2f) {
            paint.textSize = max(10f * scaledDensity, sizePx * 0.82f)
            lay = layout(translated, paint, innerW, alignment(s.alignment))
        }
        val boxW = max(cover.width(), innerW + 2 * pad)
        val boxH = max(cover.height(), lay.height + 2 * pad)
        val box = Rect(0, 0, boxW, boxH)
        box.offsetTo(cover.centerX() - boxW / 2, cover.centerY() - boxH / 2)
        box.offset((s.offsetXDp * density).roundToInt(), (s.offsetYDp * density).roundToInt())
        clampInto(box, geo)

        val bmp = Bitmap.createBitmap(box.width(), box.height(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bgAlpha = (s.backgroundOpacity.coerceIn(0, 100) * 255 / 100)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (s.backgroundColor and 0x00FFFFFF) or (bgAlpha shl 24) }
        val radius = s.cornerRadiusDp * density
        c.drawRoundRect(RectF(0f, 0f, box.width().toFloat(), box.height().toFloat()), radius, radius, bgPaint)
        if (bgAlpha < 250) paint.setShadowLayer(sizePx * 0.12f, 0f, sizePx * 0.05f, 0xCC000000.toInt())
        c.save()
        c.translate(((box.width() - innerW) / 2).toFloat(), ((box.height() - lay.height) / 2).toFloat())
        lay.draw(c)
        c.restore()
        return RenderItem(region.key(), box, bmp, mode, region.text, translated)
    }

    /** Mode 2: reconstructed background patch + translation styled like the original text. */
    fun renderAdvanced(region: TextRegion, translated: String, patch: Patch, s: AppSettings, geo: CaptureGeometry): RenderItem {
        val orig = geo.toScreen(region.box)
        val patchRect = geo.toScreen(patch.rect)
        val lh = region.lineHeight / geo.scale
        val st = patch.style
        val color = if (s.matchTextStyle) st.textColor else s.textColor
        val bold = if (s.matchTextStyle) st.bold || s.boldText else s.boldText
        val sizePx = if (s.fontSizeSp > 0f) s.fontSizeSp * scaledDensity else autoTextSize(lh, 0.95f)
        val fill = basePaint(sizePx, color, bold)
        val width = max(orig.width(), (sizePx * 6).roundToInt()).coerceAtMost(geo.screenWidth - 16)
        val align = alignment(s.alignment)
        var lay = layout(translated, fill, width, align)
        if (s.fontSizeSp <= 0f && lay.height > orig.height() * 1.9f) {
            fill.textSize = max(10f * scaledDensity, sizePx * 0.8f)
            lay = layout(translated, fill, width, align)
        }

        val outlineColor = if (s.matchTextStyle) st.outlineColor else null
        val stroke = outlineColor?.let {
            TextPaint(fill).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(1.5f, fill.textSize * 0.11f)
                strokeJoin = Paint.Join.ROUND
                this.color = it
            }
        }
        if (stroke == null) {
            // Soft shadow keeps the text readable on reconstructed or busy backgrounds.
            val shadow = if (luma(color) > 0.5f) 0xD0000000.toInt() else 0xB0FFFFFF.toInt()
            fill.setShadowLayer(max(2f, fill.textSize * 0.12f), 0f, fill.textSize * 0.05f, shadow)
        }

        val textRect = Rect(0, 0, width, lay.height)
        textRect.offsetTo(orig.centerX() - width / 2, orig.centerY() - lay.height / 2)
        textRect.offset((s.offsetXDp * density).roundToInt(), (s.offsetYDp * density).roundToInt())

        val box = Rect(patchRect).apply { union(textRect) }
        clampInto(box, geo)

        val bmp = Bitmap.createBitmap(box.width(), box.height(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val dst = Rect(patchRect).apply { offset(-box.left, -box.top) }
        val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        if (patch.method == PatchMethod.PANEL) {
            val r = 10f * density
            val path = Path().apply { addRoundRect(RectF(dst), r, r, Path.Direction.CW) }
            c.save(); c.clipPath(path); c.drawBitmap(patch.bitmap, null, dst, p); c.restore()
        } else {
            c.drawBitmap(patch.bitmap, null, dst, p)
        }
        c.save()
        c.translate((textRect.left - box.left).toFloat(), (textRect.top - box.top).toFloat())
        if (stroke != null) layout(translated, stroke, width, align).draw(c)
        lay.draw(c)
        c.restore()

        val mode = when (patch.method) {
            PatchMethod.SOLID -> ModeUsed.AI_SOLID
            PatchMethod.TEMPORAL -> ModeUsed.AI_TEMPORAL
            PatchMethod.INPAINT_TELEA, PatchMethod.INPAINT_NS -> ModeUsed.AI_INPAINT
            PatchMethod.PANEL -> ModeUsed.AI_PANEL_FALLBACK
        }
        return RenderItem(region.key(), box, bmp, mode, region.text, translated)
    }

    private fun clampInto(r: Rect, geo: CaptureGeometry) {
        if (r.width() > geo.screenWidth) { r.left = 0; r.right = geo.screenWidth }
        if (r.height() > geo.screenHeight) { r.top = 0; r.bottom = geo.screenHeight }
        if (r.left < 0) r.offset(-r.left, 0)
        if (r.top < 0) r.offset(0, -r.top)
        if (r.right > geo.screenWidth) r.offset(geo.screenWidth - r.right, 0)
        if (r.bottom > geo.screenHeight) r.offset(0, geo.screenHeight - r.bottom)
    }

    private fun luma(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    companion object {
        /** Draws render items onto a screen-sized copy of a frame (self-test, previews, CI tests). */
        fun compose(screenFrame: Bitmap, items: List<RenderItem>): Bitmap {
            val out = screenFrame.copy(Bitmap.Config.ARGB_8888, true)
            val c = Canvas(out)
            val p = Paint(Paint.FILTER_BITMAP_FLAG)
            items.forEach { c.drawBitmap(it.bitmap, null, it.rect, p) }
            return out
        }
    }
}
