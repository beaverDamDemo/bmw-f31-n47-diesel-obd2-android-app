package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AppColors {
    val Good = Color(0xFF4CAF50)
    val Warn = Color(0xFFFFB300)
    val Bad = Color(0xFFE53935)
    val Accent = Color(0xFF4FC3F7)
    val TileBg = Color(0xFF16191D)
    val Dim = Color(0xFF8A9199)
    val Rec = Color(0xFFD32F2F)
}

private val scheme = darkColorScheme(
    primary = AppColors.Accent,
    secondary = Color(0xFF81C784),
    background = Color.Black,
    surface = Color(0xFF101214),
    surfaceVariant = AppColors.TileBg,
    error = AppColors.Bad,
)

@Composable
fun F31Theme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
