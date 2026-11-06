package com.gamelingo.ai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val Teal = Color(0xFF4DD0E1)
val TealDeep = Color(0xFF0E7C86)
val Amber = Color(0xFFF5A623)
val Ink = Color(0xFF0B0F14)
val Panel = Color(0xFF141A22)
val PanelHigh = Color(0xFF1C242E)
val Muted = Color(0xFF8A97A6)

private val scheme = darkColorScheme(
    primary = Teal,
    onPrimary = Color(0xFF00242A),
    primaryContainer = TealDeep,
    onPrimaryContainer = Color(0xFFE0F7FA),
    secondary = Amber,
    onSecondary = Color(0xFF2B1A00),
    secondaryContainer = Color(0xFF3A2A10),
    onSecondaryContainer = Color(0xFFFFE0B2),
    background = Ink,
    onBackground = Color(0xFFE6EDF3),
    surface = Ink,
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = PanelHigh,
    onSurfaceVariant = Color(0xFFB4C0CC),
    surfaceContainer = Panel,
    surfaceContainerHigh = PanelHigh,
    surfaceContainerHighest = Color(0xFF242E3A),
    surfaceContainerLow = Color(0xFF10151B),
    outline = Color(0xFF3A4654),
    outlineVariant = Color(0xFF26303B),
    error = Color(0xFFFF6B6B),
)

@Composable
fun GameLingoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = scheme,
        shapes = Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(24.dp),
        ),
        content = content,
    )
}
