package org.freesilicon.recall.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val StaticLightColors = lightColorScheme(
    primary = Color(0xFF1F5FA8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E4FF),
    onPrimaryContainer = Color(0xFF0A274A),
    secondary = Color(0xFF4F6076),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD9E3F1),
    onSecondaryContainer = Color(0xFF132234),
    tertiary = Color(0xFF565E71),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDAE2F9),
    onTertiaryContainer = Color(0xFF141C2C),
    background = Color(0xFFF8F9FA),
    onBackground = Color(0xFF161B22),
    surface = Color(0xFFF8F9FA),
    onSurface = Color(0xFF161B22),
    surfaceVariant = Color(0xFFE7ECF2),
    onSurfaceVariant = Color(0xFF525C68),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F5F8),
    surfaceContainer = Color(0xFFEEF1F5),
    surfaceContainerHigh = Color(0xFFE5EAF0),
    surfaceContainerHighest = Color(0xFFDCE2EA),
    outline = Color(0xFF737D8A),
    outlineVariant = Color(0xFFC9D1DC),
    error = Color(0xFFC53030),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFCE8E8),
    onErrorContainer = Color(0xFF5C1111),
)

private val StaticDarkColors = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF072549),
    primaryContainer = Color(0xFF1A3A63),
    onPrimaryContainer = Color(0xFFD6E4FF),
    secondary = Color(0xFFB8C7DC),
    onSecondary = Color(0xFF223145),
    secondaryContainer = Color(0xFF2A3647),
    onSecondaryContainer = Color(0xFFD9E3F1),
    tertiary = Color(0xFFBEC6DC),
    onTertiary = Color(0xFF283041),
    tertiaryContainer = Color(0xFF3E4759),
    onTertiaryContainer = Color(0xFFDAE2F9),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE6EAF0),
    surface = Color(0xFF111318),
    onSurface = Color(0xFFE6EAF0),
    surfaceVariant = Color(0xFF252A34),
    onSurfaceVariant = Color(0xFF9AA4B2),
    surfaceContainerLowest = Color(0xFF0C0E13),
    surfaceContainerLow = Color(0xFF171A21),
    surfaceContainer = Color(0xFF1B1F27),
    surfaceContainerHigh = Color(0xFF252A34),
    surfaceContainerHighest = Color(0xFF2F3541),
    outline = Color(0xFF8B95A5),
    outlineVariant = Color(0xFF3A4250),
    error = Color(0xFFF87171),
    onError = Color(0xFF4C0D0D),
    errorContainer = Color(0xFF5B1B1B),
    onErrorContainer = Color(0xFFFEE2E2),
)

@Composable
fun RecallTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> StaticDarkColors
        else -> StaticLightColors
    }
    val statusColors = FamilyStatus.colors(colorScheme)

    CompositionLocalProvider(LocalStatusColors provides statusColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}
