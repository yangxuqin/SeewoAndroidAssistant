package io.github.seewoassistant.auraunlock.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val AuraGreen = Color(0xFF6EE7B7)
val AuraBlue = Color(0xFF93C5FD)
val AuraAmber = Color(0xFFFCD34D)
val AuraRed = Color(0xFFFCA5A5)
val AuraBackground = Color(0xFF0B1220)
val AuraSurface = Color(0xFF111A2B)
val AuraSurfaceVariant = Color(0xFF1B2740)
val AuraOutline = Color(0xFF334155)
val AuraMuted = Color(0xFF9CA3AF)
val AuraOnSurface = Color(0xFFE5E7EB)

private val DarkScheme = darkColorScheme(
    primary = AuraGreen,
    onPrimary = Color(0xFF00382B),
    primaryContainer = Color(0xFF0F513F),
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = AuraBlue,
    onSecondary = Color(0xFF0B2A4A),
    secondaryContainer = Color(0xFF1E3A5F),
    onSecondaryContainer = Color(0xFFDBEAFE),
    tertiary = AuraAmber,
    onTertiary = Color(0xFF3B2A00),
    background = AuraBackground,
    onBackground = AuraOnSurface,
    surface = AuraSurface,
    onSurface = AuraOnSurface,
    surfaceVariant = AuraSurfaceVariant,
    onSurfaceVariant = AuraMuted,
    outline = AuraOutline,
    error = AuraRed,
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF4C1D1D),
    onErrorContainer = Color(0xFFFECACA),
)

@Composable
fun AuraUnlockTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        typography = Typography(),
        content = content,
    )
}
