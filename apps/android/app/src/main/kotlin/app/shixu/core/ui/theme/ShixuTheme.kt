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

@Immutable
data class ShixuGlassTokens(
    val backdropTop: Color,
    val backdropBottom: Color,
    val auraPrimary: Color,
    val auraSecondary: Color,
    val glassFill: Color,
    val glassFillStrong: Color,
    val glassBorderTop: Color,
    val glassBorderBottom: Color,
    val glassShadow: Color,
    val prismStops: List<Color>,
    val hairline: Color,
    val dockFill: Color,
    val dockIndicatorFill: Color,
    val fabContainer: Color,
    val fabContent: Color,
    val specularTop: Color,
    val sheetBackground: Color,
)

private val LightSemanticColors = ShixuSemanticColors(
    peak = Color(0xFF00A884),
    peakContainer = Color(0xFFE0F7F1),
    steady = Color(0xFF0A84FF),
    steadyContainer = Color(0xFFE7F3FF),
    strained = Color(0xFFD97706),
    strainedContainer = Color(0xFFFEF3E2),
    depleted = Color(0xFFE11D48),
    depletedContainer = Color(0xFFFDECEF),
    positive = Color(0xFF00A884),
    positiveContainer = Color(0xFFE0F7F1),
    warning = Color(0xFFB45309),
    warningContainer = Color(0xFFFEF3E2),
    neutral = Color(0xFF5C6370),
    neutralContainer = Color(0xFFECEFF5),
)

private val DarkSemanticColors = ShixuSemanticColors(
    peak = Color(0xFF4ADEB0),
    peakContainer = Color(0xFF0F2B24),
    steady = Color(0xFF60A5FA),
    steadyContainer = Color(0xFF12233B),
    strained = Color(0xFFF5B84B),
    strainedContainer = Color(0xFF33230A),
    depleted = Color(0xFFF46D7E),
    depletedContainer = Color(0xFF38141E),
    positive = Color(0xFF4ADEB0),
    positiveContainer = Color(0xFF0F2B24),
    warning = Color(0xFFF5B84B),
    warningContainer = Color(0xFF33230A),
    neutral = Color(0xFF949CAE),
    neutralContainer = Color(0xFF1A1E28),
)

private val LightGlassTokens = ShixuGlassTokens(
    backdropTop = Color(0xFFF9FAFC),
    backdropBottom = Color(0xFFECEFF5),
    auraPrimary = Color(0x57A5E2FF),
    auraSecondary = Color(0x2EC6F6E8),
    glassFill = Color(0xB8FFFFFF),
    glassFillStrong = Color(0xD6FFFFFF),
    glassBorderTop = Color(0xF5FFFFFF),
    glassBorderBottom = Color(0x14111318),
    glassShadow = Color(0x160F172A),
    prismStops = listOf(
        Color(0xF5FFFFFF),
        Color(0x5993C5FD),
        Color(0x475EEAD4),
        Color(0x14111318),
    ),
    hairline = Color(0x12111318),
    dockFill = Color(0xCCFFFFFF),
    dockIndicatorFill = Color(0xFFFFFFFF),
    fabContainer = Color(0xFF111318),
    fabContent = Color(0xFFFFFFFF),
    specularTop = Color(0x66FFFFFF),
    sheetBackground = Color(0xFFF6F8FC),
)

private val DarkGlassTokens = ShixuGlassTokens(
    backdropTop = Color(0xFF07080B),
    backdropBottom = Color(0xFF0E1016),
    auraPrimary = Color(0x185B8DEF),
    auraSecondary = Color(0x122DD4BF),
    glassFill = Color(0xCC14171F),
    glassFillStrong = Color(0xE61B1F2A),
    glassBorderTop = Color(0x28FFFFFF),
    glassBorderBottom = Color(0x0AFFFFFF),
    glassShadow = Color(0x88000000),
    prismStops = listOf(
        Color(0x38FFFFFF),
        Color(0x2E7DD3FC),
        Color(0x246EE7B7),
        Color(0x0AFFFFFF),
    ),
    hairline = Color(0x16FFFFFF),
    dockFill = Color(0xE0151822),
    dockIndicatorFill = Color(0xFF262B38),
    fabContainer = Color(0xFFE8ECF4),
    fabContent = Color(0xFF0B0D12),
    specularTop = Color(0x16FFFFFF),
    sheetBackground = Color(0xFF13161E),
)

