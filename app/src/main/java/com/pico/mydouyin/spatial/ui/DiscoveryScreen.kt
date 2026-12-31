package com.pico.mydouyin.spatial.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.mydouyin.spatial.R
import com.pico.mydouyin.spatial.state.CoreState
import com.pico.mydouyin.spatial.state.MineSection
import com.pico.mydouyin.spatial.state.PrimaryTab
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
import com.pico.spatial.ui.design.SearchField
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.platform.ViewPoint
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import dev.margbug.mydouyin.tv.core.ChannelKind
import dev.margbug.mydouyin.tv.core.MediaCard
import dev.margbug.mydouyin.tv.core.Mode

@Composable
fun DiscoveryScreen(modifier: Modifier = Modifier) {
    val navigator = LocalSpatialNavigator.current
    val selectedTab = SpatialAppStore.selectedTab
    val ctx = LocalContext.current.applicationContext
    val libraryPrefs = remember { ctx.getSharedPreferences("film-flags", android.content.Context.MODE_PRIVATE) }
    var libraryTab by remember {
        val saved = libraryPrefs.getString("tab", "SMB") ?: "SMB"
        mutableStateOf(if (saved in LIBRARY_TABS) saved else "SMB")
    }
    val browserBarState = remember { BrowserBarState() }
    var sourcePage by remember { mutableStateOf("TVBox") }
    var showSettings by remember { mutableStateOf(false) }
    var readingCard by remember { mutableStateOf<MediaCard?>(null) }
    val pushedHpp = com.pico.mydouyin.spatial.util.LanQuickPush.pendingHppUrl
    LaunchedEffect(pushedHpp) {
        if (!pushedHpp.isNullOrBlank()) {
            showSettings = false
            sourcePage = "HGhub"
        }
    }
    var smbRefresh by remember { mutableStateOf(0) }
    var hppRefresh by remember { mutableStateOf(0) }

    val openCardInPlayer: (MediaCard, List<MediaCard>) -> Unit = { card, queue ->
        HoverPreviewManager.stop()
        val srcId = card.source.id.lowercase()
        if (srcId == "fanqie" || srcId == "weread") {
            showSettings = false
            readingCard = card
        } else {
            readingCard = null
            SpatialAppStore.playCard(card, queue)
            navigator.openWindowContainer(
                SpatialAppStore.PLAYER_WINDOW_ID,
                SpatialAppStore.PLAYER_WINDOW_TAG,
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(GlassTint)
            .padding(horizontal = 28.dp, vertical = 22.dp),
    ) {
        // High-contrast floating Spatial TabBar dock matching PICO system TV.
        Augment(
            anchor = NormalizedPoint3D.TopFront,
            alignment = AugmentContentAlignment.BottomCenter,
            offset = DpOffset3D(0.dp, (-22).dp, 0.dp),
            followViewpoints = setOf(ViewPoint.Front, ViewPoint.Left),
            cornerRadius = 38.dp,
        ) {
            GlassTheme {
                val dark = SpatialAppStore.nightMode
                val barShape = RoundedCornerShape(38.dp)
                val barHover = remember { MutableInteractionSource() }
                val expanded by barHover.collectIsHoveredAsState()
                val labelProgress by animateFloatAsState(
                    targetValue = if (expanded) 1f else 0f,
                    animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
                    label = "tabBarLabel",
                )
                Row(
                    modifier = Modifier
                        .height(76.dp)
                        .clip(barShape)
                        .background(TabBarPillBg)
                        .then(
                            if (dark) Modifier.border(1.dp, Color(0x2EFFFFFF), barShape)
                            else Modifier.border(1.dp, Color(0x16000000), barShape)
                        )
                        .hoverable(barHover)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PrimaryTab.entries.forEach { tab ->
                        val active = selectedTab == tab
                        val itemTint = if (active) TabBarActiveInk else GlassInk
                        Box(
                            modifier = Modifier
                                .widthIn(min = 66.dp)
                                .height(60.dp)
                                .clip(RoundedCornerShape(30.dp))
                                .background(if (active) TabBarActiveBg else Color.Transparent)
                                .spatialHoverEffect()
                                .clickable {
                                    showSettings = false
                                    readingCard = null
                                    SpatialAppStore.selectPrimaryTab(tab)
                                }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(tabIconRes(tab)),
                                tint = itemTint,
                                contentDescription = tab.title,
                                modifier = Modifier
                                    .size(24.dp)
                                    .graphicsLayer {
                                        translationY = -8.dp.toPx() * labelProgress
                                    },
                            )
                            Text(
                                text = tab.title,
                                style = PicoTheme.typography.labelSmall,
                                color = itemTint,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 5.dp)
                                    .graphicsLayer {
                                        alpha = labelProgress
                                        translationY = (1f - labelProgress) * 4.dp.toPx()
                                    },
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            DiscoveryHeader(
                selectedTab = selectedTab,
                sourcePage = sourcePage,
                onSelectSourcePage = {
                    showSettings = false
                    sourcePage = it
                },
                libraryTab = libraryTab,
                onSelectLibraryTab = {
                    showSettings = false
                    libraryTab = it
                    libraryPrefs.edit().putString("tab", it).apply()
                },
                browserBarState = browserBarState,
                onOpenPlayer = {
                    navigator.openWindowContainer(
                        SpatialAppStore.PLAYER_WINDOW_ID,
                        SpatialAppStore.PLAYER_WINDOW_TAG,
                    )
                },
                onRefresh = {
                    showSettings = false
                    when {
                        selectedTab == PrimaryTab.SMB -> smbRefresh++
                        selectedTab == PrimaryTab.TVBOX && sourcePage == "HGhub" -> hppRefresh++
                        else -> SpatialAppStore.refreshCurrentTab()
                    }
                },
                settingsOpen = showSettings,
                onToggleSettings = { showSettings = true },
            )

            // Core status / error banner
            when (val cs = SpatialAppStore.coreState) {
                is CoreState.Booting -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0x333B82F6))
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp))
                        Text(
                            text = "正在启动 Go 原生核心服务 (libmydouyin_core.so)...",
                            style = PicoTheme.typography.bodyMedium,
                            color = GlassInk,
                        )
                    }
                }
                is CoreState.Error -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0x44EF4444))
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = cs.message,
                            style = PicoTheme.typography.bodyMedium,
                            color = Color(0xFF9C1724),
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = { SpatialAppStore.bootCore() }, size = ButtonDefaults.Small) {
                            Text("重试启动", color = GlassInk)
                        }
                    }
                }
                is CoreState.Ready -> Unit
            }

            HorizontalDivider()

            // Main Body
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val activeBook = readingCard
                if (activeBook != null) {
                    ReaderWorkbench(card = activeBook, onClose = { readingCard = null })
                } else if (showSettings) {
                    SettingsWorkbench(onClose = { showSettings = false })
                } else when (selectedTab) {
                    PrimaryTab.BROWSER -> BrowserWorkbench(smbRefresh, openCardInPlayer, headerState = browserBarState)
                    PrimaryTab.SMB -> LibraryWorkbench(
                        refresh = smbRefresh,
                        onPlay = openCardInPlayer,
                        externalTab = libraryTab,
                        onSelectExternalTab = {
                            libraryTab = it
                            libraryPrefs.edit().putString("tab", it).apply()
                        },
                    )
                    PrimaryTab.TVBOX -> Box(Modifier.fillMaxSize()) {
                        if (sourcePage == "HGhub") HppWorkbench(hppRefresh, openCardInPlayer)
                        else ModeFeedWorkbench(onPlay = openCardInPlayer)
                    }
                    PrimaryTab.SEARCH -> SearchWorkbench(onPlay = openCardInPlayer)
                    PrimaryTab.MINE -> MineWorkbench(onPlay = openCardInPlayer)
                    else -> ModeFeedWorkbench(onPlay = openCardInPlayer)
                }
            }
        }

        // Floating toast message
        val toast = SpatialAppStore.toastMessage
        if (!toast.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(GlassButton)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(text = toast, style = PicoTheme.typography.bodyMedium, color = GlassInk)
            }
        }
    }
}

