package com.gamelingo.ai.pipeline

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import com.gamelingo.ai.GameLingoApp
import com.gamelingo.ai.data.AppSettings
import com.gamelingo.ai.data.TranslationMode
import com.gamelingo.ai.ocr.TextRegion
import com.gamelingo.ai.render.BoxRenderer
import com.gamelingo.ai.render.CaptureGeometry
import kotlinx.coroutines.withTimeout

/**
 * End-to-end check of the real pipeline on a still image: OCR → translation → Mode 1 / Mode 2 rendering,
 * then OCR again on the composited result to measure how much of the original text is still readable.
 */
object SelfTest {

    data class Outcome(
        val mode: TranslationMode,
        val composite: Bitmap,
        val result: PipelineResult,
        /** Original words (≥3 letters) that OCR can still read in the translated image, out of [wordsTotal]. */
        val wordsStillReadable: Int,
        val wordsTotal: Int,
    ) {
        val englishConcealed get() = wordsTotal > 0 && wordsStillReadable <= wordsTotal / 10
    }

    /** A synthetic game-like frame: dark 3D-ish scene with a white subtitle that has a soft shadow. */
    fun syntheticFrame(width: Int = 1600, height: Int = 740): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), 0xFF3B2414.toInt(), 0xFF0D1B2A.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        p.shader = RadialGradient(width * 0.62f, height * 0.4f, height * 0.5f, 0x88C77A3A.toInt(), 0x00000000, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        p.shader = null
        p.color = 0xFF1A1410.toInt(); c.drawCircle(width * 0.28f, height * 0.55f, height * 0.42f, p)
        p.color = 0xFF2E2016.toInt(); c.drawRect(width * 0.75f, height * 0.3f, width * 0.8f, height * 0.42f, p)
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt(); textSize = height * 0.042f; typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(4f, 2f, 2f, 0xCC000000.toInt())
        }
        c.drawText("“She’s been hiding in her room since morning, trying her best to stay out of my sight.”", width * 0.08f, height * 0.78f, t)
        return bmp
    }

    suspend fun run(app: GameLingoApp, frame: Bitmap, mode: TranslationMode, settings: AppSettings, target: String = "ar"): Outcome {
        runCatching { withTimeout(180_000) { app.translator.ensureOfflineModels("en", target, false) } }
        val dm = app.resources.displayMetrics
        @Suppress("DEPRECATION")
        val pipeline = TranslationPipeline(app.ocr, app.translator, BoxRenderer(dm.density, dm.scaledDensity))
        val geo = CaptureGeometry.identity(frame.width, frame.height)
        val req = PipelineRequest("en", target, mode, settings, geo, null)
        val res = pipeline.process(frame, req)
        val composite = BoxRenderer.compose(frame, res.items)

        val translatedWords = res.items.flatMap { words(it.source) }.toSet()
        val after = app.ocr.detect(composite, "en")
        val afterWords = after.flatMap { words(it.text) }.toSet()
        val still = translatedWords.count { it in afterWords }
        return Outcome(mode, composite, res, still, translatedWords.size)
    }

    private fun words(s: String) = TextRegion.normalize(s).split(Regex("[^\\p{L}]+")).filter { it.length >= 3 }
}
