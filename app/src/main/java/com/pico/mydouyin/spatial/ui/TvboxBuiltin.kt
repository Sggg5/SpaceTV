package com.pico.mydouyin.spatial.ui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

internal const val BUILTIN_TVBOX_MANIFEST="https://gitlab.com/noimank/tvbox/-/raw/main/tvboxmuti.json"
internal data class TvboxLine(val name:String,val url:String)

internal fun parseTvboxLines(body:String,base:String=BUILTIN_TVBOX_MANIFEST):List<TvboxLine> {
    require(body.toByteArray().size<=1048576) { "线路清单过大" }
    val origin=base.toHttpUrl()
    val rows=Json.parseToJsonElement(body).jsonObject["urls"]?.jsonArray ?: error("线路清单缺少 urls")
    require(rows.size in 1..200) { "线路数量不受支持" }
    return rows.mapNotNull { item ->
        runCatching {
            val obj=item.jsonObject
            val raw=obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val url=origin.resolve(raw) ?: return@runCatching null
            if(raw.isBlank() || url.scheme !in setOf("http","https") || url.username.isNotEmpty() || url.password.isNotEmpty()) return@runCatching null
            val name=obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { url.host }.take(128)
            TvboxLine(name,url.toString())
        }.getOrNull()
    }.distinctBy { it.url }.also { require(it.isNotEmpty()) { "没有可用线路" } }
}

internal fun loadBuiltinTvboxLines():List<TvboxLine> {
    val result=HppJs.request(JSONObject().put("url",BUILTIN_TVBOX_MANIFEST))
    check(result.getBoolean("ok")) { "下载失败 HTTP "+result.optInt("status") }
    return parseTvboxLines(result.getString("data"),result.getString("url"))
}
