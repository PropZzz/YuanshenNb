package app.shixu.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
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
    val heroGradientStart: Color,
    val heroGradientEnd: Color,
    val heroOnSurface: Color,
    val heroOnSurfaceMuted: Color,
    val heroAccent: Color,
    val heroOnAccent: Color,
)

private val LightSemanticColors =
    ShixuSemanticColors(
        peak = Color(0xFF059669),
        peakContainer = Color(0xFFE1F5EE),
        steady = Color(0xFF0284C7),
        steadyContainer = Color(0xFFE6F3FB),
        strained = Color(0xFFD97706),
        strainedContainer = Color(0xFFFEF4E2),
        depleted = Color(0xFFE11D48),
        depletedContainer = Color(0xFFFDECEF),
        positive = Color(0xFF059669),
        positiveContainer = Color(0xFFE1F5EE),
        warning = Color(0xFFB45309),
        warningContainer = Color(0xFFFEF4E2),
        neutral = Color(0xFF526467),
        neutralContainer = Color(0xFFE9F0F1),
    )

private val DarkSemanticColors =
    ShixuSemanticColors(
        peak = Color(0xFF34D399),
        peakContainer = Color(0xFF0F2D24),
        steady = Color(0xFF38BDF8),
        steadyContainer = Color(0xFF102638),
        strained = Color(0xFFFBBF24),
        strainedContainer = Color(0xFF33240B),
        depleted = Color(0xFFFB7185),
        depletedContainer = Color(0xFF361520),
        positive = Color(0xFF34D399),
        positiveContainer = Color(0xFF0F2D24),
        warning = Color(0xFFFBBF24),
        warningContainer = Color(0xFF33240B),
        neutral = Color(0xFF8FA6A5),
        neutralContainer = Color(0xFF18272B),
    )

private val LightGlassTokens =
    ShixuGlassTokens(
        backdropTop = Color(0xFFEEF2F3),
        backdropBottom = Color(0xFFE6ECEE),
        auraPrimary = Color(0x200D9488),
        auraSecondary = Color(0x1610B981),
        glassFill = Color(0xF2FFFFFF),
        glassFillStrong = Color(0xFAFFFFFF),
        glassBorderTop = Color(0xFFFFFFFF),
        glassBorderBottom = Color(0x140E3635),
        glassShadow = Color(0x140C3C3A),
        prismStops =
            listOf(Color(0xFFFFFFFF), Color(0x66FFFFFF), Color(0x140E3635), Color(0x120E3635)),
        hairline = Color(0x140E3635),
        dockFill = Color(0xF0FFFFFF),
        dockIndicatorFill = Color(0xFFE4F0EE),
        fabContainer = Color(0xFF0E4D4A),
        fabContent = Color(0xFFFFFFFF),
        specularTop = Color(0x4DFFFFFF),
        sheetBackground = SecondaryDay.porcelain,
        heroGradientStart = Color(0xFF0E4D4A),
        heroGradientEnd = Color(0xFF0A3333),
        heroOnSurface = Color(0xFFF4FBFA),
        heroOnSurfaceMuted = Color(0xCCBFDAD7),
        heroAccent = Color(0xFF2DD4BF),
        heroOnAccent = Color(0xFF052220),
    )

private val DarkGlassTokens =
    ShixuGlassTokens(
        backdropTop = Color(0xFF090F11),
        backdropBottom = Color(0xFF0E171A),
        auraPrimary = Color(0x202DD4BF),
        auraSecondary = Color(0x140F766E),
        glassFill = Color(0xEB132024),
        glassFillStrong = Color(0xF518272B),
        glassBorderTop = Color(0x24FFFFFF),
        glassBorderBottom = Color(0x0AFFFFFF),
        glassShadow = Color(0x99000000),
        prismStops =
            listOf(Color(0x28FFFFFF), Color(0x1A2DD4BF), Color(0x0CFFFFFF), Color(0x0AFFFFFF)),
        hairline = Color(0x1AFFFFFF),
        dockFill = Color(0xEB131E22),
        dockIndicatorFill = Color(0xFF1E3536),
        fabContainer = Color(0xFF2DD4BF),
        fabContent = Color(0xFF052220),
        specularTop = Color(0x16FFFFFF),
        sheetBackground = SecondaryNight.porcelain,
        heroGradientStart = Color(0xFF123D3B),
        heroGradientEnd = Color(0xFF0A2426),
        heroOnSurface = Color(0xFFF4FBFA),
        heroOnSurfaceMuted = Color(0xB8CBE4E2),
        heroAccent = Color(0xFF2DD4BF),
        heroOnAccent = Color(0xFF052220),
    )

val LocalShixuSemanticColors = staticCompositionLocalOf { LightSemanticColors }
val LocalShixuGlassTokens = staticCompositionLocalOf { LightGlassTokens }

val TabularNumeralStyle = TextStyle(fontFeatureSettings = "tnum")

