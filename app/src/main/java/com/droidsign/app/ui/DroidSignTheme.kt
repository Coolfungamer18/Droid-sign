package com.droidsign.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val NavyBackground = Color(0xFF070D19)
val NavySurface = Color(0xFF0E182B)
val NavyCard = Color(0xFF14223B)
val ElectricBlue = Color(0xFF2979FF)
val ElectricBlueBright = Color(0xFF5393FF)
val TextPrimary = Color(0xFFF1F5F9)
val TextSecondary = Color(0xFF94A3B8)
val StatusGreen = Color(0xFF34D399)
val StatusAmber = Color(0xFFFBBF24)
val StatusRed = Color(0xFFF87171)

private val DroidSignDarkColorScheme = darkColorScheme(
    primary = ElectricBlue,
    onPrimary = Color.White,
    primaryContainer = ElectricBlueBright,
    onPrimaryContainer = Color.White,
    secondary = ElectricBlueBright,
    onSecondary = Color.White,
    background = NavyBackground,
    onBackground = TextPrimary,
    surface = NavySurface,
    onSurface = TextPrimary,
    surfaceVariant = NavyCard,
    onSurfaceVariant = TextSecondary,
    outline = Color(0xFF3A5280),
    outlineVariant = Color(0xFF1E2E4A),
    error = StatusRed
)

@Composable
fun DroidSignTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DroidSignDarkColorScheme,
        content = content
    )
}
