package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.beaverdamdemo.dieselobd.obd.ValueGroup

/**
 * DieselScope look: dark blue-graphite "instrument cluster". Cyan is the brand colour (also the
 * gauge in the app icon); amber/red are kept for warnings; each topic of values has its own
 * calm accent colour, used on Live tiles and ride charts.
 */
object AppColors {
    // Status (meaning, not decoration)
    val Good = Color(0xFF5CC98B)
    val Warn = Color(0xFFFFA726)
    val Bad = Color(0xFFEF5350)
    val Rec = Color(0xFFD32F2F)

    // Brand
    val Accent = Color(0xFF4FC3F7)
    val Amber = Color(0xFFFFC547)

    // Surfaces
    val Background = Color(0xFF0B0E12)
    val Surface = Color(0xFF11161C)
    val TileBg = Color(0xFF151B22)
    val TileBgBottom = Color(0xFF12171D)
    val Border = Color(0xFF232C36)
    val Dim = Color(0xFF8B96A3)
    val Text = Color(0xFFE8EDF2)

    /** Calm accent per topic – never red/orange, so it can't be mistaken for a warning. */
    fun group(g: ValueGroup): Color = when (g) {
        ValueGroup.ENGINE -> Accent
        ValueGroup.AIR -> Color(0xFF8FA8FF)
        ValueGroup.FUEL -> Amber
        ValueGroup.TEMPS -> Color(0xFF4DD0C0)
        ValueGroup.EXHAUST -> Color(0xFFB9A3E3)
        ValueGroup.ELECTRICAL -> Color(0xFFB5D98A)
        ValueGroup.COUNTERS -> Color(0xFF90A4AE)
        ValueGroup.PHONE -> Color(0xFFE0E0E0)
    }
}

/** Standard card look: graphite with a faint top-to-bottom shade and a fine border. */
fun Modifier.panel(radius: Dp = 10.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return this.clip(shape)
        .background(Brush.verticalGradient(listOf(AppColors.TileBg, AppColors.TileBgBottom)))
        .border(1.dp, AppColors.Border, shape)
}

private val scheme = darkColorScheme(
    primary = AppColors.Accent,
    onPrimary = Color(0xFF00222F),
    primaryContainer = Color(0xFF0F3A4D),
    onPrimaryContainer = Color(0xFFCDEFFF),
    secondary = AppColors.Amber,
    onSecondary = Color(0xFF2A1E00),
    secondaryContainer = Color(0xFF16303D),
    onSecondaryContainer = Color(0xFFCDEFFF),
    background = AppColors.Background,
    onBackground = AppColors.Text,
    surface = AppColors.Surface,
    onSurface = AppColors.Text,
    surfaceVariant = AppColors.TileBg,
    onSurfaceVariant = AppColors.Dim,
    surfaceContainer = AppColors.Surface,
    surfaceContainerHigh = Color(0xFF1A2129),
    surfaceContainerHighest = Color(0xFF1F2730),
    outline = Color(0xFF3A4550),
    outlineVariant = AppColors.Border,
    error = AppColors.Bad,
)

@Composable
fun DieselScopeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
