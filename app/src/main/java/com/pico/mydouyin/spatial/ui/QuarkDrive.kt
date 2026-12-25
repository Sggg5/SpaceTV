package com.pico.mydouyin.spatial.ui

import androidx.compose.runtime.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.pico.mydouyin.spatial.player.SmbLocation
import dev.margbug.mydouyin.tv.core.MediaCard
import dev.margbug.mydouyin.tv.core.Mode
import dev.margbug.mydouyin.tv.core.PlaySession
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

internal data class QuarkEntry(val id:String,val name:String,val folder:Boolean)
internal data class QuarkPage(val entries:List<QuarkEntry>,val more:Boolean)

private fun JsonObject.str(key:String)=get(key)?.jsonPrimitive?.contentOrNull.orEmpty()
private fun JsonObject.obj(key:String)=get(key) as? JsonObject ?: JsonObject(emptyMap())

internal class DriveCookies : CookieJar {
    private val values=mutableListOf<Cookie>()
    private var closed=false
    private fun allowed(url:HttpUrl)=url.isHttps && (url.host=="quark.cn" || url.host.endsWith(".quark.cn"))
    @Synchronized override fun saveFromResponse(url:HttpUrl,cookies:List<Cookie>) {
        if(closed || !allowed(url)) return
        for(c in cookies) {
            values.removeAll { it.domain==c.domain && it.name==c.name && it.path==c.path }
            if(c.expiresAt>System.currentTimeMillis()) values.add(c)
        }
    }
    @Synchronized override fun loadForRequest(url:HttpUrl):List<Cookie> =
        if(!allowed(url)) emptyList() else values.filter { it.matches(url) && it.expiresAt>System.currentTimeMillis() }
    @Synchronized fun close() { closed=true; values.clear() }
}

internal class QuarkDrive {
    companion object {
        var current by mutableStateOf<QuarkDrive?>(null)
            private set
        const val PAN="https://pan.quark.cn/"
        private const val CAS="https://uop.quark.cn/cas/ajax/"
        private const val DRIVE="https://drive.quark.cn/1/clouddrive/"
        fun qrContent(token:String)="https://su.quark.cn/4_eMHBJ".toHttpUrl().newBuilder()
            .addQueryParameter("token",token).addQueryParameter("client_id","532")
            .addQueryParameter("ssb","weblogin").addQueryParameter("uc_param_str","")
            .addQueryParameter("uc_biz_str","S:custom|OPT:SAREA@0|OPT:IMMERSIVE@1|OPT:BACK_BTN_STYLE@0")
            .build().toString()
        fun decodePage(data:JsonObject,page:Int):QuarkPage {
            val rows=data.obj("data")["list"] as? JsonArray ?: error("无法读取目录，请重新登录")
            val entries=rows.mapNotNull {
                val f=it.jsonObject
                val id=f.str("fid")
                val name=f.str("file_name")
                val folder=f.str("dir")=="true" || f.str("file")=="false" || f.str("file_type")=="0"
                if(id.isBlank() || name.isBlank()) return@mapNotNull null
                if(!folder && f.str("category")!="1" && name.substringAfterLast('.',"").lowercase() !in SmbLocation.extensions) return@mapNotNull null
                QuarkEntry(id,name,folder)
            }.distinctBy { it.id }
            val total=data.obj("metadata").str("_total").toLongOrNull()
            return QuarkPage(entries,rows.isNotEmpty() && (total?.let { page*100L<it } ?: (rows.size==100)))
        }
        suspend fun resolve(card:MediaCard):PlaySession {
            val drive=current ?: error("请重新扫码登录夸克")
            check(card.id.startsWith(drive.prefix)) { "夸克账号已切换，请重新选片" }
            val id=card.id.removePrefix(drive.prefix)
            val data=drive.api("file/download",body=buildJsonObject { put("fids",buildJsonArray { add(id) }) })
            val link=(data["data"] as? JsonArray)?.firstOrNull()?.jsonObject?.str("download_url").orEmpty()
            val uri=runCatching { link.toHttpUrl() }.getOrNull()
            check(current===drive && uri!=null && uri.isHttps && uri.username.isEmpty() && uri.password.isEmpty()) {
                "夸克未提供可用的原画链接，请检查文件权限"
            }
            return PlaySession("library:quark:"+UUID.randomUUID(),card.source,card.id,card.title,
                author="夸克网盘",streamUrl=link,streamType="progressive")
        }
    }

