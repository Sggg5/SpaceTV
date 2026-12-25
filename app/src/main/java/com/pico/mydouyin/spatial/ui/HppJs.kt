package com.pico.mydouyin.spatial.ui

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.TimeUnit

// A separate client: never expose the core's cookies, localhost or app credentials.
object HppJs {
    private const val MAX = 2097152L
    /** Shared with ExoPlayer / image loading: no whole-call timeout, because one video stream is one call. */
    val http = OkHttpClient.Builder()
        .proxy(java.net.Proxy.NO_PROXY)
        .dns(object : Dns {
            override fun lookup(hostname: String) = InetAddress.getAllByName(hostname).filter {
                val b = it.address
                !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isSiteLocalAddress &&
                    !it.isMulticastAddress && !it.isAnyLocalAddress &&
                    (b.size == 4 && b[0].toInt() != 0 && !(b[0].toInt()==100 && b[1].toInt() in 64..127)
                        || b.size == 16 && (b[0].toInt() and 224) == 32)
            }.ifEmpty { throw java.net.UnknownHostException("仅允许公网地址") }
        })
        .addInterceptor { chain ->
            if (!chain.request().url.isHttps) throw java.io.IOException("仅支持 HTTPS")
            chain.proceed(chain.request())
        }
        .followSslRedirects(false)
        .build()
    /** Plugin bridge calls only: a single page/API request may take up to 20 s. */
    private val api = http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    init { System.loadLibrary("hppjs") }
    private external fun run(code: ByteArray, runner: ByteArray, network: Boolean, timeoutSec: Int): ByteArray?

    fun url(s: String): HttpUrl = s.toHttpUrl().also {
        require(it.isHttps && it.username.isEmpty() && it.password.isEmpty()) { "仅支持 HTTPS 公网地址" }
    }

    fun request(p: JSONObject): JSONObject {
        val u = url(p.getString("url")).newBuilder()
        p.optJSONObject("query")?.let { q -> q.keys().forEach { u.addQueryParameter(it,q.getString(it)) } }
        val builder = Request.Builder().url(u.build())
        p.optJSONObject("headers")?.let { h -> h.keys().forEach {
            if (it.lowercase() in ALLOWED_HEADERS)
                builder.header(it,h.getString(it))
        } }
        when(p.optString("method","GET").uppercase()) {
            "GET" -> Unit
            "HEAD" -> builder.head()
            "POST" -> {
                val form=p.optJSONObject("body")?.optJSONObject("form")
                if(form!=null) builder.post(FormBody.Builder().apply {
                    form.keys().forEach { add(it,form.getString(it)) }
                }.build()) else {
                    val type=builder.build().header("Content-Type") ?: "application/json"
                    builder.post(p.optString("body","").toRequestBody(type.toMediaType()))
                }
            }
            else -> error("仅支持 GET / HEAD / POST")
        }
        return api.newCall(builder.build()).execute().use { r ->
            val data = if (r.request.method.equals("HEAD", ignoreCase = true)) "" else {
                val source = checkNotNull(r.body).source()
                require(!source.request(MAX+1)) { "响应超过 2 MiB" }
                source.readUtf8()
            }
            // headers is a map, so repeated Set-Cookie lines would collapse; plugins such as youzi read setCookies.
            JSONObject().put("ok",r.isSuccessful).put("status",r.code).put("url",r.request.url.toString())
                .put("headers",JSONObject(r.headers.associate { it.first.lowercase() to it.second }))
                .put("setCookies",JSONArray(r.headers.values("Set-Cookie")))
                .put("data",data)
        }
    }

    // Headers the bundled HGhub sources actually send. There is no cookie jar or credential store here:
    // Cookie/Authorization values come only from what the plugin itself computed or received.
    private val ALLOWED_HEADERS=setOf(
        "accept","accept-language","authorization","cache-control","content-type","cookie","origin","pragma",
        "range","referer","user-agent","x-app-name","x-app-version","x-requested-with","x-time-zone"
    )

    private val host=ThreadLocal<HppHost>()
    @Suppress("unused")
    fun fetch(bytes: ByteArray): ByteArray = checkNotNull(host.get()).invoke(JSONObject(bytes.decodeToString()))

