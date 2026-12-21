package com.pico.mydouyin.spatial.player

private val episodeMarker=Regex("""(?i)s\d{1,3}[ ._-]*e\d{1,4}(?!\d)|第\s*[零〇一二三四五六七八九十百两\d]+\s*[集话話回]|(?:^|(?<=[^a-z]))(?:ep?|episode)[ ._-]*\d{1,4}(?!\d)|(?<![a-z0-9])\d{1,2}x\d{1,3}(?!\d)""")
private val numbered=Regex("""(?:^|[ ._\-\[])\d{2,3}]?$""")

internal fun episodeToken(name:String):MatchResult? {
    val stem=name.replace(Regex("""(?i)\.(mkv|mp4|avi|ts|m4v|webm|mov|m2ts|flv|mpg|mpeg)$"""),"").trim()
    return episodeMarker.find(stem) ?: numbered.find(stem)
}

internal fun seriesForFile(folder:String,name:String):String? {
    val stem=name.trim()
    val marker=episodeToken(name) ?: return null
    val title=stem.take(marker.range.first).trim(' ','.','-','_','[','【','(').lowercase()
    if(title.isEmpty() && folder.isEmpty()) return null
    return folder+"\n"+title
}

internal fun compatibleTrack(wanted:String?,available:List<String>):String? {
    if(wanted==null) return null
    if(wanted in available) return wanted
    val fields=wanted.substringBeforeLast('#').split('|')
    if(fields.size<5) return null
    val language=fields.first().lowercase()
    val label=fields.drop(1).dropLast(3).joinToString("|")
    val known=language !in setOf("","null","und")
    val named=label.isNotBlank() && label!="null"
    if(!known && !named) return null
    val target=subtitleRank(language,label)
    return available.mapNotNull { key ->
        val parts=key.substringBeforeLast('#').split('|')
        if(parts.size<5) return@mapNotNull null
        val name=parts.drop(1).dropLast(3).joinToString("|")
        val lang=parts.first().lowercase()
        val sameName=named && name.equals(label,true)
        if(parts.last()!=fields.last()) return@mapNotNull null
        val rank=subtitleRank(lang,name)
        if(!(known && lang==language) && !(target<3 && rank==target) && !(sameName && !known)) return@mapNotNull null
        if(target<3 && rank<3 && target!=rank && target!=1 && rank!=1) return@mapNotNull null
        key to ((if(sameName) 8 else 0)+(if(rank==target) 4 else 0)+
            (if(parts[parts.size-2]==fields[fields.size-2]) 2 else 0)+(if(lang==language) 1 else 0))
    }.maxByOrNull { it.second }?.first
}

internal fun matchingFile(label:String,files:List<SubtitleFile>):String? {
    val language=label.substringBeforeLast(" · ")
    return (files.firstOrNull { it.label==label } ?:
        files.firstOrNull { it.label.substringBeforeLast(" · ")==language })?.name
}


