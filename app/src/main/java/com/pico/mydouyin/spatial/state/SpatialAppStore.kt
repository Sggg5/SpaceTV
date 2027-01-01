package com.pico.mydouyin.spatial.state

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pico.mydouyin.spatial.ui.cloudVideo

import com.pico.mydouyin.spatial.player.episodeOrder

import com.pico.mydouyin.spatial.player.smbVideo
import com.pico.mydouyin.spatial.player.identity
import com.pico.mydouyin.spatial.player.nextSmbIndex
import com.pico.mydouyin.spatial.player.DanmakuEngine
import com.pico.mydouyin.spatial.player.SpatialPlaybackEngine
import com.pico.mydouyin.spatial.util.CoreImageLoader
import dev.margbug.mydouyin.tv.core.AddSourceRequest
import dev.margbug.mydouyin.tv.core.AuthModeStatus
import dev.margbug.mydouyin.tv.core.ChannelKind
import dev.margbug.mydouyin.tv.core.ChannelTab
import dev.margbug.mydouyin.tv.core.Comment
import dev.margbug.mydouyin.tv.core.CompanionPeer
import dev.margbug.mydouyin.tv.core.CompanionStatus
import dev.margbug.mydouyin.tv.core.CoreClient
import dev.margbug.mydouyin.tv.core.CoreEndpoint
import dev.margbug.mydouyin.tv.core.CoreEvent
import dev.margbug.mydouyin.tv.core.CoreException
import dev.margbug.mydouyin.tv.core.CoreRuntime
import dev.margbug.mydouyin.tv.core.CoreStart
import dev.margbug.mydouyin.tv.core.Detail
import dev.margbug.mydouyin.tv.core.Episode
import dev.margbug.mydouyin.tv.core.FeedPage
import dev.margbug.mydouyin.tv.core.FilterGroup
import dev.margbug.mydouyin.tv.core.InteractAction
import dev.margbug.mydouyin.tv.core.InteractRequest
import dev.margbug.mydouyin.tv.core.LiveGroup
import dev.margbug.mydouyin.tv.core.MediaCard
import dev.margbug.mydouyin.tv.core.Mode
import dev.margbug.mydouyin.tv.core.ModeInfo
import dev.margbug.mydouyin.tv.core.PairRequest
import dev.margbug.mydouyin.tv.core.PlayActions
import dev.margbug.mydouyin.tv.core.PlayRequest
import dev.margbug.mydouyin.tv.core.PlaySession
import dev.margbug.mydouyin.tv.core.QrPoll
import dev.margbug.mydouyin.tv.core.QrStart
import dev.margbug.mydouyin.tv.core.SearchSection
import dev.margbug.mydouyin.tv.core.Shelf
import dev.margbug.mydouyin.tv.core.TvboxSources
import dev.margbug.mydouyin.tv.core.episodeIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class PrimaryTab(val id: String, val title: String, val mode: Mode?) {
    DOUYIN("douyin", "抖音", Mode.DOUYIN),
    HONGGUO("hongguo", "红果", Mode.HONGGUO),
    BILI("bili", "B站", Mode.BILI),
    BROWSER("browser", "浏览器", null),
    SMB("smb", "资源库", null),
    TVBOX("tvbox", "TVBox / HGhub", Mode.TVBOX),
    SEARCH("search", "搜索", null),
    MINE("mine", "我的", null),
}

enum class MineSection(val title: String) {
    HISTORY("观看历史"),
    AUTH_COMPANION("扫码与伴侣"),
}

enum class DrawerTab(val title: String) {
    COMMENTS("评论"),
    EPISODES("选集/详情"),
    AUTH("扫码/伴侣"),
}

sealed interface CoreState {
    data object Booting : CoreState
    data class Ready(val endpoint: CoreEndpoint) : CoreState
    data class Error(val message: String) : CoreState
}

/**
 * Shared application store spanning DefaultWindowContainer, player-window, and drawer-window.
 */
object SpatialAppStore {
    const val DISCOVERY_WINDOW_ID = "discovery-window"
    const val PLAYER_WINDOW_ID = "player-window"
    const val PLAYER_WINDOW_TAG = "main-player"
    const val DRAWER_WINDOW_ID = "drawer-window"
    const val DRAWER_WINDOW_TAG = "main-drawer"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var coreState by mutableStateOf<CoreState>(CoreState.Booting)
        private set
    var client by mutableStateOf<CoreClient?>(null)
        private set
    var endpoint by mutableStateOf<CoreEndpoint?>(null)
        private set

    val danmakuEngine = DanmakuEngine(scope) { client }
    lateinit var playbackEngine: SpatialPlaybackEngine
        private set

