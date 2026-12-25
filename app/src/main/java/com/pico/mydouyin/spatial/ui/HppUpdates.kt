package com.pico.mydouyin.spatial.ui

internal const val BUILTIN_HPP_MANIFEST="https://raw.githubusercontent.com/poisonhs/HGhub-Plugin/main/manifest/manifest.json"
internal fun hppSubscription(stored:String?):String = stored?.trim() ?: BUILTIN_HPP_MANIFEST

internal data class HppUpdate(val link:HppLink,val from:String)
internal data class HppCheck(val updates:List<HppUpdate>,val skipped:Int)

private val versionPattern=Regex("""[vV]?(\d+(?:\.\d+)*)(?:-([a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*))?(?:\+[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*)?""")

// Null means the versions cannot safely be ordered.
internal fun compareHppVersions(left:String,right:String):Int? {
    fun parse(value:String)=value.trim().takeIf { it.length in 1..64 }?.let { versionPattern.matchEntire(it) }?.groupValues
    val a=parse(left) ?: return null
    val b=parse(right) ?: return null
    val x=a[1].split('.')
    val y=b[1].split('.')
    for(i in 0 until maxOf(x.size,y.size)) {
        val cmp=x.getOrElse(i){"0"}.toBigInteger().compareTo(y.getOrElse(i){"0"}.toBigInteger())
        if(cmp!=0) return cmp
    }
    if(a[2].isEmpty() || b[2].isEmpty()) return a[2].isEmpty().compareTo(b[2].isEmpty())
    val p=a[2].split('.')
    val q=b[2].split('.')
    for(i in 0 until minOf(p.size,q.size)) {
        val m=p[i].toBigIntegerOrNull()
        val n=q[i].toBigIntegerOrNull()
        val cmp=when {
            m!=null && n!=null -> m.compareTo(n)
            m!=null -> -1
            n!=null -> 1
            else -> p[i].compareTo(q[i])
        }
        if(cmp!=0) return cmp
    }
    return p.size.compareTo(q.size)
}

internal fun hppCheck(installed:Map<String,String>,links:List<HppLink>):HppCheck {
    val byId=links.groupBy { it.id }
    var skipped=0
    val updates=installed.mapNotNull { (id,from) ->
        val link=byId[id]?.singleOrNull()
        val cmp=link?.let { compareHppVersions(it.version,from) }
        if(link==null || cmp==null) {
            skipped++
            null
        } else if(cmp>0) HppUpdate(link,from) else null
    }
    return HppCheck(updates,skipped)
}
