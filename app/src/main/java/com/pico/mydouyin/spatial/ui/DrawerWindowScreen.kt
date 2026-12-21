package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.R
import com.pico.mydouyin.spatial.state.DrawerTab
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.mydouyin.spatial.util.CoreAsyncImage
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import dev.margbug.mydouyin.tv.core.Comment

@Composable
fun DrawerWindowScreen(modifier: Modifier = Modifier) {
    val navigator = LocalSpatialNavigator.current


    DisposableEffect(Unit) {
        SpatialAppStore.isDrawerWindowOpen = true
        onDispose {
            SpatialAppStore.isDrawerWindowOpen = false
        }
    }

    DrawerContent(
        modifier = modifier,
        attached = false,
        close = { navigator.closeWindowContainer() },
        switchMode = {
            SpatialAppStore.drawerAttached = true
            navigator.closeWindowContainer()
        },
    )
}

@Composable
internal fun DrawerContent(
    modifier: Modifier,
    attached: Boolean,
    close: () -> Unit,
    switchMode: () -> Unit,
) {
    val selectedTab = SpatialAppStore.selectedDrawerTab
    val switch = rememberUpdatedState(switchMode)
    Column(
        modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)).background(GlassTint)
            .padding(if (attached) 12.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (attached || SpatialAppStore.isPlayerWindowOpen) {
                Box(Modifier.weight(1f).pointerInput(attached) {
                    val threshold = 40.dp.toPx()
                    var distance = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { distance = 0f },
                        onDragEnd = { if (distance >= threshold) switch.value() },
                    ) { change, dx ->
                        change.consume()
                        distance += if (attached) dx else -dx
                    }
                }.clickable(onClick = switchMode).padding(vertical = 10.dp)) {
                    Text(if (attached) "独立摆放  →" else "←  跟随播放窗", color = GlassInk)
                }
            } else Spacer(Modifier.weight(1f))
            IconButton(onClick = close, size = IconButtonDefaults.Small) {
                Icon(painter = painterResource(R.drawable.ic_close), contentDescription = "关闭副窗")
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DrawerTab.entries.forEach { tab ->
                Box(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                    .background(if (selectedTab == tab) GlassActive else GlassButton)
                    .clickable { SpatialAppStore.selectedDrawerTab = tab }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center) {
                    Text(when (tab) {
                        DrawerTab.COMMENTS -> "评论"
                        DrawerTab.EPISODES -> "选集"
                        DrawerTab.AUTH -> "扫码"
                    }, color = GlassInk)
                }
            }
        }

        HorizontalDivider()

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (selectedTab) {
                DrawerTab.COMMENTS -> CommentsDrawerTab()
                DrawerTab.EPISODES -> EpisodesDetailDrawerTab()
                DrawerTab.AUTH -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        AuthCompanionSection()
                    }
                }
            }
        }
    }
}

