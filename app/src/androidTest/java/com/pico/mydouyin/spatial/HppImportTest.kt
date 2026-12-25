package com.pico.mydouyin.spatial

import androidx.test.platform.app.InstrumentationRegistry
import com.pico.mydouyin.spatial.ui.HppSources
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.security.MessageDigest
import java.io.File
import kotlinx.coroutines.runBlocking

class HppImportTest {
    @Test fun builtinTvboxLinesLoad() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("builtinTvbox")=="yes")
        val lines=com.pico.mydouyin.spatial.ui.loadBuiltinTvboxLines()
        check(lines.isNotEmpty())
        check(lines.all { it.url.startsWith("https://") || it.url.startsWith("http://") })
    }
    @Test fun builtInManifestLoads() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("builtinManifest")=="yes")
        val repo=HppSources(InstrumentationRegistry.getInstrumentation().targetContext)
        val links=repo.preview(com.pico.mydouyin.spatial.ui.BUILTIN_HPP_MANIFEST,manifestOnly=true).links
        check(links.isNotEmpty())
        check(links.all { it.url.startsWith("https://raw.githubusercontent.com/poisonhs/HGhub-Plugin/") })
    }
    @Test fun verifiedImport() {
        val args=InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("importVerified")=="yes")
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val repo=HppSources(context)
        val address=checkNotNull(args.getString("manifest"))
        val link=repo.preview(address).links.single { it.id==args.getString("source") }
        val src=checkNotNull(repo.preview(link.url,link).source)
        val hash=MessageDigest.getInstance("SHA-256").digest(src.code.toByteArray()).joinToString(""){"%02x".format(it)}
        check(hash==args.getString("sha"))
        val list=File(context.filesDir,"hpp-list.txt")
        check(!list.exists() || list.readText().trim()==address)
        check(repo.list().none { it.id==src.id })
        val home=repo.browse(src,"",null).first
        val search=repo.browse(src,"西游",null).first
        check(home.isNotEmpty() && search.isNotEmpty())
        repo.save(src)
        list.writeText(address)
        check(repo.list().any { it.id==src.id })
        val session=runBlocking { repo.resolve(search.first(),0) }
        check(session.streamUrl.startsWith("https://"))
        android.util.Log.i("HppImport","saved="+src.id+" home="+home.size+" search="+search.size+" stream="+session.streamType)
    }
}
