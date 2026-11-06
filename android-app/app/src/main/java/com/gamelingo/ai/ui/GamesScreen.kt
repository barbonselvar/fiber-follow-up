package com.gamelingo.ai.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gamelingo.ai.GameLingoApp
import com.gamelingo.ai.R
import com.gamelingo.ai.data.AppSettings
import com.gamelingo.ai.data.Behavior
import com.gamelingo.ai.data.GameProfile
import com.gamelingo.ai.data.TranslationMode
import com.gamelingo.ai.games.GameRepository
import com.gamelingo.ai.games.InstalledApp
import com.gamelingo.ai.overlay.OverlayService
import kotlinx.coroutines.launch

@Composable
fun modeLabel(m: TranslationMode) = stringResource(if (m == TranslationMode.OCR_BLACK) R.string.mode_ocr else R.string.mode_ai)

@Composable
fun behaviorLabel(b: Behavior) = stringResource(
    when (b) { Behavior.MANUAL -> R.string.behavior_manual; Behavior.AUTOMATIC -> R.string.behavior_auto; Behavior.DIALOGUE_FOCUS -> R.string.behavior_dialogue }
)

@Composable
fun GamesScreen(settings: AppSettings) {
    val ctx = LocalContext.current
    val app = GameLingoApp.instance
    val repo = remember { GameRepository(ctx.applicationContext) }
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    var profiles by remember { mutableStateOf(app.db.profiles()) }
    var query by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<InstalledApp?>(null) }
    var missingPerm by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(refresh) { apps = repo.load() }

    fun profileFor(pkg: String) = profiles[pkg]
        ?: GameProfile(pkg, settings.defaultSource, settings.defaultTarget, settings.defaultMode, settings.defaultBehavior)

    fun launchGame(a: InstalledApp) {
        if (!Perms.overlay(ctx)) { missingPerm = true; return }
        val p = profileFor(a.packageName).copy(lastUsed = System.currentTimeMillis())
        app.db.saveProfile(p)
        profiles = app.db.profiles()
        // Make sure the offline translation model for this game is on the phone.
        scope.launch {
            val src = if (p.sourceLang == "auto") "en" else p.sourceLang
            runCatching { app.translator.ensureOfflineModels(src, p.targetLang, settings.wifiOnlyDownloads) }
        }
        OverlayService.start(ctx, a.packageName)
        if (!repo.launch(a.packageName)) Toast.makeText(ctx, ctx.getString(R.string.toast_launch_failed), Toast.LENGTH_SHORT).show()
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.games_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.games_subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            placeholder = { Text(stringResource(R.string.games_search)) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !showAll, onClick = { showAll = false }, label = { Text(stringResource(R.string.games_filter_games)) })
            FilterChip(selected = showAll, onClick = { showAll = true }, label = { Text(stringResource(R.string.games_filter_all)) })
        }

        val list = apps
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            val filtered = list.filter { (showAll || it.isGame) && (query.isBlank() || it.label.contains(query, true)) }
                .sortedByDescending { profiles[it.packageName]?.lastUsed ?: 0L }
            if (filtered.isEmpty()) {
                Text(
                    stringResource(if (!showAll) R.string.games_empty_games else R.string.games_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 24.dp),
                )
            }
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.packageName }) { a ->
                    GameRow(a, profileFor(a.packageName), onSettings = { editing = a }, onLaunch = { launchGame(a) })
                }
            }
        }
    }

    editing?.let { a ->
        ProfileDialog(a.label, profileFor(a.packageName), onDismiss = { editing = null }) { p ->
            app.db.saveProfile(p); profiles = app.db.profiles(); editing = null
        }
    }
    if (missingPerm) {
        AlertDialog(
            onDismissRequest = { missingPerm = false },
            title = { Text(stringResource(R.string.perm_overlay)) },
            text = { Text(stringResource(R.string.perm_overlay_hint)) },
            confirmButton = {
                TextButton(onClick = {
                    missingPerm = false
                    ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                }) { Text(stringResource(R.string.grant)) }
            },
            dismissButton = { TextButton(onClick = { missingPerm = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun GameRow(a: InstalledApp, p: GameProfile, onSettings: () -> Unit, onLaunch: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val icon = remember(a.packageName) { a.icon?.asImageBitmap() }
            if (icon != null) Image(icon, null, Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)))
            else Box(Modifier.size(48.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${Languages.name(p.sourceLang)} → ${Languages.name(p.targetLang)} · ${modeLabel(p.mode)} · ${behaviorLabel(p.behavior)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, stringResource(R.string.profile_title)) }
            Button(onClick = onLaunch, contentPadding = PaddingValues(horizontal = 14.dp)) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.launch))
            }
        }
    }
}

@Composable
fun ProfileDialog(title: String, initial: GameProfile, onDismiss: () -> Unit, onSave: (GameProfile) -> Unit) {
    var p by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DropdownRow(stringResource(R.string.source_language), p.sourceLang, Languages.ordered(true), { Languages.name(it) }) { p = p.copy(sourceLang = it) }
                DropdownRow(stringResource(R.string.target_language), p.targetLang, Languages.ordered(false), { Languages.name(it) }) { p = p.copy(targetLang = it) }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.translation_mode), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                Segmented(TranslationMode.entries, p.mode, { modeLabel(it) }) { p = p.copy(mode = it) }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.translation_behavior), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                Segmented(Behavior.entries, p.behavior, { behaviorLabel(it) }) { p = p.copy(behavior = it) }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.profile_region_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(p) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
