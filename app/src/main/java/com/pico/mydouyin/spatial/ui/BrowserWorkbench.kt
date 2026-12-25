package com.pico.mydouyin.spatial.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import dev.margbug.mydouyin.tv.core.MediaCard
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

private const val BROWSER_PREFS = "space_browser_prefs"
private const val KEY_BOOKMARKS = "bookmarks_v1"

private data class BrowserBookmark(val title: String, val url: String)

private val BUILTIN_SITES = listOf(
    "DeoVR" to "https://deovr.com/",
    "百度" to "https://www.baidu.com",
    "哔哩哔哩" to "https://www.bilibili.com",
    "抖音网页版" to "https://www.douyin.com",
    "爱奇艺" to "https://www.iqiyi.com",
    "腾讯视频" to "https://v.qq.com",
    "优酷" to "https://www.youku.com",
    "YouTube" to "https://www.youtube.com",
    "必应" to "https://www.bing.com",
)

internal class BrowserBarState {
    var addressInput by mutableStateOf("")
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var onBack: () -> Unit = {}
    var onForward: () -> Unit = {}
    var onReloadOrStop: () -> Unit = {}
    var onNavigate: (String) -> Unit = {}
}

private data class SniffedVideo(
    val url: String,
    val title: String,
    val pageUrl: String,
    val kind: String,
    val foundAt: Long = System.currentTimeMillis()
)

private val MEDIA_URL_REGEX = Regex(
    """(?i)\.(m3u8|mp4|m4v|webm|mov|ts)(\?|#|$)"""
)

private val AD_HOST_REGEX = Regex(
    """(?i)(^|\.)(doubleclick\.net|googlesyndication\.com|2mdn\.net|imasdk\.googleapis\.com|exoclick\.com|exosrv\.com|trafficjunky\.(com|net)|popads\.net|adnxs\.com|adsrvr\.org|clickadu\.com)$"""
)

private fun normalizeBrowserInput(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val candidate = when {
        text.startsWith("https://", true) || text.startsWith("http://", true) -> text
        text.contains(' ') || !text.contains('.') -> return null
        else -> "https://$text"
    }
    return runCatching {
        val uri = android.net.Uri.parse(candidate)
        if (uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()) uri.toString() else null
    }.getOrNull()
}

private fun isLikelyAdUrl(url: String): Boolean {
    val host = runCatching { android.net.Uri.parse(url).host.orEmpty() }.getOrDefault("")
    return host.isNotEmpty() && AD_HOST_REGEX.containsMatchIn(host)
}

private fun mediaKindOf(url: String): String {
    val lower = url.lowercase()
    return when {
        ".m3u8" in lower -> "HLS"
        ".mp4" in lower || ".m4v" in lower -> "MP4"
        ".webm" in lower -> "WebM"
        ".mov" in lower -> "MOV"
        else -> "视频"
    }
}

private fun loadBookmarks(ctx: Context): List<BrowserBookmark> {
    val raw = ctx.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE)
        .getString(KEY_BOOKMARKS, null) ?: return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = obj.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val title = obj.optString("title").ifBlank { url }
            BrowserBookmark(title, url)
        }
    }.getOrDefault(emptyList())
}

private fun saveBookmarks(ctx: Context, list: List<BrowserBookmark>) {
    val arr = JSONArray()
    list.take(50).forEach { arr.put(JSONObject().put("title", it.title).put("url", it.url)) }
    ctx.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE)
        .edit().putString(KEY_BOOKMARKS, arr.toString()).apply()
}

