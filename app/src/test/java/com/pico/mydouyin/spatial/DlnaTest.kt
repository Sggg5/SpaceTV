package com.pico.mydouyin.spatial.ui

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class DlnaTest {
    private val url="http://192.168.1.5:8200/root.xml".toHttpUrl()
    private fun server()=Dlna.describe(url,"""<root xmlns="urn:schemas-upnp-org:device-1-0"><device>
        <friendlyName>客厅 NAS</friendlyName><UDN>uuid:server</UDN>
        <serviceList><service><serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType>
        <controlURL>/ctl</controlURL></service></serviceList></device></root>""".toByteArray())!!
    @Test fun discovery() {
        val packet="HTTP/1.1 200 OK\r\nLOCATION: $url\r\n"
        assertEquals(url,Dlna.location(packet,url.host))
        assertNull(Dlna.location(packet,"192.168.1.6"))
        assertEquals("客厅 NAS",server().name)
        assertEquals("/ctl",server().control.encodedPath)
    }
    @Test fun directory() {
        val soap="""<Envelope><BrowseResponse><Result><![CDATA[<DIDL-Lite xmlns:dc="urn:dc">
        <container id="1"><dc:title>剧集</dc:title></container>
        <item id="2"><dc:title>影片</dc:title><res protocolInfo="http-get:*:video/mp4:*">/video.mp4</res></item>
        <item id="3"><res protocolInfo="http-get:*:audio/mp3:*">/audio</res></item>
        <item id="4"><res protocolInfo="http-get:*:video/mp4:*">http://other/video</res></item>
        </DIDL-Lite>]]></Result><NumberReturned>4</NumberReturned><TotalMatches>9</TotalMatches></BrowseResponse></Envelope>"""
        val page=Dlna.parse(server(),soap.toByteArray())
        assertEquals(4,page.consumed)
        assertEquals(9,page.total)
        assertEquals(listOf("剧集","影片"),page.items.map { it.name })
        assertEquals("http://192.168.1.5:8200/video.mp4",page.items.last().url)
    }
    @Test fun favoriteRecovery() {
        val place=FilePlace("uuid:server",listOf("1","分类/2"),"测试 影片","abc")
        assertEquals(place,FilePlace.decode(place.encode()))
        assertNull(FilePlace.decode("broken"))
    }

    @Test fun stableIdentity() {
        val a=DlnaFolder(server(),"shows",null)
        val b=DlnaFolder(server().copy(control="http://192.168.1.7:8200/ctl".toHttpUrl()),"shows",null)
        val video=DlnaItem("item/3","剧名.E03","http://192.168.1.5/v?token=a")
        val first=a.film(video)
        val second=b.film(video.copy(url="http://192.168.1.7/v?token=b"))
        assertEquals(first.key,second.key)
        assertEquals(dlnaProgressKey(server().key,video.id),"dlna/"+second.key)
        assertNotEquals(first.key,dlnaKey("other",video.id))
        assertNotEquals(first.key,dlnaKey(server().key,"item/4"))
    }
    @Test fun episodeQueue() {
        val dir=DlnaFolder(server(),"shows",100)
        val other=DlnaFolder(server(),"extras",null)
        val rows=listOf(dir.path("剧.E10"),dir.path("剧.E01"),other.path("剧.E02"),dir.path("剧.E02"))
        assertEquals(3,com.pico.mydouyin.spatial.player.nextSmbIndex(rows[1],rows))
        assertNull(com.pico.mydouyin.spatial.player.nextSmbIndex(rows[0],rows))
        assertEquals(dir.series("剧.E01"),dir.series("剧.E02"))
        assertNotEquals(dir.series("剧.E01"),other.series("剧.E02"))
        dir.accept(100,DlnaPage(emptyList(),100,201))
        assertEquals(200,dir.next)
        dir.accept(200,DlnaPage(emptyList(),1,201))
        assertNull(dir.next)
    }
    @Test fun metadataSeries() {
        val dir=DlnaFolder(server(),"shows",null)
        val first=dir.film(DlnaItem("1","开端","http://192.168.1.5/a",1,"同一部剧"))
        val second=dir.film(DlnaItem("2","重逢","http://192.168.1.5/b",2,"同一部剧"))
        assertEquals(dir.series(first.name),dir.series(second.name))
        assertEquals(2,com.pico.mydouyin.spatial.player.episodeOrder(second.name))
    }
}

