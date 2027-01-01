package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.*
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import dev.margbug.mydouyin.tv.core.MediaCard
import kotlinx.coroutines.*
import org.json.JSONObject

// The shelf row is a background preview: 20 s per source there, 60 s when a source is opened explicitly.
private const val RECOMMEND_TIMEOUT_SEC=20

@Composable
internal fun SourceChoice(label:String,active:Boolean=false,click:()->Unit) {
    val hoverSource=remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val shape=RoundedCornerShape(50)
    val bg=when {
        active && hovered -> Color(0xCC3B82F6)
        active -> GlassActive
        hovered -> Color.White.copy(alpha=0.22f)
        else -> GlassButton
    }
    Button(
        modifier=Modifier
            .cinemaKey(active)
            .clip(shape)
            .then(if(hovered) Modifier.border(2.dp,Color.White.copy(alpha=0.78f),shape) else Modifier)
            .hoverable(hoverSource),
        onClick=click,
        size=ButtonDefaults.Small,
        colors=ButtonDefaults.buttonColors(containerColor=bg,contentColor=if(hovered) Color.White else GlassInk),
    ) { Text(label,color=if(hovered) Color.White else GlassInk,maxLines=1,softWrap=false) }
}

@Composable
internal fun SourceIconChoice(iconRes:Int,contentDescription:String,active:Boolean=false,click:()->Unit) {
    val hoverSource=remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val shape=RoundedCornerShape(50)
    val bg=when {
        active && hovered -> Color(0xCC3B82F6)
        active -> GlassActive
        hovered -> Color.White.copy(alpha=0.22f)
        else -> GlassButton
    }
    Button(
        modifier=Modifier
            .cinemaKey(active)
            .clip(shape)
            .then(if(hovered) Modifier.border(2.dp,Color.White.copy(alpha=0.78f),shape) else Modifier)
            .hoverable(hoverSource),
        onClick=click,
        size=ButtonDefaults.Small,
        colors=ButtonDefaults.buttonColors(containerColor=bg,contentColor=if(hovered) Color.White else GlassInk),
    ) {
        Icon(
            painter=androidx.compose.ui.res.painterResource(iconRes),
            contentDescription=contentDescription,
            tint=if(hovered) Color.White else GlassInk,
            modifier=Modifier.size(20.dp)
        )
    }
}

