package com.gamelingo.ai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gamelingo.ai.GameLingoApp
import com.gamelingo.ai.R
import com.gamelingo.ai.data.AppSettings
import kotlinx.coroutines.launch

@Composable
fun ModelsScreen(settings: AppSettings) {
    val app = GameLingoApp.instance
    val scope = rememberCoroutineScope()
    var downloaded by remember { mutableStateOf<Set<String>?>(null) }
    var working by remember { mutableStateOf(setOf<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(refresh) { downloaded = app.translator.downloadedModels() }

    fun run(lang: String, block: suspend () -> Unit) {
        working = working + lang
        scope.launch {
            runCatching { block() }.onFailure { error = it.message }
            working = working - lang
            refresh++
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.models_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.models_subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
        Spacer(Modifier.height(8.dp))
        val d = downloaded
        if (d == null) {
            CircularProgressIndicator(Modifier.padding(24.dp))
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(Languages.ordered(false), key = { it }) { lang ->
                    val has = lang in d
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(has)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(Languages.name(lang), style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    stringResource(if (has) R.string.model_offline_ready else R.string.model_not_downloaded) + "  ·  $lang",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            when {
                                lang in working -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                lang == "en" && has -> Text(stringResource(R.string.model_builtin), style = MaterialTheme.typography.labelMedium)
                                has -> OutlinedButton(onClick = { run(lang) { app.translator.deleteModel(lang) } }) { Text(stringResource(R.string.remove)) }
                                else -> FilledTonalButton(onClick = { run(lang) { app.translator.downloadModel(lang, settings.wifiOnlyDownloads) } }) { Text(stringResource(R.string.download)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
