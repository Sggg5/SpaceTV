package com.pico.mydouyin.spatial

import com.pico.mydouyin.spatial.ui.LibraryFiles
import org.junit.Assert.*
import org.junit.Test
import com.pico.mydouyin.spatial.ui.QuarkDrive
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import com.pico.mydouyin.spatial.ui.mountAddress

class LibraryFilesTest {
    @Test fun nfo() {
        val data="""<movie><title>测试影片</title><num>AB-123</num><year>2025</year><actor><name>小天</name></actor><genre>自然</genre><tag>VR</tag></movie>"""
        val (title,tags)=LibraryFiles.metadata(data.toByteArray())
        assertEquals("测试影片",title)
        for(field in listOf("AB-123","2025","小天","自然","VR")) assertTrue(field in tags)
        assertTrue(runCatching { LibraryFiles.metadata("<!DOCTYPE movie><movie/>".toByteArray()) }.isFailure)
    }
    @Test fun directChildrenOnly() {
        val root="https://example.org/dav/"
        val paths=listOf("/dav/","/dav/%E7%94%B5%E5%BD%B1/","/dav/test.mp4","https://other.example/dav/b.mp4","/dav/sub/test.mp4","/dav/%2Fbad.mp4","/elsewhere/")
        val data="<d:multistatus xmlns:d='DAV:'>"+paths.joinToString("") {
            val type=if(it.endsWith("/")) "<d:collection/>" else ""
            "<d:response><d:href>$it</d:href><d:propstat><d:prop><d:resourcetype>$type</d:resourcetype></d:prop></d:propstat></d:response>"
        }+"</d:multistatus>"
        val entries=LibraryFiles.davEntries(root,data.toByteArray())
        assertEquals(listOf("电影","test.mp4"),entries.map { it.name })
        assertTrue(entries.first().dir)
        assertFalse(entries.last().dir)
    }
    @Test fun quarkMount() {
        val root="http://192.168.1.10:5244"
        assertEquals("$root/dav/",mountAddress(root,true,""))
        assertEquals("$root/dav/%E5%A4%B8%E5%85%8B/VR/",mountAddress(root,true,"夸克/VR"))
        assertEquals("$root/dav/videos/",mountAddress("$root/dav/",true,"videos"))
        assertEquals("https://example.org/doc/",mountAddress("https://example.org/doc",false,"夸克"))
        for(bad in listOf("http://example.org","http://8.8.8.8","https://u:p@example.org")) {
            assertTrue(runCatching { mountAddress(bad,true,"") }.isFailure)
        }
        assertTrue(runCatching { mountAddress(root,true,"../other") }.isFailure)
    }
    @Test fun nativeQrAndDirectory() {
        val qr=QuarkDrive.qrContent("demo +/=").toHttpUrl()
        assertEquals("su.quark.cn",qr.host)
        assertEquals("demo +/=",qr.queryParameter("token"))
        val data=Json.parseToJsonElement("""{"metadata":{"_total":101},"data":{"list":[
            {"fid":"a","file_name":"目录","file":false},
            {"fid":"b","file_name":"测试.MKV","file":true},
            {"fid":"c","file_name":"photo.jpg","file":true},
            {"fid":"d","file_name":"测试.MKV","file":true}]}}""").jsonObject
        val first=QuarkDrive.decodePage(data,1)
        assertEquals(listOf("a","b","d"),first.entries.map { it.id })
        assertTrue(first.entries.first().folder)
        assertTrue(first.more)
        assertFalse(QuarkDrive.decodePage(data,2).more)
    }
}