    private val prefix=UUID.randomUUID().toString()+":"
    private val cookies=DriveCookies()
    private val userAgent="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val http=OkHttpClient.Builder().cookieJar(cookies).followSslRedirects(true)
        .callTimeout(18,TimeUnit.SECONDS).build()
    private val media=http.newBuilder().followSslRedirects(true).callTimeout(0,TimeUnit.SECONDS).readTimeout(30,TimeUnit.SECONDS).build()
    fun factory()=OkHttpDataSource.Factory(media).setDefaultRequestProperties(mapOf(
        "Referer" to PAN,
        "Origin" to "https://pan.quark.cn",
        "User-Agent" to userAgent,
    ))
    var placeId=prefix
        private set
    private val folders=mutableMapOf<String,QuarkFolder>()
    fun card(e:QuarkEntry,folder:QuarkFolder):MediaCard {
        folders[e.id]=folder
        return MediaCard(Mode.of("quark"),prefix+e.id,e.name,author="夸克网盘")
    }
    fun video(card:MediaCard):CloudVideo? {
        if(!card.id.startsWith(prefix)) return null
        val id=card.id.removePrefix(prefix)
        val folder=folders[id] ?: return null
        val video=quarkVideo(placeId,id,folder.id,card.title)
        val page=folder.next ?: return video
        return video.copy(nextPage={
            val result=list(folder.id,page)
            check(current===this)
            folder.next=if(result.more) page+1 else null
            result.entries.filterNot { it.folder }.map { card(it,folder) }
        })
    }
    fun close() {
        if(current===this) current=null
        cookies.close()
        http.dispatcher.cancelAll()
    }
    private suspend fun call(url:String,args:Map<String,String>,body:JsonObject?=null):JsonObject=withContext(Dispatchers.IO) {
        val b=url.toHttpUrl().newBuilder()
        args.forEach { (k,v)-> b.addQueryParameter(k,v) }
        val req=Request.Builder().url(b.build())
            .header("Referer",PAN)
            .header("Origin","https://pan.quark.cn")
            .header("User-Agent",userAgent)
            .header("Accept","application/json")
        if(body!=null) req.post(body.toString().toRequestBody("application/json".toMediaType()))
        try {
            http.newCall(req.build()).execute().use { r ->
                check(r.isSuccessful) { "夸克请求失败（HTTP ${r.code}）" }
                val bytes=checkNotNull(r.body).byteStream().readNBytes(4194305)
                check(bytes.size<=4194304)
                Json.parseToJsonElement(bytes.decodeToString()).jsonObject
            }
        } catch(e:CancellationException) { throw e }
        catch(e:IllegalStateException) { throw e }
        catch(e:Exception) { error("无法访问夸克（${e.javaClass.simpleName}${e.message?.take(60)?.let { "：$it" }.orEmpty()}）") }
    }
    private suspend fun cas(path:String,extra:Map<String,String> = emptyMap()) =
        call(CAS+path,mapOf("client_id" to "532","v" to "1.2","request_id" to UUID.randomUUID().toString())+extra)
    private suspend fun api(path:String,params:Map<String,String> = emptyMap(),body:JsonObject?=null):JsonObject {
        val result=call(DRIVE+path,mapOf("pr" to "ucpro","fr" to "pc")+params,body)
        check(result.str("code") in listOf("","0") && (result.str("status").toIntOrNull() ?: 200)<400) {
            "夸克未允许此次请求，请检查文件权限或重新扫码"
        }
        return result
    }
    suspend fun login(show:(String)->Unit) {
        val token=cas("getTokenForQrcodeLogin").obj("data").obj("members").str("token")
        check(token.isNotBlank()) { "暂时无法获取二维码" }
        show(qrContent(token))
        repeat(60) {
            delay(2000)
            val state=cas("getServiceTicketByQrcodeToken",mapOf("token" to token))
            when(state.str("status")) {
                "50004001" -> return@repeat
                "50004002" -> error("二维码已过期，请刷新")
                "2000000" -> {
                    val ticket=state.obj("data").obj("members").str("service_ticket")
                    check(ticket.isNotBlank()) { "未收到授权确认" }
                    val response=call(PAN+"account/info",mapOf("st" to ticket,"pr" to "ucpro","fr" to "pc"))
                    check(response.str("success")=="true") { "未完成登录，请重新扫码" }
                    currentCoroutineContext().ensureActive()
                    val account=response.obj("data").str("uid")
                    if(account.isNotBlank() && account!="null" && account!="0") placeId=UUID.nameUUIDFromBytes(account.toByteArray()).toString()
                    current=this
                    return
                }
                else -> error("扫码未完成，请刷新二维码")
            }
        }
        error("二维码已超时，请刷新")
    }
    suspend fun list(id:String,page:Int)=decodePage(api("file/sort",mapOf(
        "pdir_fid" to id,"_page" to page.toString(),"_size" to "100","_fetch_total" to "1",
        "_sort" to "file_type:asc,file_name:asc"
    )),page)
}


