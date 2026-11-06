package com.gamelingo.ai.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.gamelingo.ai.GameLingoApp
import com.gamelingo.ai.R
import com.gamelingo.ai.ui.theme.Amber
import com.gamelingo.ai.ui.theme.Teal
import com.gamelingo.ai.ui.theme.TealDeep
import kotlinx.coroutines.launch

@Composable
fun WelcomeScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

    val overlayOk = remember(tick) { Perms.overlay(ctx) }
    val notifOk = remember(tick) { Perms.notifications(ctx) }
    val a11yOk = remember(tick) { Perms.accessibility(ctx) }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.fillMaxWidth()
                .background(Brush.linearGradient(listOf(TealDeep, Color0)), RoundedCornerShape(28.dp))
                .padding(24.dp)
        ) {
            Column {
                Text("ع ⇄ A", fontSize = 34.sp, color = Amber, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.welcome_tagline), style = MaterialTheme.typography.bodyLarge)
            }
        }

        Feature("1", stringResource(R.string.welcome_f1_title), stringResource(R.string.welcome_f1_body))
        Feature("2", stringResource(R.string.welcome_f2_title), stringResource(R.string.welcome_f2_body))
        Feature("3", stringResource(R.string.welcome_f3_title), stringResource(R.string.welcome_f3_body))

        Text(stringResource(R.string.welcome_permissions), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        PermissionRow(stringResource(R.string.perm_overlay), stringResource(R.string.perm_overlay_hint), overlayOk) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
        }
        PermissionRow(stringResource(R.string.perm_notifications), stringResource(R.string.perm_notifications_hint), notifOk) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        PermissionRow(stringResource(R.string.perm_a11y), stringResource(R.string.perm_a11y_hint), a11yOk, optional = true) {
            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        Text(stringResource(R.string.welcome_capture_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.settings_ui_language), modifier = Modifier.weight(1f))
            FilledTonalButton(onClick = { UiLocale.set(ctx, "en") }) { Text("English") }
            FilledTonalButton(onClick = { UiLocale.set(ctx, "ar") }) { Text("العربية") }
        }

        Button(
            onClick = { scope.launch { GameLingoApp.instance.settings.update { it.copy(onboardingDone = true) } } },
            enabled = overlayOk,
            modifier = Modifier.fillMaxWidth().height(54.dp),
        ) { Text(stringResource(R.string.welcome_continue), fontSize = 17.sp) }
        if (!overlayOk) Text(stringResource(R.string.welcome_overlay_required), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
    }
}

private val Color0 = androidx.compose.ui.graphics.Color(0xFF141A22)

@Composable
private fun Feature(n: String, title: String, body: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(32.dp).background(Teal.copy(alpha = 0.18f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Text(n, color = Teal, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun PermissionRow(title: String, hint: String, granted: Boolean, optional: Boolean = false, onGrant: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(granted)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title + if (optional) "  · " + stringResource(R.string.optional) else "", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            if (granted) Text(stringResource(R.string.granted), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            else FilledTonalButton(onClick = onGrant) { Text(stringResource(R.string.grant)) }
        }
    }
}
