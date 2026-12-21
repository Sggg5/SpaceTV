package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.state.CinemaBackdropMode
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun CinemaStageScreen() {
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        SpatialAppStore.isCinemaStageOpen = true
        onDispose {
            SpatialAppStore.isCinemaStageOpen = false
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            modifier = Modifier
                .padding(bottom = 36.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xBB10141E))
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = SpatialAppStore.cinemaBackdropMode.title,
                color = Color.White,
            )
            Button(
                onClick = {
                    val next = if (SpatialAppStore.cinemaBackdropMode == CinemaBackdropMode.DARK_THEATER) {
                        CinemaBackdropMode.MIXED_DIM
                    } else {
                        CinemaBackdropMode.DARK_THEATER
                    }
                    SpatialAppStore.cinemaBackdropMode = next
                    val style = if (next == CinemaBackdropMode.DARK_THEATER) StageStyle.Full else StageStyle.Mixed
                    scope.launch(Dispatchers.Main.immediate) {
                        navigator.closeStage()
                        navigator.openStage(SpatialAppStore.CINEMA_STAGE_ID, style = style)
                    }
                },
                size = ButtonDefaults.Small,
            ) {
                Text(
                    if (SpatialAppStore.cinemaBackdropMode == CinemaBackdropMode.DARK_THEATER) {
                        "切到 VST 透视混合"
                    } else {
                        "切到全黑暗场"
                    },
                )
            }
            Button(
                onClick = {
                    scope.launch(Dispatchers.Main.immediate) {
                        navigator.closeStage()
                        SpatialAppStore.isCinemaStageOpen = false
                    }
                },
                size = ButtonDefaults.Small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0x66FF4D4D),
                    contentColor = Color.White,
                ),
            ) {
                Text("退出影院模式")
            }
        }
    }
}
