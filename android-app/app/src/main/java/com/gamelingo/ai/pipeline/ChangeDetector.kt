package com.gamelingo.ai.pipeline

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.abs

/**
 * Cheap frame signature used to decide whether OCR is worth running again.
 * The frame (or a region of it) is reduced to a small luminance grid; comparing two grids costs
 * microseconds, so the expensive OCR/translation/inpainting only runs when something actually changed.
 */
class FrameSignature private constructor(val cols: Int, val rows: Int, val lum: IntArray, val source: Rect) {

    /** Mean absolute luminance difference (0..255) over cells not covered by [ignore] (in signature cells). */
    fun diff(other: FrameSignature?, ignoreCells: BooleanArray? = null): Float {
        if (other == null || other.cols != cols || other.rows != rows) return 255f
        var sum = 0L; var n = 0
        for (i in lum.indices) {
            if (ignoreCells != null && ignoreCells[i]) continue
            sum += abs(lum[i] - other.lum[i]); n++
        }
        return if (n == 0) 0f else sum.toFloat() / n
    }

    /** Marks cells overlapping the given image-space rects (used to ignore our own overlay boxes). */
    fun cellsCovering(rects: List<Rect>): BooleanArray {
        val out = BooleanArray(lum.size)
        if (rects.isEmpty()) return out
        val cw = source.width().toFloat() / cols; val ch = source.height().toFloat() / rows
        for (y in 0 until rows) for (x in 0 until cols) {
            val cell = Rect(
                (source.left + x * cw).toInt(), (source.top + y * ch).toInt(),
                (source.left + (x + 1) * cw).toInt(), (source.top + (y + 1) * ch).toInt()
            )
            if (rects.any { Rect.intersects(it, cell) }) out[y * cols + x] = true
        }
        return out
    }

    companion object {
        fun of(frame: Bitmap, region: Rect? = null, cols: Int = 48, rows: Int = 27): FrameSignature {
            val src = region?.let { Rect(it).apply { intersect(0, 0, frame.width, frame.height) } }
                ?: Rect(0, 0, frame.width, frame.height)
            val crop = if (src.width() == frame.width && src.height() == frame.height) frame
            else Bitmap.createBitmap(frame, src.left, src.top, src.width().coerceAtLeast(1), src.height().coerceAtLeast(1))
            val small = Bitmap.createScaledBitmap(crop, cols, rows, true)
            val px = IntArray(cols * rows)
            small.getPixels(px, 0, cols, 0, 0, cols, rows)
            if (small !== crop) small.recycle()
            if (crop !== frame) crop.recycle()
            val lum = IntArray(px.size) { i ->
                val c = px[i]
                (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            }
            return FrameSignature(cols, rows, lum, src)
        }
    }
}

/**
 * Adaptive sampling interval: fast while things change, slower while the screen is static,
 * and slower again when the phone is getting hot.
 */
class AdaptiveInterval(private val baseMs: Long, private val maxMs: Long = 2500) {
    var current = baseMs
        private set

    fun onChange() { current = baseMs }
    fun onIdle() { current = (current * 1.25).toLong().coerceAtMost(maxMs) }
    fun withThermal(thermalStatus: Int): Long = when {
        thermalStatus >= 4 -> current * 3   // THERMAL_STATUS_CRITICAL+
        thermalStatus >= 3 -> current * 2   // SEVERE
        thermalStatus >= 2 -> (current * 1.4).toLong() // MODERATE
        else -> current
    }
}