    /** @param timeoutSec whole-script budget; a single HTTP request may take up to 20 s of it. */
    fun call(code: String, action: String, args: JSONObject, timeoutSec: Int = 60): JSONObject {
        val bytes = code.toByteArray()
        require(bytes.size <= MAX) { "插件超过 2 MiB" }
        val runner = """
            import factory, {meta} from "plugin.js";
            const arg = ${args};
            const op = ${JSONObject.quote(action)};
            try {
              const settings = Object.fromEntries((meta.settings||[]).map(s=>[s.key,s.default]));
              Object.assign(settings,arg.settings||{});
              const bridge=(op,arg="",id=-1,base="")=>JSON.parse(__request(JSON.stringify({__op:op,arg,id,base}))).v;
              const el=id=>id<0?null:{
                select:s=>bridge("select",s,id).map(el),first:s=>el(bridge("first",s,id)),
                parent:()=>el(bridge("parent","",id)),next:()=>el(bridge("next","",id)),
                text:()=>bridge("text","",id),html:()=>bridge("html","",id),attr:k=>bridge("attr",k,id)
              };
              globalThis.URL=class {
                constructor(value,base){Object.assign(this,bridge("url",value,-1,base));this.searchParams={get:k=>this.query[k]??null}}
                toString(){return this.href}
              };
              const storage=new Map();
              const encode=v=>typeof v==="string"?bridge("encode",v):bridge("binary",Array.from(v));
              const decode=s=>new Uint8Array(bridge("b64",s));
              const aes=(o,v,encrypt)=>decode(bridge("aes",{mode:o.mode,padding:o.padding,key:encode(o.key),iv:encode(o.iv),value:encode(v),encrypt}));
              globalThis.setTimeout=(callback,ms,...args)=>{
                if(ms>0) throw Error("延迟任务暂不支持");
                return Promise.resolve().then(()=>callback(...args));
              };
              const hg = {
                html:{parse:s=>el(bridge("parse",s))},
                log:{warn(){},info(){},debug(){},error(){}},
                storage:{get:async k=>storage.get(k),set:async(k,v)=>{storage.set(k,v)},delete:async k=>storage.delete(k)},
                crypto:{aesEncrypt:(o,v)=>aes(o,v,true),aesDecrypt:(o,v)=>aes(o,v,false),
                  digest:(alg,v)=>new Uint8Array(typeof v==="string"?bridge("digest",{alg,text:v}):bridge("digest",{alg,value:encode(v)}))},
                codec:{base64Decode:decode,base64Encode:encode,hexEncode:v=>Array.from(v,b=>b.toString(16).padStart(2,"0")).join(""),
                  utf8Decode:v=>decodeURIComponent(Array.from(v,b=>"%"+b.toString(16).padStart(2,"0")).join("")),
                  utf8Encode:s=>new Uint8Array(Array.from(unescape(encodeURIComponent(s)),c=>c.charCodeAt(0)))},
                
                settings:{get:k=>settings[k]},
                PluginError:class extends Error{constructor(code,msg){super(msg||code);this.code=code}},
                http:{fetch:async p=>{
                  p={...p,headers:{...meta.defaultHeaders,...p.headers}};
                  if(p.body?.json!==undefined) p.body=JSON.stringify(p.body.json);
                  const r=JSON.parse(__request(JSON.stringify(p)));
                  if(p.responseType==='json') r.data=JSON.parse(r.data);
                  return r;
                }}
              };
              let result;
              if(op==='meta') result=meta;
              else {
                const plugin=await factory(hg), ctx={signal:{aborted:false,throwIfAborted(){}}};
                const page={cursor:arg.cursor??null,limit:30};
                if(op==='home') {
                  if(!plugin.home?.getSections) throw Error('此插件没有首页，请使用搜索');
                  const sections=await plugin.home.getSections(page,ctx);
                  result={items:sections.items.flatMap(s=>s.items||[]),next:sections.next};
                } else if(op==='search') {
                  if(!plugin.search?.search) throw Error('此插件不支持搜索');
                  result=await plugin.search.search({...page,query:arg.query},ctx);
                } else {
                  const d=await plugin.media.getDetail({id:arg.id},ctx);
                  const list=d.playlists?.find(l=>l.episodes?.length)||d.playlists?.[0];
                  let episodes=list?.episodes;
                  if(!episodes?.length && plugin.media.listEpisodes)
                    episodes=(await plugin.media.listEpisodes({...page,mediaId:d.id,playlistId:list?.id},ctx)).items;
                  const ep=episodes?.[arg.index||0];
                  if(!ep) throw Error('当前播放列表没有可用分集');
                  const info=await plugin.media.resolvePlayback({mediaId:d.id,episodeId:ep.id,
                    playlistId:list?.id,reason:'play',codecs:['h264','hevc']},ctx);
                  const stream=info.streams?.find(s=>s.kind!=="external" && s.format!=="html" && s.url?.startsWith('https://'));
                  if(!stream) throw Error('没有可直接播放的 HTTPS 视频流');
                  result={episodes,stream};
                }
              }
              globalThis.__out=JSON.stringify({result});
            }catch(e){globalThis.__out=JSON.stringify({error:String(e.message||e)})}
        """.trimIndent()
        host.set(HppHost())
        val raw = try { run(bytes,runner.toByteArray(),action!="meta",timeoutSec) } finally { host.remove() }
            ?: error("插件运行失败（格式不兼容或内存超限）")
        val response = JSONObject(raw.decodeToString())
        if (response.has("error")) when(val message=response.getString("error")) {
            "timeout" -> error("视频源响应超时（${timeoutSec} 秒），请稍后重试或换一个源")
            "failed" -> error("视频源没有返回结果（脚本异常或缺少运行能力）")
            else -> error(message.take(180))
        }
        return response.getJSONObject("result")
    }
}
