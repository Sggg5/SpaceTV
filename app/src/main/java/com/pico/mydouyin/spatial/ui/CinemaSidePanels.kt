package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.state.PrimaryTab
import com.pico.mydouyin.spatial.state.SpatialAppStore as Store
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import dev.margbug.mydouyin.tv.core.MediaCard

internal class CinemaPanels {
    var conversion by mutableStateOf(false)
    var presented:StereoRoute?=null
    var home by mutableStateOf(false)
    var details by mutableStateOf(false)
    var plugins by mutableStateOf(false)
    var page by mutableStateOf<String?>(null)

    @Composable fun Buttons() {
        Row(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically) {
            SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_home,"主页",home) { home=!home }
            SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_comments,"评论/选集",details) { details=!details }
            if(home || details) {
                SourceChoice("聚焦") { home=false; details=false }
            }
        }
    }

    @Composable fun Panel(left:Boolean) {
        Column(Modifier.fillMaxSize().cinemaSurface().padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            if(left) Home() else Details()
        }
    }

    @Composable private fun Home() {
        val tab=Store.selectedTab
        var refresh by remember { mutableIntStateOf(0) }
        val play:(MediaCard,List<MediaCard>)->Unit=Store::playCard
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("聚合主页",color=GlassInk,modifier=Modifier.weight(1f))
            SourceChoice("刷新") {
                if(tab==PrimaryTab.SMB || (tab==PrimaryTab.TVBOX && plugins)) refresh++
                else Store.refreshCurrentTab()
            }
            SourceChoice("隐藏") { home=false }
        }
        LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            items(PrimaryTab.entries.toList()) { t ->
                SourceChoice(t.title,tab==t) { Store.selectPrimaryTab(t) }
            }
        }
        when(tab) {
            PrimaryTab.SMB -> LibraryWorkbench(refresh,play)
            PrimaryTab.TVBOX -> {
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    SourceChoice("TVBox",!plugins) { plugins=false }
                    SourceChoice("HGhub",plugins) { plugins=true }
                }
                if(plugins) HppWorkbench(refresh,play) else ModeFeedWorkbench(true,play)
            }
            PrimaryTab.SEARCH -> SearchWorkbench(play)
            PrimaryTab.MINE -> MineWorkbench(true,play)
            else -> ModeFeedWorkbench(true,play)
        }
    }

    @Composable private fun Details() {
        val session=Store.currentSession
        val queue=Store.playQueue
        val active=page ?: when {
            !session?.episodes.isNullOrEmpty() || !Store.currentDetail?.routes.isNullOrEmpty() -> "选集"
            session?.source?.id in setOf("smb","library","quark") && queue.isNotEmpty() -> "列表"
            else -> "评论"
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                items(listOf("评论","弹幕","选集","列表")) { name ->
                    SourceChoice(name,active==name) { page=name }
                }
            }
            SourceChoice("隐藏") { details=false }
        }
        when(active) {
            "评论" -> CommentsDrawerTab()
            "弹幕" -> DanmakuListTab()
            "选集" -> EpisodesDetailDrawerTab()
            else -> LazyColumn(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(queue.isEmpty()) item { Text("暂无播放列表",color=GlassInk) }
                itemsIndexed(queue) { index,card ->
                    val isCurrent = card == Store.currentCard
                    val itemHover = remember(card.id, index) { MutableInteractionSource() }
                    val itemHovered by itemHover.collectIsHoveredAsState()
                    val itemShape = RoundedCornerShape(14.dp)
                    Row(
                        modifier=Modifier
                            .fillMaxWidth()
                            .clip(itemShape)
                            .background(if(isCurrent) GlassActive else if(itemHovered) Color.White.copy(alpha=0.14f) else GlassButton)
                            .then(
                                if(isCurrent || itemHovered) Modifier.border(
                                    width=if(itemHovered) 1.5.dp else 1.dp,
                                    color=if(itemHovered) Color.White.copy(alpha=0.55f) else Color.White.copy(alpha=0.28f),
                                    shape=itemShape,
                                ) else Modifier
                            )
                            .hoverable(itemHover)
                            .clickable { Store.playCard(card,queue) }
                            .padding(horizontal=14.dp,vertical=12.dp),
                        verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(10.dp),
                    ) {
                        if(isCurrent) {
                            Box(Modifier.width(4.dp).height(20.dp).clip(RoundedCornerShape(999.dp)).background(Color.White))
                        }
                        Text(
                            text="${index+1}  ${card.title}",
                            color=if(isCurrent) Color.White else GlassInk,
                            maxLines=2,
                            modifier=Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }

    /** Danmaku list that auto-follows playback progress and pauses follow on manual scroll. */
    @Composable private fun DanmakuListTab() {
        val danmaku = Store.danmakuEngine
        val engine = Store.playbackEngine
        val items = danmaku.allItems
        val isLive = danmaku.isLiveMode
        val listState = rememberLazyListState()
        var follow by remember { mutableStateOf(true) }
        var showSettings by remember { mutableStateOf(false) }
        val posSec = engine.positionMs / 1000.0

        // Pause auto-follow when the user scrolls manually.
        LaunchedEffect(listState.isScrollInProgress) {
            if (listState.isScrollInProgress) follow = false
        }

        val currentIdx = remember(items, posSec, isLive) {
            if (items.isEmpty()) -1
            else if (isLive) items.lastIndex
            else items.indexOfLast { it.timeSec <= posSec }.coerceAtLeast(0)
        }

        LaunchedEffect(currentIdx, follow, items.size) {
            if (follow && currentIdx >= 0 && currentIdx < items.size && !listState.isScrollInProgress) {
                val target = (currentIdx - 2).coerceAtLeast(0)
                runCatching { listState.animateScrollToItem(target) }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("弹幕 (${items.size})", color = GlassInk, modifier = Modifier.weight(1f))
            SourceChoice(if (engine.danmakuEnabled) "开" else "关", engine.danmakuEnabled) {
                engine.toggleDanmaku()
            }
            SourceChoice("设置", showSettings) { showSettings = !showSettings }
            if (!follow && !showSettings) {
                SourceChoice("跟随") { follow = true }
            }
        }
        if (showSettings) {
            DanmakuOptions { showSettings = false }
        } else if (items.isEmpty()) {
            Text("当前视频暂无弹幕", color = GlassSecondary)
        } else {
            LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(items) { idx, item ->
                    val isCurrent = !isLive && idx == currentIdx
                    val ts = item.timeSec.toLong().coerceAtLeast(0L)
                    val label = if (isLive) item.text else "%02d:%02d  %s".format(ts / 60, ts % 60, item.text)
                    Text(
                        label,
                        color = if (isCurrent) androidx.compose.ui.graphics.Color.White else GlassInk,
                        maxLines = 2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isCurrent) GlassActive else GlassButton)
                            .gazeHoverHighlight(RoundedCornerShape(12.dp))
                            .clickable(enabled = !isLive) {
                                engine.seekTo(ts * 1000L)
                                follow = true
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}








