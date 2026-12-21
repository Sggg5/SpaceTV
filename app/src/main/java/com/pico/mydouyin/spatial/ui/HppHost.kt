package com.pico.mydouyin.spatial.ui

import org.json.JSONObject
import org.json.JSONArray
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import android.util.Base64
import okhttp3.HttpUrl.Companion.toHttpUrl

/** State exists for exactly one JS evaluation on its calling thread. */
internal class HppHost {
    private val elements=ArrayList<Element>()
    private var requests=0
    private var htmlBytes=0
    private fun add(e:Element?):Int {
        if(e==null) return -1
        check(elements.size<12000)
        elements.add(e)
        return elements.lastIndex
    }
    fun invoke(p:JSONObject):ByteArray {
        val op=p.optString("__op")
        if(op.isEmpty()) {
            check(++requests<=12)
            return HppJs.request(p).toString().toByteArray()
        }
        val arg=p.optString("arg")
        val result:Any=when(op){
            "parse" -> {
                htmlBytes+=arg.length
                check(htmlBytes<=4*1024*1024)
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
                val hash=java.security.MessageDigest.getInstance(alg).digest(Base64.decode(data.getString("value"),Base64.DEFAULT))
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
}
