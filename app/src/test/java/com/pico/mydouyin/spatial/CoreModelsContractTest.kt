package com.pico.mydouyin.spatial

import dev.margbug.mydouyin.tv.core.CommentPage
import dev.margbug.mydouyin.tv.core.CompanionStatus
import dev.margbug.mydouyin.tv.core.CoreEndpoint
import dev.margbug.mydouyin.tv.core.CoreJson
import dev.margbug.mydouyin.tv.core.FeedPage
import dev.margbug.mydouyin.tv.core.Mode
import dev.margbug.mydouyin.tv.core.PlaySession
import dev.margbug.mydouyin.tv.core.QrStart
import dev.margbug.mydouyin.tv.core.StreamType
import dev.margbug.mydouyin.tv.core.TvSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreModelsContractTest {
    @Test
    fun decodesCoreEndpointAndFeedPage() {
        val endpoint = CoreJson.decodeFromString(
            CoreEndpoint.serializer(),
            """{"apiBaseUrl":"http://127.0.0.1:43210","mediaBaseUrl":"http://127.0.0.1:43210","remoteWebUrl":"http://127.0.0.1:43211","token":"abc"}""",
        )
        assertEquals("http://127.0.0.1:43210", endpoint.apiBaseUrl)
        assertEquals("abc", endpoint.token)

        val feed = CoreJson.decodeFromString(
            FeedPage.serializer(),
            """{"items":[{"source":"douyin","id":"v1","title":"Test","aspect":"9:16","isVertical":true}],"nextCursor":"c2","hasMore":true}""",
        )
        assertEquals(1, feed.items.size)
        assertEquals(Mode.DOUYIN, feed.items[0].source)
        assertTrue(feed.items[0].isVertical)
        assertTrue(feed.hasMore)
    }

    @Test
    fun decodesPlaySessionCommentsQrAndCompanion() {
        val session = CoreJson.decodeFromString(
            PlaySession.serializer(),
            """{"sessionId":"s1","source":"bili","id":"BV1xx","streamUrl":"http://127.0.0.1/v.m4s","audioUrl":"http://127.0.0.1/a.m4s","streamType":"mp4","danmaku":{"supported":true,"mode":"vod","endpoint":"/api/v1/danmaku"}}""",
        )
        assertEquals(Mode.BILI, session.source)
        assertEquals(StreamType.PROGRESSIVE, session.streamKind)
        assertTrue(session.danmaku.supported)

        val comments = CoreJson.decodeFromString(
            CommentPage.serializer(),
            """{"items":[{"id":"c1","author":"Alice","text":"Great!","likeCount":12}],"hasMore":false}""",
        )
        assertEquals("Alice", comments.items[0].author)

        val qr = CoreJson.decodeFromString(
            QrStart.serializer(),
            """{"sessionId":"q1","qrUrl":"https://example.com/qr","pollIntervalSec":2}""",
        )
        assertEquals("q1", qr.sessionId)

        val comp = CoreJson.decodeFromString(
            CompanionStatus.serializer(),
            """{"paired":true,"online":true,"peerName":"MacBook"}""",
        )
        assertTrue(comp.paired)

        val settings = CoreJson.decodeFromString(TvSettings.serializer(), """{}""")
        assertTrue(settings.danmakuEnabled)
    }
}
