package com.pico.mydouyin.spatial.ui

import com.pico.mydouyin.spatial.player.nextSmbIndex
import org.junit.Assert.*
import org.junit.Test

class CloudPlaybackTest {
    @Test fun quarkIdentity() {
        val original=quarkVideo("one","fid","parent","剧集.E01.mkv")
        assertEquals(original.key,quarkVideo("one","fid","moved","renamed.mkv").key)
        assertNotEquals(original.key,quarkVideo("two","fid","parent","剧集.E01.mkv").key)
        assertNotEquals(original.key,quarkVideo("one","fid2","parent","剧集.E01.mkv").key)
    }
    @Test fun quarkEpisodeOrder() {
        val a=quarkVideo("one","1","dir","剧名.S01E01.mkv")
        val b=quarkVideo("one","2","dir","剧名.S01E02.mp4")
        val other=quarkVideo("one","3","folder","剧名.S01E02.mkv")
        assertEquals(a.series,b.series)
        assertNotEquals(a.series,other.series)
        assertEquals(2,nextSmbIndex(a.path,listOf(a.path,other.path,b.path)))
        assertNull(nextSmbIndex(b.path,listOf(a.path,other.path,b.path)))
    }
    @Test fun davDifferentRootsSameFile() {
        val root="https://nas.example/dav/"
        val child=root+"shows/"
        val url=child+"E01.mkv"
        LibraryPlayback.davAccounts[root]="alice"
        LibraryPlayback.davAccounts[child]="alice"
        val a=LibraryPlayback.davVideoFor(root,url,"E01.mkv")
        val b=LibraryPlayback.davVideoFor(child,url,"E01.mkv")
        assertEquals(a.key,b.key)
        assertEquals(a.series,b.series)
        assertNotEquals(a.key,davVideo("bob",url,"E01.mkv").key)
        LibraryPlayback.davAccounts.clear()
    }
    @Test fun davSeries() {
        val first=davVideo("me","https://host/tv/1.mkv","剧名 第1集.mkv")
        val second=davVideo("me","https://host/tv/2.mkv","剧名 第2集.mkv")
        val other=davVideo("me","https://host/movie/2.mkv","剧名 第2集.mkv")
        assertEquals(first.series,second.series)
        assertNotEquals(first.series,other.series)
        assertEquals(0,nextSmbIndex(second.path,listOf(first.path,second.path),true))
    }
}
