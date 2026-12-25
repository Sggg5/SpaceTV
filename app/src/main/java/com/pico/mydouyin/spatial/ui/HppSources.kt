package com.pico.mydouyin.spatial.ui

import android.content.Context
import android.util.AtomicFile
import dev.margbug.mydouyin.tv.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.util.UUID

internal data class HppSource(val meta: JSONObject, val code: String, val settings: JSONObject) {
    val id = meta.getString("id")
    val name = meta.getString("name")
    val version = meta.getString("version")
    init {
        require(meta.optInt("protocol")==1 && id.matches(Regex("[a-zA-Z0-9_-][a-zA-Z0-9._-]{0,127}")) &&
            name.isNotBlank() && name.length <= 128 && version.length <= 64) { "仅支持 HPP 1 视频源" }
    }
    val fields get() = meta.optJSONArray("settings").objects().filter { it.optString("type")=="text" && it.optString("key").isNotBlank() }.take(32)
}
internal data class HppLink(val url:String, val name:String, val id:String, val version:String)
internal data class HppPreview(val source:HppSource? = null, val links:List<HppLink> = emptyList())
internal fun JSONArray?.objects() = (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }

internal class HppSources(context: Context,private val download:(String)->JSONObject={
    HppJs.request(JSONObject().put("url",it))
}) {
    private val dir = File(context.filesDir,"hpp")
    private fun file(id:String):AtomicFile {
        require(id.matches(Regex("[a-zA-Z0-9_-][a-zA-Z0-9._-]{0,127}")))
        return AtomicFile(File(dir,"$id.json"))
    }
    private fun read(id:String): HppSource {
        val obj = JSONObject(file(id).readFully().decodeToString())
        return HppSource(obj.getJSONObject("meta"),obj.getString("code"),obj.getJSONObject("settings"))
    }
    fun list() = dir.listFiles().orEmpty().filter { it.extension=="json" }.mapNotNull {
        runCatching { read(it.nameWithoutExtension) }.getOrNull()
    }.sortedBy { it.name }

    fun save(source:HppSource) = synchronized(writeLock) {
        dir.mkdirs()
        val f = file(source.id)
        val out = f.startWrite()
        try {
            out.write(JSONObject().put("meta",source.meta).put("code",source.code)
                .put("settings",source.settings).toString().toByteArray())
            f.finishWrite(out)
        } catch(e:Exception) { f.failWrite(out); throw e }
    }
    fun delete(id:String) = synchronized(writeLock) { file(id).delete() }

    private companion object { val writeLock=Any() }

    fun update(update:HppUpdate) {
        val link=update.link
        val source=checkNotNull(preview(link.url,link).source)
        synchronized(writeLock) {
            val old=read(link.id)
            check(old.id==source.id && old.version==update.from &&
                (compareHppVersions(source.version,old.version) ?: 0)>0) { "本地版本已变化，请重新检查" }
            val replacement=source.copy(settings=old.settings)
            try {
                save(replacement)
                val result=read(old.id)
                check(result.version==source.version && result.code==source.code &&
                    result.settings.toString()==old.settings.toString())
            } catch(e:Exception) {
                save(old)
                throw e
            }
        }
    }

    fun preview(input:String, expected:HppLink?=null,manifestOnly:Boolean=false):HppPreview {
        var body = input.trim().removePrefix("\uFEFF")
        var base = ""
        if(body.startsWith("https://",true)) {
            val r = download(body)
            check(r.getBoolean("ok")) { "下载失败 HTTP "+r.optInt("status") }
            base = r.getString("url")
            body = r.getString("data").removePrefix("\uFEFF").trim()
        }
        require(body.isNotEmpty()) { "请填写 HTTPS 地址或粘贴插件代码" }
        if(body.startsWith("{")) {
            require(expected==null && body.toByteArray().size<=1048576) { "列表格式或大小不支持" }
            val entries=JSONObject(body).getJSONArray("plugins")
            require(entries.length() in 1..500) { "列表需包含 1–500 个插件" }
            val links=entries.objects().mapNotNull { entry ->
                val path=entry.optString("url")
                val url=if(base.isEmpty()) path else HppJs.url(base).resolve(path)?.toString().orEmpty()
                if(!url.startsWith("https://")) null else HppLink(url,entry.optString("name",path),
                    entry.optString("id"),entry.optString("version"))
            }
            require(links.isNotEmpty()) { "未找到 HTTPS 插件地址" }
            return HppPreview(links=links)
        }
        require(!manifestOnly) { "订阅地址未返回插件清单" }
        val src=HppSource(HppJs.call(body,"meta",JSONObject()),body,JSONObject())
        require(expected==null || ((expected.id.isBlank() || expected.id==src.id) &&
            (expected.version.isBlank() || expected.version==src.version))) { "插件与列表的 ID 或版本不一致" }
        return HppPreview(source=src)
    }

    fun browse(src:HppSource, query:String, cursor:Any?, timeoutSec:Int=60):Pair<List<MediaCard>,Any?> {
        val response=HppJs.call(src.code,if(query.isBlank()) "home" else "search",
            JSONObject().put("query",query).put("cursor",cursor).put("settings",src.settings),timeoutSec)
        val cards=response.optJSONArray("items").objects().take(150).map { row ->
            val raw=row.optJSONObject("cover")?.optString("url") ?: row.optString("cover")
            MediaCard(source=Mode.of("hghub"),id=row.getString("id"),title=row.getString("title"),
                author=src.name,subtitle=row.optString("subtitle"),cover=raw.takeIf { it.startsWith("https://") }.orEmpty(),
                extra=buildJsonObject { put("hppId",src.id) })
        }
        return cards to response.opt("next")?.takeUnless { it==JSONObject.NULL || it=="" }
    }

    suspend fun resolve(card:MediaCard, index:Int):PlaySession = withContext(Dispatchers.IO) {
        val src=read(card.extra.getValue("hppId").jsonPrimitive.content)
        val response=HppJs.call(src.code,"play",JSONObject().put("id",card.id).put("index",index).put("settings",src.settings))
        val stream=response.getJSONObject("stream")
        val url=HppJs.url(stream.getString("url"))
        val episodes=response.getJSONArray("episodes").objects().mapIndexed { i,e ->
            Episode(index=i,id=e.getString("id"),title=e.optString("label","第 ${i+1} 集"))
        }
        val headers=stream.optJSONObject("headers")
        // Stream headers come from the plugin itself (e.g. youzi passes a guest Cookie for its own CDN).
        val allowed=listOf("referer","origin","user-agent","accept","cookie")
        val format=stream.optString("format").takeUnless { it.isBlank() || it=="auto" } ?: url.encodedPath.substringAfterLast('.')
        PlaySession(sessionId="hpp:"+UUID.randomUUID(), source=card.source,id=card.id,
            title=card.title,author=src.name,cover=card.cover,episodes=episodes,currentEpisodeIndex=index,
            streamUrl=url.toString(),streamType=format,
            headers=headers?.keys()?.asSequence()?.filter { it.lowercase() in allowed }?.associateWith {
                headers.getString(it).also { value -> require(value.all { c -> c.code in 32..126 }) }
            }.orEmpty())
    }
}