    // Navigation
    var selectedTab by mutableStateOf(PrimaryTab.DOUYIN)
    var selectedMineSection by mutableStateOf(MineSection.HISTORY)
    var selectedDrawerTab by mutableStateOf(DrawerTab.COMMENTS)

    // Discovery / Feed state
    var modesInfo by mutableStateOf<List<ModeInfo>>(emptyList())
        private set
    var channels by mutableStateOf<List<ChannelTab>>(emptyList())
        private set
    var selectedChannel by mutableStateOf<ChannelTab?>(null)
        private set
    var activeFilters by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var feedFilters by mutableStateOf<List<FilterGroup>>(emptyList())
        private set
    var feedShelves by mutableStateOf<List<Shelf>>(emptyList())
        private set
    var feedItems by mutableStateOf<List<MediaCard>>(emptyList())
        private set
    var feedCursor by mutableStateOf("")
        private set
    var feedHasMore by mutableStateOf(false)
        private set
    var feedLoading by mutableStateOf(false)
        private set
    var feedError by mutableStateOf<String?>(null)
        private set

    // TVBox sources & Live groups
    var tvboxSources by mutableStateOf<TvboxSources?>(null)
        private set
    var liveGroups by mutableStateOf<List<LiveGroup>>(emptyList())
        private set

    // Search
    var searchQuery by mutableStateOf("")
    var searchModeFilter by mutableStateOf<Mode?>(null)
    var searchSuggestions by mutableStateOf<List<String>>(emptyList())
        private set
    var searchHot by mutableStateOf<List<String>>(emptyList())
        private set
    var searchRecent by mutableStateOf<List<String>>(emptyList())
        private set
    var searchSections by mutableStateOf<List<SearchSection>>(emptyList())
        private set
    var searchLoading by mutableStateOf(false)
        private set
    var searchError by mutableStateOf<String?>(null)
        private set

    // History
    var historyItems by mutableStateOf<List<MediaCard>>(emptyList())
        private set
    var historyLoading by mutableStateOf(false)
        private set

    // Playback + Detail + Queue
    var playQueue by mutableStateOf<List<MediaCard>>(emptyList())
        private set
    var queueIndex by mutableIntStateOf(-1)
        private set
    var currentCard by mutableStateOf<MediaCard?>(null)
        private set
    var currentSession by mutableStateOf<PlaySession?>(null)
        private set
    var currentDetail by mutableStateOf<Detail?>(null)
        private set
    var currentActions by mutableStateOf(PlayActions())
        private set
    var playLoading by mutableStateOf(false)
        private set
    var playError by mutableStateOf<String?>(null)
        private set

    // Comments
    var comments by mutableStateOf<List<Comment>>(emptyList())
        private set
    var commentsCursor by mutableStateOf("")
        private set
    var commentsHasMore by mutableStateOf(false)
        private set
    var commentsLoading by mutableStateOf(false)
        private set
    var commentsError by mutableStateOf<String?>(null)
        private set

    // Auth & Companion
    var authStatuses by mutableStateOf<Map<String, AuthModeStatus>>(emptyMap())
        private set
    var authSelectedMode by mutableStateOf(Mode.DOUYIN)
    var qrStart by mutableStateOf<QrStart?>(null)
        private set
    var qrPoll by mutableStateOf<QrPoll?>(null)
        private set
    var authMessage by mutableStateOf<String?>(null)
        private set

    var companionStatus by mutableStateOf<CompanionStatus?>(null)
        private set
    var discoveredPeers by mutableStateOf<List<CompanionPeer>>(emptyList())
        private set
    var companionLoading by mutableStateOf(false)
        private set
    var companionMessage by mutableStateOf<String?>(null)
        private set

    // Spatial container state
    var isPlayerWindowOpen by mutableStateOf(false)
    var drawerAttached by mutableStateOf(false)
    var isDrawerWindowOpen by mutableStateOf(false)
    var nightMode by mutableStateOf(false)
        private set

    var toastMessage by mutableStateOf<String?>(null)
        private set

    private var appContext: Context? = null
    private var initStarted = false
    private var feedJob: Job? = null
    private var playJob: Job? = null
    private var qrPollJob: Job? = null
    private var eventsJob: Job? = null

    fun init(context: Context) {
        if (initStarted) return
        initStarted = true
        appContext = context.applicationContext
        nightMode = context.getSharedPreferences("projection", Context.MODE_PRIVATE).getBoolean("nightMode", false)
        playbackEngine = SpatialPlaybackEngine(
            context = context.applicationContext,
            scope = scope,
            clientProvider = { client },
            danmakuEngine = danmakuEngine,
            onPlaybackEnded = { handlePlaybackEnded() },
        )
        bootCore()
    }

