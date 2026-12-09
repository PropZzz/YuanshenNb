package app.shixu.core.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val WorkbenchHeroText: Color
    @Composable get() = MaterialTheme.colorScheme.onSurface

val WorkbenchHeroMuted: Color
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

val WorkbenchHeroAccent: Color
    @Composable get() = MaterialTheme.colorScheme.secondary

val WorkbenchHeroTrack: Color
    @Composable get() = MaterialTheme.colorScheme.surfaceContainerHigh

@Composable
fun WorkbenchCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        strong = false,
        prismEdge = false,
        elevation = 2.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
fun WorkbenchHero(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    CompositionLocalProvider(LocalContentColor provides WorkbenchHeroText) {
        LiquidGlassSurface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            strong = true,
            prismEdge = true,
            elevation = 6.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    }
}