@Composable
internal fun CommentsDrawerTab() {
    val session = SpatialAppStore.currentSession
    val comments = SpatialAppStore.comments

    if (session == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "开始播放视频后可在此查看评论",
                style = PicoTheme.typography.bodyMedium,
                color = GlassSecondary,
            )
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "评论区 (${SpatialAppStore.currentActions.commentCount})",
                style = PicoTheme.typography.titleMedium,
                color = GlassInk,
            )
            Button(
                onClick = { SpatialAppStore.loadComments(reset = true) },
                size = ButtonDefaults.Small,
            ) {
                Text("刷新", color = GlassInk)
            }
        }

        if (SpatialAppStore.commentsLoading && comments.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (!SpatialAppStore.commentsError.isNullOrBlank() && comments.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = SpatialAppStore.commentsError.orEmpty(),
                    style = PicoTheme.typography.bodySmall,
                    color = Color(0xFF9C1724),
                )
            }
        } else if (comments.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "暂无评论",
                    style = PicoTheme.typography.bodyMedium,
                    color = GlassSecondary,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(comments, key = { it.id }) { comment ->
                    CommentCard(comment)
                }
                if (SpatialAppStore.commentsHasMore) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Button(
                                onClick = { SpatialAppStore.loadComments(reset = false) },
                                size = ButtonDefaults.Small,
                            ) {
                                Text(if (SpatialAppStore.commentsLoading) "加载中..." else "加载更多评论", color = GlassInk)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentCard(comment: Comment) {
    val source = SpatialAppStore.currentSession?.source ?: dev.margbug.mydouyin.tv.core.Mode.DOUYIN
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x22FFFFFF))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoreAsyncImage(
                url = comment.avatar,
                source = source,
                contentDescription = comment.author,
                modifier = Modifier.size(28.dp).clip(CircleShape),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = comment.author.ifBlank { "匿名用户" },
                    style = PicoTheme.typography.labelMedium,
                    color = GlassSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "赞 ${comment.likeCount}",
                style = PicoTheme.typography.bodyTiny,
                color = GlassSecondary,
            )
        }

        Text(
            text = comment.text,
            style = PicoTheme.typography.bodySmall,
            color = GlassInk,
        )

        if (comment.timeText.isNotBlank()) {
            Text(
                text = comment.timeText,
                style = PicoTheme.typography.bodyTiny,
                color = GlassSecondary,
            )
        }

        if (comment.replies.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x18FFFFFF))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                comment.replies.take(3).forEach { reply ->
                    val prefix = if (reply.replyTo.isNotBlank()) "${reply.author} 回复 ${reply.replyTo}" else reply.author
                    Text(
                        text = "$prefix：${reply.text}",
                        style = PicoTheme.typography.bodyTiny,
                        color = GlassSecondary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun EpisodesDetailDrawerTab() {
    val session = SpatialAppStore.currentSession
    val detail = SpatialAppStore.currentDetail

    if (session == null && detail == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "选择剧集或视频播放后展示详情与选集",
                style = PicoTheme.typography.bodyMedium,
                color = GlassSecondary,
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = session?.title ?: detail?.card?.title.orEmpty(),
                    style = PicoTheme.typography.titleLarge,
                    color = GlassInk,
                )
                val meta = buildList {
                    session?.author?.takeIf { it.isNotBlank() }?.let { add("作者：$it") }
                    detail?.year?.takeIf { it.isNotBlank() }?.let { add(it) }
                    detail?.area?.takeIf { it.isNotBlank() }?.let { add(it) }
                }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = PicoTheme.typography.bodySmall,
                        color = GlassSecondary,
                    )
                }
                val desc = detail?.description.orEmpty().ifBlank { session?.description.orEmpty() }
                if (desc.isNotBlank()) {
                    Text(
                        text = desc,
                        style = PicoTheme.typography.bodySmall,
                        color = GlassSecondary,
                    )
                }
            }
        }

        // Qualities
        val qualities = session?.qualities.orEmpty()
        if (qualities.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "清晰度切换",
                        style = PicoTheme.typography.titleSmall,
                        color = GlassInk,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(qualities, key = { it.id }) { q ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (q.active) GlassActive else Color(0x2AFFFFFF))
                                    .spatialHoverEffect()
                                    .clickable { SpatialAppStore.switchQuality(q.id) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = q.label.ifBlank { q.id },
                                    style = PicoTheme.typography.labelSmall,
                                    color = GlassInk,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Routes
        val routes = session?.routes.orEmpty()
        if (routes.size > 1) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "播放线路",
                        style = PicoTheme.typography.titleSmall,
                        color = GlassInk,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(routes, key = { it.id }) { route ->
                            val firstEp = route.episodes.firstOrNull()
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (route.active) GlassActive else Color(0x2AFFFFFF))
                                    .spatialHoverEffect()
                                    .clickable {
                                        if (firstEp != null) {
                                            SpatialAppStore.playEpisode(firstEp, routeId = route.id)
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = route.name.ifBlank { route.id },
                                    style = PicoTheme.typography.labelSmall,
                                    color = GlassInk,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Episodes
        val episodes = session?.episodes.orEmpty().ifEmpty {
            detail?.routes?.firstOrNull()?.episodes.orEmpty()
        }
        if (episodes.isNotEmpty()) {
            item {
                Text(
                    text = "选集 (${episodes.size})",
                    style = PicoTheme.typography.titleSmall,
                    color = GlassInk,
                )
            }
            val rows = episodes.chunked(3)
            items(rows) { rowEps ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowEps.forEach { ep ->
                        val active = session?.currentEpisodeIndex == ep.index
                        val bg = when {
                            active -> GlassActive
                            ep.watched -> Color(0x336BD4A2)
                            else -> Color(0x26FFFFFF)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(bg)
                                .spatialHoverEffect()
                                .clickable { SpatialAppStore.playEpisode(ep) }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = ep.title.ifBlank { "第 ${ep.index + 1} 集" },
                                style = PicoTheme.typography.labelSmall,
                                color = GlassInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    repeat(3 - rowEps.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // Related works
        val related = detail?.related.orEmpty()
        if (related.isNotEmpty()) {
            item {
                Text(
                    text = "相关推荐",
                    style = PicoTheme.typography.titleSmall,
                    color = GlassInk,
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(related, key = { "${it.source.id}-${it.id}" }) { card ->
                        Column(
                            modifier = Modifier
                                .width(150.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x20FFFFFF))
                                .spatialHoverEffect()
                                .clickable { SpatialAppStore.playCard(card, related) }
                                .padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CoreAsyncImage(
                                url = card.cover,
                                source = card.source,
                                contentDescription = card.title,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(card.aspect.ratio.coerceIn(0.55f, 1.8f))
                                    .clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop,
                            )
                            Text(
                                text = card.title,
                                style = PicoTheme.typography.bodyTiny,
                                color = GlassInk,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}