// Clean room-built spatial browser helper script:
// 1. Removes headset-specific private JS bridge globals that can hang pages on PICO WebView.
// 2. Skips sensitive auth domains.
// 3. Sniffs video/<source> tags and fetch/XHR media playlists while filtering muted looping banners.
// 4. Exposes viewport zoom and center-container smooth scrolling helpers.
private val SPACE_BROWSER_SCRIPT = """
(() => {
  try { delete window.ttwebview; delete window.TTCommon; } catch (e) {}
  if (window.__spaceTvInstalled) return;
  Object.defineProperty(window, '__spaceTvInstalled', { value: true });
  const isAuthPage = /^accounts\.(google|youtube)\.com$/i.test(location.hostname);
  const bridge = window.spaceTvBridge;
  const emit = (url, title) => {
    try {
      if (!bridge || !url || !/^https?:\/\//i.test(url)) return;
      bridge.onMedia(url, title || document.title || '', location.href);
    } catch (e) {}
  };
  if (window === top) {
    let zoomFactor = 1.0;
    const applyZoom = () => {
      try {
        let meta = document.querySelector('meta[name="viewport" i]');
        if (!meta) return;
        if (!meta.__spaceOrig) meta.__spaceOrig = meta.getAttribute('content') || 'width=device-width, initial-scale=1';
        if (Math.abs(zoomFactor - 1.0) < 0.01) {
          if (meta.getAttribute('content') !== meta.__spaceOrig) meta.setAttribute('content', meta.__spaceOrig);
          return;
        }
        const width = Math.max(360, Math.round(window.outerWidth / zoomFactor));
        const scale = (window.outerWidth / width).toFixed(4);
        const next = 'width=' + width + ', initial-scale=' + scale + ', minimum-scale=' + scale;
        if (meta.getAttribute('content') !== next) meta.setAttribute('content', next);
      } catch (e) {}
    };
    Object.defineProperty(window, '__spaceTvZoom', { value: z => { zoomFactor = z; applyZoom(); } });
    Object.defineProperty(window, '__spaceTvScroll', { value: dir => {
      try {
        let el = document.elementFromPoint(innerWidth / 2, innerHeight / 2);
        while (el && el !== document.body && el !== document.documentElement) {
          const st = getComputedStyle(el);
          if (el.scrollHeight > el.clientHeight + 8 && /auto|scroll/i.test(st.overflowY)) break;
          el = el.parentElement;
        }
        const target = (el && el !== document.body && el !== document.documentElement) ? el : (document.scrollingElement || document.documentElement);
        const step = Math.round((target === el ? el.clientHeight : innerHeight) * 0.75);
        target.scrollBy({ top: dir * step, behavior: 'smooth' });
      } catch (e) {}
    }});
    Object.defineProperty(window, '__spaceTvHold', { value: () => {
      try { document.querySelectorAll('video').forEach(v => { if (!v.paused) v.pause(); }); } catch (e) {}
    }});
  }
  if (isAuthPage || !bridge) return;
  const mediaRe = /\.(m3u8|mp4|m4v|webm|mov)(\?|#|$)/i;
  const isBanner = v => v && v.loop && v.muted && !v.controls;
  const checkVideo = v => {
    try {
      if (!v || isBanner(v)) return;
      const src = v.currentSrc || v.src || '';
      if (/^https?:\/\//i.test(src)) emit(src, document.title);
      v.querySelectorAll('source').forEach(s => {
        const u = s.getAttribute('src');
        if (u) emit(new URL(u, location.href).href, document.title);
      });
    } catch (e) {}
  };
  document.addEventListener('play', e => {
    if (e.target instanceof HTMLVideoElement) checkVideo(e.target);
  }, true);
  document.addEventListener('loadedmetadata', e => {
    if (e.target instanceof HTMLVideoElement) checkVideo(e.target);
  }, true);
  const origFetch = window.fetch;
  if (origFetch) {
    window.fetch = async function() {
      const res = await origFetch.apply(this, arguments);
      try {
        const u = res && res.url ? res.url : '';
        const ct = res && res.headers ? (res.headers.get('content-type') || '') : '';
        if (mediaRe.test(u) || /mpegurl/i.test(ct)) emit(u, document.title);
      } catch (e) {}
      return res;
    };
  }
  const origOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function(method, url) {
    try {
      if (typeof url === 'string') {
        const abs = new URL(url, location.href).href;
        if (mediaRe.test(abs)) emit(abs, document.title);
      }
    } catch (e) {}
    return origOpen.apply(this, arguments);
  };
  window.__spaceTvScan = () => {
    document.querySelectorAll('video').forEach(checkVideo);
  };
})();
""".trimIndent()

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun BrowserWorkbench(
    refresh: Int,
    onPlay: (MediaCard, List<MediaCard>) -> Unit,
    headerState: BrowserBarState? = null,
) {
    val ctx = LocalContext.current.applicationContext
    var localAddressInput by remember { mutableStateOf("") }
    fun getAddressInput(): String = headerState?.addressInput ?: localAddressInput
    fun setAddressInput(value: String) {
        localAddressInput = value
        headerState?.addressInput = value
    }
    var currentUrl by remember { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var desktopMode by remember { mutableStateOf(true) }
    var zoomPct by remember { mutableIntStateOf(100) }
    var defaultUa by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var statusMsg by remember { mutableStateOf("") }
    var showMediaList by remember { mutableStateOf(false) }
    val sniffed = remember { mutableStateListOf<SniffedVideo>() }
    var bookmarks by remember { mutableStateOf(loadBookmarks(ctx)) }

    fun recordMedia(url: String, title: String, pageUrl: String) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return
        if (isLikelyAdUrl(url)) return
        val lower = url.lowercase()
        // YouTube serves signed/byte-range DASH chunks that cannot be handed off directly to ExoPlayer.
        if ("googlevideo.com" in lower || ("youtube.com" in lower && "videoplayback" in lower)) return
        if (!MEDIA_URL_REGEX.containsMatchIn(url) && !url.contains("m3u8", true)) return
        if (sniffed.any { it.url == url }) return
        sniffed.add(
            0,
            SniffedVideo(
                url = url,
                title = title.ifBlank { pageTitle }.ifBlank { "网页视频" },
                pageUrl = pageUrl.ifBlank { currentUrl },
                kind = mediaKindOf(url)
            )
        )
        if (sniffed.size > 30) sniffed.removeAt(sniffed.lastIndex)
    }

    fun navigate(raw: String) {
        val normalized = normalizeBrowserInput(raw)
        if (normalized == null) {
            statusMsg = "请输入有效的网址（例如 https://example.com）"
            return
        }
        statusMsg = ""
        setAddressInput(normalized)
        currentUrl = normalized
        sniffed.clear()
        showMediaList = false
        webViewRef?.loadUrl(normalized)
    }

    fun playInCinema(video: SniffedVideo) {
        webViewRef?.evaluateJavascript("window.__spaceTvHold && window.__spaceTvHold();", null)
        val headers = buildMap {
            if (video.pageUrl.startsWith("http")) put("Referer", video.pageUrl)
            val ua = webViewRef?.settings?.userAgentString
            if (!ua.isNullOrBlank()) put("User-Agent", ua)
            val cookie = runCatching { CookieManager.getInstance().getCookie(video.url) }.getOrNull()
                ?: runCatching { CookieManager.getInstance().getCookie(video.pageUrl) }.getOrNull()
            if (!cookie.isNullOrBlank()) put("Cookie", cookie)
        }
        val film = Film("browser://web", video.url, video.title, video.title, video.kind)
        LibraryPlayback.browserHeaders[film.key] = headers
        val card = LibraryPlayback.card(film)
        onPlay(card, listOf(card))
    }

    LaunchedEffect(refresh) {
        if (refresh > 0 && currentUrl.isNotEmpty()) {
            webViewRef?.reload()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.removeJavascriptInterface("spaceTvBridge")
                webViewRef?.destroy()
            }
            webViewRef = null
        }
    }

    LaunchedEffect(canBack, canForward, loading, headerState) {
        headerState?.let {
            it.canBack = canBack
            it.canForward = canForward
            it.loading = loading
        }
    }

    SideEffect {
        headerState?.let {
            it.onBack = { if (canBack) webViewRef?.goBack() }
            it.onForward = { if (canForward) webViewRef?.goForward() }
            it.onReloadOrStop = {
                if (loading) webViewRef?.stopLoading()
                else if (currentUrl.isNotEmpty()) webViewRef?.reload()
            }
            it.onNavigate = { url -> navigate(url) }
        }
    }

    val isBookmarked = remember(currentUrl, bookmarks) {
        currentUrl.isNotEmpty() && bookmarks.any { it.url == currentUrl }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Address & navigation bar (rendered in DiscoveryHeader when headerState is provided)
        if (headerState == null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_back,"后退") { if (canBack) webViewRef?.goBack() }
                SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_forward,"前进") { if (canForward) webViewRef?.goForward() }
                SourceIconChoice(if (loading) com.pico.mydouyin.spatial.R.drawable.ic_ctrl_exit else com.pico.mydouyin.spatial.R.drawable.ic_refresh,if (loading) "停止" else "刷新") {
                    if (loading) webViewRef?.stopLoading()
                    else if (currentUrl.isNotEmpty()) webViewRef?.reload()
                }
                TextField(
                    value = getAddressInput(),
                    onValueChange = { setAddressInput(it) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("输入网页地址，例如 https://...", color = GlassSecondary) }
                )
                SourceChoice("进入", true) { navigate(getAddressInput()) }
            }
        }

        // Spatial ergonomics bar
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (currentUrl.isNotEmpty()) {
                SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_home,"主页") {
                    currentUrl = ""
                    setAddressInput("")
                    sniffed.clear()
                    showMediaList = false
                }
            }
            SourceChoice(if (desktopMode) "桌面" else "移动", desktopMode) {
                desktopMode = !desktopMode
                webViewRef?.let { wv ->
                    wv.settings.userAgentString = if (desktopMode) DESKTOP_USER_AGENT else defaultUa
                    wv.settings.useWideViewPort = desktopMode
                    wv.settings.loadWithOverviewMode = desktopMode
                    if (currentUrl.isNotEmpty()) wv.reload()
                }
            }
            SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_zoom_out,"缩小") {
                zoomPct = (zoomPct - 15).coerceAtLeast(80)
                val z = zoomPct / 100f
                webViewRef?.evaluateJavascript("window.__spaceTvZoom && window.__spaceTvZoom($z);", null)
            }
            Text("$zoomPct%", color = GlassSecondary)
            SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_zoom_in,"放大") {
                zoomPct = (zoomPct + 15).coerceAtMost(180)
                val z = zoomPct / 100f
                webViewRef?.evaluateJavascript("window.__spaceTvZoom && window.__spaceTvZoom($z);", null)
            }
            SourceChoice("▲") {
                webViewRef?.evaluateJavascript("window.__spaceTvScroll && window.__spaceTvScroll(-1);", null)
            }
            SourceChoice("▼") {
                webViewRef?.evaluateJavascript("window.__spaceTvScroll && window.__spaceTvScroll(1);", null)
            }
            if (currentUrl.isNotEmpty()) {
                SourceIconChoice(
                    if (isBookmarked) com.pico.mydouyin.spatial.R.drawable.ic_ctrl_bookmark_filled else com.pico.mydouyin.spatial.R.drawable.ic_ctrl_bookmark,
                    if (isBookmarked) "取消收藏" else "收藏",
                    isBookmarked
                ) {
                    val next = if (isBookmarked) bookmarks.filterNot { it.url == currentUrl }
                    else listOf(BrowserBookmark(pageTitle.ifBlank { currentUrl }, currentUrl)) + bookmarks
                    bookmarks = next
                    saveBookmarks(ctx, next)
                }
                SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_tab_search,"扫描视频") {
                    webViewRef?.evaluateJavascript("window.__spaceTvScan && window.__spaceTvScan();", null)
                }
            }
        }

        if (statusMsg.isNotEmpty()) {
            Text(statusMsg, color = GlassInk)
        }

        // Sniffed media handoff banner
        if (sniffed.isNotEmpty()) {
            val latest = sniffed.first()
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassButton)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "发现 ${sniffed.size} 个视频 · ${latest.kind} · ${latest.title}",
                        Modifier.weight(1f),
                        color = GlassInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    SourceChoice("沉浸播放", true) { playInCinema(latest) }
                    if (sniffed.size > 1) {
                        SourceChoice(if (showMediaList) "收起" else "选择其它") { showMediaList = !showMediaList }
                    }
                }
                if (showMediaList) {
                    LazyColumn(Modifier.heightIn(max = 180.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(sniffed.toList(), key = { it.url }) { item ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { playInCinema(item) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(item.kind, color = GlassSecondary)
                                Text(
                                    item.url,
                                    Modifier.weight(1f),
                                    color = GlassInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text("播放", color = GlassInk)
                            }
                        }
                    }
                }
            }
        }

        // Home bookmarks view when no page is open
        if (currentUrl.isEmpty()) {
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(GlassButton)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("空间浏览器", color = GlassInk)
                Text(
                    "输入任意网页地址即可浏览；播放网页视频或检测到 HLS / MP4 直链时，顶部会出现「沉浸播放」按钮，一键切入空间影院（支持氛围光晕、字幕贴屏与 2D 转 3D）。",
                    color = GlassSecondary
                )
                Text("常用网站", color = GlassInk)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BUILTIN_SITES.forEach { (name, url) ->
                        SourceChoice(name) { navigate(url) }
                    }
                }
                if (bookmarks.isEmpty()) {
                    Text("暂无书签。打开网页后点上方「收藏」即可保存到这里。", color = GlassSecondary)
                } else {
                    Text("我的书签", color = GlassInk)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(bookmarks, key = { it.url }) { bm ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { navigate(bm.url) }
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(bm.title, color = GlassInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(bm.url, color = GlassSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                SourceChoice("删除") {
                                    val next = bookmarks.filterNot { it.url == bm.url }
                                    bookmarks = next
                                    saveBookmarks(ctx, next)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)),
                factory = { context ->
                    WebView(context).apply {
                        defaultUa = settings.userAgentString
                        if (desktopMode) {
                            settings.userAgentString = DESKTOP_USER_AGENT
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                        }
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mediaPlaybackRequiresUserGesture = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        settings.builtInZoomControls = false
                        settings.displayZoomControls = false
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        addJavascriptInterface(object {
                            @JavascriptInterface
                            fun onMedia(url: String, title: String, pageUrl: String) {
                                post { recordMedia(url, title, pageUrl) }
                            }
                        }, "spaceTvBridge")
                        webChromeClient = object : WebChromeClient() {
                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                if (!title.isNullOrBlank()) pageTitle = title
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val u = request?.url ?: return false
                                return u.scheme !in setOf("http", "https")
                            }
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                loading = true
                                if (!url.isNullOrBlank() && url.startsWith("http")) {
                                    setAddressInput(url)
                                    currentUrl = url
                                }
                                canBack = view?.canGoBack() == true
                                canForward = view?.canGoForward() == true
                                view?.evaluateJavascript(SPACE_BROWSER_SCRIPT, null)
                            }
                            override fun onPageFinished(view: WebView?, url: String?) {
                                loading = false
                                canBack = view?.canGoBack() == true
                                canForward = view?.canGoForward() == true
                                view?.evaluateJavascript(SPACE_BROWSER_SCRIPT, null)
                                val z = zoomPct / 100f
                                view?.evaluateJavascript("window.__spaceTvZoom && window.__spaceTvZoom($z);", null)
                            }
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val url = request?.url?.toString().orEmpty()
                                if (url.startsWith("http") && MEDIA_URL_REGEX.containsMatchIn(url) && !isLikelyAdUrl(url)) {
                                    val page = currentUrl
                                    post { recordMedia(url, pageTitle, page) }
                                }
                                return super.shouldInterceptRequest(view, request)
                            }
                        }
                        webViewRef = this
                        loadUrl(currentUrl)
                    }
                },
                update = { view ->
                    webViewRef = view
                }
            )
        }
    }
}
