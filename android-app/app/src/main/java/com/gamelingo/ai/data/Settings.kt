package com.gamelingo.ai.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Mode 1 = OCR with opaque panel, Mode 2 = visual replacement (inpainting). */
enum class TranslationMode { OCR_BLACK, ADVANCED_AI }

enum class Behavior { MANUAL, AUTOMATIC, DIALOGUE_FOCUS }

enum class OnlineEngine { NONE, CLAUDE, DEEPL }

enum class InpaintMethod { AUTO, TELEA, NAVIER_STOKES, PANEL }

enum class TextAlignment { START, CENTER, END }

data class AppSettings(
    val onboardingDone: Boolean = false,
    // Defaults for new game profiles
    val defaultSource: String = "auto",
    val defaultTarget: String = "ar",
    val defaultMode: TranslationMode = TranslationMode.OCR_BLACK,
    val defaultBehavior: Behavior = Behavior.MANUAL,
    // Mode 1 appearance
    val fontSizeSp: Float = 0f, // 0 = match the original text height
    val textColor: Int = 0xFFFFFFFF.toInt(),
    val backgroundColor: Int = 0xFF000000.toInt(),
    val backgroundOpacity: Int = 100, // percent; 100 = fully opaque
    val alignment: TextAlignment = TextAlignment.CENTER,
    val paddingDp: Int = 8,
    val offsetXDp: Int = 0,
    val offsetYDp: Int = 0,
    val boldText: Boolean = true,
    val cornerRadiusDp: Int = 6,
    // Behaviour
    val refreshMs: Int = 800,
    val peekIntervalMs: Int = 3000,
    val captureScale: Float = 0.75f,
    val minTextLength: Int = 2,
    val minConfidence: Float = 0.45f,
    val translateUiLabels: Boolean = true,
    // Floating button
    val bubbleOpacity: Int = 85,
    val bubbleSizeDp: Int = 52,
    // Mode 2
    val inpaintMethod: InpaintMethod = InpaintMethod.AUTO,
    val verifyResidue: Boolean = true,
    val temporalCache: Boolean = true,
    val matchTextStyle: Boolean = true,
    val maxAdvancedLatencyMs: Int = 900,
    // Translation
    val onlineEngine: OnlineEngine = OnlineEngine.NONE,
    val onlineConsent: Boolean = false,
    val claudeModel: String = "claude-haiku-5-5",
    val deeplFreeApi: Boolean = true,
    val wifiOnlyDownloads: Boolean = false,
    // Touch: when the accessibility service is off, boxes can be made 80% opaque so taps pass through them.
    val tapThroughBoxes: Boolean = false,
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {

    private object K {
        val onboarding = booleanPreferencesKey("onboarding")
        val src = stringPreferencesKey("src")
        val tgt = stringPreferencesKey("tgt")
        val mode = stringPreferencesKey("mode")
        val behavior = stringPreferencesKey("behavior")
        val fontSize = floatPreferencesKey("font_size")
        val textColor = intPreferencesKey("text_color")
        val bgColor = intPreferencesKey("bg_color")
        val bgOpacity = intPreferencesKey("bg_opacity")
        val align = stringPreferencesKey("align")
        val padding = intPreferencesKey("padding")
        val offX = intPreferencesKey("off_x")
        val offY = intPreferencesKey("off_y")
        val bold = booleanPreferencesKey("bold")
        val corner = intPreferencesKey("corner")
        val refresh = intPreferencesKey("refresh")
        val peek = intPreferencesKey("peek")
        val scale = floatPreferencesKey("scale")
        val minLen = intPreferencesKey("min_len")
        val minConf = floatPreferencesKey("min_conf")
        val uiLabels = booleanPreferencesKey("ui_labels")
        val bubbleOpacity = intPreferencesKey("bubble_opacity")
        val bubbleSize = intPreferencesKey("bubble_size")
        val inpaint = stringPreferencesKey("inpaint")
        val residue = booleanPreferencesKey("residue")
        val temporal = booleanPreferencesKey("temporal")
        val matchStyle = booleanPreferencesKey("match_style")
        val maxLatency = intPreferencesKey("max_latency")
        val online = stringPreferencesKey("online")
        val consent = booleanPreferencesKey("consent")
        val claudeModel = stringPreferencesKey("claude_model")
        val deeplFree = booleanPreferencesKey("deepl_free")
        val wifiOnly = booleanPreferencesKey("wifi_only")
        val tapThrough = booleanPreferencesKey("tap_through")
    }

    private inline fun <reified T : Enum<T>> enumOr(v: String?, def: T): T =
        v?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: def

    val flow: Flow<AppSettings> = context.dataStore.data.map { flowValue(it) }

    suspend fun current(): AppSettings = flow.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val cur = flowValue(p)
            val s = transform(cur)
            p[K.onboarding] = s.onboardingDone
            p[K.src] = s.defaultSource
            p[K.tgt] = s.defaultTarget
            p[K.mode] = s.defaultMode.name
            p[K.behavior] = s.defaultBehavior.name
            p[K.fontSize] = s.fontSizeSp
            p[K.textColor] = s.textColor
            p[K.bgColor] = s.backgroundColor
            p[K.bgOpacity] = s.backgroundOpacity
            p[K.align] = s.alignment.name
            p[K.padding] = s.paddingDp
            p[K.offX] = s.offsetXDp
            p[K.offY] = s.offsetYDp
            p[K.bold] = s.boldText
            p[K.corner] = s.cornerRadiusDp
            p[K.refresh] = s.refreshMs
            p[K.peek] = s.peekIntervalMs
            p[K.scale] = s.captureScale
            p[K.minLen] = s.minTextLength
            p[K.minConf] = s.minConfidence
            p[K.uiLabels] = s.translateUiLabels
            p[K.bubbleOpacity] = s.bubbleOpacity
            p[K.bubbleSize] = s.bubbleSizeDp
            p[K.inpaint] = s.inpaintMethod.name
            p[K.residue] = s.verifyResidue
            p[K.temporal] = s.temporalCache
            p[K.matchStyle] = s.matchTextStyle
            p[K.maxLatency] = s.maxAdvancedLatencyMs
            p[K.online] = s.onlineEngine.name
            p[K.consent] = s.onlineConsent
            p[K.claudeModel] = s.claudeModel
            p[K.deeplFree] = s.deeplFreeApi
            p[K.wifiOnly] = s.wifiOnlyDownloads
            p[K.tapThrough] = s.tapThroughBoxes
        }
    }

    private fun flowValue(p: Preferences): AppSettings {
        val d = AppSettings()
        return AppSettings(
            onboardingDone = p[K.onboarding] ?: d.onboardingDone,
            defaultSource = p[K.src] ?: d.defaultSource,
            defaultTarget = p[K.tgt] ?: d.defaultTarget,
            defaultMode = enumOr(p[K.mode], d.defaultMode),
            defaultBehavior = enumOr(p[K.behavior], d.defaultBehavior),
            fontSizeSp = p[K.fontSize] ?: d.fontSizeSp,
            textColor = p[K.textColor] ?: d.textColor,
            backgroundColor = p[K.bgColor] ?: d.backgroundColor,
            backgroundOpacity = p[K.bgOpacity] ?: d.backgroundOpacity,
            alignment = enumOr(p[K.align], d.alignment),
            paddingDp = p[K.padding] ?: d.paddingDp,
            offsetXDp = p[K.offX] ?: d.offsetXDp,
            offsetYDp = p[K.offY] ?: d.offsetYDp,
            boldText = p[K.bold] ?: d.boldText,
            cornerRadiusDp = p[K.corner] ?: d.cornerRadiusDp,
            refreshMs = p[K.refresh] ?: d.refreshMs,
            peekIntervalMs = p[K.peek] ?: d.peekIntervalMs,
            captureScale = p[K.scale] ?: d.captureScale,
            minTextLength = p[K.minLen] ?: d.minTextLength,
            minConfidence = p[K.minConf] ?: d.minConfidence,
            translateUiLabels = p[K.uiLabels] ?: d.translateUiLabels,
            bubbleOpacity = p[K.bubbleOpacity] ?: d.bubbleOpacity,
            bubbleSizeDp = p[K.bubbleSize] ?: d.bubbleSizeDp,
            inpaintMethod = enumOr(p[K.inpaint], d.inpaintMethod),
            verifyResidue = p[K.residue] ?: d.verifyResidue,
            temporalCache = p[K.temporal] ?: d.temporalCache,
            matchTextStyle = p[K.matchStyle] ?: d.matchTextStyle,
            maxAdvancedLatencyMs = p[K.maxLatency] ?: d.maxAdvancedLatencyMs,
            onlineEngine = enumOr(p[K.online], d.onlineEngine),
            onlineConsent = p[K.consent] ?: d.onlineConsent,
            claudeModel = p[K.claudeModel] ?: d.claudeModel,
            deeplFreeApi = p[K.deeplFree] ?: d.deeplFreeApi,
            wifiOnlyDownloads = p[K.wifiOnly] ?: d.wifiOnlyDownloads,
            tapThroughBoxes = p[K.tapThrough] ?: d.tapThroughBoxes,
        )
    }
}
