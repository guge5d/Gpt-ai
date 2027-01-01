package dev.apkworkbench.hub

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Dark = darkColorScheme(
    primary = Color(0xFFAEC6FF), onPrimary = Color(0xFF0F2A5C), primaryContainer = Color(0xFF2B4378), onPrimaryContainer = Color(0xFFDAE2FF),
    secondaryContainer = Color(0xFF333F5C), onSecondaryContainer = Color(0xFFDCE2F9), tertiary = Color(0xFFFFC66D),
    background = Color(0xFF0E1118), onBackground = Color(0xFFE5E8F0), surface = Color(0xFF0E1118), onSurface = Color(0xFFE5E8F0),
    surfaceVariant = Color(0xFF1D2330), onSurfaceVariant = Color(0xFFB7C0D4), outline = Color(0xFF7D879C), outlineVariant = Color(0xFF384153)
)
private val Light = lightColorScheme(
    primary = Color(0xFF3558A8), onPrimary = Color.White, primaryContainer = Color(0xFFDAE2FF), onPrimaryContainer = Color(0xFF001849),
    secondaryContainer = Color(0xFFDDE2F5), onSecondaryContainer = Color(0xFF161B2C), tertiary = Color(0xFF8A5300),
    background = Color(0xFFF8F9FD), onBackground = Color(0xFF191C23), surface = Color(0xFFF8F9FD), onSurface = Color(0xFF191C23),
    surfaceVariant = Color(0xFFE9ECF5), onSurfaceVariant = Color(0xFF444A5A), outline = Color(0xFF747A8B), outlineVariant = Color(0xFFC5C9D8)
)

/** The single theme every section of the app draws with. */
@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
