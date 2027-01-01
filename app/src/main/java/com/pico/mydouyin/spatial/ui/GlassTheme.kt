package com.pico.mydouyin.spatial.ui

import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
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
private val LightTint = Color(0xD4E3E6EB)
private val LightInk = Color(0xFF14171F)
private val LightSecondary = Color(0xFF5D6472)
private val LightActive = Color(0x2814171F)
private val LightButton = Color(0x8AFFFFFF)

private val glassColors = defaultColorScheme(
    labelPrimary = LightInk,
    labelSecondary = LightSecondary,
    labelTertiary = Color(0xFF535E6B),
    labelQuaternary = Color(0xFF647080),
    fillPrimary = LightButton,
    fillSecondary = Color(0x660F2030).copy(alpha = 0.09f),
    fillTertiary = Color(0x100E2032),
    interaction = Color(0xFF1D2129),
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
private val darkInk = Color(0xFFF3F6FA)
private val darkSecondary = Color(0xFF9BA5B5)
private val darkButton = Color(0x24FFFFFF)
private val darkColors = defaultColorScheme(
    labelPrimary = darkInk, labelSecondary = darkSecondary,
    labelTertiary = darkSecondary, labelQuaternary = Color(0xFF8C97A8),
    fillPrimary = darkButton, fillSecondary = Color(0x16FFFFFF),
    fillTertiary = Color(0x0FFFFFFF), interaction = Color(0xFFF3F6FA),
    dividerLine = Color(0x26FFFFFF),
)
internal val GlassTint: Color @Composable get() = if(cinema.current) Color(0xD8151922) else LightTint
internal val GlassInk: Color @Composable get() = if(cinema.current) darkInk else LightInk
internal val GlassSecondary: Color @Composable get() = if(cinema.current) darkSecondary else LightSecondary
internal val GlassActive: Color @Composable get() = if(cinema.current) Color(0x3EFFFFFF) else LightActive
internal val GlassButton: Color @Composable get() = if(cinema.current) darkButton else LightButton
internal val TabBarPillBg: Color @Composable get() = if(cinema.current) Color(0xDC1C2029) else Color(0xE0EBEEF3)
internal val TabBarActiveBg: Color @Composable get() = if(cinema.current) Color(0xFFF3F6FA) else Color(0xFF1D2129)
internal val TabBarActiveInk: Color @Composable get() = if(cinema.current) Color(0xFF14171F) else Color.White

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

/** Unified PICO OS 6 eye-gaze / ray hover highlight ring for clickable list items and chips. */
@Composable
internal fun Modifier.gazeHoverHighlight(shape: Shape = RoundedCornerShape(14.dp)): Modifier {
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    return clip(shape)
        .hoverable(hoverSource)
        .then(
            if (hovered) Modifier
                .background(Color.White.copy(alpha = 0.14f), shape)
                .border(1.8.dp, Color.White.copy(alpha = 0.75f), shape)
            else Modifier
        )
}
