package com.gamelingo.ai.ui

import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gamelingo.ai.DiagnosticsLog
import com.gamelingo.ai.GameLingoApp
import com.gamelingo.ai.R
import com.gamelingo.ai.SessionState
import com.gamelingo.ai.data.AppSettings
import com.gamelingo.ai.data.TranslationMode
import com.gamelingo.ai.pipeline.SelfTest
import kotlinx.coroutines.launch

@Composable
fun DiagnosticsScreen(settings: AppSettings) {
    val ctx = LocalContext.current
    val app = GameLingoApp.instance
    val session by SessionState.state.collectAsStateWithLifecycle()
    val log by DiagnosticsLog.lines.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var outcomes by remember { mutableStateOf<List<SelfTest.Outcome>>(emptyList()) }
    var original by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val thermal = remember { ctx.getSystemService(PowerManager::class.java).currentThermalStatus }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.tab_diagnostics), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))

        SectionCard(stringResource(R.string.diag_device)) {
            KV("Device", "${Build.MANUFACTURER} ${Build.MODEL}")
            KV("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            KV("ABI", Build.SUPPORTED_ABIS.joinToString())
            KV("SoC", if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else "-")
            KV("CPU cores", Runtime.getRuntime().availableProcessors().toString())
            KV("OpenCV", if (app.openCvReady) "loaded" else "NOT loaded")
            KV("Thermal", thermal.toString())
        }

        SectionCard(stringResource(R.string.diag_permissions)) {
            KV(stringResource(R.string.perm_overlay), if (Perms.overlay(ctx)) "✓" else "✗")
            KV(stringResource(R.string.perm_notifications), if (Perms.notifications(ctx)) "✓" else "✗")
            KV(stringResource(R.string.perm_a11y), if (Perms.accessibility(ctx)) "✓" else "–")
        }

        SectionCard(stringResource(R.string.diag_session)) {
            KV("Running", session.running.toString())
            KV("Game", session.packageName ?: "-")
            KV("Capturing", session.capturing.toString())
            KV("Capture type", when (session.captureIncludesOverlays) { false -> "single app"; true -> "entire screen"; null -> "-" })
            KV("Mode / behaviour", "${session.mode} / ${session.behavior}")
            KV("Last shown as", session.lastModeBadge.ifEmpty { "-" })
            KV("Opaque tap-through", session.trustedOverlay.toString())
            session.lastTimings?.let { t ->
                KV("Last frame", "OCR ${t.ocrMs} ms · translate ${t.translateMs} ms · visual ${t.visualMs} ms · total ${t.totalMs} ms")
            }
            KV("Regions translated", session.translations.toString())
            session.lastError?.let { KV("Last error", it) }
            KV("Cache entries", app.db.cacheCount().toString())
        }

        SectionCard(stringResource(R.string.diag_selftest), stringResource(R.string.diag_selftest_sub)) {
            Button(enabled = !running, onClick = {
                running = true
                scope.launch {
                    val frame = SelfTest.syntheticFrame()
                    original = frame
                    outcomes = listOf(TranslationMode.OCR_BLACK, TranslationMode.ADVANCED_AI).map { m ->
                        SelfTest.run(app, frame, m, settings, settings.defaultTarget)
                    }
                    outcomes.forEach { o ->
                        DiagnosticsLog.add("Self-test ${o.mode}: ${o.result.items.size} item(s), ${o.result.timings.totalMs} ms, words still readable ${o.wordsStillReadable}/${o.wordsTotal}")
                    }
                    running = false
                }
            }) { Text(stringResource(R.string.diag_run_selftest)) }
            if (running) CircularProgressIndicator(Modifier.padding(12.dp))
            original?.let { Img(it, stringResource(R.string.diag_original)) }
            outcomes.forEach { o ->
                val tr = o.result.items.firstOrNull()?.translated ?: "—"
                Img(o.composite, "${o.mode} · ${o.result.items.map { it.mode.badge }.distinct().joinToString()} · ${o.result.timings.totalMs} ms")
                Text(tr, style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.diag_concealed, o.wordsStillReadable, o.wordsTotal) +
                        if (o.result.notes.isNotEmpty()) "\n" + o.result.notes.joinToString("\n") else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (o.englishConcealed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                )
            }
        }

        SectionCard(stringResource(R.string.diag_log)) {
            Text(
                log.takeLast(60).reversed().joinToString("\n").ifEmpty { "-" },
                fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun KV(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(k, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
        Text(v, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Img(b: android.graphics.Bitmap, caption: String) {
    Spacer(Modifier.height(8.dp))
    Image(
        b.asImageBitmap(), caption,
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.FillWidth,
    )
    Text(caption, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp))
}
