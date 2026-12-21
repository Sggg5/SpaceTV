package com.pico.mydouyin.spatial.ui

internal enum class StereoLayout(val label:String) {
    AUTO("自动"), MONO("2D"), SBS_HALF("左右半宽"), SBS_FULL("左右全宽"), TB_HALF("上下半高"), TB_FULL("上下全高");

    val horizontal get() = this==SBS_HALF || this==SBS_FULL
    val vertical get() = this==TB_HALF || this==TB_FULL
    val paired get() = horizontal || vertical
    val half get() = this==SBS_HALF || this==TB_HALF
    fun eyeWidth(width:Int) = if(this==SBS_FULL) width/2 else width
    fun eyeHeight(height:Int) = if(this==TB_FULL) height/2 else height

    companion object {
        private val lr=Regex("(?<![a-z])(?:(?:half|full|h|f)[ ._-]?)?(?:sbs|side[ ._-]?by[ ._-]?side)(?![a-z])|左右(?:半宽|全宽)?")
        private val tb=Regex("(?<![a-z])(?:(?:half|full|h|f)[ ._-]?)?(?:tb|ou|tab|top[ ._-]?bottom|over[ ._-]?under)(?![a-z])|上下(?:半高|全高)?")
        fun hint(title:String):Int {
            val name=title.lowercase()
            return when {
                lr.containsMatchIn(name) -> StereoMatch.SBS
                tb.containsMatchIn(name) -> StereoMatch.TB
                else -> StereoMatch.UNSURE
            }
        }
        fun variant(vote:Int,width:Int,height:Int,title:String):StereoLayout {
            val ratio=width.toFloat()/height.coerceAtLeast(1)
            val token=(if(vote==StereoMatch.SBS) lr else tb).find(title.lowercase())?.value.orEmpty()
            val half=when {
                token.startsWith("h") || "半" in token -> true
                token.startsWith("f") || "全" in token -> false
                vote==StereoMatch.SBS -> ratio<2.6f
                else -> ratio>1.05f
            }
            return when(vote) {
                StereoMatch.SBS -> if(half) SBS_HALF else SBS_FULL
                StereoMatch.TB -> if(half) TB_HALF else TB_FULL
                else -> MONO
            }
        }
    }
}

internal class StereoVotes {
    private var lr=0
    private var tb=0
    private var mono=0
    fun add(vote:Int):Int {
        when(vote) {
            StereoMatch.SBS -> lr++
            StereoMatch.TB -> tb++
            StereoMatch.MONO -> mono++
        }
        return when {
            lr>=2 && lr>tb+mono -> StereoMatch.SBS
            tb>=2 && tb>lr+mono -> StereoMatch.TB
            mono>=4 && lr==0 && tb==0 -> StereoMatch.MONO
            else -> StereoMatch.UNSURE
        }
    }
}
