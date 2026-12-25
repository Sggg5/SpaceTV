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
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import dev.margbug.mydouyin.tv.core.MediaCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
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
private fun deoVrTagFrom(screenType: String, stereoMode: String): String {
    val st = screenType.lowercase()
    val proj = when {
        "mkx" in st || "200" in st -> "MKX200"
        "rf52" in st || "190" in st -> "RF190"
        "fish" in st -> "FISHEYE_180"
        "sphere" in st || "360" in st -> "VR360"
        "dome" in st || "180" in st -> "VR180"
        "flat" in st -> ""
        else -> "VR180"
    }
    if (proj.isEmpty()) return ""
    val sm = stereoMode.lowercase()
    val eyes = when {
        "tb" in sm || "ou" in sm -> "TB"
        "off" in sm || "mono" in sm -> "MONO"
        else -> "SBS"
    }
    return "${proj}_${eyes}"
}

private fun parseDeoJsonObject(obj: JSONObject, fallbackTitle: String): Pair<String, String>? {
    val screenType = obj.optString("screenType").ifBlank { obj.optString("projection") }
    val stereoMode = obj.optString("stereoMode")
    val tag = deoVrTagFrom(screenType, stereoMode)
    val baseTitle = obj.optString("title").ifBlank { fallbackTitle }.ifBlank { "DeoVR 视频" }
    val taggedTitle = if (tag.isNotEmpty() && !baseTitle.contains(Regex("""(?i)180|360|fish|mkx|rf"""))) {
        "$baseTitle $tag"
    } else baseTitle

    val candidates = mutableListOf<Pair<Int, String>>()
    val encodings = obj.optJSONArray("encodings")
    if (encodings != null) {
        for (i in 0 until encodings.length()) {
            val enc = encodings.optJSONObject(i) ?: continue
            val sources = enc.optJSONArray("videoSources") ?: continue
            for (j in 0 until sources.length()) {
                val src = sources.optJSONObject(j) ?: continue
                val url = src.optString("url")
                if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                    val res = src.optInt("resolution", 0)
                    candidates.add(res to url)
                }
            }
        }
    }
    if (candidates.isNotEmpty()) {
        val best = candidates.maxByOrNull { it.first }!!.second
        return best to taggedTitle
    }
    val direct = obj.optString("video_url")
        .ifBlank { obj.optString("streamUrl") }
        .ifBlank { obj.optString("url") }
    if (direct.startsWith("http://", true) || direct.startsWith("https://", true)) {
        return direct to taggedTitle
    }
    return null
}

private val deoHttpClient by lazy {
    OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
}

