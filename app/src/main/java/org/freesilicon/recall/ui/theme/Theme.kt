package org.freesilicon.recall.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object RecallColors {
    val Bg = Color(0xFF0A0D12)
    val Surface = Color(0xFF121824)
    val SurfaceElevated = Color(0xFF1A2232)
    val Border = Color(0xFF263142)
    val Cyan = Color(0xFF38BDF8)
    val Teal = Color(0xFF2DD4BF)
    val Amber = Color(0xFFF59E0B)
    val Danger = Color(0xFFF87171)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
}

private val RecallColorScheme = darkColorScheme(
    primary = RecallColors.Cyan,
    onPrimary = Color(0xFF05131E),
    secondary = RecallColors.Teal,
    onSecondary = Color(0xFF041C18),
    tertiary = RecallColors.Amber,
    background = RecallColors.Bg,
    onBackground = RecallColors.TextPrimary,
    surface = RecallColors.Surface,
    onSurface = RecallColors.TextPrimary,
    surfaceVariant = RecallColors.SurfaceElevated,
    onSurfaceVariant = RecallColors.TextSecondary,
    outline = RecallColors.Border,
    error = RecallColors.Danger,
)

private val RecallTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        letterSpacing = (-0.3).sp,
        color = RecallColors.TextPrimary,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        color = RecallColors.TextPrimary,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 14.sp,
        color = RecallColors.TextSecondary,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.4.sp,
        color = RecallColors.TextSecondary,
    ),
)

@Composable
fun RecallTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RecallColorScheme,
        typography = RecallTypography,
        content = content,
    )
}
