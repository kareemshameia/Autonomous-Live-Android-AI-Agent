package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val SkyDroidDarkColorScheme = darkColorScheme(
    primary = SkyCyan,
    onPrimary = OnSkyCyan,
    primaryContainer = SkyCyanContainer,
    onPrimaryContainer = SkyCyanBright,
    secondary = LiveEmerald,
    onSecondary = OnSkyCyan,
    secondaryContainer = LiveEmeraldContainer,
    onSecondaryContainer = LiveEmerald,
    tertiary = GatekeeperAmber,
    onTertiary = OnSkyCyan,
    tertiaryContainer = GatekeeperAmberContainer,
    onTertiaryContainer = GatekeeperAmber,
    error = AlertCoral,
    onError = OnSkyCyan,
    errorContainer = AlertCoralContainer,
    onErrorContainer = AlertCoral,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = ObsidianSurface,
    onSurface = TextPrimary,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = TextSecondary,
    outline = ObsidianOutline,
    outlineVariant = ObsidianSurfaceHigh
)

private val ColorMixLightCyan = androidx.compose.ui.graphics.Color(0xFFD6F1FE)

private val SkyDroidLightColorScheme = lightColorScheme(
    primary = SkyCyanDeep,
    onPrimary = LightSurface,
    primaryContainer = ColorMixLightCyan,
    onPrimaryContainer = OnSkyCyan,
    secondary = LiveEmerald,
    onSecondary = OnSkyCyan,
    tertiary = GatekeeperAmber,
    onTertiary = OnSkyCyan,
    error = AlertCoral,
    onError = LightSurface,
    background = LightBg,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceHigh,
    onSurfaceVariant = LightTextSecondary,
    outline = LightOutline
)

val SkyDroidShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SkyDroidTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) SkyDroidDarkColorScheme else SkyDroidLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = SkyDroidTypography,
        shapes = SkyDroidShapes,
        content = content
    )
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    SkyDroidTheme(darkTheme = darkTheme, content = content)
}
