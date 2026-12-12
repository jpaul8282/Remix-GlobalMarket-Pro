package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val CleanLightColorScheme = lightColorScheme(
    primary = CleanPrimary,
    onPrimary = CleanOnPrimary,
    primaryContainer = CleanPrimaryContainer,
    onPrimaryContainer = CleanOnPrimaryContainer,
    secondary = CleanSecondary,
    secondaryContainer = CleanSecondaryContainer,
    onSecondaryContainer = CleanOnSecondaryContainer,
    tertiary = CleanTertiary,
    tertiaryContainer = CleanTertiaryContainer,
    onTertiaryContainer = CleanOnTertiaryContainer,
    background = CleanBackground,
    onBackground = CleanTextPrimary,
    surface = CleanSurface,
    onSurface = CleanTextPrimary,
    surfaceVariant = CleanSurfaceVariant,
    onSurfaceVariant = CleanTextSecondary,
    outline = CleanBorder,
    outlineVariant = CleanBorderSubtle
)

private val CleanDarkColorScheme = darkColorScheme(
    primary = Color(0xFF66B2FF),
    onPrimary = Color(0xFF002A5C),
    primaryContainer = Color(0xFF0D3E7A),
    onPrimaryContainer = Color(0xFFD6EAFF),
    secondary = Color(0xFF56D2F0),
    secondaryContainer = Color(0xFF094B63),
    onSecondaryContainer = Color(0xFFD5F4FC),
    tertiary = Color(0xFF5EEAD4),
    tertiaryContainer = Color(0xFF114D46),
    onTertiaryContainer = Color(0xFFCCFBF1),
    background = Color(0xFF081426),
    onBackground = Color(0xFFE8F1FC),
    surface = Color(0xFF0E2038),
    onSurface = Color(0xFFE8F1FC),
    surfaceVariant = Color(0xFF162E4D),
    onSurfaceVariant = Color(0xFFA2BDD9),
    outline = Color(0xFF335B88),
    outlineVariant = Color(0xFF1F3B5E)
)

val MetallicGlassShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

object MetallicGlassBrushes {
    val ambientBackdrop: Brush = Brush.verticalGradient(
        colors = listOf(
            GlassAmbientTop,
            GlassAmbientMid,
            GlassAmbientBottom
        )
    )

    val heroMetallicGlassBlue: Brush = Brush.linearGradient(
        colors = listOf(
            MetallicBlueDeep,
            MetallicBlueMid,
            MetallicCyanSheen
        ),
        start = Offset(0f, 0f),
        end = Offset(900f, 550f)
    )

    val frostedSurface: Brush = Brush.linearGradient(
        colors = listOf(
            GlassSpecularHighlight,
            GlassSurfaceFrosted,
            CleanSurfaceVariant
        ),
        start = Offset(0f, 0f),
        end = Offset(700f, 700f)
    )

    val chromeBorder: Brush = Brush.linearGradient(
        colors = listOf(
            Color(0xFFFFFFFF),
            GlassChromeEdge,
            CleanBorderSubtle
        ),
        start = Offset(0f, 0f),
        end = Offset(600f, 400f)
    )
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) CleanDarkColorScheme else CleanLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = MetallicGlassShapes,
        content = content
    )
}
