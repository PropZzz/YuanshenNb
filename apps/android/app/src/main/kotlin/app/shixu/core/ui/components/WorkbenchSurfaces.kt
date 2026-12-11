package app.shixu.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.shixu.core.ui.theme.LocalShixuGlassTokens

val WorkbenchHeroText: Color
    @Composable get() = LocalShixuGlassTokens.current.heroOnSurface
val WorkbenchHeroMuted: Color
    @Composable get() = LocalShixuGlassTokens.current.heroOnSurfaceMuted
val WorkbenchHeroAccent: Color
    @Composable get() = LocalShixuGlassTokens.current.heroAccent
val WorkbenchHeroTrack: Color
    @Composable get() = LocalShixuGlassTokens.current.heroOnSurface.copy(alpha = 0.18f)

@Composable
fun WorkbenchCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        strong = false,
        prismEdge = false,
        elevation = 3.dp,
    ) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
fun WorkbenchHero(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val glass = LocalShixuGlassTokens.current
    val shape = RoundedCornerShape(26.dp)
    CompositionLocalProvider(LocalContentColor provides glass.heroOnSurface) {
        Box(
            modifier
                .fillMaxWidth()
                .shadow(
                    3.dp,
                    shape,
                    clip = false,
                    ambientColor = glass.glassShadow,
                    spotColor = glass.glassShadow,
                )
                .clip(shape)
                .background(
                    Brush.linearGradient(listOf(glass.heroGradientStart, glass.heroGradientEnd))
                )
                .drawBehind {
                    drawRect(
                        Brush.radialGradient(
                            listOf(glass.heroAccent.copy(alpha = 0.18f), Color.Transparent),
                            center = Offset(size.width, 0f),
                            radius = size.width * 0.9f,
                        )
                    )
                }
                .border(
                    0.85.dp,
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.04f))
                    ),
                    shape,
                )
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}