@Composable
private fun EditorialTabItem(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .spatialHoverEffect()
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            fontSize = if (active) 16.sp else 15.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) GlassInk else GlassSecondary.copy(alpha = 0.80f),
            maxLines = 1,
            softWrap = false,
        )
        Box(
            modifier = Modifier
                .width(20.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (active) GlassInk else Color.Transparent),
        )
    }
}

@Composable
private fun DiscoveryHeader(
    selectedTab: PrimaryTab,
    sourcePage: String,
    onSelectSourcePage: (String) -> Unit,
    libraryTab: String,
    onSelectLibraryTab: (String) -> Unit,
    browserBarState: BrowserBarState,
    onOpenPlayer: () -> Unit,
    onRefresh: () -> Unit,
    settingsOpen: Boolean,
    onToggleSettings: () -> Unit,
) {
    val channels = SpatialAppStore.channels
    val selectedChannel = SpatialAppStore.selectedChannel

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: category/channel options, library tabs, or browser address bar inline in the top bar.
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (selectedTab) {
                PrimaryTab.BROWSER -> {
                    SourceIconChoice(R.drawable.ic_ctrl_back, "后退") { browserBarState.onBack() }
                    SourceIconChoice(R.drawable.ic_ctrl_forward, "前进") { browserBarState.onForward() }
                    SourceIconChoice(
                        if (browserBarState.loading) R.drawable.ic_ctrl_exit else R.drawable.ic_refresh,
                        if (browserBarState.loading) "停止" else "刷新",
                    ) { browserBarState.onReloadOrStop() }
                    com.pico.spatial.ui.design.TextField(
                        value = browserBarState.addressInput,
                        onValueChange = { browserBarState.addressInput = it },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("输入网页地址，例如 https://...", color = GlassSecondary) },
                    )
                    SourceChoice("进入", true) { browserBarState.onNavigate(browserBarState.addressInput) }
                }
                PrimaryTab.SMB -> {
                    LazyRow(
                        modifier = Modifier.weight(1f, fill = false),
                        horizontalArrangement = Arrangement.spacedBy(22.dp),
                        contentPadding = PaddingValues(end = 12.dp),
                    ) {
                        items(LIBRARY_TABS) { name ->
                            EditorialTabItem(name, libraryTab == name) { onSelectLibraryTab(name) }
                        }
                    }
                }
                else -> {
                    if (selectedTab == PrimaryTab.TVBOX) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(22.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            EditorialTabItem("TVBox", sourcePage == "TVBox") { onSelectSourcePage("TVBox") }
                            EditorialTabItem("HGhub", sourcePage == "HGhub") { onSelectSourcePage("HGhub") }
                        }
                    }
                    val showChannels = selectedTab.mode != null &&
                        !(selectedTab == PrimaryTab.TVBOX && sourcePage == "HGhub") &&
                        channels.isNotEmpty()
                    if (showChannels) {
                        val visibleChannels = if (selectedTab == PrimaryTab.TVBOX) {
                            channels.filterNot { it.title == "网盘" || it.id.contains("drive", ignoreCase = true) || it.id.contains("pan", ignoreCase = true) }
                        } else channels
                        LazyRow(
                            modifier = Modifier.weight(1f, fill = false),
                            horizontalArrangement = Arrangement.spacedBy(22.dp),
                            contentPadding = PaddingValues(start = if (selectedTab == PrimaryTab.TVBOX) 10.dp else 0.dp, end = 12.dp),
                        ) {
                            items(visibleChannels, key = { it.id }) { ch ->
                                EditorialTabItem(ch.title, selectedChannel?.id == ch.id) {
                                    SpatialAppStore.selectChannel(ch)
                                }
                            }
                        }
                    }
                }
            }
            val currentTitle = SpatialAppStore.currentSession?.title
            if (selectedTab != PrimaryTab.BROWSER && !currentTitle.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 220.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x28FFFFFF))
                        .spatialHoverEffect()
                        .clickable { onOpenPlayer() }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = "正在播放：$currentTitle",
                        style = PicoTheme.typography.bodySmall,
                        color = if (SpatialAppStore.nightMode) Color(0xFF9ACDFF) else Color(0xFF00569B),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { SpatialAppStore.toggleNightMode() }, size = IconButtonDefaults.Small) {
                Icon(
                    painter = painterResource(if (SpatialAppStore.nightMode) R.drawable.ic_ctrl_sun else R.drawable.ic_ctrl_moon),
                    contentDescription = if (SpatialAppStore.nightMode) "切到日间模式" else "切到夜间模式",
                    tint = GlassInk,
                )
            }
            IconButton(onClick = onRefresh, size = IconButtonDefaults.Small) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = "刷新",
                    tint = GlassInk,
                )
            }
            IconButton(onClick = onToggleSettings, size = IconButtonDefaults.Small) {
                Icon(
                    painter = painterResource(R.drawable.ic_ctrl_settings),
                    contentDescription = "设置",
                    tint = if (settingsOpen) Color(0xFF4CA3FF) else GlassInk,
                )
            }
        }
    }
}

