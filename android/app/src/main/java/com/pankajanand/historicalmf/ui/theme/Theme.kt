package com.pankajanand.historicalmf.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.pankajanand.historicalmf.domain.ThemeMode

// Minimalist Pure White & Slate/Cobalt palette (Apple Stocks / Coin / Stripe inspired)
val CobaltPrimary = Color(0xFF2563EB)
val CobaltDarkAccent = Color(0xFF60A5FA)
val CobaltSoftLight = Color(0xFFEFF6FF)
val CobaltSoftDark = Color(0xFF172554)

val SlateInk = Color(0xFF0F172A)
val SlateMuted = Color(0xFF64748B)
val SlateBorderLight = Color(0xFFE2E8F0)
val SlateCanvasLight = Color(0xFFF6F8FB)

val SlateCanvasDark = Color(0xFF0B1120)
val SlateSurfaceDark = Color(0xFF111827)
val SlateElevatedDark = Color(0xFF1E293B)
val SlateBorderDark = Color(0xFF1F2937)

val GainGreen = Color(0xFF16A34A)
val GainGreenDark = Color(0xFF4ADE80)
val GainBgLight = Color(0xFFECFDF3)
val GainBgDark = Color(0xFF052E16)

val LossRed = Color(0xFFDC2626)
val LossRedDark = Color(0xFFF87171)
val LossBgLight = Color(0xFFFEF2F2)
val LossBgDark = Color(0xFF450A0A)

val ChartSeriesColors = listOf(
    Color(0xFF2563EB), // Cobalt
    Color(0xFF7C3AED), // Violet (replaces near-black Slate #0F172A)
    Color(0xFF16A34A), // Emerald
    Color(0xFFD97706), // Amber
    Color(0xFFE11D48), // Rose
    Color(0xFF0891B2)  // Cyan
)

val ChartSeriesColorsDark = listOf(
    Color(0xFF60A5FA), // Sky Blue
    Color(0xFFC084FC), // Bright Violet
    Color(0xFF4ADE80), // Bright Emerald
    Color(0xFFFBBF24), // Bright Amber
    Color(0xFFFB7185), // Bright Rose
    Color(0xFF22D3EE)  // Bright Cyan
)

@Composable
fun chartSeriesColors(): List<Color> =
    if (LocalIsDarkTheme.current) ChartSeriesColorsDark else ChartSeriesColors

val LocalIsDarkTheme = staticCompositionLocalOf { false }

private val LightColorScheme = lightColorScheme(
    primary = CobaltPrimary,
    onPrimary = Color.White,
    primaryContainer = CobaltSoftLight,
    onPrimaryContainer = Color(0xFF1E40AF),
    secondary = Color(0xFF475569),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF1F5F9),
    onSecondaryContainer = SlateInk,
    tertiary = Color(0xFF0EA5E9),
    onTertiary = Color.White,
    background = SlateCanvasLight,
    onBackground = SlateInk,
    surface = Color.White,
    onSurface = SlateInk,
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = SlateMuted,
    outline = Color(0xFFCBD5E1),
    outlineVariant = SlateBorderLight,
    error = LossRed,
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = CobaltDarkAccent,
    onPrimary = Color(0xFF0B1120),
    primaryContainer = CobaltSoftDark,
    onPrimaryContainer = Color(0xFFBFDBFE),
    secondary = Color(0xFF94A3B8),
    onSecondary = SlateCanvasDark,
    secondaryContainer = SlateElevatedDark,
    onSecondaryContainer = Color(0xFFE2E8F0),
    tertiary = Color(0xFF38BDF8),
    onTertiary = SlateCanvasDark,
    background = SlateCanvasDark,
    onBackground = Color(0xFFF1F5F9),
    surface = SlateSurfaceDark,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = SlateElevatedDark,
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF334155),
    outlineVariant = SlateBorderDark,
    error = LossRedDark,
    onError = Color(0xFF450A0A)
)

private val AppTypography = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp),
    headlineMedium = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp),
    bodySmall = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Normal, lineHeight = 15.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun gainColor(): Color = if (LocalIsDarkTheme.current) GainGreenDark else GainGreen

@Composable
fun lossColor(): Color = if (LocalIsDarkTheme.current) LossRedDark else LossRed

@Composable
fun gainBgColor(): Color = if (LocalIsDarkTheme.current) GainBgDark else GainBgLight

@Composable
fun lossBgColor(): Color = if (LocalIsDarkTheme.current) LossBgDark else LossBgLight

@Composable
fun MfExplorerTheme(
    themeMode: ThemeMode = ThemeMode.LIGHT,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    CompositionLocalProvider(LocalIsDarkTheme provides isDark) {
        MaterialTheme(
            colorScheme = if (isDark) DarkColorScheme else LightColorScheme,
            typography = AppTypography,
            content = content
        )
    }
}