val LocalShixuSemanticColors = staticCompositionLocalOf { LightSemanticColors }
val LocalShixuGlassTokens = staticCompositionLocalOf { LightGlassTokens }

val TabularNumeralStyle = TextStyle(
    fontFeatureSettings = "tnum",
)

private val ShixuTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Light,
        fontSize = 50.sp,
        lineHeight = 56.sp,
        letterSpacing = (-1.5).sp,
        fontFeatureSettings = "tnum",
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.6).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.4).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
)

private val ShixuLightColors = lightColorScheme(
    primary = Color(0xFF111318),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF1E222B),
    onPrimaryContainer = Color(0xFFF6F8FC),
    secondary = Color(0xFF0A84FF),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE7F2FF),
    onSecondaryContainer = Color(0xFF0A4DA2),
    tertiary = Color(0xFF00A884),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDEF7F0),
    onTertiaryContainer = Color(0xFF005C48),
    error = Color(0xFFE11D48),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFDECEF),
    onErrorContainer = Color(0xFF881337),
    background = Color(0xFFF6F8FB),
    onBackground = Color(0xFF111318),
    surface = Color(0xFFF6F8FB),
    onSurface = Color(0xFF111318),
    surfaceVariant = Color(0xFFECEFF5),
    onSurfaceVariant = Color(0xFF5C6370),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F5FA),
    surfaceContainer = Color(0xFFECEFF5),
    surfaceContainerHigh = Color(0xFFE4E9F2),
    surfaceContainerHighest = Color(0xFFDCE2EE),
    outline = Color(0xFF8E95A2),
    outlineVariant = Color(0x14111318),
    inversePrimary = Color(0xFF38BDF8),
    surfaceTint = Color(0xFF0A84FF),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFEAEFF7),
)

private val ShixuDarkColors = darkColorScheme(
    primary = Color(0xFFE8ECF4),
    onPrimary = Color(0xFF0B0D12),
    primaryContainer = Color(0xFF202533),
    onPrimaryContainer = Color(0xFFF1F3F8),
    secondary = Color(0xFF60A5FA),
    onSecondary = Color(0xFF071B33),
    secondaryContainer = Color(0xFF14243B),
    onSecondaryContainer = Color(0xFFDCEBFF),
    tertiary = Color(0xFF4ADEB0),
    onTertiary = Color(0xFF06261D),
    tertiaryContainer = Color(0xFF102A24),
    onTertiaryContainer = Color(0xFFD1FAE5),
    error = Color(0xFFF46D7E),
    onError = Color(0xFF2B0710),
    errorContainer = Color(0xFF38141E),
    onErrorContainer = Color(0xFFFFD6DC),
    background = Color(0xFF07080B),
    onBackground = Color(0xFFF1F3F8),
    surface = Color(0xFF07080B),
    onSurface = Color(0xFFF1F3F8),
    surfaceVariant = Color(0xFF161A23),
    onSurfaceVariant = Color(0xFF949CAE),
    surfaceContainerLowest = Color(0xFF0B0D11),
    surfaceContainerLow = Color(0xFF11141B),
    surfaceContainer = Color(0xFF161A23),
    surfaceContainerHigh = Color(0xFF1D222E),
    surfaceContainerHighest = Color(0xFF252B39),
    outline = Color(0xFF4B5263),
    outlineVariant = Color(0x18FFFFFF),
    inversePrimary = Color(0xFF111318),
    surfaceTint = Color(0xFF60A5FA),
    surfaceBright = Color(0xFF1F2430),
    surfaceDim = Color(0xFF050608),
)

private val ShixuShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

@Composable
fun ShixuTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) ShixuDarkColors else ShixuLightColors
    val semanticColors = if (darkTheme) DarkSemanticColors else LightSemanticColors
    val glassTokens = if (darkTheme) DarkGlassTokens else LightGlassTokens
    CompositionLocalProvider(
        LocalShixuSemanticColors provides semanticColors,
        LocalShixuGlassTokens provides glassTokens,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ShixuTypography,
            shapes = ShixuShapes,
            content = content,
        )
    }
}
