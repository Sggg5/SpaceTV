package com.pico.mydouyin.spatial.ui

import android.net.Uri
import android.content.Intent
import okhttp3.HttpUrl.Companion.toHttpUrl
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import dev.margbug.mydouyin.tv.core.MediaCard
import kotlinx.coroutines.CancellationException
import okhttp3.Credentials

@Composable
internal fun DriveBrowser(address:String,change:(String)->Unit,refresh:Int,add:(String)->Unit,
                          play:(MediaCard,List<MediaCard>)->Unit) {
    val context=androidx.compose.ui.platform.LocalContext.current.applicationContext
    var page by remember { mutableStateOf(if(address.isBlank()) 0 else 2) }
    val quark=page==1
    fun open(intent:Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { android.widget.Toast.makeText(context,"无法打开登录页面，请检查系统浏览器",android.widget.Toast.LENGTH_LONG).show() }
    }
    var mount by remember { mutableStateOf(if(address.isBlank()) "夸克" else "") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var warning by remember(address) { mutableStateOf(false) }
    var placeId by remember { mutableStateOf("") }
    var stack by remember { mutableStateOf(emptyList<String>()) }
    var message by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    val root=stack.firstOrNull()
    val path=stack.lastOrNull()
    if(root==null || path==null) {
        Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(9.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                SourceChoice("夸克网盘",page==0) { page=0; message="" }
                SourceChoice("OpenList",quark) { page=1; message="" }
                SourceChoice("其他 WebDAV",page==2) { page=2; message="" }
            }
            if(page==0) {
                QuarkBrowser(refresh,play)
                return@Column
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)) {
            Text(if(quark) "先在 NAS 或电脑的 OpenList 上挂载夸克。这里填写 OpenList 地址及账号，不要填写夸克密码。"
                else "填写 WebDAV 目录和服务账号。",color=GlassInk)
            TextField(address,change,singleLine=true,placeholder={Text(if(quark) "https://服务器 或 http://192.168.1.10:5244" else "https://服务器/dav/电影/",color=GlassSecondary)})
            if(quark) {
                Text("挂载目录（与 OpenList 中的名字一致，留空可浏览根目录）",color=GlassInk)
                TextField(mount,{mount=it},singleLine=true,placeholder={Text("例如 夸克网盘/电影",color=GlassSecondary)})
            }
            TextField(user,{user=it},singleLine=true,placeholder={Text("服务账号（公开目录可留空）",color=GlassSecondary)})
            Text("服务密码 · 只在本次运行期间保留",color=GlassInk)
            BasicTextField(password,{password=it},Modifier.fillMaxWidth().background(GlassButton,RoundedCornerShape(16.dp)).padding(16.dp),
                textStyle=TextStyle(color=GlassInk,fontSize=20.sp),singleLine=true,
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),visualTransformation=PasswordVisualTransformation())
            val http=address.trim().startsWith("http:",true)
            if(http) {
                Text("HTTP 会明文传输服务账号和密码。优先使用 HTTPS。",color=GlassInk)
                SourceChoice("允许在可信局域网内使用 HTTP",warning) { warning=!warning }
            }
            if(quark) {
                SourceChoice("打开 OpenList 管理页扫码") {
                    try {
                        val service=mountAddress(address,false,"").toHttpUrl()
                        if(!service.isHttps && !warning) message="请先确认局域网连接方式"
                        else {
                            val base=service.encodedPath.trimEnd('/').removeSuffix("/dav")
                            val admin=service.newBuilder().encodedPath(base+"/@manage/storages").build()
                            open(Intent(Intent.ACTION_VIEW,Uri.parse(admin.toString())))
                        }
                    } catch(_:Exception) { message="请先填写 OpenList 服务地址" }
                }
                Text("在管理页添加夸克 TV 存储并保存，扫码确认后停用再启用该存储。回到此处连接相同的挂载目录。",color=GlassSecondary)
            }
            if(message.isNotEmpty()) Text(message,color=GlassInk)
            SourceChoice("连接并浏览",true) {
                try {
                    val target=mountAddress(address,quark,mount)
                    if(target.startsWith("http:") && !warning) message="请确认局域网连接方式"
                    else {
                        if(user.isNotBlank()) LibraryPlayback.credentials[target]=Credentials.basic(user,password,Charsets.UTF_8)
                        else LibraryPlayback.credentials.remove(target)
                        LibraryPlayback.davAccounts[target]=user
                        password=""
                        placeId="dav_"+java.util.UUID.nameUUIDFromBytes((target+"\n"+user).toByteArray())
                        val saved=FilePlaces(context,placeId).last()
                        stack=saved?.path?.takeIf { it.firstOrNull()==target && it.all { p -> p.startsWith(target) } } ?: listOf(target)
                    }
                } catch(_:Exception) { message="请使用 HTTPS 或局域网 IPv4 地址，不要在网址中包含密码和参数" }
            }
        }
        }
        return
    }
    val places=rememberPlaces(placeId)
    var entries by remember(path,refresh,retry) { mutableStateOf<List<LibraryFiles.Entry>?>(null) }
    LaunchedEffect(path,refresh,retry) {
        message="正在读取目录…"
        try {
            entries=LibraryFiles.browseDav(root,path)
            places.save(FilePlace(root,stack,path))
            message=if(entries.isNullOrEmpty()) "当前目录没有视频或子文件夹" else ""
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) {
            message=when(e.message) {
                "WebDAV 返回 401","WebDAV 返回 403" -> "请检查服务账号、密码和 WebDAV 权限"
                "WebDAV 返回 404" -> "未找到目录，请检查挂载名称或留空重试"
                else -> "无法读取目录，请检查服务地址、网络及 WebDAV 配置"
            }
        }
    }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            SourceChoice("更换连接") { stack=emptyList(); message="" }
            if(stack.size>1) SourceChoice("上一级") { stack=stack.dropLast(1) }
            SourceChoice("刷新") { retry++ }
            if(entries!=null) SourceChoice("加入资源库",true) {
                LibraryPlayback.credentials[root]?.let { LibraryPlayback.credentials[path]=it }
                    ?: LibraryPlayback.credentials.remove(path)
                LibraryPlayback.davAccounts[path]=LibraryPlayback.davAccounts[root].orEmpty()
                add(path)
            }
        }
        FavoriteBar(places) { place ->
            if(place.server==root && place.path.all { it.startsWith(root) }) {
                stack=place.path
                if(place.file.startsWith(root)) {
                    val card=LibraryPlayback.card(Film(root,place.file,place.name,place.name,"",loadSiblings=true))
                    play(card,listOf(card))
                }
            }
        }
        Text(Uri.decode(path),color=GlassSecondary,maxLines=2)
        if(message.isNotEmpty()) Text(message,color=GlassInk)
        val files=entries.orEmpty()
        LazyVerticalGrid(GridCells.Adaptive(205.dp),Modifier.weight(1f),state=savedGrid(places.prefs,path),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            items(files,key={it.path}) { file ->
                Column(Modifier.fillMaxWidth().background(GlassButton,RoundedCornerShape(18.dp)).gazeHoverHighlight(RoundedCornerShape(18.dp)).clickable {
                    if(file.dir) stack=stack+file.path
                    else {
                        val queue=files.filterNot { it.dir }.map { LibraryPlayback.card(Film(root,it.path,it.name,it.name,"")) }
                        play(queue.first { it.title==file.name },queue)
                    }
                }.padding(16.dp)) {
                    val resume=if(file.dir) null else com.pico.mydouyin.spatial.player.SmbProgress.label(context,LibraryPlayback.davVideoFor(root,file.path,file.name).key)
                    Text(if(file.dir) "文件夹" else resume ?: "▶  "+file.name.substringAfterLast('.').uppercase(),color=GlassSecondary)
                    Text(file.name,color=GlassInk,maxLines=3)
                    val mark=FilePlace(root,if(file.dir) stack+file.path else stack,file.name,if(file.dir) "" else file.path)
                    SourceChoice(if(mark in places.favorites) "★ 已收藏" else "☆ 收藏") { places.toggle(mark) }
                }
            }
        }
    }
}




