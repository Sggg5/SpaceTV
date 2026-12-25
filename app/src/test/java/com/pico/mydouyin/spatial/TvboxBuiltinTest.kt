package com.pico.mydouyin.spatial.ui

import org.junit.Assert.*
import org.junit.Test

class TvboxBuiltinTest {
    @Test fun parsesLinesAndRejectsInvalidAddresses() {
        val lines=parseTvboxLines("""{"urls":[{"name":"本地清单","url":"../source.json"},{"name":"HTTP","url":"http://example.com/tv"},{"name":"bad","url":"file:///etc/passwd"},{"name":"duplicate","url":"http://example.com/tv"}]}""")
        assertEquals(2,lines.size)
        assertEquals("https://gitlab.com/noimank/tvbox/-/raw/source.json",lines[0].url)
        assertEquals("http://example.com/tv",lines[1].url)
    }
}