@Composable
internal fun HppWorkbench(refresh:Int,onPlay:(MediaCard,List<MediaCard>)->Unit) {
    val context=LocalContext.current.applicationContext
    val repo=remember { HppSources(context) }
    val scope=rememberCoroutineScope()
    var installed by remember { mutableStateOf(emptyList<HppSource>()) }
    var selected by remember { mutableStateOf<HppSource?>(null) }
    var manage by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    val shelves=remember { mutableStateMapOf<String,List<MediaCard>>() }
    val subscription = remember { java.io.File(context.filesDir,"hpp-list.txt") }
    var saved by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(HppPreview()) }
    var cards by remember { mutableStateOf(emptyList<MediaCard>()) }
    var next by remember { mutableStateOf<Any?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var checkNumber by remember { mutableIntStateOf(0) }
    var manifest by remember(saved) { mutableStateOf(emptyList<HppLink>()) }
    var checking by remember(saved) { mutableStateOf(false) }
    var checkError by remember(saved) { mutableStateOf("") }
    var updating by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    val checked=remember(installed,manifest) { hppCheck(installed.associate { it.id to it.version },manifest) }
    val updates=checked.updates
    fun task(action:suspend ()->Unit) {
        if(updating) return
        job?.cancel()
        busy=true
        notice=""
        job=scope.launch {
            try { action() }
            catch(e:CancellationException){ throw e }
            catch(e:Exception){ if(isActive) notice=e.message?.take(160) ?: "操作失败" }
            finally { if(isActive) busy=false }
        }
    }
    fun browse(source:HppSource,text:String="",more:Boolean=false) {
        selected=source
        manage=false
        query=text
        val cursor=if(more) next else null
        if(!more) { cards=emptyList(); next=null }
        task {
            val result=withContext(Dispatchers.IO){ repo.browse(source,text,cursor) }
            cards=(cards+result.first).distinctBy { it.id }
            next=result.second
            if(cards.isEmpty()) notice="暂无结果，请尝试其他关键词"
        }
    }
    fun openManager() {
        job?.cancel()
        busy=false
        manage=true
        notice=""
        pending=HppPreview()
    }
    fun recommend() {
        manage=false
        selected=null
        shelves.clear()
        val sources=installed
        task {
            // Each shelf has its own queue because IDs are local to a plugin.
            val io=Dispatchers.IO.limitedParallelism(3)
            coroutineScope {
                for(src in sources) launch {
                    val videos=try {
                        // The shelf row is a background preview: keep each source short so one slow site
                        // cannot hold the whole row for a minute. Opening the source tab keeps the full budget.
                        withContext(io) {
                            repo.browse(src,"",null,RECOMMEND_TIMEOUT_SEC).first.distinctBy { it.id }
                        }
                    } catch(e:CancellationException) { throw e }
                    catch(_:Exception) { emptyList() }
                    if(isActive && videos.isNotEmpty()) shelves[src.id]=videos
                }
            }
            if(sources.isNotEmpty() && shelves.isEmpty()) notice="暂无推荐视频，请刷新或进入单个视频源搜索"
        }
    }
    fun inspect(value:String,link:HppLink?=null) {
        pending=HppPreview()
        task { pending=withContext(Dispatchers.IO){repo.preview(value,link)} }
    }
    fun save(src:HppSource) {
        task {
            installed=withContext(Dispatchers.IO){ repo.save(src); repo.list() }
            pending=HppPreview()
            input=""
            selected=src
            notice="已保存，点击「推荐」查看视频"
        }
    }
    fun updateAll() {
        if(updating || checking || busy || updates.isEmpty()) return
        val batch=updates.toList()
        updating=true
        pending=HppPreview()
        notice=""
        scope.launch {
            val failed=mutableListOf<String>()
            try {
                for((index,update) in batch.withIndex()) {
                    ensureActive()
                    progress="正在更新 ${index+1}/${batch.size}  ${update.link.name}"
                    try {
                        withContext(Dispatchers.IO) { repo.update(update) }
                        shelves.remove(update.link.id)
                    } catch(e:CancellationException) { throw e }
                    catch(_:Exception) { failed.add(update.link.name.ifBlank { update.link.id }) }
                }
                installed=withContext(Dispatchers.IO) { repo.list() }
                selected=installed.firstOrNull { it.id==selected?.id }
                notice="已更新 ${batch.size-failed.size} 个插件，保留原配置"+
                    if(failed.isEmpty()) "" else " · 失败 ${failed.size} 个，可重试 "+failed.joinToString("、").take(100)
            } finally {
                updating=false
                progress=""
            }
        }
    }
    LaunchedEffect(ready,saved,checkNumber,refresh) {
        if(!ready || saved.isBlank()) return@LaunchedEffect
        checking=true
        checkError=""
        manifest=emptyList()
        try {
            val address=saved
            manifest=withContext(Dispatchers.IO) {
                require(address.startsWith("https://"))
                repo.preview(address,manifestOnly=true).links
            }
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { checkError="检查更新失败，请检查网络和订阅清单" }
        finally { if(isActive) checking=false }
    }
    LaunchedEffect(Unit) {
        saved=withContext(Dispatchers.IO){ hppSubscription(if(subscription.exists()) subscription.readText() else null) }
        installed=withContext(Dispatchers.IO){repo.list()}
        ready=true
    }
    LaunchedEffect(refresh,ready) {
        if(ready && !manage) selected?.let { browse(it,query) } ?: recommend()
    }
    val pushedUrl=com.pico.mydouyin.spatial.util.LanQuickPush.pendingHppUrl
    LaunchedEffect(ready,pushedUrl) {
        if(ready && !pushedUrl.isNullOrBlank()) {
            manage=true
            input=pushedUrl
            pending=HppPreview()
            notice="已收到手机推送的订阅地址，点击下方「预览」即可导入"
            com.pico.mydouyin.spatial.util.LanQuickPush.pendingHppUrl=null
        }
    }
    if(updating) {
        Text(progress.ifBlank { "正在准备更新…" },color=GlassInk)
        return
    }
    if(!ready) {
        Text("正在读取视频源…",color=GlassSecondary)
        return
    }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            item { SourceChoice("推荐",!manage && selected==null) { recommend() } }
            item { SourceChoice(if(updates.isEmpty()) "管理与导入" else "管理与导入 · ${updates.size} 个更新",manage) { openManager() } }
            items(installed) { src -> SourceChoice(src.name,!manage && selected?.id==src.id){browse(src)} }
        }
        if(busy) Text(if(!manage && selected==null) "正在加载推荐…" else "正在处理…", color=GlassSecondary)
        if(notice.isNotBlank()) Text(notice,color=GlassInk)
        if(manage) {
            LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                item { Text("HGhub · HPP 1 视频源   仅导入可信插件，启用后可访问公网。",color=GlassInk) }
                if(saved.isBlank()) item {
                    Text("填写 HTTPS 清单地址，预览后保存为订阅。每次进入 HGhub 时自动检查更新。",color=GlassSecondary)
                } else item {
                    Text(when {
                        checking -> "正在检查插件更新…"
                        checkError.isNotEmpty() -> checkError
                        installed.isEmpty() -> "暂无已安装插件"
                        else -> (if(updates.isEmpty()) "未发现可用更新" else "有 ${updates.size} 个插件可更新")+
                            if(checked.skipped>0) " · ${checked.skipped} 个未匹配或版本不可比较" else ""
                    },color=GlassInk)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        SourceChoice("检查更新") { if(!checking) { notice=""; checkNumber++ } }
                        if(updates.isNotEmpty() && !busy) SourceChoice("一键更新（${updates.size}）",true) { updateAll() }
                    }
                }
                items(updates) { update ->
                    Text(update.link.name+" · "+update.from+" → "+update.link.version,color=GlassInk)
                }
                item {
                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) {
                            TextField(value=input,onValueChange={input=it;pending=HppPreview()},
                                placeholder={Text("HTTPS 插件或列表网址，也可粘贴 JS",color=GlassSecondary)},
                                singleLine=false,maxLines=3)
                        }
                        SourceChoice("预览"){inspect(input)}
                    }
                }
                if(saved.isNotBlank()) item {
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        SourceChoice("查看订阅清单") {
                            input=saved
                            if(manifest.isNotEmpty()) pending=HppPreview(links=manifest) else checkNumber++
                        }
                        SourceChoice("取消订阅") { task {
                            withContext(Dispatchers.IO) { subscription.writeText("") }
                            saved=""; pending=HppPreview(); notice="已取消订阅，保留已安装源"
                        } }
                    }
                    Text(saved,color=GlassSecondary)
                }
                if(pending.links.isNotEmpty() && input.trim().startsWith("https://") && input.trim()!=saved) item {
                    SourceChoice("保存为订阅清单") {
                        val address=input.trim()
                        task {
                            withContext(Dispatchers.IO){subscription.writeText(address)}
                            saved=address
                        }
                    }
                }
                items(pending.links) { link ->
                    SourceChoice(link.name+"  "+link.version){inspect(link.url,link)}
                }
                pending.source?.let { src ->
                    item {
                        val old=installed.firstOrNull{it.id==src.id}
                        Text(src.name+" · "+src.id+" · v"+src.version,color=GlassInk)
                        SourceChoice(if(old==null)"确认导入" else "覆盖并保留配置"){
                            save(if(old==null) src else src.copy(settings=old.settings))
                        }
                    }
                }
                items(installed,key={it.id}) { src ->
                    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            SourceChoice(src.name+" · "+src.version){browse(src)}
                            SourceChoice("删除"){
                                task {
                                    installed=withContext(Dispatchers.IO){repo.delete(src.id);repo.list()}
                                    if(selected?.id==src.id) { selected=null; cards=emptyList() }
                                }
                            }
                        }
                        val values=remember(src.id){ mutableStateMapOf<String,String>() }
                        src.fields.forEach { field ->
                            val k=field.getString("key")
                            Text(field.optString("label",k),color=GlassInk)
                            TextField(value=values[k]?:src.settings.optString(k,field.optString("default")),
                                onValueChange={values[k]=it},singleLine=true)
                        }
                        if(src.fields.isNotEmpty()) SourceChoice("保存设置"){
                            val cfg=JSONObject(src.settings.toString())
                            values.forEach{(k,v)->cfg.put(k,v)}
                            save(src.copy(settings=cfg))
                        }
                    }
                }
            }
        } else if(selected==null) {
            if(installed.isEmpty()) {
                Text("还没有视频源。导入后，这里会显示各个源的推荐视频。",color=GlassInk)
                SourceChoice("导入视频源") { openManager() }
            } else {
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(18.dp)) {
                    items(shelves.keys.toList(),key={it}) { id ->
                        val src=installed.firstOrNull { it.id==id } ?: return@items
                        val videos=shelves[id] ?: return@items
                        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            SourceChoice(src.name+"  ·  查看全部") { browse(src) }
                            LazyRow(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                items(videos,key={it.id}) { card ->
                                    MediaCardTile(card,Modifier.width(208.dp)) { onPlay(card,videos) }
                                }
                            }
                        }
                    }
                }
            }
        } else selected?.let { src ->
            var draft by remember(src.id){mutableStateOf(query)}
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) {
                    TextField(value=draft,onValueChange={draft=it},singleLine=true,
                        placeholder={Text("在 "+src.name+" 中搜索",color=GlassSecondary)})
                }
                SourceChoice("搜索"){browse(src,draft.trim())}
                SourceChoice("源首页"){draft="";browse(src)}
            }
            LazyVerticalGrid(columns=GridCells.Adaptive(205.dp),verticalArrangement=Arrangement.spacedBy(12.dp),
                horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                items(cards,key={it.id}) { card -> MediaCardTile(card){onPlay(card,cards)} }
                if(next!=null && !busy) item { SourceChoice("加载更多"){browse(src,query,true)} }
            }
        }
    }
}



