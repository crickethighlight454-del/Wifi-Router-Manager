package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class SemanticColors(
    val online: Color,
    val onlineContainer: Color,
    val blocked: Color,
    val warning: Color,
    val info: Color,
    val heroStart: Color,
    val heroEnd: Color,
    val heroOnText: Color,
    val heroOnMuted: Color,
    val cardElevatedBorder: Color
)

private val DarkSemanticColors = SemanticColors(
    online = StatusOnline,
    onlineContainer = Color(0xFF0A3A2B),
    blocked = StatusBlocked,
    warning = StatusWarning,
    info = StatusInfo,
    heroStart = Color(0xFF0B2732),
    heroEnd = Color(0xFF0E1D31),
    heroOnText = TextPrimaryDark,
    heroOnMuted = Color(0xFFA9BDD4),
    cardElevatedBorder = ObsidianBorder
)

private val LightSemanticColors = SemanticColors(
    online = StatusOnlineLight,
    onlineContainer = Color(0xFFD9F7EB),
    blocked = StatusBlockedLight,
    warning = StatusWarningLight,
    info = StatusInfoLight,
    heroStart = Color(0xFF0B2934),
    heroEnd = Color(0xFF103A43),
    heroOnText = Color(0xFFF6FAFF),
    heroOnMuted = Color(0xFFBBD7DE),
    cardElevatedBorder = LightBorder
)

val LocalSemanticColors = staticCompositionLocalOf { LightSemanticColors }

val MaterialTheme.semantic: SemanticColors
    @Composable get() = LocalSemanticColors.current

private val DarkColorScheme = darkColorScheme(
    primary = TealPulse,
    onPrimary = Color(0xFF00241D),
    primaryContainer = TealContainerDark,
    onPrimaryContainer = Color(0xFF91FFE6),
    secondary = StatusInfo,
    onSecondary = Color(0xFF002647),
    secondaryContainer = StatusInfoContainerDark,
    onSecondaryContainer = Color(0xFFBDDFFF),
    tertiary = StatusWarning,
    onTertiary = Color(0xFF332000),
    tertiaryContainer = StatusWarningContainerDark,
    onTertiaryContainer = Color(0xFFFFE0AC),
    background = ObsidianBg,
    onBackground = TextPrimaryDark,
    surface = ObsidianSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = TextSecondaryDark,
    outline = ObsidianBorder,
    outlineVariant = ObsidianBorderSoft,
    error = StatusBlocked,
    onError = Color(0xFF3E0010),
    errorContainer = StatusBlockedContainerDark,
    onErrorContainer = Color(0xFFFFC4CD)
)

private val LightColorScheme = lightColorScheme(
    primary = TealDeep,
    onPrimary = Color.White,
    primaryContainer = TealContainerLight,
    onPrimaryContainer = Color(0xFF002D24),
    secondary = StatusInfoLight,
    onSecondary = Color.White,
    secondaryContainer = StatusInfoContainerLight,
    onSecondaryContainer = Color(0xFF062A4C),
    tertiary = StatusWarningLight,
    onTertiary = Color.White,
    tertiaryContainer = StatusWarningContainerLight,
    onTertiaryContainer = Color(0xFF3C2300),
    background = LightBg,
    onBackground = TextPrimaryLight,
    surface = LightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = TextSecondaryLight,
    outline = LightBorder,
    outlineVariant = LightBorderSoft,
    error = StatusBlockedLight,
    onError = Color.White,
    errorContainer = StatusBlockedContainerLight,
    onErrorContainer = Color(0xFF5D0A1B)
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun GS3101ManagerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val semantics = if (darkTheme) DarkSemanticColors else LightSemanticColors

    CompositionLocalProvider(LocalSemanticColors provides semantics) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = AppShapes,
            content = content
        )
    }
}