private val ShixuTypography =
    Typography(
        displayLarge =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.Light,
                fontSize = 50.sp,
                lineHeight = 56.sp,
                letterSpacing = (-1.5).sp,
            ),
        bodySmall =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontSize = 12.sp,
                lineHeight = 18.sp,
            ),
        bodyLarge =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontSize = 16.sp,
                lineHeight = 24.sp,
            ),
        titleSmall =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
            ),
        headlineMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.Bold,
                fontSize = 26.sp,
                lineHeight = 32.sp,
                letterSpacing = (-0.6).sp,
            ),
        headlineSmall =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                lineHeight = 28.sp,
                letterSpacing = (-0.4).sp,
            ),
        titleLarge =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.SemiBold,
                fontSize = 19.sp,
                lineHeight = 25.sp,
                letterSpacing = (-0.2).sp,
            ),
        titleMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.5.sp,
                lineHeight = 21.sp,
            ),
        bodyMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        labelLarge =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            ),
        labelMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
        labelSmall =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.Medium,
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
            ),
    )

private val ShixuLightColors =
    lightColorScheme(
        primary = Color(0xFF0E4D4A),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE4F0EE),
        onPrimaryContainer = Color(0xFF0E4D4A),
        secondary = Color(0xFF0D9488),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFE0F5F2),
        onSecondaryContainer = Color(0xFF0B5C55),
        tertiary = Color(0xFF059669),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFE1F5EE),
        onTertiaryContainer = Color(0xFF065F46),
        error = Color(0xFFE11D48),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFDECEF),
        onErrorContainer = Color(0xFF881337),
        background = Color(0xFFEEF2F3),
        onBackground = Color(0xFF111C1E),
        surface = Color(0xFFEEF2F3),
        onSurface = Color(0xFF111C1E),
        surfaceVariant = Color(0xFFE9F0F1),
        onSurfaceVariant = Color(0xFF526467),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF4F8F8),
        surfaceContainer = Color(0xFFE9F0F1),
        surfaceContainerHigh = Color(0xFFE0E8EA),
        surfaceContainerHighest = Color(0xFFD4DFE2),
        outline = Color(0xFF718785),
        outlineVariant = Color(0x140E3635),
        inversePrimary = Color(0xFF2DD4BF),
        surfaceTint = Color(0xFF0D9488),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceDim = Color(0xFFE6ECEE),
    )

private val ShixuDarkColors =
    darkColorScheme(
        primary = Color(0xFF2DD4BF),
        onPrimary = Color(0xFF052220),
        primaryContainer = Color(0xFF163233),
        onPrimaryContainer = Color(0xFFA7F3D0),
        secondary = Color(0xFF5EEAD4),
        onSecondary = Color(0xFF062523),
        secondaryContainer = Color(0xFF132E30),
        onSecondaryContainer = Color(0xFFCCFBF1),
        tertiary = Color(0xFF34D399),
        onTertiary = Color(0xFF052220),
        tertiaryContainer = Color(0xFF0F2D24),
        onTertiaryContainer = Color(0xFFCCFBF1),
        error = Color(0xFFFB7185),
        onError = Color(0xFF2B0710),
        errorContainer = Color(0xFF361520),
        onErrorContainer = Color(0xFFFFD6DC),
        background = Color(0xFF090F11),
        onBackground = Color(0xFFEDF4F3),
        surface = Color(0xFF090F11),
        onSurface = Color(0xFFEDF4F3),
        surfaceVariant = Color(0xFF18272B),
        onSurfaceVariant = Color(0xFF8FA6A5),
        surfaceContainerLowest = Color(0xFF0D1518),
        surfaceContainerLow = Color(0xFF132024),
        surfaceContainer = Color(0xFF18272B),
        surfaceContainerHigh = Color(0xFF1F3136),
        surfaceContainerHighest = Color(0xFF273C42),
        outline = Color(0xFF627D7B),
        outlineVariant = Color(0x1AFFFFFF),
        inversePrimary = Color(0xFF0E4D4A),
        surfaceTint = Color(0xFF2DD4BF),
        surfaceBright = Color(0xFF1F3136),
        surfaceDim = Color(0xFF090F11),
    )

private val ShixuShapes =
    Shapes(
        extraSmall = RoundedCornerShape(10.dp),
        small = RoundedCornerShape(14.dp),
        medium = RoundedCornerShape(18.dp),
        large = RoundedCornerShape(22.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )

@Composable
fun ShixuTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colorScheme = if (darkTheme) ShixuDarkColors else ShixuLightColors
    val semanticColors = if (darkTheme) DarkSemanticColors else LightSemanticColors
    val glassTokens = if (darkTheme) DarkGlassTokens else LightGlassTokens
    CompositionLocalProvider(
        LocalContentColor provides colorScheme.onSurface,
        LocalSecondaryPalette provides if (darkTheme) SecondaryNight else SecondaryDay,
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
