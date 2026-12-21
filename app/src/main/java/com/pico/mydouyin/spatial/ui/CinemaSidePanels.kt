package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.state.PrimaryTab
import com.pico.mydouyin.spatial.state.SpatialAppStore as Store
import com.pico.spatial.ui.design.Text
import dev.margbug.mydouyin.tv.core.MediaCard

internal class CinemaPanels {
    var conversion by mutableStateOf(false)
    var presented:StereoRoute?=null
    var home by mutableStateOf(false)
    var details by mutableStateOf(false)
    var plugins by mutableStateOf(false)
    var page by mutableStateOf<String?>(null)

    @Composable fun Buttons() {
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            SourceChoice("聚合主页",home) { home=!home }
            SourceChoice("评论 / 选集",details) { details=!details }
            SourceChoice(if(home || details) "隐藏两侧" else "显示两侧") {
                val show=!home && !details
                home=show
                details=show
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
                items(listOf("评论","选集","列表")) { name ->
                    SourceChoice(name,active==name) { page=name }
                }
            }
            SourceChoice("隐藏") { details=false }
        }
        when(active) {
            "评论" -> CommentsDrawerTab()
            "选集" -> EpisodesDetailDrawerTab()
            else -> LazyColumn(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(queue.isEmpty()) item { Text("暂无播放列表",color=GlassInk) }
                itemsIndexed(queue) { index,card ->
                    Text("${index+1}  ${card.title}",color=GlassInk,maxLines=2,
                        modifier=Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(if(card==Store.currentCard) GlassActive else GlassButton)
                            .clickable { Store.playCard(card,queue) }.padding(14.dp))
                }
            }
        }
    }
}








