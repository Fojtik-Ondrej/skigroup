package cz.skigroup.app

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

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

/** Vzhled: 0 podle telefonu, 1 světlý, 2 tmavý. */
object Look {
    private var state: MutableIntState? = null
    private fun prefs(c: Context) = c.getSharedPreferences("look", Context.MODE_PRIVATE)
    fun mode(c: Context) = (state ?: mutableIntStateOf(prefs(c).getInt("mode", 0)).also { state = it }).intValue
    fun set(c: Context, mode: Int) {
        mode(c)
        state!!.intValue = mode
        prefs(c).edit().putInt("mode", mode).apply()
    }
}

@Composable
fun SkiTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val isDark = when (Look.mode(context)) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    val view = LocalView.current
    // Ikony v horní a dolní liště musí být vidět i při ručně zvoleném vzhledu.
    SideEffect {
        (view.context as? Activity)?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !isDark
                isAppearanceLightNavigationBars = !isDark
            }
        }
    }
    MaterialTheme(
        colorScheme = if (isDark) dark else light,
        shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp)),
    ) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content) }
}