@Composable
internal fun ModeFeedWorkbench(compact:Boolean=false,
    onPlay: (MediaCard, List<MediaCard>) -> Unit,
) {
    val mode = SpatialAppStore.selectedTab.mode ?: return
    val channels = SpatialAppStore.channels
    val selectedChannel = SpatialAppStore.selectedChannel
    val filters = SpatialAppStore.feedFilters

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Channel tabs (only shown inside compact cinema side-panel; main window renders them in DiscoveryHeader)
        if (compact && channels.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(end = 12.dp),
            ) {
                items(channels, key = { it.id }) { ch ->
                    SourceChoice(ch.title, selectedChannel?.id == ch.id) {
                        SpatialAppStore.selectChannel(ch)
                    }
                }
            }
        }

        // Filter chips (e.g., Hongguo / Bili / TVBox categories)
        if (filters.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(filters, key = { it.key }) { group ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${group.label}:",
                            style = PicoTheme.typography.bodySmall,
                            color = GlassSecondary,
                        )
                        val selectedVal = SpatialAppStore.activeFilters[group.key].orEmpty()
                        group.options.take(6).forEach { opt ->
                            val active = selectedVal == opt.value
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (active) GlassActive else Color(0x1EFFFFFF))
                                    .spatialHoverEffect()
                                    .clickable { SpatialAppStore.setFilterOption(group.key, opt.value) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = opt.label,
                                    style = PicoTheme.typography.labelSmall,
                                    color = GlassInk,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (selectedChannel?.kind == ChannelKind.SOURCES) {
            TvboxSourcesWorkbench()
            return
        }

        if (!SpatialAppStore.feedError.isNullOrBlank()) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = SpatialAppStore.feedError.orEmpty(),
                    style = PicoTheme.typography.bodyLarge,
                    color = Color(0xFF9C1724),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = { SpatialAppStore.refreshCurrentTab() }) {
                    Text("重新加载", color = GlassInk)
                }
            }
            return
        }

        if (SpatialAppStore.feedLoading && SpatialAppStore.feedItems.isEmpty() && SpatialAppStore.feedShelves.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return
        }

        // Combined Shelves + Staggered Waterfall Feed + Live Groups (auto infinite scroll)
        val cols = if (compact) 2 else 4
        val allItems = SpatialAppStore.feedItems
        val shelves = SpatialAppStore.feedShelves
        val liveGroups = if (mode == Mode.LIVE) SpatialAppStore.liveGroups else emptyList()
        val gridState = rememberLazyStaggeredGridState()
        val channelId = SpatialAppStore.selectedChannel?.id.orEmpty()
        LaunchedEffect(gridState, mode, channelId, allItems.size) {
            snapshotFlow {
                val info = gridState.layoutInfo
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                val total = info.totalItemsCount
                total > 0 && lastVisible >= total - cols * 2
            }
                .distinctUntilChanged()
                .filter { it }
                .collect {
                    if (SpatialAppStore.feedHasMore && !SpatialAppStore.feedLoading) {
                        SpatialAppStore.loadMoreFeed()
                    }
                }
        }

        val showHero = !compact && allItems.size >= 5 && shelves.isEmpty()
        val gridItems = if (showHero) allItems.drop(5) else allItems

        LazyVerticalStaggeredGrid(
            state = gridState,
            columns = StaggeredGridCells.Fixed(cols),
            modifier = Modifier.fillMaxSize(),
            verticalItemSpacing = 20.dp,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
        ) {
            if (showHero) {
                item(key = "bento-hero", span = StaggeredGridItemSpan.FullLine) {
                    BentoHeroSection(
                        featured = allItems.take(5),
                        allItems = allItems,
                        onPlay = onPlay,
                    )
                }
                item(key = "bento-heading", span = StaggeredGridItemSpan.FullLine) {
                    Text(
                        text = selectedChannel?.title?.takeIf { it.isNotBlank() } ?: "精选推荐",
                        style = PicoTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = GlassInk,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            if (shelves.isNotEmpty()) {
                shelves.forEach { shelf ->
                    item(key = "shelf-${shelf.id}", span = StaggeredGridItemSpan.FullLine) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = shelf.title,
                                style = PicoTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = GlassInk,
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                items(shelf.items, key = { "${shelf.id}-${it.source.id}-${it.id}" }) { card ->
                                    MediaCardTile(
                                        card = card,
                                        modifier = Modifier.width(if (mode.vertical) 190.dp else 256.dp),
                                        onClick = { onPlay(card, shelf.items) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (gridItems.isNotEmpty()) {
                staggeredItems(gridItems, key = { "${it.source.id}-${it.id}" }) { card ->
                    MediaCardTile(
                        card = card,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onPlay(card, allItems) },
                    )
                }
            }

            if (liveGroups.isNotEmpty() && allItems.isEmpty() && shelves.isEmpty()) {
                liveGroups.forEach { group ->
                    item(key = "live-group-${group.name}", span = StaggeredGridItemSpan.FullLine) {
                        Text(
                            text = group.name,
                            style = PicoTheme.typography.titleMedium,
                            color = GlassInk,
                        )
                    }
                    staggeredItems(group.channels, key = { "${group.name}-${it.id}" }) { ch ->
                        val card = MediaCard(
                            source = Mode.LIVE,
                            id = ch.id,
                            title = ch.name,
                            cover = ch.logo,
                            isLive = true,
                        )
                        MediaCardTile(
                            card = card,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val groupCards = group.channels.map {
                                    MediaCard(source = Mode.LIVE, id = it.id, title = it.name, cover = it.logo, isLive = true)
                                }
                                onPlay(card, groupCards)
                            },
                        )
                    }
                }
            }

            if (SpatialAppStore.feedHasMore && SpatialAppStore.feedLoading) {
                item(key = "load-more-indicator", span = StaggeredGridItemSpan.FullLine) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("正在加载更多…", style = PicoTheme.typography.bodyMedium, color = GlassSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun TvboxSourcesWorkbench() {
    val sources = SpatialAppStore.tvboxSources
    var subName by remember { mutableStateOf("") }
    var subUrl by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0x24FFFFFF))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "添加 TVBox 订阅源",
                style = PicoTheme.typography.titleMedium,
                color = GlassInk,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(0.8f)) {
                    TextField(
                        value = subName,
                        onValueChange = { subName = it },
                        placeholder = { Text("名称（可选）", color = GlassInk) },
                        singleLine = true,
                    )
                }
                Box(modifier = Modifier.weight(1.8f)) {
                    TextField(
                        value = subUrl,
                        onValueChange = { subUrl = it },
                        placeholder = { Text("输入 TVBox 订阅 JSON 地址", color = GlassInk) },
                        singleLine = true,
                    )
                }
                Button(
                    onClick = {
                        SpatialAppStore.addTvboxSubscription(subName, subUrl)
                        subName = ""
                        subUrl = ""
                    },
                    size = ButtonDefaults.Small,
                ) {
                    Text("添加", color = GlassInk)
                }
            }
        }

        val subs = sources?.subscriptions.orEmpty()
        Text(
            text = "已配置订阅源 (${subs.size})",
            style = PicoTheme.typography.titleMedium,
            color = GlassInk,
        )
        if (subs.isEmpty()) {
            Text(
                text = "暂无 TVBox 订阅源，可在此添加或通过「我的 → 扫码与伴侣」同步桌面端订阅。",
                style = PicoTheme.typography.bodyMedium,
                color = GlassSecondary,
            )
        } else {
            subs.forEach { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (entry.active) Color(0x337C5CFF) else Color(0x20FFFFFF))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = entry.name.ifBlank { entry.id } + if (entry.active) " (当前启用)" else "",
                            style = PicoTheme.typography.titleSmall,
                            color = GlassInk,
                        )
                        Text(
                            text = entry.url,
                            style = PicoTheme.typography.bodySmall,
                            color = GlassSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!entry.active) {
                            Button(
                                onClick = { SpatialAppStore.activateTvboxSubscription(entry.id) },
                                size = ButtonDefaults.Small,
                            ) {
                                Text("启用", color = GlassInk)
                            }
                        }
                        Button(
                            onClick = { SpatialAppStore.deleteTvboxSource(entry.id, entry.kind.ifBlank { "sub" }) },
                            size = ButtonDefaults.Small,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0x44FF4D4D),
                                contentColor = GlassInk,
                            ),
                        ) {
                            Text("删除", color = GlassInk)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchWorkbench(
    onPlay: (MediaCard, List<MediaCard>) -> Unit,
) {
    val modeOptions = remember { listOf<Mode?>(null) + Mode.spatialCoreModes }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                SearchField(
                    value = SpatialAppStore.searchQuery,
                    onValueChange = {
                        SpatialAppStore.searchQuery = it
                        SpatialAppStore.loadSearchSuggestions()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            "搜索抖音、红果短剧、B站、直播、TVBox、HGhub…",
                            color = GlassSecondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onSearch = { SpatialAppStore.performSearch(SpatialAppStore.searchQuery) },
                )
            }
            Button(
                onClick = { SpatialAppStore.performSearch(SpatialAppStore.searchQuery) },
                size = ButtonDefaults.Regular,
            ) {
                Text("搜索", color = GlassInk)
            }
        }

        // Mode filter pills
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            modeOptions.forEach { m ->
                val active = SpatialAppStore.searchModeFilter == m
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) GlassActive else Color(0x22FFFFFF))
                        .spatialHoverEffect()
                        .clickable {
                            SpatialAppStore.searchModeFilter = m
                            if (SpatialAppStore.searchQuery.isNotBlank()) {
                                SpatialAppStore.performSearch(SpatialAppStore.searchQuery)
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = m?.fallbackLabel ?: "全部平台",
                        style = PicoTheme.typography.labelMedium,
                        color = GlassInk,
                    )
                }
            }
        }

        // Hot / Recent chips
        val chips = (SpatialAppStore.searchRecent + SpatialAppStore.searchHot + SpatialAppStore.searchSuggestions)
            .distinct()
            .take(10)
        if (chips.isNotEmpty() && SpatialAppStore.searchSections.isEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(chips) { kw ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x24FFFFFF))
                            .spatialHoverEffect()
                            .clickable { SpatialAppStore.performSearch(kw) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(text = kw, style = PicoTheme.typography.bodySmall, color = GlassSecondary)
                    }
                }
            }
        }

        if (SpatialAppStore.searchLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (!SpatialAppStore.searchError.isNullOrBlank()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = SpatialAppStore.searchError.orEmpty(),
                    style = PicoTheme.typography.bodyMedium,
                    color = Color(0xFF9C1724),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                contentPadding = PaddingValues(bottom = 20.dp),
            ) {
                items(SpatialAppStore.searchSections, key = { "${it.sectionKey}:${it.label}" }) { section ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "${section.label} (${section.items.size})",
                            style = PicoTheme.typography.titleMedium,
                            color = GlassInk,
                        )
                        if (section.error.isNotBlank()) {
                            Text(
                                text = section.error,
                                style = PicoTheme.typography.bodySmall,
                                color = Color(0xFF9C1724),
                            )
                        } else if (section.items.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                items(section.items, key = { "${section.sectionKey}-${it.id}" }) { card ->
                                    MediaCardTile(
                                        card = card,
                                        modifier = Modifier.width(if (card.isVertical || section.source.vertical) 190.dp else 250.dp),
                                        onClick = { onPlay(card, section.items) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MineWorkbench(compact:Boolean=false,
    onPlay: (MediaCard, List<MediaCard>) -> Unit,
) {
    val section = SpatialAppStore.selectedMineSection

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SegmentControl {
                MineSection.entries.forEach { s ->
                    SegmentItem(
                        title = { Text(s.title, color = GlassInk) },
                        selected = section == s,
                        onClick = {
                            SpatialAppStore.selectedMineSection = s
                            if (s == MineSection.HISTORY) SpatialAppStore.refreshHistory()
                        },
                    )
                }
            }
            if (section == MineSection.HISTORY) {
                Button(
                    onClick = { SpatialAppStore.refreshHistory() },
                    size = ButtonDefaults.Small,
                ) {
                    Text("刷新历史", color = GlassInk)
                }
            }
        }

        when (section) {
            MineSection.HISTORY -> {
                val items = SpatialAppStore.historyItems
                if (SpatialAppStore.historyLoading && items.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (items.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "暂无观看历史",
                            style = PicoTheme.typography.bodyLarge,
                            color = GlassSecondary,
                        )
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(if (compact) 2 else 5),
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        items(items, key = { "${it.source.id}-${it.id}" }) { card ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                MediaCardTile(
                                    card = card,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = { onPlay(card, items) },
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = card.source.fallbackLabel,
                                        style = PicoTheme.typography.bodyTiny,
                                        color = GlassSecondary,
                                    )
                                    Text(
                                        text = "删除",
                                        style = PicoTheme.typography.labelSmall,
                                        color = Color(0xFF9C1724),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable { SpatialAppStore.deleteHistoryItem(card) }
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            MineSection.AUTH_COMPANION -> {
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

private val DurationBadgeRegex = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")
private val CardCornerShape = RoundedCornerShape(16.dp)
private val HeroCornerShape = RoundedCornerShape(20.dp)
private val BadgeCornerShape = RoundedCornerShape(8.dp)
private val CardScrimBrush = Brush.verticalGradient(listOf(Color.Transparent, Color(0x88000000)))
private val HeroScrimBrush = Brush.verticalGradient(listOf(Color.Transparent, Color(0x38000000), Color(0xC8000000)))
private val CardPlaceholderBg = Color(0x16000000)
private val LiveBadgeBg = Color(0xCC0D9488)
private val DefaultBadgeBg = Color(0x8A0F172A)
private val HoverRingColor = Color(0xEBFFFFFF)

@Composable
private fun BentoHeroSection(
    featured: List<MediaCard>,
    allItems: List<MediaCard>,
    onPlay: (MediaCard, List<MediaCard>) -> Unit,
) {
    if (featured.size < 5) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(312.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BentoHeroTile(
            card = featured[0],
            isLarge = true,
            modifier = Modifier.weight(1.18f).fillMaxHeight(),
            onClick = { onPlay(featured[0], allItems) },
        )
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BentoHeroTile(
                    card = featured[1],
                    isLarge = false,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { onPlay(featured[1], allItems) },
                )
                BentoHeroTile(
                    card = featured[2],
                    isLarge = false,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { onPlay(featured[2], allItems) },
                )
            }
            Row(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BentoHeroTile(
                    card = featured[3],
                    isLarge = false,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { onPlay(featured[3], allItems) },
                )
                BentoHeroTile(
                    card = featured[4],
                    isLarge = false,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = { onPlay(featured[4], allItems) },
                )
            }
        }
    }
}

@Composable
private fun BentoHeroTile(
    card: MediaCard,
    isLarge: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = if (isLarge) HeroCornerShape else CardCornerShape
    val hoverSource = remember { MutableInteractionSource() }
    val isHovered by hoverSource.collectIsHoveredAsState()
    val hoverScale by animateFloatAsState(
        targetValue = if (isHovered) 1.018f else 1f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "heroScale",
    )
    val ctx = LocalContext.current.applicationContext
    val cardKey = remember(card.source.id, card.id) { HoverPreviewManager.keyOf(card) }

    LaunchedEffect(isHovered, cardKey) {
        if (isHovered && HoverPreviewManager.canPreview(card)) {
            HoverPreviewManager.start(ctx, card)
        } else {
            HoverPreviewManager.stopIfKey(cardKey)
        }
    }
    androidx.compose.runtime.DisposableEffect(cardKey) {
        onDispose { HoverPreviewManager.stopIfKey(cardKey) }
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = hoverScale
                scaleY = hoverScale
            }
            .clip(shape)
            .background(CardPlaceholderBg)
            .then(if (isHovered) Modifier.border(2.5.dp, HoverRingColor, shape) else Modifier)
            .hoverable(hoverSource)
            .spatialHoverEffect()
            .clickable(onClick = onClick),
    ) {
        CoreAsyncImage(
            url = card.cover,
            source = card.source,
            contentDescription = card.title,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        if (HoverPreviewManager.activeKey == cardKey) {
            HoverPreviewSurface(card, Modifier.fillMaxSize())
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isLarge) 170.dp else 96.dp)
                .align(Alignment.BottomCenter)
                .background(if (isLarge) HeroScrimBrush else CardScrimBrush),
        )
        if (isLarge) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = card.title.ifBlank { "精选内容" },
                    style = PicoTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = buildList {
                    if (card.author.isNotBlank()) add(card.author)
                    if (card.subtitle.isNotBlank()) add(card.subtitle)
                }.joinToString(" · ")
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        style = PicoTheme.typography.bodySmall,
                        color = Color(0xD8FFFFFF),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xD9FFFFFF))
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = "▶ 播放",
                        style = PicoTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF14171F),
                    )
                }
            }
        } else {
            Text(
                text = card.title.ifBlank { "精选内容" },
                style = PicoTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
        if (card.isLive) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .clip(BadgeCornerShape)
                    .background(LiveBadgeBg)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(text = "LIVE", style = PicoTheme.typography.bodyTiny, color = Color.White)
            }
        }
    }
}

@Composable
fun MediaCardTile(
    card: MediaCard,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    // Uniform editorial proportions matching PICO system TV rows.
    val ratio = if (card.aspect.ratio < 1f) 0.78f else 1.70f
    val hoverSource = remember { MutableInteractionSource() }
    val isHovered by hoverSource.collectIsHoveredAsState()
    val hoverScale by animateFloatAsState(
        targetValue = if (isHovered) 1.022f else 1f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "cardHoverScale",
    )
    val ctx = LocalContext.current.applicationContext
    val cardKey = remember(card.source.id, card.id) { HoverPreviewManager.keyOf(card) }

    LaunchedEffect(isHovered, cardKey) {
        if (isHovered && HoverPreviewManager.canPreview(card)) {
            HoverPreviewManager.start(ctx, card)
        } else {
            HoverPreviewManager.stopIfKey(cardKey)
        }
    }
    androidx.compose.runtime.DisposableEffect(cardKey) {
        onDispose { HoverPreviewManager.stopIfKey(cardKey) }
    }

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = hoverScale
                scaleY = hoverScale
            }
            .hoverable(hoverSource)
            .spatialHoverEffect()
            .clickable(onClick = onClick)
            .padding(bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(ratio)
                .clip(CardCornerShape)
                .background(CardPlaceholderBg)
                .then(if (isHovered) Modifier.border(2.5.dp, HoverRingColor, CardCornerShape) else Modifier),
        ) {
            CoreAsyncImage(
                url = card.cover,
                source = card.source,
                contentDescription = card.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            if (HoverPreviewManager.activeKey == cardKey) {
                HoverPreviewSurface(card, Modifier.fillMaxSize())
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .align(Alignment.BottomCenter)
                    .background(CardScrimBrush),
            )

            val topBadge = when {
                card.isLive -> "LIVE"
                card.totalEpisodes > 0 -> "共${card.totalEpisodes}集"
                else -> ""
            }
            if (topBadge.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(BadgeCornerShape)
                        .background(if (card.isLive) LiveBadgeBg else DefaultBadgeBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(text = topBadge, style = PicoTheme.typography.bodyTiny, color = Color.White)
                }
            }

            val cleanedBadge = card.badge.trim().takeUnless {
                card.durationSec > 0 && DurationBadgeRegex.matches(it)
            }.orEmpty()
            val leftBottomText = when {
                card.score.isNotBlank() -> "★ ${card.score}"
                cleanedBadge.isNotBlank() -> cleanedBadge
                else -> ""
            }
            if (leftBottomText.isNotBlank()) {
                Text(
                    text = leftBottomText,
                    style = PicoTheme.typography.bodyTiny,
                    color = Color(0xF0FFFFFF),
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }

            if (card.durationSec > 0 && !card.isLive) {
                Text(
                    text = formatSeconds(card.durationSec),
                    style = PicoTheme.typography.bodyTiny,
                    color = Color(0xF0FFFFFF),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }
        }

        Column(
            modifier = Modifier.padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = card.title.ifBlank { "未命名内容" },
                style = PicoTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = GlassInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            val meta = buildList {
                if (card.author.isNotBlank()) add(card.author)
                if (card.subtitle.isNotBlank()) add(card.subtitle)
            }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = PicoTheme.typography.bodyTiny,
                    color = GlassSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun tabIconRes(tab: PrimaryTab): Int = when (tab) {
    PrimaryTab.DOUYIN -> R.drawable.ic_tab_douyin
    PrimaryTab.HONGGUO -> R.drawable.ic_tab_drama
    PrimaryTab.BILI -> R.drawable.ic_tab_bili
    PrimaryTab.BROWSER -> R.drawable.ic_tab_browser
    PrimaryTab.SMB -> R.drawable.ic_tab_smb
    PrimaryTab.TVBOX -> R.drawable.ic_tab_tvbox
    PrimaryTab.SEARCH -> R.drawable.ic_tab_search
    PrimaryTab.MINE -> R.drawable.ic_tab_mine
}

private fun formatSeconds(sec: Int): String {
    val m = sec / 60
    val s = sec % 60
    return String.format("%02d:%02d", m, s)
}




