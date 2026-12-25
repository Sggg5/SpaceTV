package com.pico.mydouyin.spatial.ui

import org.json.JSONObject
import org.json.JSONArray
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import android.util.Base64
import okhttp3.HttpUrl.Companion.toHttpUrl

/** State exists for exactly one JS evaluation on its calling thread. */
internal class HppHost(private val requestBudget: Int = DEFAULT_REQUESTS) {
    private val elements=ArrayList<Element>()
    private var requests=0
    private var htmlBytes=0
    private fun add(e:Element?):Int {
        if(e==null) return -1
        if(elements.size>=MAX_ELEMENTS) error("DOM 节点超过上限（$MAX_ELEMENTS 个）")
        elements.add(e)
        return elements.lastIndex
    }
    fun invoke(p:JSONObject):ByteArray {
        val op=p.optString("__op")
        if(op.isEmpty()) {
            if(++requests>requestBudget) error("HTTP 请求超过上限（$requestBudget 次）")
            return HppJs.request(p).toString().toByteArray()
        }
        val arg=p.optString("arg")
        val result:Any=when(op){
            "parse" -> {
                htmlBytes+=arg.length
                if(htmlBytes>MAX_HTML_BYTES) error("解析的页面总量超过 ${MAX_HTML_BYTES/1048576} MiB")
                add(Jsoup.parse(arg))
            }
            "url" -> {
                val url=if(p.optString("base").isBlank()) arg.toHttpUrl()
                    else checkNotNull(p.getString("base").toHttpUrl().resolve(arg))
                JSONObject().put("href",url.toString()).put("hostname",url.host)
                    .put("pathname",url.encodedPath).put("origin",url.resolve("/")!!.toString().dropLast(1))
                    .put("query",JSONObject(url.queryParameterNames.associateWith { url.queryParameter(it) }))
            }
            "b64" -> {
                require(arg.length<=262144)
                val data=Base64.decode(arg,Base64.DEFAULT)
                JSONArray(data.map{it.toInt() and 255})
            }
            "binary" -> {
                val a=p.getJSONArray("arg")
                require(a.length()<=131072)
                Base64.encodeToString(ByteArray(a.length()){a.getInt(it).toByte()},Base64.NO_WRAP)
            }
            "digest" -> {
                val data=p.getJSONObject("arg")
                val alg=when(data.getString("alg").lowercase()) {
                    "md5" -> "MD5"
                    "sha1" -> "SHA-1"
                    "sha256" -> "SHA-256"
                    else -> error("Unknown digest")
                }
                // String input (proof-of-work hashing) skips the base64 round trip: one bridge hop per hash.
                val input=if(data.has("text")) data.getString("text").toByteArray(Charsets.UTF_8)
                    else Base64.decode(data.getString("value"),Base64.DEFAULT)
                val hash=java.security.MessageDigest.getInstance(alg).digest(input)
                JSONArray(hash.map { it.toInt() and 255 })
            }
            "aes" -> {
                val data=p.getJSONObject("arg")
                require(data.getString("mode")=="cbc" && data.getString("padding")=="pkcs7")
                fun unpack(key:String)=Base64.decode(data.getString(key),Base64.DEFAULT)
                val cipher=javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(if(data.getBoolean("encrypt")) javax.crypto.Cipher.ENCRYPT_MODE else javax.crypto.Cipher.DECRYPT_MODE,
                    javax.crypto.spec.SecretKeySpec(unpack("key"),"AES"),javax.crypto.spec.IvParameterSpec(unpack("iv")))
                Base64.encodeToString(cipher.doFinal(unpack("value")),Base64.NO_WRAP)
            }
            "encode" -> Base64.encodeToString(arg.toByteArray(),Base64.NO_WRAP)
            else -> {
                val node=elements[p.getInt("id")]
                require(arg.length<512 && !arg.contains(":matches",true) && !arg.contains(":has(",true))
                when(op){
                    "select" -> JSONArray(node.select(arg).take(1500).map(::add))
                    "first" -> add(node.selectFirst(arg))
                    "parent" -> add(node.parent())
                    "next" -> add(node.nextElementSibling())
                    "text" -> node.text()
                    "html" -> node.html()
                    "attr" -> node.attr(arg)
                    else -> error("unknown DOM operation")
                }
            }
        }
        return JSONObject().put("v",result).toString().toByteArray()
    }

    // Sized for the bundled HGhub plugins: home pages fetch one page per shelf (some sources need 15-30),
    // and a few poll each item. Script-level timeout (HppJs.call) is the real guard; these caps only stop runaway loops.
    companion object {
        const val DEFAULT_REQUESTS = 64
        const val MAX_HTML_BYTES = 8*1024*1024
        const val MAX_ELEMENTS = 24000
    }
}
