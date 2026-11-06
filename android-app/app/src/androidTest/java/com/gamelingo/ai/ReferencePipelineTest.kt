package com.gamelingo.ai

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gamelingo.ai.data.AppSettings
import com.gamelingo.ai.data.TranslationMode
import com.gamelingo.ai.overlay.TranslationLayer
import com.gamelingo.ai.pipeline.PipelineRequest
import com.gamelingo.ai.pipeline.SelfTest
import com.gamelingo.ai.render.BoxRenderer
import com.gamelingo.ai.render.CaptureGeometry
import com.gamelingo.ai.ui.MainActivity
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.io.FileOutputStream

/**
 * Runs the real OCR → translation → Mode 1 / Mode 2 pipeline on the user's reference screenshot and
 * writes the rendered results + a JSON report that CI copies into the test report.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ReferencePipelineTest {

    private val app: GameLingoApp = ApplicationProvider.getApplicationContext()
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val outDir = File(app.getExternalFilesDir(null), "test-output").apply { mkdirs() }

    private fun save(b: Bitmap, name: String) {
        FileOutputStream(File(outDir, name)).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun reference(): Bitmap =
        instr.context.assets.open("reference.jpg").use { BitmapFactory.decodeStream(it) }.copy(Bitmap.Config.ARGB_8888, true)

    @Test
    fun a_referenceScreenshot_bothModes() = runBlocking {
        val report = JSONObject()
        report.put("device", "${android.os.Build.MODEL} API ${android.os.Build.VERSION.SDK_INT} ${android.os.Build.SUPPORTED_ABIS.first()}")
        report.put("openCv", app.openCvReady)
        val t0 = SystemClock.elapsedRealtime()
        val dl = runCatching { withTimeout(300_000) { app.translator.ensureOfflineModels("en", "ar", false) } }
        report.put("modelDownloadOk", dl.isSuccess)
        report.put("modelDownloadMs", SystemClock.elapsedRealtime() - t0)
        dl.exceptionOrNull()?.let { report.put("modelDownloadError", it.toString()) }

        val ref = reference()
        save(ref, "00-reference.png")
        val modes = JSONArray()
        var ocrConcealed = false
        var dialogueFound = false
        for (mode in listOf(TranslationMode.OCR_BLACK, TranslationMode.ADVANCED_AI)) {
            // Run twice: the first run includes one-time model warm-up, the second shows steady-state latency.
            SelfTest.run(app, ref, mode, AppSettings(), "ar").composite.recycle()
            val o = SelfTest.run(app, ref, mode, AppSettings(), "ar")
            val name = if (mode == TranslationMode.OCR_BLACK) "01-mode1-ocr-black.png" else "02-mode2-ai-replace.png"
            save(o.composite, name)
            val items = JSONArray()
            o.result.items.forEach {
                items.put(JSONObject().put("source", it.source).put("translated", it.translated).put("shownAs", it.mode.name)
                    .put("rect", "${it.rect.left},${it.rect.top},${it.rect.right},${it.rect.bottom}"))
            }
            val regions = JSONArray()
            o.result.regions.forEach { regions.put(JSONObject().put("text", it.text).put("confidence", it.confidence.toDouble()).put("box", it.box.flattenToString())) }
            modes.put(JSONObject()
                .put("mode", mode.name).put("image", name)
                .put("regions", regions).put("items", items)
                .put("ocrMs", o.result.timings.ocrMs).put("translateMs", o.result.timings.translateMs)
                .put("visualMs", o.result.timings.visualMs).put("renderMs", o.result.timings.renderMs)
                .put("totalMs", o.result.timings.totalMs)
                .put("notes", JSONArray(o.result.notes))
                .put("translationError", o.result.translationError ?: JSONObject.NULL)
                .put("originalWordsStillReadable", o.wordsStillReadable).put("originalWordsTotal", o.wordsTotal)
                .put("englishConcealed", o.englishConcealed))
            if (o.result.regions.any { it.text.contains("hiding", true) }) dialogueFound = true
            if (mode == TranslationMode.OCR_BLACK) ocrConcealed = o.englishConcealed
        }
        report.put("modes", modes)

        // Synthetic frame (same scene type, generated) as a second sample.
        val syn = SelfTest.syntheticFrame()
        save(syn, "10-synthetic.png")
        val synRes = JSONArray()
        for (mode in listOf(TranslationMode.OCR_BLACK, TranslationMode.ADVANCED_AI)) {
            val o = SelfTest.run(app, syn, mode, AppSettings(), "ar")
            save(o.composite, if (mode == TranslationMode.OCR_BLACK) "11-synthetic-mode1.png" else "12-synthetic-mode2.png")
            synRes.put(JSONObject().put("mode", mode.name).put("shownAs", JSONArray(o.result.items.map { it.mode.name }))
                .put("translated", JSONArray(o.result.items.map { it.translated }))
                .put("totalMs", o.result.timings.totalMs).put("notes", JSONArray(o.result.notes))
                .put("originalWordsStillReadable", o.wordsStillReadable).put("originalWordsTotal", o.wordsTotal))
        }
        report.put("synthetic", synRes)
        File(outDir, "report.json").writeText(report.toString(2))

        assertTrue("OCR must find the reference dialogue", dialogueFound)
        assertTrue("Mode 1 must conceal the English dialogue", ocrConcealed)
    }

    /** Shows real overlay windows (the same code the game session uses) and screenshots the device. */
    @Test
    fun b_overlayWindowsRenderOnDevice() = runBlocking {
        instr.uiAutomation.executeShellCommand("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow").close()
        app.settings.update { it.copy(onboardingDone = true) }
        // Games run in landscape: rotate the device so the reference frame maps onto the screen like a real capture.
        instr.uiAutomation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90)
        instr.uiAutomation.executeShellCommand("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS").close()
        SystemClock.sleep(1500)
        val launch = Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instr.startActivitySync(launch)
        SystemClock.sleep(2500)
        instr.uiAutomation.takeScreenshot()?.let { save(it, "20-app-games-screen.png") }

        // Treat the full-resolution reference as a capture frame and map it onto this screen exactly like a
        // real capture at a different resolution (exercises CaptureGeometry + the real overlay windows).
        val dm = app.resources.displayMetrics
        val wm = app.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
        val ref = reference()
        val geo = CaptureGeometry(ref.width.toFloat() / wm.width(), 0, 0, wm.width(), wm.height())
        @Suppress("DEPRECATION")
        val pipeline = com.gamelingo.ai.pipeline.TranslationPipeline(app.ocr, app.translator, BoxRenderer(dm.density, dm.scaledDensity))
        val res = pipeline.process(ref, PipelineRequest("en", "ar", TranslationMode.OCR_BLACK, AppSettings(), geo, null))
        val layer = TranslationLayer(app)
        instr.runOnMainSync { layer.show(res.items, false) }
        SystemClock.sleep(4000)
        instr.uiAutomation.takeScreenshot()?.let { save(it, "21-live-overlay-windows.png") }
        var states: List<String> = emptyList()
        instr.runOnMainSync { states = layer.debugStates() }
        instr.runOnMainSync { layer.clear() }
        instr.uiAutomation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
        File(outDir, "overlay.json").writeText(
            JSONObject().put("items", res.items.size).put("screen", "${wm.width()}x${wm.height()}")
                .put("rects", JSONArray(res.items.map { it.rect.flattenToString() }))
                .put("windows", JSONArray(states)).toString(2)
        )
        assertTrue("overlay test produced items", res.items.isNotEmpty())
    }
}
