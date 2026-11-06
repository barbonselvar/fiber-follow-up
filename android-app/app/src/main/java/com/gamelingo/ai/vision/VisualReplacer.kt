package com.gamelingo.ai.vision

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.gamelingo.ai.data.InpaintMethod
import com.gamelingo.ai.ocr.TextRegion
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.photo.Photo
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class PatchMethod { SOLID, TEMPORAL, INPAINT_TELEA, INPAINT_NS, PANEL }

/** Visual style estimated from the original text pixels. */
data class TextStyle(
    val textColor: Int,
    val outlineColor: Int?,
    val bold: Boolean,
    val darkBackground: Boolean,
)

/** A reconstructed background patch, in frame (capture image) coordinates. */
data class Patch(
    val rect: Rect,
    val bitmap: Bitmap,
    val method: PatchMethod,
    val style: TextStyle,
    val backgroundStd: Double,
    val maskRatio: Double,
    val note: String,
)

/** Frame converted once to OpenCV mats; release() after the frame is processed. */
class FrameMats(bitmap: Bitmap) {
    val rgb = Mat()
    val gray = Mat()
    val width = bitmap.width
    val height = bitmap.height

    init {
        val rgba = Mat()
        Utils.bitmapToMat(bitmap, rgba)
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
        Imgproc.cvtColor(rgb, gray, Imgproc.COLOR_RGB2GRAY)
        rgba.release()
    }

    fun release() { rgb.release(); gray.release() }
}

/**
 * Keeps the last processed frame so that a region which was free of text in a previous frame can be
 * restored from real pixels (temporal background reconstruction) instead of being hallucinated.
 */
class TemporalCache {
    var rgb: Mat? = null
        private set
    var gray: Mat? = null
        private set
    var textRects: List<Rect> = emptyList()
        private set

    fun update(frame: FrameMats, rects: List<Rect>) {
        rgb?.release(); gray?.release()
        rgb = frame.rgb.clone(); gray = frame.gray.clone()
        textRects = rects
    }

    fun clear() { rgb?.release(); gray?.release(); rgb = null; gray = null; textRects = emptyList() }
}

class VisualReplacer {

    private class Bag {
        val mats = ArrayList<Mat>()
        fun <T : Mat> add(m: T): T { mats += m; return m }
        fun release() { mats.forEach { it.release() } }
    }

