package com.gamelingo.ai

import android.app.Application
import android.util.Log
import com.gamelingo.ai.data.GameLingoDb
import com.gamelingo.ai.data.SecretStore
import com.gamelingo.ai.data.SettingsRepository
import com.gamelingo.ai.ocr.OcrEngine
import com.gamelingo.ai.pipeline.TranslationPipeline
import com.gamelingo.ai.render.BoxRenderer
import com.gamelingo.ai.translate.TranslationEngine
import org.opencv.android.OpenCVLoader

class GameLingoApp : Application() {

    lateinit var settings: SettingsRepository
        private set
    lateinit var db: GameLingoDb
        private set
    lateinit var secrets: SecretStore
        private set
    val ocr by lazy { OcrEngine() }
    val translator by lazy { TranslationEngine(db, secrets) }
    var openCvReady = false
        private set

    fun newPipeline(): TranslationPipeline {
        val dm = resources.displayMetrics
        @Suppress("DEPRECATION")
        return TranslationPipeline(ocr, translator, BoxRenderer(dm.density, dm.scaledDensity))
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = SettingsRepository(this)
        db = GameLingoDb(this)
        secrets = SecretStore(this)
        openCvReady = runCatching { OpenCVLoader.initLocal() }.getOrElse {
            Log.e("GL", "OpenCV failed to load", it); false
        }
        DiagnosticsLog.add("App started, OpenCV ${if (openCvReady) "loaded" else "NOT loaded"}")
    }

    companion object {
        lateinit var instance: GameLingoApp
            private set
    }
}
