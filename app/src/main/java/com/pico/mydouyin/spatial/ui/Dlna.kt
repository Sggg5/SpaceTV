package com.pico.mydouyin.spatial.ui

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.w3c.dom.Node
import java.net.*
import java.util.concurrent.TimeUnit

internal data class MediaServer(val key:String,val name:String,val control:HttpUrl,val service:String)
internal data class DlnaItem(val id:String,val name:String,val url:String?=null,val episode:Int?=null,val series:String="")
internal data class DlnaPage(val items:List<DlnaItem>,val consumed:Int,val total:Int)

internal object Dlna {
    private val client=OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
        .callTimeout(9,TimeUnit.SECONDS).build()
    private val serviceType=Regex("urn:schemas-upnp-org:service:ContentDirectory:[0-9]+")
    private fun Node.children()=generateSequence(firstChild) { it.nextSibling }.filter { it.nodeType==Node.ELEMENT_NODE }
    private fun Node.value(tag:String)=children().firstOrNull { it.localName==tag }?.textContent?.trim().orEmpty()
    private fun Node.attr(key:String)=attributes?.getNamedItem(key)?.nodeValue.orEmpty()
    private fun read(request:Request):ByteArray=client.newCall(request).execute().use { response ->
        check(response.isSuccessful)
        response.body!!.byteStream().readNBytes(4194305)
    }
    fun location(packet:String,peer:String):HttpUrl? {
        val url=packet.lineSequence().firstOrNull { it.substringBefore(':').trim().equals("location",true) }
            ?.substringAfter(':')?.trim()?.toHttpUrlOrNull() ?: return null
        return url.takeIf { it.host==peer && it.username.isEmpty() && it.password.isEmpty() }
    }
    private fun HttpUrl.local(link:String)=resolve(link)?.takeIf {
        it.host==host && it.username.isEmpty() && it.password.isEmpty() && link.isNotBlank()
    }
    fun describe(url:HttpUrl,bytes:ByteArray):MediaServer? {
        val root=LibraryFiles.xml(bytes).documentElement
        val base=url.local(root.value("URLBase")) ?: url
        val device=root.children().firstOrNull { it.localName=="device" } ?: return null
        val list=(device as org.w3c.dom.Element).getElementsByTagNameNS("*","service")
        for(i in 0 until list.length) {
            val service=list.item(i)
            val type=service.value("serviceType")
            if(!serviceType.matches(type)) continue
            val control=base.local(service.value("controlURL")) ?: continue
            return MediaServer(device.value("UDN").ifBlank { url.toString() },
                device.value("friendlyName").ifBlank { url.host },control,type)
        }
        return null
    }
    private fun search(context:Context):Set<HttpUrl> {
        val wifi=context.applicationContext.getSystemService(WifiManager::class.java)
        val lock=wifi?.createMulticastLock("dlna.discovery")
        val urls=linkedSetOf<HttpUrl>()
        try {
            lock?.acquire()
            DatagramSocket().use { socket ->
                socket.soTimeout=350
                val addr=InetAddress.getByName("239.255.255.250")
                for(target in listOf("device:MediaServer:1","service:ContentDirectory:1")) {
                    val request="M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: urn:schemas-upnp-org:$target\r\n\r\n"
                    val data=request.toByteArray()
                    socket.send(DatagramPacket(data,data.size,addr,1900))
                }
                val end=System.nanoTime()+3000000000L
                val buf=ByteArray(8192)
                while(System.nanoTime()<end && urls.size<24) {
                    val p=DatagramPacket(buf,buf.size)
                    try { socket.receive(p) } catch(_:SocketTimeoutException) { continue }
                    if(!p.address.isSiteLocalAddress && !p.address.isLinkLocalAddress) continue
                    location(String(buf,0,p.length),p.address.hostAddress ?: continue)?.let { urls.add(it) }
                }
            }
        } finally { if(lock?.isHeld==true) lock.release() }
        return urls
    }
    suspend fun discover(context:Context)=withContext(Dispatchers.IO) {
        search(context).map { url -> async {
            runCatching { describe(url,read(Request.Builder().url(url).build())) }.getOrNull()
        } }.awaitAll().filterNotNull().distinctBy { it.key }
    }

    fun parse(server:MediaServer,bytes:ByteArray):DlnaPage {
        val response=LibraryFiles.xml(bytes).getElementsByTagNameNS("*","BrowseResponse").item(0)
            ?: error("无目录响应")
        val result=response.value("Result")
        val entries=if(result.isEmpty()) emptyList() else LibraryFiles.xml(result.toByteArray()).documentElement.children().toList()
        val items=entries.mapNotNull { node ->
            val id=node.attr("id").ifEmpty { return@mapNotNull null }
            val title=node.value("title").ifBlank { id }
            if(node.localName=="container") return@mapNotNull DlnaItem(id,title)
            val resources=node.children().filter { it.localName=="res" }.toList()
            val video=resources.firstOrNull { it.attr("protocolInfo").contains(":video/",true) }
                ?: resources.firstOrNull { node.value("class").contains("videoItem") && !it.attr("protocolInfo").contains(":image/") }
                ?: return@mapNotNull null
            val url=server.control.local(video.textContent.trim()) ?: return@mapNotNull null
            val episode=node.value("episodeNumber").toIntOrNull()?.takeIf { it in 1..9999 }
            DlnaItem(id,title,url.toString(),episode,node.value("seriesTitle").replace('/','／'))
        }
        return DlnaPage(items,response.value("NumberReturned").toIntOrNull() ?: entries.size,
            response.value("TotalMatches").toIntOrNull() ?: 0)
    }

    fun browse(server:MediaServer,id:String,start:Int):DlnaPage {
        val safe=id.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
        val body="""<?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
            <s:Body><u:Browse xmlns:u="${server.service}"><ObjectID>$safe</ObjectID>
            <BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter><StartingIndex>$start</StartingIndex>
            <RequestedCount>100</RequestedCount><SortCriteria/></u:Browse></s:Body></s:Envelope>"""
        val req=Request.Builder().url(server.control).header("SOAPACTION","\"${server.service}#Browse\"")
            .post(body.toRequestBody("text/xml; charset=utf-8".toMediaType())).build()
        return parse(server,read(req))
    }
}


