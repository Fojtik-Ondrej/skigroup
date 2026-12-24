package cz.skigroup.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val light = lightColorScheme(
    primary = Color(0xFF0B5CAD), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E8FF), onPrimaryContainer = Color(0xFF06325F),
    secondary = Color(0xFFE8641B), secondaryContainer = Color(0xFFD6E8FF), onSecondaryContainer = Color(0xFF06325F),
    background = Color(0xFFF3F6FA), surface = Color(0xFFF3F6FA), onSurface = Color(0xFF111C2B),
    surfaceVariant = Color(0xFFE3EAF3), onSurfaceVariant = Color(0xFF4A5A70),
    surfaceContainer = Color.White, surfaceContainerLow = Color.White, surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFFFFFFF), outlineVariant = Color(0xFFD3DCE8),
)
private val dark = darkColorScheme(
    primary = Color(0xFF7CC0FF), onPrimary = Color(0xFF002E55),
    primaryContainer = Color(0xFF0F3A66), onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Color(0xFFFF9552), secondaryContainer = Color(0xFF0F3A66), onSecondaryContainer = Color(0xFFD6E8FF),
    background = Color(0xFF0C131D), surface = Color(0xFF0C131D), onSurface = Color(0xFFE6EDF7),
    surfaceVariant = Color(0xFF223044), onSurfaceVariant = Color(0xFFA9BAD0),
    surfaceContainer = Color(0xFF141E2C), surfaceContainerLow = Color(0xFF162131),
    surfaceContainerHigh = Color(0xFF1B283A), surfaceContainerHighest = Color(0xFF1F2D41), outlineVariant = Color(0xFF2A3A52),
)

@Composable
fun SkiTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (isSystemInDarkTheme()) dark else light,
    shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp)),
    content = content,
)
