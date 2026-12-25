package com.pico.mydouyin.spatial.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.margbug.mydouyin.tv.core.CoreClient
import dev.margbug.mydouyin.tv.core.CoreJson
import dev.margbug.mydouyin.tv.core.DanmakuInfo
import dev.margbug.mydouyin.tv.core.DanmakuItem
import dev.margbug.mydouyin.tv.core.DanmakuMode
import dev.margbug.mydouyin.tv.core.DanmakuPage
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

data class ActiveDanmaku(
    val id: String,
    val text: String,
    val colorArgb: Int,
    val lane: Int,
    val progress: Float,
    val startSec: Double,
)

class DanmakuEngine(
    private val scope: CoroutineScope,
    private val clientProvider: () -> CoreClient?,
) {
    var visibleItems by mutableStateOf<List<ActiveDanmaku>>(emptyList())
        private set
    /** Full sorted danmaku list (VOD or recent live) for the side-panel follower list. */
    var allItems by mutableStateOf<List<DanmakuItem>>(emptyList())
        private set
    val isLiveMode: Boolean get() = currentInfo.mode == DanmakuMode.LIVE

    private var currentInfo: DanmakuInfo = DanmakuInfo()
    private val vodItems = mutableListOf<DanmakuItem>()
    private val fetchedSegments = ConcurrentHashMap.newKeySet<Int>()

    private var ws: WebSocket? = null
    var maxLanes = 16
    private var lanes = DanmakuLanes()
    private var seconds = DanmakuLanes.duration
    internal fun configure(rows: Int, duration: Double) {
        maxLanes = rows
        if (duration != seconds) {
            seconds = duration
            lanes = DanmakuLanes(seconds)
        }
    }
    private val liveBuffer = mutableListOf<DanmakuItem>()
    private var generation = 0

    fun clockMs(positionMs: Long) = if (currentInfo.mode == DanmakuMode.LIVE)
        android.os.SystemClock.elapsedRealtime() else positionMs
    fun bind(info: DanmakuInfo) {
        clear()
        currentInfo = info
        if (!info.supported) return
        if (info.mode == DanmakuMode.LIVE && info.wsEndpoint.isNotBlank()) {
            connectLiveSocket(info.wsEndpoint)
        } else if (info.mode == DanmakuMode.VOD && info.endpoint.isNotBlank()) {
            fetchSegment(0)
        }
    }

    fun clear() {
        generation++
        lanes.reset()
        ws?.cancel()
        ws = null
        currentInfo = DanmakuInfo()
        vodItems.clear()
        fetchedSegments.clear()
        liveBuffer.clear()
        visibleItems = emptyList()
        allItems = emptyList()
    }

    fun updatePlaybackPosition(positionMs: Long, enabled: Boolean) {
        if (!enabled || !currentInfo.supported) {
            lanes.reset()
            if (visibleItems.isNotEmpty()) visibleItems = emptyList()
            return
        }

        if (currentInfo.mode == DanmakuMode.LIVE) {
            val now = clockMs(positionMs) / 1000.0
            liveBuffer.removeAll { now - it.timeSec >= seconds }
            visibleItems = lanes.update(liveBuffer, now, maxLanes)
            return
        }

        if (currentInfo.mode == DanmakuMode.VOD && currentInfo.endpoint.isNotBlank()) {
            val posSec = positionMs / 1000.0
            val seg = (posSec / 360.0).toInt().coerceAtLeast(0)
            fetchSegment(seg)
            if (posSec - seg * 360.0 > 330.0) {
                fetchSegment(seg + 1)
            }
            visibleItems = lanes.update(vodItems, posSec, maxLanes)
        }
    }

    private fun fetchSegment(segment: Int) {
        if (!fetchedSegments.add(segment)) return
        val endpoint = currentInfo.endpoint
        val client = clientProvider() ?: return
        val token = generation
        scope.launch(Dispatchers.IO) {
            runCatching {
                val items = client.danmaku(endpoint, segment)
                if (items.isNotEmpty()) {
                    scope.launch(Dispatchers.Main.immediate) {
                        if (token != generation) return@launch
                        vodItems.addAll(items)
                        vodItems.sortBy { it.timeSec }
                        allItems = vodItems.toList()
                    }
                }
            }
        }
    }

    private fun connectLiveSocket(wsEndpoint: String) {
        val client = clientProvider() ?: return
        val token = generation
        ws = client.danmakuSocket(
            wsEndpoint,
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val page = runCatching { CoreJson.decodeFromString(DanmakuPage.serializer(), text) }
                        .getOrNull()
                    val items = page?.items ?: runCatching {
                        listOf(CoreJson.decodeFromString(DanmakuItem.serializer(), text))
                    }.getOrDefault(emptyList())
                    if (items.isEmpty()) return
                    scope.launch(Dispatchers.Main.immediate) {
                        if (token != generation) return@launch
                        val now = android.os.SystemClock.elapsedRealtime() / 1000.0
                        liveBuffer.addAll(items.take(100).map { it.copy(timeSec = now) })
                        if (liveBuffer.size > 300) liveBuffer.subList(0, liveBuffer.size - 300).clear()
                        allItems = liveBuffer.toList()
                    }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {}
            },
        )
    }

    companion object {
        fun computeVodActiveItems(
            items: List<DanmakuItem>,
            positionSec: Double,
            scrollWindowSec: Double = DanmakuLanes.duration,
            maxLanes: Int = 16,
            maxVisible: Int = 24,
        ): List<ActiveDanmaku> {
            return DanmakuLanes(scrollWindowSec).update(items.sortedBy { it.timeSec }, positionSec, minOf(maxVisible, maxLanes))
        }
        fun parseColor(raw: String): Int {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return 0xFFFFFFFF.toInt()
            val cleaned = trimmed.removePrefix("#").removePrefix("0x").removePrefix("0X")
            val parsed = if (trimmed.startsWith("#") || trimmed.startsWith("0x", ignoreCase = true) || cleaned.any { it in 'a'..'f' || it in 'A'..'F' }) {
                cleaned.toLongOrNull(16)
            } else {
                trimmed.toLongOrNull()
            } ?: return 0xFFFFFFFF.toInt()
            return (0xFF000000L or (parsed and 0xFFFFFFL)).toInt()
        }
    }
}


