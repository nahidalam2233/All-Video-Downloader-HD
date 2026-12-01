package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = ElectricCyanLight,
    onPrimary = ObsidianBg,
    primaryContainer = Color(0xFF0E3A5C),
    onPrimaryContainer = Color(0xFFCFFAFE),
    secondary = CobaltBlueLight,
    onSecondary = ObsidianBg,
    secondaryContainer = Color(0xFF1E3A8A),
    onSecondaryContainer = Color(0xFFDBEAFE),
    tertiary = EmeraldAccent,
    onTertiary = ObsidianBg,
    background = ObsidianBg,
    onBackground = IceText,
    surface = SlateSurface,
    onSurface = IceText,
    surfaceVariant = SlateSurfaceVariant,
    onSurfaceVariant = MutedSlateText,
    outline = SlateOutline,
    error = RoseError,
    onError = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = CobaltBlue,
    onPrimary = CrispWhite,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = ElectricCyanDark,
    onSecondary = CrispWhite,
    secondaryContainer = Color(0xFFCFFAFE),
    onSecondaryContainer = Color(0xFF164E63),
    tertiary = EmeraldAccent,
    onTertiary = CrispWhite,
    background = AlabasterBg,
    onBackground = DeepInkText,
    surface = CrispWhite,
    onSurface = DeepInkText,
    surfaceVariant = MistSurfaceVariant,
    onSurfaceVariant = SlateSubText,
    outline = MistOutline,
    error = RoseError,
    onError = CrispWhite
)

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AllVideoDownloaderTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = AppShapes,
        content = content
    )
}