    fun replace(
        frame: FrameMats,
        region: TextRegion,
        method: InpaintMethod,
        temporal: TemporalCache?,
    ): Patch {
        val bag = Bag()
        try {
            val lh = max(6, region.lineHeight)
            val pad = max(4, (lh * 0.4f).roundToInt())
            val crop = Rect(region.box).apply { inset(-pad, -pad) }
            if (!crop.intersect(0, 0, frame.width, frame.height)) throw IllegalArgumentException("region outside frame")
            val cvCrop = org.opencv.core.Rect(crop.left, crop.top, crop.width(), crop.height())

            val rgbCrop = bag.add(frame.rgb.submat(cvCrop))
            val grayCrop = bag.add(frame.gray.submat(cvCrop))

            // --- background estimate: everything in the crop that is not inside a text line box
            val lineMask = bag.add(Mat.zeros(grayCrop.size(), CvType.CV_8UC1))
            val lineRects = region.lines.map { line ->
                val r = Rect(line.box).apply { inset(-max(2, lh / 8), -max(2, lh / 8)); offset(-crop.left, -crop.top) }
                r.intersect(0, 0, crop.width(), crop.height()); r
            }.filter { it.width() > 1 && it.height() > 1 }
            lineRects.forEach { r -> Imgproc.rectangle(lineMask, org.opencv.core.Point(r.left.toDouble(), r.top.toDouble()), org.opencv.core.Point((r.right - 1).toDouble(), (r.bottom - 1).toDouble()), Scalar(255.0), -1) }
            val outsideLines = bag.add(Mat()); Core.bitwise_not(lineMask, outsideLines)
            val bgMean = if (Core.countNonZero(outsideLines) > 20) Core.mean(grayCrop, outsideLines).`val`[0] else Core.mean(grayCrop).`val`[0]

            // --- text pixel mask, line by line, with automatic polarity (light-on-dark or dark-on-light)
            val core = bag.add(Mat.zeros(grayCrop.size(), CvType.CV_8UC1))
            var textGraySum = 0.0; var textGrayN = 0
            for (r in lineRects) {
                val cr = org.opencv.core.Rect(r.left, r.top, r.width(), r.height())
                val lg = bag.add(grayCrop.submat(cr))
                val bin = bag.add(Mat())
                Imgproc.threshold(lg, bin, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
                val inv = bag.add(Mat()); Core.bitwise_not(bin, inv)
                val hiN = Core.countNonZero(bin); val loN = Core.countNonZero(inv)
                val hi = if (hiN > 0) Core.mean(lg, bin).`val`[0] else bgMean
                val lo = if (loN > 0) Core.mean(lg, inv).`val`[0] else bgMean
                val textIsLight = abs(hi - bgMean) >= abs(lo - bgMean)
                val textMask = if (textIsLight) bin else inv
                val contrast = abs((if (textIsLight) hi else lo) - bgMean)
                val dst = bag.add(core.submat(cr))
                if (contrast < 18) {
                    dst.setTo(Scalar(255.0)) // weak contrast: be conservative and remove the whole line box
                } else {
                    textMask.copyTo(dst)
                }
                textGraySum += (if (textIsLight) hi else lo) * Core.countNonZero(textMask)
                textGrayN += Core.countNonZero(textMask)
            }
            val textGray = if (textGrayN > 0) textGraySum / textGrayN else 255 - bgMean

            // --- dilate to include anti-aliasing, outlines and drop shadows
            val k = max(3, (lh * 0.22f).roundToInt()) or 1
            val mask = bag.add(Mat())
            Imgproc.dilate(core, mask, bag.add(Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(k.toDouble(), k.toDouble()))))
            val area = (crop.width() * crop.height()).toDouble()
            val maskRatio = Core.countNonZero(mask) / area

            val bgMask = bag.add(Mat()); Core.bitwise_not(mask, bgMask)
            val mean = MatOfDouble(); val std = MatOfDouble()
            Core.meanStdDev(grayCrop, mean, std, bgMask)
            val bgStd = std.toArray().firstOrNull() ?: 0.0
            mean.release(); std.release()

            val style = estimateStyle(rgbCrop, grayCrop, core, bag, bgMean, textGray, lh, lineRects)

            // --- choose a reconstruction method
            var note = ""
            val temporalOk = temporal != null && temporalUsable(temporal, crop, grayCrop, bgMask, bag)
            var chosen = when (method) {
                InpaintMethod.PANEL -> PatchMethod.PANEL
                InpaintMethod.TELEA -> PatchMethod.INPAINT_TELEA
                InpaintMethod.NAVIER_STOKES -> PatchMethod.INPAINT_NS
                InpaintMethod.AUTO -> when {
                    bgStd < 7.0 -> PatchMethod.SOLID
                    temporalOk -> PatchMethod.TEMPORAL
                    bgStd < 48.0 && maskRatio < 0.45 -> PatchMethod.INPAINT_TELEA
                    else -> { note = "background too complex (std=${"%.1f".format(bgStd)}, mask=${"%.2f".format(maskRatio)})"; PatchMethod.PANEL }
                }
            }

            var out = reconstruct(chosen, rgbCrop, mask, bgMask, lh, crop, temporal, bag)

            // --- residue check: did the text pixels actually change towards the background?
            if (chosen != PatchMethod.PANEL) {
                val outGray = bag.add(Mat()); Imgproc.cvtColor(out, outGray, Imgproc.COLOR_RGB2GRAY)
                val diff = bag.add(Mat()); Core.absdiff(outGray, grayCrop, diff)
                val changed = if (Core.countNonZero(core) > 0) Core.mean(diff, core).`val`[0] else 255.0
                val contrast = abs(textGray - bgMean)
                if (contrast > 25 && changed < contrast * 0.45) {
                    note = "residual text detected after ${chosen.name}"
                    chosen = PatchMethod.PANEL
                    out = reconstruct(PatchMethod.PANEL, rgbCrop, mask, bgMask, lh, crop, temporal, bag)
                }
            }

            val rgba = bag.add(Mat()); Imgproc.cvtColor(out, rgba, Imgproc.COLOR_RGB2RGBA)
            val bmp = Bitmap.createBitmap(crop.width(), crop.height(), Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(rgba, bmp)
            return Patch(crop, bmp, chosen, style, bgStd, maskRatio, note)
        } finally {
            bag.release()
        }
    }

    private fun reconstruct(
        m: PatchMethod, rgbCrop: Mat, mask: Mat, bgMask: Mat, lh: Int, crop: Rect, temporal: TemporalCache?, bag: Bag,
    ): Mat {
        val out = bag.add(Mat())
        val radius = max(3.0, lh * 0.15)
        when (m) {
            PatchMethod.SOLID -> {
                rgbCrop.copyTo(out)
                out.setTo(Core.mean(rgbCrop, bgMask), mask)
            }
            PatchMethod.TEMPORAL -> {
                rgbCrop.copyTo(out)
                val prev = bag.add(temporal!!.rgb!!.submat(org.opencv.core.Rect(crop.left, crop.top, crop.width(), crop.height())))
                prev.copyTo(out, mask)
            }
            PatchMethod.INPAINT_TELEA -> Photo.inpaint(rgbCrop, mask, out, radius, Photo.INPAINT_TELEA)
            PatchMethod.INPAINT_NS -> Photo.inpaint(rgbCrop, mask, out, radius, Photo.INPAINT_NS)
            PatchMethod.PANEL -> {
                // Inpaint first so no bright glyph smudges survive, then blur and dim into a soft panel.
                val base = bag.add(Mat())
                Photo.inpaint(rgbCrop, mask, base, radius, Photo.INPAINT_TELEA)
                val blurred = bag.add(Mat())
                val sigma = max(4.0, lh * 0.7)
                Imgproc.GaussianBlur(base, blurred, Size(0.0, 0.0), sigma)
                blurred.convertTo(out, -1, 0.55, 0.0)
            }
        }
        return out
    }

    private fun temporalUsable(t: TemporalCache, crop: Rect, grayCrop: Mat, bgMask: Mat, bag: Bag): Boolean {
        val prevGray = t.gray ?: return false
        if (prevGray.cols() < crop.right || prevGray.rows() < crop.bottom) return false
        if (t.textRects.any { Rect.intersects(it, crop) }) return false
        val prev = bag.add(prevGray.submat(org.opencv.core.Rect(crop.left, crop.top, crop.width(), crop.height())))
        val diff = bag.add(Mat()); Core.absdiff(prev, grayCrop, diff)
        return Core.mean(diff, bgMask).`val`[0] < 6.0
    }

    private fun estimateStyle(
        rgbCrop: Mat, grayCrop: Mat, core: Mat, bag: Bag, bgMean: Double, textGray: Double, lh: Int, lineRects: List<Rect>,
    ): TextStyle {
        val n = Core.countNonZero(core)
        if (n == 0) return TextStyle(Color.WHITE, Color.BLACK, true, bgMean < 128)
        // Use only the "solid" glyph pixels (closest to the text extreme) so anti-aliased edges
        // do not wash the colour out towards the background.
        val light = textGray >= bgMean
        val thr = bgMean + (textGray - bgMean) * 0.8
        val strong = bag.add(Mat())
        Imgproc.threshold(grayCrop, strong, thr, 255.0, if (light) Imgproc.THRESH_BINARY else Imgproc.THRESH_BINARY_INV)
        Core.bitwise_and(strong, core, strong)
        val colorMask = if (Core.countNonZero(strong) > n / 8) strong else core
        val tc = Core.mean(rgbCrop, colorMask).`val`
        val textColor = Color.rgb(tc[0].toInt(), tc[1].toInt(), tc[2].toInt())

        val ringK = max(3, (lh * 0.18f).roundToInt()) or 1
        val dil = bag.add(Mat())
        Imgproc.dilate(core, dil, bag.add(Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(ringK.toDouble(), ringK.toDouble()))))
        val ring = bag.add(Mat()); Core.subtract(dil, core, ring)
        var outline: Int? = null
        if (Core.countNonZero(ring) > 0) {
            val rc = Core.mean(rgbCrop, ring).`val`
            val ringGray = 0.299 * rc[0] + 0.587 * rc[1] + 0.114 * rc[2]
            val textGray = 0.299 * tc[0] + 0.587 * tc[1] + 0.114 * tc[2]
            if (abs(ringGray - textGray) > 70 && abs(ringGray - bgMean) > 20) outline = Color.rgb(rc[0].toInt(), rc[1].toInt(), rc[2].toInt())
        }
        val linesArea = lineRects.sumOf { it.width() * it.height() }.coerceAtLeast(1)
        val bold = n.toDouble() / linesArea > 0.26
        return TextStyle(textColor, outline, bold, bgMean < 128)
    }

    companion object {
        /** Rough classification used for diagnostics / the mode badge. */
        fun describe(p: Patch): String = when (p.method) {
            PatchMethod.SOLID -> "solid fill"
            PatchMethod.TEMPORAL -> "temporal restore"
            PatchMethod.INPAINT_TELEA -> "Telea inpaint"
            PatchMethod.INPAINT_NS -> "Navier-Stokes inpaint"
            PatchMethod.PANEL -> "concealing panel"
        }
    }
}
