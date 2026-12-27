package app.shixu.core.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class SecondaryPalette(
    val porcelain: Color, val inset: Color, val selected: Color, val accent: Color, val divider: Color,
)

internal val SecondaryDay = SecondaryPalette(
    Color.White, Color(0xFFF5F8F8), Color(0xFFEAF4F2), Color(0xFF0E4D4A), Color(0xFFDFE7E6),
)
internal val SecondaryNight = SecondaryPalette(
    Color(0xFF111C1F), Color(0xFF19272A), Color(0xFF203936), Color(0xFF9AE0D5), Color(0xFF304144),
)
val LocalSecondaryPalette = staticCompositionLocalOf { SecondaryDay }
