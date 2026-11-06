package com.gamelingo.ai.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.gamelingo.ai.GameLingoApp
import com.gamelingo.ai.R
import com.gamelingo.ai.data.AppSettings
import com.gamelingo.ai.data.Behavior
import com.gamelingo.ai.data.InpaintMethod
import com.gamelingo.ai.data.OnlineEngine
import com.gamelingo.ai.data.SecretStore
import com.gamelingo.ai.data.TextAlignment
import com.gamelingo.ai.data.TranslationMode
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val textPalette = listOf(0xFFFFFFFF, 0xFFFFF59D, 0xFF80DEEA, 0xFFA5D6A7, 0xFFFFCC80, 0xFF000000).map { it.toInt() }
private val bgPalette = listOf(0xFF000000, 0xFF101820, 0xFF1A237E, 0xFF263238, 0xFF3E2723, 0xFFFFFFFF).map { it.toInt() }

@Composable
fun SettingsScreen(s: AppSettings) {
    val ctx = LocalContext.current
    val app = GameLingoApp.instance
    val scope = rememberCoroutineScope()
    fun set(f: (AppSettings) -> AppSettings) { scope.launch { app.settings.update(f) } }

    var consentFor by remember { mutableStateOf<OnlineEngine?>(null) }
    var showGlossary by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val a11yOn = remember(tick) { Perms.accessibility(ctx) }
    var cacheCount by remember { mutableIntStateOf(app.db.cacheCount()) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))

        SectionCard(stringResource(R.string.settings_translation), stringResource(R.string.settings_translation_sub)) {
            DropdownRow(stringResource(R.string.source_language), s.defaultSource, Languages.ordered(true), { Languages.name(it) }) { v -> set { it.copy(defaultSource = v) } }
            DropdownRow(stringResource(R.string.target_language), s.defaultTarget, Languages.ordered(false), { Languages.name(it) }) { v -> set { it.copy(defaultTarget = v) } }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.translation_mode), style = MaterialTheme.typography.labelLarge)
            Segmented(TranslationMode.entries, s.defaultMode, { modeLabel(it) }) { v -> set { it.copy(defaultMode = v) } }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.translation_behavior), style = MaterialTheme.typography.labelLarge)
            Segmented(Behavior.entries, s.defaultBehavior, { behaviorLabel(it) }) { v -> set { it.copy(defaultBehavior = v) } }
        }

        SectionCard(stringResource(R.string.settings_online), stringResource(R.string.settings_online_sub)) {
            Segmented(OnlineEngine.entries, s.onlineEngine, {
                when (it) { OnlineEngine.NONE -> stringResource(R.string.online_off); OnlineEngine.CLAUDE -> "Claude"; OnlineEngine.DEEPL -> "DeepL" }
            }) { v ->
                if (v != OnlineEngine.NONE && !s.onlineConsent) consentFor = v else set { it.copy(onlineEngine = v) }
            }
            if (s.onlineEngine != OnlineEngine.NONE) {
                val keyName = if (s.onlineEngine == OnlineEngine.CLAUDE) SecretStore.CLAUDE_KEY else SecretStore.DEEPL_KEY
                var key by remember(s.onlineEngine) { mutableStateOf("") }
                val hasKey = remember(s.onlineEngine, tick) { app.secrets.has(keyName) }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = key, onValueChange = { key = it },
                    label = { Text(stringResource(if (hasKey) R.string.api_key_saved else R.string.api_key)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    FilledTonalButton(onClick = { app.secrets.put(keyName, key); key = ""; tick++ }, enabled = key.isNotBlank()) { Text(stringResource(R.string.save)) }
                    OutlinedButton(onClick = { app.secrets.put(keyName, null); tick++ }, enabled = hasKey) { Text(stringResource(R.string.remove)) }
                }
                if (s.onlineEngine == OnlineEngine.CLAUDE) {
                    var model by remember { mutableStateOf(s.claudeModel) }
                    OutlinedTextField(
                        value = model, onValueChange = { model = it; set { st -> st.copy(claudeModel = it.trim()) } },
                        label = { Text(stringResource(R.string.claude_model)) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                } else {
                    SwitchRow(stringResource(R.string.deepl_free), s.deeplFreeApi) { v -> set { it.copy(deeplFreeApi = v) } }
                }
                SwitchRow(stringResource(R.string.online_consent_switch), s.onlineConsent, stringResource(R.string.online_consent_hint)) { v ->
                    set { it.copy(onlineConsent = v, onlineEngine = if (v) it.onlineEngine else OnlineEngine.NONE) }
                }
            }
        }

        SectionCard(stringResource(R.string.settings_ocr_look), stringResource(R.string.settings_ocr_look_sub)) {
            OverlayPreview(s)
            SliderRow(stringResource(R.string.font_size), s.fontSizeSp, 0f..36f, 35,
                if (s.fontSizeSp <= 0f) stringResource(R.string.auto) else "${s.fontSizeSp.roundToInt()} sp") { v -> set { it.copy(fontSizeSp = v.roundToInt().toFloat()) } }
            ColorRow(stringResource(R.string.font_color), s.textColor, textPalette) { v -> set { it.copy(textColor = v) } }
            ColorRow(stringResource(R.string.background_color), s.backgroundColor, bgPalette) { v -> set { it.copy(backgroundColor = v) } }
            SliderRow(stringResource(R.string.background_opacity), s.backgroundOpacity.toFloat(), 40f..100f, 11, "${s.backgroundOpacity}%") { v -> set { it.copy(backgroundOpacity = (v / 5).roundToInt() * 5) } }
            Text(stringResource(R.string.text_alignment), style = MaterialTheme.typography.bodyLarge)
            Segmented(TextAlignment.entries, s.alignment, {
                stringResource(when (it) { TextAlignment.START -> R.string.align_start; TextAlignment.CENTER -> R.string.align_center; TextAlignment.END -> R.string.align_end })
            }) { v -> set { it.copy(alignment = v) } }
            SliderRow(stringResource(R.string.padding), s.paddingDp.toFloat(), 0f..24f, 23, "${s.paddingDp} dp") { v -> set { it.copy(paddingDp = v.roundToInt()) } }
            SliderRow(stringResource(R.string.offset_x), s.offsetXDp.toFloat(), -80f..80f, 0, "${s.offsetXDp} dp") { v -> set { it.copy(offsetXDp = v.roundToInt()) } }
            SliderRow(stringResource(R.string.offset_y), s.offsetYDp.toFloat(), -80f..80f, 0, "${s.offsetYDp} dp") { v -> set { it.copy(offsetYDp = v.roundToInt()) } }
            SwitchRow(stringResource(R.string.bold_text), s.boldText) { v -> set { it.copy(boldText = v) } }
        }

        SectionCard(stringResource(R.string.settings_ai), stringResource(R.string.settings_ai_sub)) {
            DropdownRow(stringResource(R.string.inpaint_method), s.inpaintMethod, InpaintMethod.entries, {
                when (it) {
                    InpaintMethod.AUTO -> ctx.getString(R.string.inpaint_auto)
                    InpaintMethod.TELEA -> "Telea"
                    InpaintMethod.NAVIER_STOKES -> "Navier-Stokes"
                    InpaintMethod.PANEL -> ctx.getString(R.string.inpaint_panel)
                }
            }) { v -> set { it.copy(inpaintMethod = v) } }
            SwitchRow(stringResource(R.string.match_style), s.matchTextStyle, stringResource(R.string.match_style_hint)) { v -> set { it.copy(matchTextStyle = v) } }
            SwitchRow(stringResource(R.string.verify_residue), s.verifyResidue, stringResource(R.string.verify_residue_hint)) { v -> set { it.copy(verifyResidue = v) } }
            SwitchRow(stringResource(R.string.temporal_cache), s.temporalCache, stringResource(R.string.temporal_cache_hint)) { v -> set { it.copy(temporalCache = v) } }
            SliderRow(stringResource(R.string.max_latency), s.maxAdvancedLatencyMs.toFloat(), 300f..3000f, 0, "${s.maxAdvancedLatencyMs} ms") { v -> set { it.copy(maxAdvancedLatencyMs = (v / 50).roundToInt() * 50) } }
        }

        SectionCard(stringResource(R.string.settings_auto), stringResource(R.string.settings_auto_sub)) {
            SliderRow(stringResource(R.string.refresh_frequency), s.refreshMs.toFloat(), 300f..3000f, 0, "${s.refreshMs} ms") { v -> set { it.copy(refreshMs = (v / 50).roundToInt() * 50) } }
            SliderRow(stringResource(R.string.peek_interval), s.peekIntervalMs.toFloat(), 1000f..10000f, 0, "${s.peekIntervalMs / 1000f} s") { v -> set { it.copy(peekIntervalMs = (v / 250).roundToInt() * 250) } }
            SliderRow(stringResource(R.string.capture_resolution), s.captureScale, 0.5f..1f, 9, "${(s.captureScale * 100).roundToInt()}%") { v -> set { it.copy(captureScale = (v * 20).roundToInt() / 20f) } }
            SliderRow(stringResource(R.string.min_confidence), s.minConfidence, 0f..0.9f, 8, "${(s.minConfidence * 100).roundToInt()}%") { v -> set { it.copy(minConfidence = (v * 20).roundToInt() / 20f) } }
            SwitchRow(stringResource(R.string.translate_ui_labels), s.translateUiLabels, stringResource(R.string.translate_ui_labels_hint)) { v -> set { it.copy(translateUiLabels = v) } }
        }

        SectionCard(stringResource(R.string.settings_bubble), null) {
            SliderRow(stringResource(R.string.bubble_size), s.bubbleSizeDp.toFloat(), 36f..72f, 0, "${s.bubbleSizeDp} dp") { v -> set { it.copy(bubbleSizeDp = v.roundToInt()) } }
            SliderRow(stringResource(R.string.bubble_opacity), s.bubbleOpacity.toFloat(), 30f..100f, 0, "${s.bubbleOpacity}%") { v -> set { it.copy(bubbleOpacity = v.roundToInt()) } }
        }

        SectionCard(stringResource(R.string.settings_touch), stringResource(R.string.settings_touch_sub)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(a11yOn)
                Text(
                    stringResource(if (a11yOn) R.string.a11y_on else R.string.a11y_off),
                    modifier = Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium,
                )
                FilledTonalButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text(stringResource(R.string.open)) }
            }
            SwitchRow(stringResource(R.string.tap_through), s.tapThroughBoxes, stringResource(R.string.tap_through_hint), enabled = !a11yOn) { v -> set { it.copy(tapThroughBoxes = v) } }
        }

        SectionCard(stringResource(R.string.settings_glossary), stringResource(R.string.settings_glossary_sub)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { showGlossary = true }) { Text(stringResource(R.string.edit_glossary)) }
                OutlinedButton(onClick = { app.db.cacheClear(); cacheCount = 0 }) { Text(stringResource(R.string.clear_cache, cacheCount)) }
            }
        }

        SectionCard(stringResource(R.string.settings_ui_language), null) {
            val cur = remember(tick) { UiLocale.current(ctx) }
            Segmented(listOf("", "en", "ar"), if (cur.startsWith("ar")) "ar" else if (cur.startsWith("en")) "en" else "", {
                when (it) { "en" -> "English"; "ar" -> "العربية"; else -> stringResource(R.string.system_default) }
            }) { UiLocale.set(ctx, it) }
            SwitchRow(stringResource(R.string.wifi_only), s.wifiOnlyDownloads) { v -> set { it.copy(wifiOnlyDownloads = v) } }
        }

        SectionCard(stringResource(R.string.settings_privacy), null) {
            Text(stringResource(R.string.privacy_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(24.dp))
    }

    consentFor?.let { engine ->
        AlertDialog(
            onDismissRequest = { consentFor = null },
            title = { Text(stringResource(R.string.online_consent_title)) },
            text = { Text(stringResource(R.string.online_consent_body)) },
            confirmButton = {
                TextButton(onClick = { set { it.copy(onlineConsent = true, onlineEngine = engine) }; consentFor = null }) { Text(stringResource(R.string.agree)) }
            },
            dismissButton = { TextButton(onClick = { consentFor = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (showGlossary) GlossaryDialog { showGlossary = false }
}

/** Live preview of the Mode 1 panel with the current appearance settings. */
@Composable
private fun OverlayPreview(s: AppSettings) {
    val bg = Color(s.backgroundColor).copy(alpha = s.backgroundOpacity / 100f)
    Box(
        Modifier.fillMaxWidth().height(110.dp)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF3A2A1E), Color(0xFF1B2A3A))), RoundedCornerShape(14.dp))
            .padding(14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.background(bg, RoundedCornerShape(s.cornerRadiusDp.dp)).padding((s.paddingDp + 4).dp)) {
            Text(
                "إنها تختبئ في غرفتها منذ الصباح، وتبذل قصارى جهدها حتى لا تقع عليها عيناي.",
                color = Color(s.textColor),
                fontSize = if (s.fontSizeSp > 0) s.fontSizeSp.sp else 15.sp,
                fontWeight = if (s.boldText) FontWeight.Bold else FontWeight.Normal,
                textAlign = when (s.alignment) { TextAlignment.START -> TextAlign.Start; TextAlignment.CENTER -> TextAlign.Center; TextAlignment.END -> TextAlign.End },
            )
        }
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun GlossaryDialog(onClose: () -> Unit) {
    val app = GameLingoApp.instance
    var entries by remember { mutableStateOf(app.db.glossary(null)) }
    var term by remember { mutableStateOf("") }
    var tr by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.settings_glossary)) },
        text = {
            Column {
                Text(stringResource(R.string.glossary_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(term, { term = it }, label = { Text(stringResource(R.string.glossary_term)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(tr, { tr = it }, label = { Text(stringResource(R.string.glossary_translation)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                TextButton(
                    onClick = { app.db.glossaryAdd("", term, tr); term = ""; tr = ""; entries = app.db.glossary(null) },
                    enabled = term.isNotBlank() && tr.isNotBlank(),
                ) { Text(stringResource(R.string.add)) }
                LazyColumn(Modifier.heightIn(max = 260.dp)) {
                    items(entries, key = { it.id }) { e ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${e.term}  →  ${e.translation}", modifier = Modifier.weight(1f))
                            IconButton(onClick = { app.db.glossaryDelete(e.id); entries = app.db.glossary(null) }) { Icon(Icons.Default.Delete, null) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.done)) } },
    )
}
