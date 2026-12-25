package com.pico.mydouyin.spatial.ui

import org.junit.Assert.*
import org.junit.Test

class HppUpdatesTest {
    @Test fun builtInSubscriptionPreservesChoice() {
        assertEquals(BUILTIN_HPP_MANIFEST,hppSubscription(null))
        assertEquals("",hppSubscription(""))
        assertEquals("https://example.com/list.json",hppSubscription(" https://example.com/list.json "))
    }
    @Test fun versionOrder() {
        assertTrue(compareHppVersions("1.10","1.9.9")!!>0)
        assertEquals(0,compareHppVersions("v1.0.0+build","1"))
        assertTrue(compareHppVersions("1.0","1.0-rc.2")!!>0)
        assertTrue(compareHppVersions("1.0-beta.10","1.0-beta.2")!!>0)
        assertNull(compareHppVersions("latest","1.0"))
    }
    @Test fun installedOnly() {
        val local=mapOf("a" to "1","b" to "2","c" to "1","d" to "3","e" to "2","f" to "2")
        fun entry(id:String,version:String)=HppLink("",id,id,version)
        val check=hppCheck(local,listOf(entry("a","2"),entry("b","1"),entry("c","1.0"),
            entry("d","4"),entry("d","5"),entry("e",""),entry("new","1")))
        assertEquals(listOf("a"),check.updates.map { it.link.id })
        assertEquals(3,check.skipped)
    }
}
