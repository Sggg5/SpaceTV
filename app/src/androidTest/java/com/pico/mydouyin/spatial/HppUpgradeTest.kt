package com.pico.mydouyin.spatial

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import com.pico.mydouyin.spatial.ui.*
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HppUpgradeTest {
    @Test fun isolatedUpgrade() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val dir=java.nio.file.Files.createTempDirectory(ctx.cacheDir.toPath(),"hppUpdate").toFile()
        val isolated=object:ContextWrapper(ctx) { override fun getFilesDir():File=dir }
        val list="https://example.invalid/list.json"
        val manifest="""{"plugins":[{"url":"demo.js","name":"Demo","id":"demo","version":"1.10"}]}"""
        var body=manifest
        var requests=0
        val repo=HppSources(isolated) { url ->
            requests++
            JSONObject().put("ok",true).put("url",url).put("data",body)
        }
        try {
            val old=HppSource(JSONObject("""{"id":"demo","name":"Demo","protocol":1,"version":"1.9"}"""),
                "old",JSONObject("""{"api":"保留","unknown":7}"""))
            repo.save(old)
            val links=repo.preview(list,manifestOnly=true).links
            assertEquals(1,requests)
            val update=hppCheck(mapOf(old.id to old.version),links).updates.single()
            body="""export const meta={id:"other",name:"Demo",protocol:1,version:"1.10"};export default function factory(){return {}}"""
            assertTrue(runCatching { repo.update(update) }.isFailure)
            assertEquals("old",repo.list().single().code)
            body=body.replace("other","demo")
            assertTrue(runCatching { repo.preview(list,manifestOnly=true) }.isFailure)
            repo.update(update)
            val result=repo.list().single()
            assertEquals("1.10",result.version)
            assertEquals("保留",result.settings.getString("api"))
            assertEquals(7,result.settings.getInt("unknown"))
            assertTrue(runCatching { repo.update(update) }.isFailure)
        } finally {
            repo.delete("demo")
            File(dir,"hpp").delete()
            dir.delete()
        }
    }
}
