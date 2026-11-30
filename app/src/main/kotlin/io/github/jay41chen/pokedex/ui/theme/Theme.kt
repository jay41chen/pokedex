package io.github.jay41chen.pokedex.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val PokedexPurple = Color(0xFF3700B3)

private val LightColors = lightColorScheme(
    primary = PokedexPurple,
    onPrimary = Color.White,
    background = Color.White,
    surface = Color.White,
    surfaceVariant = Color(0xFFEEEEEE),
    onSurfaceVariant = Color(0xFF424242),
    surfaceContainerHighest = Color(0xFFE0E0E0),
)

private val PokedexShapes = Shapes(small = RoundedCornerShape(8.dp), large = RoundedCornerShape(16.dp))

@Composable
fun PokedexTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LightColors, shapes = PokedexShapes) {
        Column {
            StatusBarScrim()
            Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.statusBars)) {
                content()
            }
        }
    }
}

@Composable
private fun StatusBarScrim() {
    Box(
        Modifier
            .fillMaxWidth()
            .windowInsetsTopHeight(WindowInsets.statusBars)
            .background(MaterialTheme.colorScheme.primary),
    )
}