    fun bootCore() {
        val ctx = appContext ?: return
        coreState = CoreState.Booting
        scope.launch {
            when (val res = CoreRuntime.start(ctx)) {
                is CoreStart.Ready -> {
                    endpoint = res.endpoint
                    val c = CoreClient(res.endpoint)
                    client = c
                    coreState = CoreState.Ready(res.endpoint)
                    subscribeCoreEvents(c)
                    loadInitialData()
                }
                is CoreStart.LibraryMissing -> {
                    coreState = CoreState.Error("未找到原生内核 libmydouyin_core.so: ${res.reason}")
                }
                is CoreStart.Failed -> {
                    coreState = CoreState.Error("Go 内核启动失败: ${res.message}")
                }
            }
        }
    }

    fun trimMemory(level: Int) {
        CoreRuntime.trimMemory(level)
        CoreImageLoader.clear()
    }

    fun toggleNightMode() {
        nightMode = !nightMode
        appContext?.getSharedPreferences("projection", Context.MODE_PRIVATE)
            ?.edit()?.putBoolean("nightMode", nightMode)?.apply()
    }

    fun showToast(msg: String) {
        toastMessage = msg
        scope.launch {
            delay(3200L)
            if (toastMessage == msg) toastMessage = null
        }
    }

    /** Runs a suspend task on the app-wide scope so it survives a composable being disposed. */
    fun launchApp(block: suspend () -> Unit) {
        scope.launch { block() }
    }

