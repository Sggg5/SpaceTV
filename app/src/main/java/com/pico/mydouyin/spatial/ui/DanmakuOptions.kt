package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.player.DanmakuSettings
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.spatial.ui.design.Slider
import com.pico.spatial.ui.design.SliderDefaults
import com.pico.spatial.ui.design.Text
import kotlin.math.roundToInt

@Composable
internal fun DanmakuOptions(close: () -> Unit) {
    val engine = SpatialAppStore.playbackEngine
    val s = engine.danmakuSettings
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("弹幕设置", Modifier.weight(1f), color = GlassInk)
            SourceChoice("恢复默认") { engine.applyDanmakuSettings(DanmakuSettings()) }
            SourceChoice("完成", true, close)
        }
        OptionLine("速度", "${s.speed / 100f}×", s.speed, 50..200, 5) {
            engine.applyDanmakuSettings(s.copy(speed = it))
        }
        OptionLine("字号", "${s.fontPercent}%", s.fontPercent, 60..180, 5) {
            engine.applyDanmakuSettings(s.copy(fontPercent = it))
        }
        OptionLine("透明度", "${s.transparency}%", s.transparency, 0..90, 5) {
            engine.applyDanmakuSettings(s.copy(transparency = it))
        }
        val area = when (s.eighths) {
            8 -> "全屏"
            4 -> "上半屏"
            2 -> "上方 1/4"
            6 -> "上方 3/4"
            else -> "上方 ${s.eighths}/8"
        }
        OptionLine("显示区域", area, s.eighths, 1..8, 1) {
            engine.applyDanmakuSettings(s.copy(eighths = it))
        }
    }
}

@Composable
private fun OptionLine(label: String, display: String, value: Int, range: IntRange, step: Int, change: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.width(112.dp), color = GlassInk)
        Box(Modifier.weight(1f)) {
            Slider(value = value.toFloat(), valueRange = range.first.toFloat()..range.last.toFloat(),
                onValueChange = {
                    val next = ((it / step).roundToInt() * step).coerceIn(range)
                    if (next != value) change(next)
                }, onValueChangeFinished = {}, sliderSpec = SliderDefaults.Regular)
        }
        Text(display, Modifier.width(130.dp), color = GlassInk)
    }
}
