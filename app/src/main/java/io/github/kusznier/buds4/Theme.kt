package io.github.kusznier.buds4

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Category accents, as in the OpenBuds panel. */
object Palette {
    val sound = Color(0xFFF2556B)
    val controls = Color(0xFF3D8BFD)
    val features = Color(0xFF34C759)
    val tools = Color(0xFFFF9F0A)
    val find = Color(0xFFFF453A)
    val fit = Color(0xFF30B0C7)
}

private val Dark = darkColorScheme(
    primary = Color(0xFF2F7BF6),
    onPrimary = Color.White,
    background = Color(0xFF0E0E10),
    onBackground = Color(0xFFF2F2F7),
    surface = Color(0xFF0E0E10),
    onSurface = Color(0xFFF2F2F7),
    surfaceVariant = Color(0xFF2C2C30),
    onSurfaceVariant = Color(0xFF8E8E93),
    surfaceContainerLowest = Color(0xFF0E0E10),
    surfaceContainerLow = Color(0xFF161618),
    surfaceContainer = Color(0xFF1C1C1F),
    surfaceContainerHigh = Color(0xFF2C2C30),
    surfaceContainerHighest = Color(0xFF3A3A3F),
    secondaryContainer = Color(0xFF2C2C30),
    onSecondaryContainer = Color(0xFFF2F2F7),
    outline = Color(0xFF48484A),
    outlineVariant = Color(0xFF3A3A3C),
    error = Color(0xFFFF453A),
)

private val Light = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    background = Color(0xFFF2F2F7),
    onBackground = Color(0xFF1C1C1E),
    surface = Color(0xFFF2F2F7),
    onSurface = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFFE9E9EE),
    onSurfaceVariant = Color(0xFF6C6C70),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F7FA),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFE9E9EE),
    surfaceContainerHighest = Color(0xFFDDDDE2),
    secondaryContainer = Color(0xFFE9E9EE),
    onSecondaryContainer = Color(0xFF1C1C1E),
    outline = Color(0xFFC7C7CC),
    outlineVariant = Color(0xFFDDDDE2),
    error = Color(0xFFFF3B30),
)

@Composable
fun BudsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
