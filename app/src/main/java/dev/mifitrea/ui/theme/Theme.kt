package dev.mifitrea.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF00685F), onPrimary = Color.White,
    primaryContainer = Color(0xFFB7F3E5), onPrimaryContainer = Color(0xFF004D46),
    secondary = Color(0xFF345D91), secondaryContainer = Color(0xFFDCEAFF),
    onSecondaryContainer = Color(0xFF17395D), tertiary = Color(0xFF964921),
    tertiaryContainer = Color(0xFFFFE1CF), onTertiaryContainer = Color(0xFF552409),
    background = Color(0xFFF2F6F5), surface = Color(0xFFF2F6F5),
    surfaceContainer = Color.White, surfaceContainerLow = Color.White,
    surfaceContainerHigh = Color(0xFFE7EEEC), surfaceContainerHighest = Color(0xFFE2EBE9),
    surfaceVariant = Color(0xFFE2EBE9), onSurfaceVariant = Color(0xFF425754),
    outline = Color(0xFF667C78), outlineVariant = Color(0xFFCADBD7),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF74E0CA), onPrimary = Color(0xFF003831),
    primaryContainer = Color(0xFF104B46), onPrimaryContainer = Color(0xFFB7F3E5),
    secondary = Color(0xFFA8CCFF), secondaryContainer = Color(0xFF1C3C5F),
    onSecondaryContainer = Color(0xFFDBEBFF), tertiary = Color(0xFFFFB382),
    tertiaryContainer = Color(0xFF663115), onTertiaryContainer = Color(0xFFFFE3CF),
    background = Color(0xFF0A0D0E), surface = Color(0xFF0A0D0E),
    surfaceContainerLow = Color(0xFF171B1C), surfaceContainer = Color(0xFF1A1E20),
    surfaceContainerHigh = Color(0xFF22292A), surfaceContainerHighest = Color(0xFF2C3536),
    surfaceVariant = Color(0xFF293232), onSurfaceVariant = Color(0xFFC1CECC),
    outline = Color(0xFF8C9C99), outlineVariant = Color(0xFF3D4948),
)

@Composable
fun MiFitReaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
    MaterialTheme(colorScheme = colors, content = content)
}