    private fun subscribeCoreEvents(c: CoreClient) {
        eventsJob?.cancel()
        eventsJob = scope.launch {
            c.events().collectLatest { ev ->
                when (ev) {
                    is CoreEvent.Toast -> showToast(ev.message)
                    is CoreEvent.AuthUpdated -> {
                        refreshAuthStatus()
                        showToast("${ev.mode.fallbackLabel} 登录状态已更新")
                    }
                    is CoreEvent.CompanionChanged -> refreshCompanionStatus()
                    is CoreEvent.SourceAdded -> {
                        showToast("已添加订阅源: ${ev.name}")
                        if (selectedTab == PrimaryTab.TVBOX) refreshTvboxSources()
                    }
                    is CoreEvent.RemoteSearch -> {
                        searchQuery = ev.query
                        searchModeFilter = Mode.fromId(ev.mode)
                        selectedTab = PrimaryTab.SEARCH
                        performSearch(ev.query)
                    }
                    is CoreEvent.RemoteOpen -> {
                        playCard(
                            MediaCard(source = ev.source, id = ev.id, title = ev.url.ifBlank { ev.id }),
                            emptyList(),
                        )
                    }
                    is CoreEvent.Handoff -> {
                        playCard(ev.card, listOf(ev.card))
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun loadInitialData() {
        val c = client ?: return
        scope.launch {
            runCatching { c.modes() }.onSuccess { modesInfo = it }
            refreshAuthStatus()
            refreshCompanionStatus()
            selectPrimaryTab(selectedTab)
        }
    }

    fun selectPrimaryTab(tab: PrimaryTab) {
        selectedTab = tab
        val mode = tab.mode
        if (mode != null) {
            loadMode(mode)
        } else if (tab == PrimaryTab.SEARCH) {
            loadSearchSuggestions()
        } else if (tab == PrimaryTab.MINE) {
            refreshHistory()
            refreshAuthStatus()
            refreshCompanionStatus()
        }
    }

    fun loadMode(mode: Mode) {
        val c = client ?: return
        feedJob?.cancel()
        feedJob = scope.launch {
            feedLoading = true
            feedError = null
            runCatching { c.channels(mode) }
                .onSuccess { list ->
                    channels = list
                    val first = list.firstOrNull()
                    selectedChannel = first
                    activeFilters = emptyMap()
                    if (first != null) {
                        loadChannelFeed(mode, first, reset = true)
                    } else {
                        feedShelves = emptyList()
                        feedItems = emptyList()
                        feedLoading = false
                    }
                }
                .onFailure { e ->
                    feedLoading = false
                    feedError = formatError(e)
                }
        }
    }

    fun selectChannel(channel: ChannelTab) {
        val mode = selectedTab.mode ?: return
        selectedChannel = channel
        activeFilters = emptyMap()
        loadChannelFeed(mode, channel, reset = true)
    }

    fun setFilterOption(key: String, value: String) {
        val mode = selectedTab.mode ?: return
        val ch = selectedChannel ?: return
        val next = activeFilters.toMutableMap()
        if (value.isEmpty()) next.remove(key) else next[key] = value
        activeFilters = next
        loadChannelFeed(mode, ch, reset = true)
    }

    fun refreshCurrentTab() {
        when (selectedTab) {
            PrimaryTab.SEARCH -> performSearch(searchQuery)
            PrimaryTab.MINE -> {
                refreshHistory()
                refreshAuthStatus()
                refreshCompanionStatus()
            }
            else -> {
                val mode = selectedTab.mode ?: return
                val ch = selectedChannel
                if (ch != null) loadChannelFeed(mode, ch, reset = true) else loadMode(mode)
            }
        }
    }

    fun loadMoreFeed() {
        val mode = selectedTab.mode ?: return
        val ch = selectedChannel ?: return
        if (feedLoading || !feedHasMore || feedCursor.isBlank()) return
        loadChannelFeed(mode, ch, reset = false)
    }

    private fun loadChannelFeed(mode: Mode, channel: ChannelTab, reset: Boolean) {
        val c = client ?: return
        feedJob?.cancel()
        feedJob = scope.launch {
            feedLoading = true
            feedError = null
            if (reset) {
                feedShelves = emptyList()
                feedItems = emptyList()
                feedCursor = ""
                feedHasMore = false
            }

            if (channel.kind == ChannelKind.SOURCES) {
                runCatching { c.tvboxSources() }
                    .onSuccess { tvboxSources = it }
                    .onFailure { feedError = formatError(it) }
                feedLoading = false
                return@launch
            }

            if (mode == Mode.LIVE && channel.kind == ChannelKind.LIVE) {
                runCatching { c.liveGroups() }
                    .onSuccess { liveGroups = it }
            }

            val cursor = if (reset) "" else feedCursor
            runCatching { c.feed(mode, channel.id, cursor, activeFilters) }
                .onSuccess { page: FeedPage ->
                    if (reset) {
                        feedShelves = page.shelves
                        feedItems = page.items
                        feedFilters = page.filters
                    } else {
                        feedItems = feedItems + page.items
                    }
                    feedCursor = page.nextCursor
                    feedHasMore = page.hasMore && page.nextCursor.isNotBlank()
                    feedLoading = false
                }
                .onFailure { e ->
                    feedLoading = false
                    feedError = formatError(e)
                }
        }
    }

    fun addTvboxSubscription(name: String, url: String) {
        val c = client ?: return
        if (url.isBlank()) return
        scope.launch {
            runCatching { c.addSource(AddSourceRequest(kind = "sub", name = name.trim(), url = url.trim())) }
                .onSuccess {
                    showToast("已添加 TVBox 订阅: ${it.name.ifBlank { url }}")
                    refreshTvboxSources()
                }
                .onFailure { showToast("添加订阅失败: ${formatError(it)}") }
        }
    }

    fun activateTvboxSubscription(id: String) {
        val c = client ?: return
        scope.launch {
            runCatching { c.activateSource(id) }
                .onSuccess {
                    showToast("已切换 TVBox 订阅源")
                    refreshTvboxSources()
                }
                .onFailure { showToast("切换失败: ${formatError(it)}") }
        }
    }

    fun deleteTvboxSource(id: String, kind: String) {
        val c = client ?: return
        scope.launch {
            runCatching { c.deleteSource(id, kind) }
                .onSuccess { refreshTvboxSources() }
                .onFailure { showToast("删除失败: ${formatError(it)}") }
        }
    }

    private fun refreshTvboxSources() {
        val c = client ?: return
        scope.launch {
            runCatching { c.tvboxSources() }.onSuccess { tvboxSources = it }
        }
    }

    fun loadSearchSuggestions() {
        val c = client ?: return
        val mode = searchModeFilter ?: Mode.DOUYIN
        scope.launch {
            runCatching { c.suggest(searchQuery, mode) }
                .onSuccess {
                    searchSuggestions = it.suggestions
                    searchHot = it.hot
                    searchRecent = it.recent
                }
        }
    }

    fun performSearch(query: String) {
        val c = client ?: return
        val trimmed = query.trim()
        searchQuery = trimmed
        if (trimmed.isBlank()) return
        scope.launch {
            searchLoading = true
            searchError = null
            val filter = searchModeFilter
            runCatching { c.search(trimmed, filter) }
                .onSuccess { resp ->
                    searchSections = resp.sections.filterNot {
                        val id = it.source.id.lowercase()
                        id == "youtube" || id == "tiktok"
                    }
                    searchLoading = false
                    // When searching "全部", also query installed HGhub (HPP) sources in parallel.
                    val ctx = appContext
                    if (filter == null && ctx != null) {
                        scope.launch(Dispatchers.IO) {
                            val hppSections = runCatching {
                                val repo = com.pico.mydouyin.spatial.ui.HppSources(ctx)
                                val sources = repo.list()
                                sources.mapNotNull { src ->
                                    runCatching {
                                        val (cards, _) = repo.browse(src, trimmed, null, timeoutSec = 12)
                                        if (cards.isNotEmpty()) {
                                            SearchSection(
                                                source = Mode.of("hghub"),
                                                kind = "hghub:${src.id}",
                                                label = "HGhub · ${src.name}",
                                                items = cards,
                                            )
                                        } else null
                                    }.getOrNull()
                                }
                            }.getOrDefault(emptyList())
                            if (hppSections.isNotEmpty() && searchQuery == trimmed && searchModeFilter == null) {
                                withContext(Dispatchers.Main) {
                                    searchSections = searchSections + hppSections
                                }
                            }
                        }
                    }
                }
                .onFailure { e ->
                    searchLoading = false
                    searchError = formatError(e)
                }
        }
    }

    fun refreshHistory() {
        val c = client ?: return
        scope.launch {
            historyLoading = true
            runCatching { c.history() }
                .onSuccess { historyItems = it }
            historyLoading = false
        }
    }

    fun deleteHistoryItem(card: MediaCard) {
        val c = client ?: return
        scope.launch {
            runCatching { c.deleteHistory(card.source, card.id) }
                .onSuccess { historyItems = historyItems.filterNot { it.source == card.source && it.id == card.id } }
        }
    }

    /** Ends the current playback for good and releases the player. Used when leaving immersive mode. */
    fun stopPlayback() {
        playJob?.cancel()
        playJob = null
        episodeLookup?.cancel()
        episodeLookup = null
        playLoading = false
        playError = null
        playQueue = emptyList()
        queueIndex = -1
        currentSession = null
        currentCard = null
        currentActions = PlayActions()
        playbackEngine.stopAndRelease()
    }

    private var lastPlayCardKey = ""
    private var lastPlayCardAtMs = 0L

    fun playCard(card: MediaCard, queue: List<MediaCard> = emptyList()) {
        val now = android.os.SystemClock.elapsedRealtime()
        val key = "${card.source.id}|${card.id}|${card.episodeIndex}"
        // Ignore accidental rapid double-taps on the same video card to avoid double decoder churn.
        if (key == lastPlayCardKey && now - lastPlayCardAtMs < 600L) return
        lastPlayCardKey = key
        lastPlayCardAtMs = now
        val resolvedQueue = if (queue.isNotEmpty()) queue else listOf(card)
        playQueue = resolvedQueue
        queueIndex = resolvedQueue.indexOfFirst { it.source == card.source && it.id == card.id }.coerceAtLeast(0)
        startPlayRequest(
            card = card,
            request = PlayRequest(
                source = card.source,
                id = card.id,
                episodeIndex = card.episodeIndex,
                extra = card.extra,
            ),
            fetchDetail = true,
        )
    }

    fun playEpisode(episode: Episode, routeId: String = "") {
        val card = currentCard ?: return
        val session = currentSession
        val activeRoute = routeId.ifBlank {
            session?.routes?.firstOrNull { it.active }?.id.orEmpty()
        }
        startPlayRequest(
            card = card,
            request = PlayRequest(
                source = card.source,
                id = card.id,
                routeId = activeRoute,
                episodeIndex = episode.index,
                episodeId = episode.id,
                extra = if (episode.extra.isNotEmpty()) episode.extra else card.extra,
            ),
            fetchDetail = false,
        )
    }

    private var fallbackKey: String = ""
    private val attemptedQualities = mutableSetOf<String>()

    /**
     * Automatically steps down one quality tier for the current video when playback hits a
     * source / IO / decoder error (inspired by BiCoBiCo), without changing saved preferences.
     */
    fun tryAutoFallbackQuality(errorSummary: String): Boolean {
        val card = currentCard ?: return false
        val session = currentSession ?: return false
        if (session.isLive || session.qualities.size <= 1 || playLoading) return false
        val key = "${session.source.id}:${session.id}:${session.currentEpisodeIndex}"
        if (key != fallbackKey) {
            fallbackKey = key
            attemptedQualities.clear()
        }
        val activeIdx = session.qualities.indexOfFirst { it.active }.takeIf { it >= 0 } ?: 0
        attemptedQualities.add(session.qualities[activeIdx].id)
        // Prefer the next lower tier in the list; if already at the end, try any untried option.
        val next = session.qualities.drop(activeIdx + 1).firstOrNull { it.id !in attemptedQualities }
            ?: session.qualities.firstOrNull { it.id !in attemptedQualities }
            ?: return false
        attemptedQualities.add(next.id)
        showToast("当前画质异常（$errorSummary），已自动切换至 ${next.label}")
        switchQuality(next.id)
        return true
    }

    fun switchQuality(qualityId: String) {
        val card = currentCard ?: return
        val session = currentSession ?: return
        val activeRoute = session.routes.firstOrNull { it.active }?.id.orEmpty()
        startPlayRequest(
            card = card,
            request = PlayRequest(
                source = session.source,
                id = session.id,
                routeId = activeRoute,
                episodeIndex = session.currentEpisodeIndex,
                quality = qualityId,
                extra = card.extra,
            ),
            fetchDetail = false,
        )
    }

    fun retryCurrentPlay() {
        val card = currentCard ?: return
        playCard(card, playQueue)
    }

    private var episodeLookup:Job?=null

    private fun playCloudEpisode(previous:Boolean,automatic:Boolean=false):Boolean? {
        val card=currentCard ?: return null
        val video=card.cloudVideo() ?: return null
        val order=episodeOrder(video.name) ?: return if(automatic) false else null
        val sid=currentSession?.sessionId ?: return false
        if(playLoading || currentSession?.id!=card.id) return false
        fun target()=nextSmbIndex(video.path,playQueue.map { it.cloudVideo()?.path },previous)
        fun adjacent(index:Int?):Boolean {
            val candidate=index?.let { playQueue[it].cloudVideo() } ?: return false
            return episodeOrder(candidate.name)==order+(if(previous) -1 else 1)
        }
        val first=target()
        if(video.nextPage==null || adjacent(first)) {
            if(first==null) return false
            playCard(playQueue[first],playQueue)
            return true
        }
        episodeLookup?.cancel()
        episodeLookup=scope.launch {
            var next=first
            try {
                while(isActive && !adjacent(next)) {
                    val load=card.cloudVideo()?.nextPage ?: break
                    val additions=load()
                    if(currentSession?.sessionId!=sid || (automatic && !playbackEngine.ended(sid))) return@launch
                    playQueue=(playQueue+additions).distinctBy { it.id }
                    next=target()
                }
            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(_:Exception) {
                if(currentSession?.sessionId==sid) playError="读取后续目录失败，请检查连接和登录状态后重试"
                return@launch
            }
            if(isActive && currentSession?.sessionId==sid && (!automatic || playbackEngine.ended(sid))) {
                next?.let { playCard(playQueue[it],playQueue) }
            }
        }
        return true
    }

    private fun playSmbEpisode(previous:Boolean):Boolean? {
        val video=currentCard?.smbVideo() ?: return null
        if(com.pico.mydouyin.spatial.player.episodeOrder(video.path.substringAfterLast('/'))==null) return null
        if(playLoading || currentSession?.id!=currentCard?.id) return false
        val target=nextSmbIndex(video.identity,playQueue.map { it.smbVideo()?.identity },previous) ?: return false
        playCard(playQueue[target],playQueue)
        return true
    }

    fun playNextInQueue(): Boolean {
        playCloudEpisode(false)?.let { return it }
        playSmbEpisode(false)?.let { return it }
        val session = currentSession
        if (session != null && session.episodes.size > 1 && session.currentEpisodeIndex + 1 < session.episodes.size) {
            val nextEp = session.episodes[session.currentEpisodeIndex + 1]
            playEpisode(nextEp)
            return true
        }
        if (session?.nextCard != null) {
            playCard(session.nextCard, playQueue)
            return true
        }
        if (queueIndex >= 0 && queueIndex + 1 < playQueue.size) {
            val nextIdx = queueIndex + 1
            queueIndex = nextIdx
            val nextCard = playQueue[nextIdx]
            startPlayRequest(
                card = nextCard,
                request = PlayRequest(
                    source = nextCard.source,
                    id = nextCard.id,
                    episodeIndex = nextCard.episodeIndex,
                    extra = nextCard.extra,
                ),
                fetchDetail = true,
            )
            return true
        }
        return false
    }

    fun playPrevInQueue(): Boolean {
        playCloudEpisode(true)?.let { return it }
        playSmbEpisode(true)?.let { return it }
        val session = currentSession
        if (session != null && session.episodes.size > 1 && session.currentEpisodeIndex > 0) {
            val prevEp = session.episodes[session.currentEpisodeIndex - 1]
            playEpisode(prevEp)
            return true
        }
        if (queueIndex > 0 && queueIndex - 1 < playQueue.size) {
            val prevIdx = queueIndex - 1
            queueIndex = prevIdx
            val prevCard = playQueue[prevIdx]
            startPlayRequest(
                card = prevCard,
                request = PlayRequest(
                    source = prevCard.source,
                    id = prevCard.id,
                    episodeIndex = prevCard.episodeIndex,
                    extra = prevCard.extra,
                ),
                fetchDetail = true,
            )
            return true
        }
        return false
    }

    private fun handlePlaybackEnded() {
        if (playCloudEpisode(false, automatic = true) == true) return
        if (playSmbEpisode(false) == true) return
        playNextInQueue()
    }

    private fun startPlayRequest(card: MediaCard, request: PlayRequest, fetchDetail: Boolean) {
        val c = client
        val externalMedia = card.source.id in setOf("hghub", "smb", "library", "quark")
        if (!externalMedia && c == null) return
        episodeLookup?.cancel()
        playJob?.cancel()
        currentCard = card
        playLoading = true
        playError = null

        playJob = scope.launch {
            if (externalMedia) {
                currentDetail = null
                comments = emptyList()
                commentsHasMore = false
                commentsError = null
            }
            val sessionRes = runCatching {
                if (card.source.id == "quark") com.pico.mydouyin.spatial.ui.QuarkDrive.resolve(card)
                else if (card.source.id == "library") com.pico.mydouyin.spatial.ui.LibraryPlayback.session(card)
                else if (card.source.id == "smb") com.pico.mydouyin.spatial.player.SmbQueue.session(card)
                else if (externalMedia) com.pico.mydouyin.spatial.ui.HppSources(checkNotNull(appContext)).resolve(card, request.episodeIndex)
                else {
                    val api = checkNotNull(c)
                    val initial = api.play(request)
                    val best = if (request.quality.isBlank()) PlaybackQuality.preferred(initial.qualities) else null
                    if (best == null || !isActive) initial else try {
                        api.play(request.copy(quality = best.id)).takeIf { it.streamUrl.isNotBlank() } ?: initial
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        initial
                    }
                }
            }
            if (!isActive) return@launch
            sessionRes.onSuccess { session ->
                currentSession = session
                currentActions = session.actions
                playLoading = false
                playbackEngine.playSession(session, card, preferHighest = request.quality.isBlank())
                if (!externalMedia) loadComments(reset = true)
            }.onFailure { e ->
                playLoading = false
                playError = formatError(e)
            }

            if (fetchDetail && !externalMedia && c != null) {
                currentDetail = null
                runCatching { c.detail(card) }
                    .onSuccess { currentDetail = it }
            }
        }
    }

    fun toggleInteract(action: InteractAction) {
        val c = client ?: return
        val session = currentSession ?: return
        val on = when (action) {
            InteractAction.LIKE -> !currentActions.liked
            InteractAction.COLLECT -> !currentActions.collected
            InteractAction.FOLLOW -> !currentActions.followed
            else -> true
        }
        scope.launch {
            runCatching {
                c.interact(
                    InteractRequest(
                        source = session.source,
                        id = session.id,
                        action = action,
                        on = on,
                        authorId = session.authorId,
                    ),
                )
            }.onSuccess { updated ->
                currentActions = updated
            }.onFailure { e ->
                showToast("操作失败: ${formatError(e)}")
            }
        }
    }

    fun loadComments(reset: Boolean) {
        val c = client ?: return
        val session = currentSession ?: return
        if (session.source.id in setOf("hghub", "smb", "library", "quark") || commentsLoading) return
        if (!reset && (!commentsHasMore || commentsCursor.isBlank())) return

        scope.launch {
            commentsLoading = true
            commentsError = null
            if (reset) {
                comments = emptyList()
                commentsCursor = ""
                commentsHasMore = false
            }
            val cursor = if (reset) "" else commentsCursor
            runCatching { c.comments(session.source, session.id, cursor) }
                .onSuccess { page ->
                    comments = if (reset) page.items else comments + page.items
                    commentsCursor = page.nextCursor
                    commentsHasMore = page.hasMore && page.nextCursor.isNotBlank()
                    commentsLoading = false
                }
                .onFailure { e ->
                    commentsLoading = false
                    commentsError = formatError(e)
                }
        }
    }

    fun refreshAuthStatus() {
        val c = client ?: return
        scope.launch {
            runCatching { c.authStatus() }.onSuccess { authStatuses = it.modes }
        }
    }

    fun startQrLogin(mode: Mode) {
        val c = client ?: return
        authSelectedMode = mode
        qrPollJob?.cancel()
        qrStart = null
        qrPoll = null
        authMessage = "正在生成 ${mode.fallbackLabel} 登录二维码..."

        scope.launch {
            runCatching { c.qrStart(mode) }
                .onSuccess { qr ->
                    qrStart = qr
                    authMessage = qr.hint.ifBlank { "请使用手机端扫码确认登录" }
                    pollQrStatus(mode, qr)
                }
                .onFailure { e ->
                    authMessage = "生成二维码失败: ${formatError(e)}"
                }
        }
    }

    private fun pollQrStatus(mode: Mode, qr: QrStart) {
        val c = client ?: return
        qrPollJob?.cancel()
        qrPollJob = scope.launch {
            val intervalMs = (qr.pollIntervalSec.coerceAtLeast(2)) * 1000L
            var consecutiveErrors = 0
            while (isActive) {
                delay(intervalMs)
                val pollRes = runCatching { c.qrPoll(mode, qr.sessionId) }
                val poll = pollRes.getOrNull()
                if (poll == null) {
                    consecutiveErrors++
                    if (consecutiveErrors >= 3) {
                        val err = pollRes.exceptionOrNull()?.let { formatError(it) }.orEmpty()
                        authMessage = "轮询登录状态失败${if (err.isNotBlank()) "（$err）" else ""}，可重新生成或用下方手机扫码助手导入 Cookie"
                    }
                    continue
                }
                consecutiveErrors = 0
                qrPoll = poll
                if (poll.qrUrl.isNotBlank() && poll.qrUrl != qrStart?.qrUrl) {
                    qrStart = qrStart?.copy(qrUrl = poll.qrUrl)
                }
                if (poll.done) {
                    authMessage = "${mode.fallbackLabel} 登录成功${if (poll.account.isNotBlank()) "：${poll.account}" else ""}"
                    refreshAuthStatus()
                    break
                }
                if (poll.dead) {
                    authMessage = poll.message.ifBlank { "二维码已失效，请重新生成" }
                    break
                }
                if (poll.slowDown) delay(intervalMs)
            }
        }
    }

    fun logoutMode(mode: Mode) {
        val c = client ?: return
        scope.launch {
            runCatching { c.logout(mode) }
                .onSuccess {
                    refreshAuthStatus()
                    showToast("已退出 ${mode.fallbackLabel}")
                }
                .onFailure { showToast("退出失败: ${formatError(it)}") }
        }
    }

    fun refreshCompanionStatus() {
        val c = client ?: return
        scope.launch {
            runCatching { c.companionStatus() }.onSuccess { companionStatus = it }
        }
    }

    fun discoverCompanions() {
        val c = client ?: return
        scope.launch {
            companionLoading = true
            companionMessage = "正在扫描局域网内的 MyDouyin 伴侣..."
            runCatching { c.discoverCompanions() }
                .onSuccess {
                    discoveredPeers = it
                    companionMessage = if (it.isEmpty()) "未发现局域网伴侣，可尝试手动输入 IP/端口/配对码" else "发现 ${it.size} 个伴侣节点"
                }
                .onFailure { companionMessage = "扫描失败: ${formatError(it)}" }
            companionLoading = false
        }
    }

    fun pairCompanion(host: String, port: Int, code: String) {
        val c = client ?: return
        scope.launch {
            companionLoading = true
            runCatching { c.pair(PairRequest(host.trim(), port, code.trim())) }
                .onSuccess { res ->
                    if (res.paired) {
                        companionMessage = "已配对：${res.peerName.ifBlank { host }}"
                        refreshCompanionStatus()
                    } else {
                        companionMessage = "配对未完成，请核对配对码"
                    }
                }
                .onFailure { companionMessage = "配对失败: ${formatError(it)}" }
            companionLoading = false
        }
    }

    fun syncCompanionNow() {
        val c = client ?: return
        scope.launch {
            companionLoading = true
            runCatching { c.companionSync() }
                .onSuccess {
                    companionMessage = "伴侣同步完成"
                    refreshCompanionStatus()
                    refreshAuthStatus()
                }
                .onFailure { companionMessage = "同步失败: ${formatError(it)}" }
            companionLoading = false
        }
    }

    fun unpairCompanion() {
        val c = client ?: return
        scope.launch {
            runCatching { c.unpair() }
                .onSuccess {
                    companionMessage = "已取消伴侣配对"
                    refreshCompanionStatus()
                }
        }
    }

    private fun formatError(e: Throwable): String = when (e) {
        is CoreException -> e.detail.message.ifBlank { e.message ?: "请求失败 (${e.status})" }
        else -> e.message ?: e.toString()
    }
}











