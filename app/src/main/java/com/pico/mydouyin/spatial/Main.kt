package com.pico.mydouyin.spatial

import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.mydouyin.spatial.ui.CinemaStageScreen
import com.pico.mydouyin.spatial.ui.DiscoveryScreen
import com.pico.mydouyin.spatial.ui.GlassTheme
import com.pico.mydouyin.spatial.ui.DrawerWindowScreen
import com.pico.mydouyin.spatial.ui.PlayerWindowScreen
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.Brightness
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.Placement
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.foundation.dsl.WorldScale
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.resize.ContainerResizeRestriction
import com.pico.spatial.ui.platform.resize.ContainerResizeType

fun mainApp(scope: SpatialAppScope) = with(scope) {
    DefaultWindowContainer {
        GlassTheme {
            DiscoveryScreen(
                modifier = Modifier.windowConstraints(minWidth = 1120.dp, minHeight = 700.dp),
            )
        }
    }

    WindowContainer(
        id = SpatialAppStore.PLAYER_WINDOW_ID,
        form = Form.Planar,
        defaultSize = WindowContainerSize(width = 1600.dp, height = 1076.dp),
        resizeType = ContainerResizeType.ContentSize,
        defaultResizeRestriction = ContainerResizeRestriction.UniformResizable,
        worldScale = WorldScale.Fixed,
        enableMaterialBackground = false,
        placement = { Placement.none() },
    ) {
        val constraintsScope = this
        GlassTheme {
            PlayerWindowScreen(constraintsScope = constraintsScope)
        }
    }

    com.pico.mydouyin.spatial.ui.MiniPlayerManager.SLOTS.forEach { slotId ->
        WindowContainer(
            id = slotId,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 960.dp, height = 696.dp),
            resizeType = ContainerResizeType.ContentSize,
            defaultResizeRestriction = ContainerResizeRestriction.UniformResizable,
            worldScale = WorldScale.Fixed,
            enableMaterialBackground = false,
            placement = { Placement.none() },
        ) {
            GlassTheme {
                com.pico.mydouyin.spatial.ui.MiniPlayerWindowScreen(slotId = slotId)
            }
        }
    }

    WindowContainer(
        id = SpatialAppStore.DRAWER_WINDOW_ID,
        form = Form.Planar,
        defaultSize = WindowContainerSize(width = 520.dp, height = 860.dp),
        resizeType = ContainerResizeType.ContentSize,
        defaultResizeRestriction = ContainerResizeRestriction.NonUniformResizable,
        worldScale = WorldScale.Dynamic,
        enableMaterialBackground = true,
        placement = {
            val player = containers.firstOrNull { it.id == SpatialAppStore.PLAYER_WINDOW_ID }
                ?: containers.firstOrNull { it.state.isFocused }
            if (player != null) Placement.right(player, 32.dp) else Placement.none()
        },
    ) {
        GlassTheme {
            DrawerWindowScreen(
                modifier = Modifier.windowConstraints(width = 520.dp, height = 860.dp),
            )
        }
    }

    Stage(
        id = com.pico.mydouyin.spatial.ui.ProjectionStage.id,
        brightness = Brightness.Dark,
        upperLimbRenderMode = UpperLimbRenderMode.Visible,
    ) {
        GlassTheme { com.pico.mydouyin.spatial.ui.ProjectionScreen() }
    }

    Stage(
        id = SpatialAppStore.CINEMA_STAGE_ID,
        brightness = Brightness.Dark,
        upperLimbRenderMode = UpperLimbRenderMode.Visible,
    ) {
        PicoTheme {
            CinemaStageScreen()
        }
    }
}


