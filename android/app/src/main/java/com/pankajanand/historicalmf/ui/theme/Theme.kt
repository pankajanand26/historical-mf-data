package com.pankajanand.historicalmf.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val EmeraldPrimary = Color(0xFF006B54)
val EmeraldLight = Color(0xFF34D399)
val EmeraldContainerLight = Color(0xFFD1FAE5)
val EmeraldContainerDark = Color(0xFF064E3B)

val GainGreen = Color(0xFF059669)
val GainGreenDark = Color(0xFF34D399)
val GainBgLight = Color(0xFFECFDF5)
val GainBgDark = Color(0xFF064E3B)

val LossRed = Color(0xFFDC2626)
val LossRedDark = Color(0xFFF87171)
val LossBgLight = Color(0xFFFEF2F2)
val LossBgDark = Color(0xFF7F1D1D)

val ChartSeriesColors = listOf(
    Color(0xFF00876A), // Emerald
    Color(0xFF2563EB), // Royal Blue
    Color(0xFFD97706), // Amber
    Color(0xFF9333EA)  // Violet
)

private val LightColorScheme = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = Color.White,
    primaryContainer = EmeraldContainerLight,
    onPrimaryContainer = Color(0xFF002117),
    secondary = Color(0xFF3B665A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCEEE7),
    onSecondaryContainer = Color(0xFF0A201A),
    tertiary = Color(0xFF2563EB),
    onTertiary = Color.White,
    background = Color(0xFFF5F7F6),
    onBackground = Color(0xFF101815),
    surface = Color.White,
    onSurface = Color(0xFF101815),
    surfaceVariant = Color(0xFFEAF0ED),
    onSurfaceVariant = Color(0xFF475550),
    outline = Color(0xFFCBD5D1),
    outlineVariant = Color(0xFFE2E8E5),
    error = LossRed,
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = EmeraldLight,
    onPrimary = Color(0xFF00382B),
    primaryContainer = EmeraldContainerDark,
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = Color(0xFF8AB5A7),
    onSecondary = Color(0xFF102A23),
    secondaryContainer = Color(0xFF1E3A32),
    onSecondaryContainer = Color(0xFFD1FAE5),
    tertiary = Color(0xFF60A5FA),
    onTertiary = Color(0xFF0B2545),
    background = Color(0xFF0B110F),
    onBackground = Color(0xFFE8F0EC),
    surface = Color(0xFF131B18),
    onSurface = Color(0xFFE8F0EC),
    surfaceVariant = Color(0xFF1E2A26),
    onSurfaceVariant = Color(0xFFA7B8B2),
    outline = Color(0xFF33443E),
    outlineVariant = Color(0xFF24312C),
    error = LossRedDark,
    onError = Color(0xFF450A0A)
)

private val AppTypography = Typography(
    headlineLarge = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp),
    bodySmall = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun gainColor(isDark: Boolean = isSystemInDarkTheme()): Color = if (isDark) GainGreenDark else GainGreen

@Composable
fun lossColor(isDark: Boolean = isSystemInDarkTheme()): Color = if (isDark) LossRedDark else LossRed

@Composable
fun gainBgColor(isDark: Boolean = isSystemInDarkTheme()): Color = if (isDark) GainBgDark else GainBgLight

@Composable
fun lossBgColor(isDark: Boolean = isSystemInDarkTheme()): Color = if (isDark) LossBgDark else LossBgLight

@Composable
fun MfExplorerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = AppTypography,
        content = content
    )
}
