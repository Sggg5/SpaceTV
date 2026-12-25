package com.pico.mydouyin.spatial

import com.pico.mydouyin.spatial.ui.HppJs
import org.json.JSONObject
import org.junit.Test

/** Diagnostic probes for the HPP runtime bridge budgets; read HppProbe lines from logcat. */
class HppRuntimeProbeTest {
    private fun log(s:String) = android.util.Log.i("HppProbe", s)
    private fun run(name:String, code:String, action:String="home", args:JSONObject=JSONObject(), timeout:Int=60) {
        val t=System.currentTimeMillis()
        val r=runCatching { HppJs.call(code, action, args, timeout) }
        val ms=System.currentTimeMillis()-t
        log("$name|${ms}ms|"+(r.exceptionOrNull()?.message ?: "OK "+r.getOrNull()?.toString()?.take(200)))
    }

    @Test fun probes() {
        val budget = """
            export const meta={id:'probe.a',name:'Probe',version:'1.0.0',protocol:1};
            export default hg=>({home:{async getSections(){
              let last='';
              for(let i=0;i<80;i++){ try{ await hg.http.fetch({url:'https://127.0.0.1/x'}); }catch(e){ last=String(e.message||e); } }
              throw new Error('LAST:'+last);
            }}});
        """.trimIndent()
        run("budget", budget)

        val never = """
            export const meta={id:'probe.b',name:'Probe',version:'1.0.0',protocol:1};
            export default hg=>({home:{getSections(){ return new Promise(()=>{}); }}});
        """.trimIndent()
        run("timeout", never, timeout=2)

        val broken = """
            export const meta={id:'probe.c',name:'Probe',version:'1.0.0',protocol:1};
            export default hg=>({home:{async getSections(){ throw new Error('boom'); }}});
        """.trimIndent()
        run("plugin-error", broken)

        val bad = "export const meta = {"
        run("bad-script", bad)

        // Proof-of-work style hashing: 10k sha1 calls used to exhaust the old 8192 bridge budget.
        val pow = """
            export const meta={id:'probe.d',name:'Probe',version:'1.0.0',protocol:1};
            export default hg=>({home:{async getSections(){
              const t=Date.now(); let ok=0;
              for(let i=0;i<10000;i++){ const d=hg.crypto.digest('sha1','abc'+i); if(d.length===20 && d[0]===(i&255)) ok++; }
              return {items:[{id:'x',type:'movie',title:'ok='+ok+' ms='+(Date.now()-t)}],next:null};
            }}});
        """.trimIndent()
        run("pow-10k", pow)
    }
}
