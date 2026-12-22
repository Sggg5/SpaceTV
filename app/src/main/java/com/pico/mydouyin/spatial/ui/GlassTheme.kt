package com.pico.mydouyin.spatial.ui

import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.foundation.content.AttachmentPanelStyle
import com.pico.spatial.ui.platform.Material
import androidx.compose.ui.graphics.Color
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.defaultColorScheme

// The system window material provides blur. This tint keeps text readable in dark scenes.
private val LightTint = Color(0xC9F4F7FB)
private val LightInk = Color.Black
private val LightSecondary = Color(0xFF404853)
private val LightActive = Color(0xFFB6DBFF)
private val LightButton = Color(0x99FFFFFF)

private val glassColors = defaultColorScheme(
    labelPrimary = LightInk,
    labelSecondary = LightSecondary,
    labelTertiary = Color(0xFF535E6B),
    labelQuaternary = Color(0xFF647080),
    fillPrimary = LightButton,
    fillSecondary = Color(0x660F2030).copy(alpha = 0.09f),
    fillTertiary = Color(0x100E2032),
    interaction = Color(0xFF0065B8),
    dividerLine = Color(0x25112030),
)

@Composable
internal fun GlassTheme(content: @Composable () -> Unit) {
    val dark = com.pico.mydouyin.spatial.state.SpatialAppStore.nightMode
    CompositionLocalProvider(cinema provides dark) {
        PicoTheme(colorScheme = if (dark) darkColors else glassColors) { content() }
    }
}

private val cinema = staticCompositionLocalOf { false }
private val darkInk = Color(0xFFE3E9F1)
private val darkSecondary = Color(0xFFB9C5D2)
private val darkButton = Color(0x29FFFFFF)
private val darkColors = defaultColorScheme(
    labelPrimary = darkInk, labelSecondary = darkSecondary,
    labelTertiary = darkSecondary, labelQuaternary = Color(0xFF9DAAB9),
    fillPrimary = darkButton, fillSecondary = Color(0x16FFFFFF),
    fillTertiary = Color(0x0FFFFFFF), interaction = Color(0xFF9ACDFF),
    dividerLine = Color(0x26FFFFFF),
)
internal val GlassTint: Color @Composable get() = if(cinema.current) Color(0xAE11151D) else LightTint
internal val GlassInk: Color @Composable get() = if(cinema.current) darkInk else LightInk
internal val GlassSecondary: Color @Composable get() = if(cinema.current) darkSecondary else LightSecondary
internal val GlassActive: Color @Composable get() = if(cinema.current) Color(0xD3406387) else LightActive
internal val GlassButton: Color @Composable get() = if(cinema.current) darkButton else LightButton

@Composable
internal fun CinemaGlassTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(cinema provides true) {
        PicoTheme(colorScheme = darkColors) { content() }
    }
}

internal val cinemaPanelStyle = AttachmentPanelStyle(
    backgroundMaterial = Material.Regular, cornerRadius = 26.dp
)

// Native panels mask corners. Keep the tint continuous to the attachment edges.
@Composable
internal fun Modifier.cinemaSurface(): Modifier {
    if (!cinema.current) return background(GlassTint.copy(alpha=1f))
    return background(Brush.verticalGradient(listOf(Color(0xA31C212B), GlassTint, Color(0xB410131A))))
        .border(1.dp, Brush.verticalGradient(listOf(Color(0x48FFFFFF), Color(0x16FFFFFF))), RoundedCornerShape(26.dp))
}

@Composable
internal fun Modifier.cinemaKey(active:Boolean): Modifier {
    if (!cinema.current) return this
    val shape = RoundedCornerShape(50)
    val rim = if (active) Color(0x779BCEFF) else Color(0x38FFFFFF)
    return shadow(2.dp, shape, clip=false)
        .border(1.dp, Brush.verticalGradient(listOf(rim, Color(0x10FFFFFF))), shape)
}
