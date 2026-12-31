package com.pico.mydouyin.spatial.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import dev.margbug.mydouyin.tv.core.MediaCard
import dev.margbug.mydouyin.tv.core.ReadChapter
import dev.margbug.mydouyin.tv.core.ReadProgress
import kotlinx.coroutines.launch

private enum class ReaderTheme(val label: String, val bg: Color, val ink: Color, val muted: Color, val barBg: Color) {
    SEPIA("护眼纸色", Color(0xFFF3ECD8), Color(0xFF23201B), Color(0xFF6B6253), Color(0xFFE7DEC4)),
    LIGHT("柔和浅色", Color(0xFFF4F6FA), Color(0xFF161A22), Color(0xFF5A6475), Color(0xFFE6EAF2)),
    DARK("暗夜护眼", Color(0xFF151922), Color(0xFFE1E6EE), Color(0xFF94A0B4), Color(0xFF1E2432)),
}

@Composable
internal fun ReaderWorkbench(
    card: MediaCard,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { context.getSharedPreferences("spatial_reader", Context.MODE_PRIVATE) }

    var fontSp by remember { mutableIntStateOf(prefs.getInt("font_sp", 22).coerceIn(16, 32)) }
    var themeIdx by remember {
        mutableIntStateOf(
            prefs.getInt("theme_idx", if (SpatialAppStore.nightMode) 2 else 0).coerceIn(0, ReaderTheme.entries.lastIndex),
        )
    }
    val theme = ReaderTheme.entries[themeIdx]

    var itemId by remember(card.source.id, card.id) { mutableStateOf("") }
    var chapter by remember { mutableStateOf<ReadChapter?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()

    fun loadChapter(targetItemId: String) {
        val c = SpatialAppStore.client ?: run {
            error = "核心服务未就绪"
            loading = false
            return
        }
        loading = true
        error = null
        scope.launch {
            runCatching { c.chapter(card.source, card.id, targetItemId) }
                .onSuccess { ch ->
                    chapter = ch
                    itemId = ch.itemId
                    loading = false
                    scroll.scrollTo(0)
                    runCatching {
                        c.saveReadProgress(
                            card.source,
                            ReadProgress(bookId = ch.bookId.ifBlank { card.id }, itemId = ch.itemId, paragraph = 0),
                        )
                    }
                }
                .onFailure { e ->
                    loading = false
                    error = e.message ?: "读取章节失败"
                }
        }
    }

    LaunchedEffect(card.source.id, card.id) {
        loadChapter("")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(22.dp))
            .background(theme.bg)
            .border(1.dp, theme.muted.copy(alpha = 0.2f), RoundedCornerShape(22.dp)),
    ) {
        // Top Reader Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(theme.barBg)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                SourceChoice("← 返回", true, onClose)
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = chapter?.bookTitle?.ifBlank { card.title } ?: card.title,
                        style = PicoTheme.typography.titleSmall,
                        color = theme.ink,
                        maxLines = 1,
                    )
                    val ch = chapter
                    val sub = if (ch != null && ch.total > 0) {
                        "${ch.title.ifBlank { "正文" }}  ·  第 ${ch.index + 1} / ${ch.total} 章"
                    } else {
                        ch?.title?.ifBlank { card.source.fallbackLabel } ?: card.source.fallbackLabel
                    }
                    Text(sub, style = PicoTheme.typography.labelSmall, color = theme.muted, maxLines = 1)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SourceChoice("A-") {
                    fontSp = (fontSp - 2).coerceAtLeast(16)
                    prefs.edit().putInt("font_sp", fontSp).apply()
                }
                Text("${fontSp}", color = theme.ink, style = PicoTheme.typography.labelMedium)
                SourceChoice("A+") {
                    fontSp = (fontSp + 2).coerceAtMost(32)
                    prefs.edit().putInt("font_sp", fontSp).apply()
                }
                SourceChoice(theme.label) {
                    themeIdx = (themeIdx + 1) % ReaderTheme.entries.size
                    prefs.edit().putInt("theme_idx", themeIdx).apply()
                }
            }
        }

        // Body
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null -> Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("读取失败：${error}", color = theme.ink)
                    SourceChoice("重试", true) { loadChapter(itemId) }
                }
                chapter != null -> {
                    val ch = chapter!!
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scroll)
                            .padding(horizontal = 36.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Column(
                            modifier = Modifier.widthIn(max = 820.dp).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy((fontSp * 0.72f).dp),
                        ) {
                            if (ch.title.isNotBlank()) {
                                Text(
                                    text = ch.title,
                                    color = theme.ink,
                                    fontSize = (fontSp + 6).sp,
                                    lineHeight = (fontSp + 14).sp,
                                )
                                Spacer(Modifier.height(4.dp))
                            }
                            if (ch.notice.isNotBlank()) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(theme.barBg)
                                        .padding(14.dp),
                                ) {
                                    Text(ch.notice, color = theme.muted, fontSize = 15.sp)
                                }
                            }
                            if (ch.locked && ch.paragraphs.isEmpty()) {
                                Text(
                                    text = "本章暂不可读（可能需要登录或会员权限）。",
                                    color = theme.muted,
                                    fontSize = fontSp.sp,
                                    lineHeight = (fontSp * 1.65f).sp,
                                )
                            } else {
                                ch.paragraphs.filter { it.isNotBlank() }.forEach { para ->
                                    Text(
                                        text = "　　$para",
                                        color = theme.ink,
                                        fontSize = fontSp.sp,
                                        lineHeight = (fontSp * 1.68f).sp,
                                    )
                                }
                            }
                            Spacer(Modifier.height(40.dp))
                        }
                    }
                }
            }
        }

        // Bottom Chapter Navigation Bar
        val ch = chapter
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(theme.barBg)
                .padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (ch != null && ch.prevId.isNotBlank()) {
                SourceChoice("← 上一章") { loadChapter(ch.prevId) }
            } else {
                Spacer(Modifier.widthIn(min = 1.dp))
            }
            Text(
                text = if (ch != null && ch.bookStatus.isNotBlank()) ch.bookStatus else "空间阅读模式",
                style = PicoTheme.typography.labelSmall,
                color = theme.muted,
            )
            if (ch != null && ch.nextId.isNotBlank()) {
                SourceChoice("下一章 →", true) { loadChapter(ch.nextId) }
            } else {
                Text(
                    text = if (ch != null && ch.total > 0 && ch.index + 1 >= ch.total) "已到最新章" else "",
                    style = PicoTheme.typography.labelSmall,
                    color = theme.muted,
                )
            }
        }
    }
}
