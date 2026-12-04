package app.shixu.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class ShixuSemanticColors(
    val peak: Color,
    val peakContainer: Color,
    val steady: Color,
    val steadyContainer: Color,
    val strained: Color,
    val strainedContainer: Color,
    val depleted: Color,
    val depletedContainer: Color,
    val positive: Color,
    val positiveContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val neutral: Color,
    val neutralContainer: Color,
)

private val LightSemanticColors = ShixuSemanticColors(
    peak = Color(0xFF046C4E),
    peakContainer = Color(0xFFDCF5EC),
    steady = Color(0xFF035E8C),
    steadyContainer = Color(0xFFDFF1FD),
    strained = Color(0xFF9A4D00),
    strainedContainer = Color(0xFFFFF1D6),
    depleted = Color(0xFFB91C1C),
    depletedContainer = Color(0xFFFEE2E2),
    positive = Color(0xFF046C4E),
    positiveContainer = Color(0xFFDCFCE7),
    warning = Color(0xFF92400E),
    warningContainer = Color(0xFFFFF1D6),
    neutral = Color(0xFF465558),
    neutralContainer = Color(0xFFEDF2F3),
)

private val DarkSemanticColors = ShixuSemanticColors(
    peak = Color(0xFF34D399),
    peakContainer = Color(0xFF123B39),
    steady = Color(0xFF38BDF8),
    steadyContainer = Color(0xFF132F3C),
    strained = Color(0xFFFBBF24),
    strainedContainer = Color(0xFF451A03),
    depleted = Color(0xFFF87171),
    depletedContainer = Color(0xFF3D1E1B),
    positive = Color(0xFF53E16F),
    positiveContainer = Color(0xFF003912),
    warning = Color(0xFFFCD34D),
    warningContainer = Color(0xFF422006),
    neutral = Color(0xFFB6C7C6),
    neutralContainer = Color(0xFF152124),
)

val LocalShixuSemanticColors = staticCompositionLocalOf { LightSemanticColors }

val TabularNumeralStyle = TextStyle(
    fontFeatureSettings = "tnum",
)

private val ShixuTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 44.sp,
        lineHeight = 52.sp,
        fontFeatureSettings = "tnum",
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

// Surface and action tokens from apps/web/src/styles/tokens.css.
private val ShixuLightColors = lightColorScheme(
    primary = Color(0xFF0F4C4C),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF0F4C4C),
    onPrimaryContainer = Color(0xFFE4F3F1),
    secondary = Color(0xFF0F4C4C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCECEA),
    onSecondaryContainer = Color(0xFF0A3838),
    tertiary = Color(0xFF14532D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDFF3E5),
    onTertiaryContainer = Color(0xFF046C4E),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    background = Color(0xFFF6F8F9),
    onBackground = Color(0xFF1A1B1F),
    surface = Color(0xFFF6F8F9),
    onSurface = Color(0xFF172326),
    surfaceVariant = Color(0xFFE8EFF0),
    onSurfaceVariant = Color(0xFF465558),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5F6),
    surfaceContainer = Color(0xFFEDF2F3),
    surfaceContainerHigh = Color(0xFFE5EDEF),
    surfaceContainerHighest = Color(0xFFDCE7E9),
    outline = Color(0xFF556467),
    outlineVariant = Color(0xFFD1DCDE),
    inversePrimary = Color(0xFF78BFBA),
    surfaceTint = Color(0xFF0F4C4C),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE4EBED),
)

private val ShixuDarkColors = darkColorScheme(
    primary = Color(0xFF2DD4BF),
    onPrimary = Color(0xFF002020),
    primaryContainer = Color(0xFF123B39),
    onPrimaryContainer = Color(0xFFB9F3EB),
    secondary = Color(0xFF2DD4BF),
    onSecondary = Color(0xFF082321),
    secondaryContainer = Color(0xFF123B39),
    onSecondaryContainer = Color(0xFFB9F3EB),
    tertiary = Color(0xFF86EFAC),
    onTertiary = Color(0xFF092B18),
    tertiaryContainer = Color(0xFF12472A),
    onTertiaryContainer = Color(0xFF86EFAC),
    error = Color(0xFFF87171),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF3D1E1B),
    onErrorContainer = Color(0xFFFFB4AB),
    background = Color(0xFF0A1113),
    onBackground = Color(0xFFE7F0ED),
    surface = Color(0xFF0A1113),
    onSurface = Color(0xFFE7F0ED),
    surfaceVariant = Color(0xFF1B2A2D),
    onSurfaceVariant = Color(0xFFB6C7C6),
    surfaceContainerLowest = Color(0xFF111C1F),
    surfaceContainerLow = Color(0xFF101A1C),
    surfaceContainer = Color(0xFF152124),
    surfaceContainerHigh = Color(0xFF1A292C),
    surfaceContainerHighest = Color(0xFF233538),
    outline = Color(0xFF8CA09E),
    outlineVariant = Color(0xFF344649),
    inversePrimary = Color(0xFF0F4C4C),
    surfaceTint = Color(0xFF2DD4BF),
    surfaceBright = Color(0xFF172326),
    surfaceDim = Color(0xFF060B0D),
)

private val ShixuShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun ShixuTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) ShixuDarkColors else ShixuLightColors
    val semanticColors = if (darkTheme) DarkSemanticColors else LightSemanticColors
    CompositionLocalProvider(LocalShixuSemanticColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ShixuTypography,
            shapes = ShixuShapes,
            content = content,
        )
    }
}
