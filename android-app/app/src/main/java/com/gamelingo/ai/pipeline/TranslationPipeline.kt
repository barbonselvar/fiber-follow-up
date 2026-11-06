package com.gamelingo.ai.pipeline

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import com.gamelingo.ai.data.AppSettings
import com.gamelingo.ai.data.TranslationMode
import com.gamelingo.ai.ocr.OcrEngine
import com.gamelingo.ai.ocr.TextRegion
import com.gamelingo.ai.render.BoxRenderer
import com.gamelingo.ai.render.CaptureGeometry
import com.gamelingo.ai.render.ModeUsed
import com.gamelingo.ai.render.RenderItem
import com.gamelingo.ai.translate.TranslationEngine
import com.gamelingo.ai.vision.FrameMats
import com.gamelingo.ai.vision.TemporalCache
import com.gamelingo.ai.vision.VisualReplacer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class PipelineRequest(
    val sourceLang: String,
    val targetLang: String,
    val mode: TranslationMode,
    val settings: AppSettings,
    val geometry: CaptureGeometry,
    val packageName: String?,
    /** Optional region of interest in image coordinates (Dialogue Focus). */
    val roi: Rect? = null,
    /** Image-space rects to ignore (our own floating button when the capture includes overlays). */
    val exclude: List<Rect> = emptyList(),
)

data class Timings(var ocrMs: Long = 0, var translateMs: Long = 0, var visualMs: Long = 0, var renderMs: Long = 0, var totalMs: Long = 0)

data class PipelineResult(
    val items: List<RenderItem>,
    val regions: List<TextRegion>,
    val timings: Timings,
    val notes: List<String>,
    val lowConfidence: Boolean,
    val translationError: String?,
)

class TranslationPipeline(
    private val ocr: OcrEngine,
    private val translator: TranslationEngine,
    private val renderer: BoxRenderer,
) {
    private val replacer = VisualReplacer()
    private val temporal = TemporalCache()

    fun resetTemporal() = temporal.clear()

    suspend fun detect(frame: Bitmap, req: PipelineRequest): List<TextRegion> = withContext(Dispatchers.Default) {
        val s = req.settings
        val roi = req.roi?.let { Rect(it).apply { intersect(0, 0, frame.width, frame.height) } }
        val input = if (roi != null && roi.width() > 8 && roi.height() > 8)
            Bitmap.createBitmap(frame, roi.left, roi.top, roi.width(), roi.height()) else frame
        val ocrLang = if (req.sourceLang == "auto") "en" else req.sourceLang
        val regions = ocr.detect(input, ocrLang, roi?.left ?: 0, roi?.top ?: 0, 0f)
        if (input !== frame) input.recycle()
        regions.filter { r ->
            val letters = r.text.count { it.isLetter() }
            letters >= s.minTextLength &&
                (s.translateUiLabels || r.text.length > 12) &&
                req.exclude.none { Rect.intersects(it, r.box) }
        }
    }

    suspend fun process(frame: Bitmap, req: PipelineRequest, preDetected: List<TextRegion>? = null): PipelineResult = withContext(Dispatchers.Default) {
        val t0 = SystemClock.elapsedRealtime()
        val timings = Timings()
        val notes = ArrayList<String>()
        val s = req.settings

        val all = preDetected ?: detect(frame, req)
        timings.ocrMs = SystemClock.elapsedRealtime() - t0
        val confident = all.filter { it.confidence >= s.minConfidence }
        val lowConfidence = all.isNotEmpty() && confident.isEmpty()
        if (all.size != confident.size) notes += "${all.size - confident.size} low-confidence region(s) skipped"

        val t1 = SystemClock.elapsedRealtime()
        val results = translator.translate(confident.map { it.text }, req.sourceLang, req.targetLang, s, req.packageName)
        timings.translateMs = SystemClock.elapsedRealtime() - t1

        val items = ArrayList<RenderItem>()
        var frameMats: FrameMats? = null
        val tv = SystemClock.elapsedRealtime()
        try {
            confident.forEachIndexed { i, region ->
                val tr = results.getOrNull(i)?.translated.orEmpty()
                if (tr.isBlank() || results[i].engine == "SAME") return@forEachIndexed
                if (req.mode == TranslationMode.ADVANCED_AI) {
                    val elapsed = SystemClock.elapsedRealtime() - tv
                    if (elapsed > s.maxAdvancedLatencyMs) {
                        // Too slow for this frame: fall back to the fast, always-concealing Mode 1 panel.
                        notes += "latency ${elapsed}ms > ${s.maxAdvancedLatencyMs}ms: OCR panel fallback"
                        items += renderer.renderOcrBox(region, tr, s, req.geometry, ModeUsed.AI_FALLBACK_OCR)
                        return@forEachIndexed
                    }
                    val fm = frameMats ?: FrameMats(frame).also { frameMats = it }
                    val patch = runCatching {
                        replacer.replace(fm, region, s.inpaintMethod, if (s.temporalCache) temporal else null)
                    }.onFailure { notes += "visual replacement failed: ${it.message}" }.getOrNull()
                    if (patch == null) {
                        items += renderer.renderOcrBox(region, tr, s, req.geometry, ModeUsed.AI_FALLBACK_OCR)
                    } else {
                        if (patch.note.isNotEmpty()) notes += patch.note
                        val r0 = SystemClock.elapsedRealtime()
                        items += renderer.renderAdvanced(region, tr, patch, s, req.geometry)
                        timings.renderMs += SystemClock.elapsedRealtime() - r0
                        patch.bitmap.recycle()
                    }
                } else {
                    val r0 = SystemClock.elapsedRealtime()
                    items += renderer.renderOcrBox(region, tr, s, req.geometry)
                    timings.renderMs += SystemClock.elapsedRealtime() - r0
                }
            }
            timings.visualMs = SystemClock.elapsedRealtime() - tv - timings.renderMs
            if (req.mode == TranslationMode.ADVANCED_AI && s.temporalCache) {
                val fm = frameMats ?: FrameMats(frame).also { frameMats = it }
                temporal.update(fm, all.map { Rect(it.box) })
            }
        } finally {
            frameMats?.release()
        }
        timings.totalMs = SystemClock.elapsedRealtime() - t0
        PipelineResult(items, all, timings, notes, lowConfidence, translator.lastError)
    }
}
