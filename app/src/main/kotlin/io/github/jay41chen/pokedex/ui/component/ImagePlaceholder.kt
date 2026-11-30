package io.github.jay41chen.pokedex.ui.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter

@Composable
internal fun rememberPlaceholderPainter(): Painter {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    return remember(color) { ColorPainter(color) }
}