private val SPACE_BROWSER_SCRIPT = """
(() => {
  try { delete window.ttwebview; delete window.TTCommon; } catch (e) {}
  if (window.__spaceTvInstalled) return;
  Object.defineProperty(window, '__spaceTvInstalled', { value: true });
  const isAuthPage = /^accounts\.(google|youtube)\.com$/i.test(location.hostname);
  const isDeoHost = /(^|\.)deovr\.com$/i.test(location.hostname);
  const bridge = window.spaceTvBridge;
  const hasVrHint = t => /180|360|fish[ _.-]?eye|mkx|rf\d/i.test(t || '');
  const deoTagFrom = (screenType, stereoMode) => {
    const st = String(screenType || '').toLowerCase();
    let proj = '';
    if (st.includes('mkx') || st.includes('200')) proj = 'MKX200';
    else if (st.includes('rf52') || st.includes('190')) proj = 'RF190';
    else if (st.includes('fish')) proj = 'FISHEYE_180';
    else if (st.includes('sphere') || st.includes('360')) proj = 'VR360';
    else if (st.includes('dome') || st.includes('180')) proj = 'VR180';
    else if (st.includes('flat')) return '';
    else proj = 'VR180';
    const sm = String(stereoMode || '').toLowerCase();
    let eyes = 'SBS';
    if (sm.includes('tb') || sm.includes('ou')) eyes = 'TB';
    else if (sm === 'off' || sm.includes('mono')) eyes = 'MONO';
    return proj + '_' + eyes;
  };
  const inferPageVrTag = () => {
    try {
      const text = (document.title + ' ' + ((document.querySelector('meta[name="description"]') || {}).content || '')).toLowerCase();
      if (/mkx\s*200/.test(text)) return 'MKX200_SBS';
      if (/rf\s*52|190°|190\s*deg/.test(text)) return 'RF190_SBS';
      if (/fish\s*eye/.test(text)) return 'FISHEYE_180_SBS';
      if (/360°|360\s*deg|vr\s*360/.test(text)) return 'VR360_SBS';
      return 'VR180_SBS';
    } catch (e) { return 'VR180_SBS'; }
  };
  const withVrTitle = (rawTitle, explicitTag) => {
    const t = String(rawTitle || document.title || '').trim();
    if (explicitTag && !hasVrHint(t)) return (t ? t + ' ' : '') + explicitTag;
    if (isDeoHost && !hasVrHint(t)) return (t ? t + ' ' : '') + inferPageVrTag();
    return t;
  };
  const emit = (url, title, isVr) => {
    try {
      if (!bridge || !url || !/^https?:\/\//i.test(url)) return;
      const tagged = withVrTitle(title, '');
      if (isVr && bridge.onVrMedia) bridge.onVrMedia(url, tagged, location.href);
      else bridge.onMedia(url, tagged, location.href);
    } catch (e) {}
  };
  const parseDeoJson = obj => {
    try {
      if (!obj || typeof obj !== 'object') return;
      const tag = deoTagFrom(obj.screenType || obj.projection, obj.stereoMode);
      const baseTitle = withVrTitle(obj.title || document.title || 'DeoVR 视频', tag);
      const list = [];
      if (Array.isArray(obj.encodings)) {
        obj.encodings.forEach(enc => {
          if (enc && Array.isArray(enc.videoSources)) {
            enc.videoSources.forEach(s => {
              if (s && typeof s.url === 'string' && /^https?:\/\//i.test(s.url)) {
                list.push({ res: Number(s.resolution) || 0, url: s.url });
              }
            });
          }
        });
      }
      if (list.length > 0) {
        list.sort((a, b) => b.res - a.res);
        emit(list[0].url, baseTitle, !!tag);
        return;
      }
      const direct = obj.video_url || obj.streamUrl || '';
      if (typeof direct === 'string' && /^https?:\/\//i.test(direct)) {
        emit(direct, baseTitle, !!tag || isDeoHost);
      }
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
      if (/^https?:\/\//i.test(src)) emit(src, document.title, isDeoHost);
      v.querySelectorAll('source').forEach(s => {
        const u = s.getAttribute('src');
        if (u) emit(new URL(u, location.href).href, document.title, isDeoHost);
      });
    } catch (e) {}
  };
  const checkDeoElements = () => {
    try {
      document.querySelectorAll('deo-video').forEach(el => {
        const angle = el.getAttribute('angle') || '180';
        const fmt = el.getAttribute('format') || 'LR';
        const screenType = angle === '360' ? 'sphere' : 'dome';
        const stereoMode = /tb|ou/i.test(fmt) ? 'tb' : (/mono|off/i.test(fmt) ? 'off' : 'sbs');
        const tag = deoTagFrom(screenType, stereoMode);
        const title = withVrTitle(el.getAttribute('title') || document.title, tag);
        const directSrc = el.getAttribute('src');
        if (directSrc) emit(new URL(directSrc, location.href).href, title, true);
        el.querySelectorAll('source').forEach(s => {
          const u = s.getAttribute('src');
          if (u) emit(new URL(u, location.href).href, title, true);
        });
      });
    } catch (e) {}
  };
  document.addEventListener('play', e => {
    if (e.target instanceof HTMLVideoElement) checkVideo(e.target);
    checkDeoElements();
  }, true);
  document.addEventListener('loadedmetadata', e => {
    if (e.target instanceof HTMLVideoElement) checkVideo(e.target);
  }, true);
  document.addEventListener('DOMContentLoaded', () => {
    checkDeoElements();
    document.querySelectorAll('video').forEach(checkVideo);
  });
  const origFetch = window.fetch;
  if (origFetch) {
    window.fetch = async function() {
      const res = await origFetch.apply(this, arguments);
      try {
        const u = res && res.url ? res.url : '';
        const ct = res && res.headers ? (res.headers.get('content-type') || '') : '';
        if (mediaRe.test(u) || /mpegurl/i.test(ct)) emit(u, document.title, isDeoHost);
        else if (/json/i.test(ct) || /deovr/i.test(u)) {
          res.clone().json().then(parseDeoJson).catch(() => {});
        }
      } catch (e) {}
      return res;
    };
  }
  const origOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function(method, url) {
    let abs = '';
    try {
      if (typeof url === 'string') {
        abs = new URL(url, location.href).href;
        if (mediaRe.test(abs)) emit(abs, document.title, isDeoHost);
      }
    } catch (e) {}
    if (abs && (isDeoHost || /deovr|video/i.test(abs))) {
      this.addEventListener('load', function() {
        try {
          if (typeof this.responseText === 'string' && this.responseText.length > 2 && this.responseText[0] === '{') {
            parseDeoJson(JSON.parse(this.responseText));
          }
        } catch (e) {}
      });
    }
    return origOpen.apply(this, arguments);
  };
  window.__spaceTvScan = () => {
    checkDeoElements();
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
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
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

    fun recordMedia(url: String, title: String, pageUrl: String, forceVr: Boolean = false) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return
        if (isLikelyAdUrl(url)) return
        val lower = url.lowercase()
        // YouTube serves signed/byte-range DASH chunks that cannot be handed off directly to ExoPlayer.
        if ("googlevideo.com" in lower || ("youtube.com" in lower && "videoplayback" in lower)) return
        val isDeo = "deovr.com" in pageUrl.lowercase() || "deovr.com" in lower
        if (!forceVr && !isDeo && !MEDIA_URL_REGEX.containsMatchIn(url) && !url.contains("m3u8", true)) return
        if (sniffed.any { it.url == url }) return
        val kind = if (forceVr || isDeo) "VR" else mediaKindOf(url)
        sniffed.add(
            0,
            SniffedVideo(
                url = url,
                title = title.ifBlank { pageTitle }.ifBlank { "网页视频" },
                pageUrl = pageUrl.ifBlank { currentUrl },
                kind = kind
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

    fun playInVr(video: SniffedVideo) {
        val vrTitle = if (video.title.contains(Regex("""(?i)180|360|fish|mkx|rf"""))) {
            video.title
        } else {
            "${video.title} VR180_SBS"
        }
        playInCinema(video.copy(title = vrTitle, kind = "VR"))
        scope.launch {
            delay(350L)
            val opened = runCatching { ProjectionStage.enter(navigator, cinema = false) }.getOrDefault(false)
            if (!opened) {
                SpatialAppStore.showToast("未能直接进入 VR 模式，可在播放器中点击「氛围影院」或切换 3D 格式")
            }
        }
    }

    fun handleDeoDeepLink(rawUri: String) {
        val target = rawUri.removePrefix("deovr://").removePrefix("DEOVR://")
            .let { if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "https://$it" }
        val page = currentUrl
        val ua = webViewRef?.settings?.userAgentString.orEmpty()
        val cookie = runCatching { CookieManager.getInstance().getCookie(target) }.getOrNull()
            ?: runCatching { CookieManager.getInstance().getCookie(page) }.getOrNull()
            .orEmpty()
        if (MEDIA_URL_REGEX.containsMatchIn(target)) {
            val v = SniffedVideo(target, pageTitle.ifBlank { "DeoVR 视频" }, page, "VR")
            recordMedia(v.url, v.title, v.pageUrl, forceVr = true)
            playInVr(v)
            return
        }
        statusMsg = "正在解析 DeoVR 视频…"
        scope.launch {
            val parsed = withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder().url(target).apply {
                        if (ua.isNotBlank()) header("User-Agent", ua)
                        if (cookie.isNotBlank()) header("Cookie", cookie)
                        if (page.startsWith("http")) header("Referer", page)
                    }.build()
                    deoHttpClient.newCall(req).execute().use { res ->
                        val body = res.body?.string().orEmpty()
                        if (body.trimStart().startsWith("{")) {
                            parseDeoJsonObject(JSONObject(body), pageTitle)
                        } else null
                    }
                }.getOrNull()
            }
            if (parsed != null) {
                statusMsg = ""
                val (streamUrl, taggedTitle) = parsed
                val v = SniffedVideo(streamUrl, taggedTitle, page, "VR")
                recordMedia(v.url, v.title, v.pageUrl, forceVr = true)
                playInVr(v)
            } else {
                statusMsg = "未能从该 DeoVR 链接解析出直链，请先在网页中点播放再点顶部「VR 模式」"
            }
        }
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
                    SourceChoice("VR 模式", true) { playInVr(latest) }
                    SourceChoice("小窗播放") { playInCinema(latest) }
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
                    "输入任意网页地址即可浏览；播放网页视频或打开 DeoVR 等 VR 网站时，顶部会出现「VR 模式 / 小窗播放」按钮（WebView 不支持 WebXR 网页内直接进 VR，请使用顶部「VR 模式」或 DeoVR 的 VR 链接切入原生 VR180/VR360 影院）。",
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
                                post { recordMedia(url, title, pageUrl, forceVr = false) }
                            }
                            @JavascriptInterface
                            fun onVrMedia(url: String, title: String, pageUrl: String) {
                                post { recordMedia(url, title, pageUrl, forceVr = true) }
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
                                if (u.scheme.equals("deovr", true)) {
                                    post { handleDeoDeepLink(u.toString()) }
                                    return true
                                }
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
