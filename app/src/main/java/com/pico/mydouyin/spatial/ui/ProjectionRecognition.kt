package com.pico.mydouyin.spatial.ui

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot

internal data class ProjectionGuess(val projection:Projection,val eyes:Int=StereoMatch.UNSURE,val fov:Int=180)

internal object ProjectionRecognition {
    private val fish=Regex("""fish[ _.-]?eye|鱼眼|魚眼|(?:^|[^a-z])(?:mkx|rf)(?:180|190|200|220)(?!\d)""")
    private val half=Regex("""(?:vr|sbs|3d|lr|tb|ou)[ _.-]*180(?!\d)|(?<!\d)180[ _.-]*(?:vr|°|度|sbs|lr|tb|ou|3d|半球)|半球全景""")
    private val full=Regex("""(?:vr|sbs|3d|lr|tb|ou)[ _.-]*360(?!\d)|(?<!\d)360[ _.-]*(?:vr|°|度|sbs|lr|tb|ou|3d|全景)|全景360|equirectangular[ _.-]*360""")
    private val angle=Regex("""(?<!\d)(190|200|220)(?!\d)""")
    private val mono=Regex("""(?<![a-z])mono(?![a-z])|单眼|单目""")
    private val lr=Regex("""(?<![a-z])lr(?![a-z])""")
    private val number=Regex("""(?:^|[ _.-])(180|360)(?=\.(?:mkv|mp4|webm|mov|m4v)(?:\s|$))""")

    fun name(title:String):ProjectionGuess? {
        val s=title.lowercase()
        val projection=when {
            fish.containsMatchIn(s) -> Projection.FISH
            full.containsMatchIn(s) -> Projection.FULL
            half.containsMatchIn(s) -> Projection.HALF
            number.find(s)?.groupValues?.get(1)=="180" -> Projection.HALF
            number.containsMatchIn(s) -> Projection.FULL
            else -> return null
        }
        val eyes=when {
            mono.containsMatchIn(s) -> StereoMatch.MONO
            lr.containsMatchIn(s) -> StereoMatch.SBS
            else -> StereoLayout.hint(s)
        }
        return ProjectionGuess(projection,eyes,if(projection==Projection.FISH) angle.find(s)?.value?.toInt() ?: 180 else 180)
    }

    // Spherical Video V2: equi has four unsigned 0.32 crop fractions after version/flags.
    // Arbitrary mesh data (mshp) is not evidence of a particular field of view.
    fun metadata(data:ByteArray?):ProjectionGuess? {
        if(data==null || data.size !in 28..4194304) return null
        val b=ByteBuffer.wrap(data)
        val wrapped=b.getInt(4)==0x70726f6a
        val limit=if(wrapped) b.getInt(0) else data.size
        if(limit !in 28..data.size) return null
        var i=if(wrapped) 8 else 0
        while(i+8<=limit) {
            val length=b.getInt(i)
            if(length !in 8..(limit-i)) return null
            if(b.getInt(i+4)==0x65717569 && length>=28 && b.get(i+8).toInt()==0) {
                fun crop(offset:Int)=(b.getInt(i+offset).toLong() and 0xffffffffL)/4294967296.0
                if(crop(12)+crop(16)>.04) return null
                val left=crop(20)
                val right=crop(24)
                return when {
                    left+right<.02 -> ProjectionGuess(Projection.FULL)
                    abs(left-.25)<.02 && abs(right-.25)<.02 -> ProjectionGuess(Projection.HALF)
                    else -> null
                }
            }
            i+=length
        }
        return null
    }

    fun pixels(gray:FloatArray,w:Int,h:Int,aspect:Float,stereo:Int):ProjectionGuess? {
        if(w<96 || h<96 || gray.size!=w*h || aspect<=0f) return null
        // Test each eye in normalized coordinates, including dual circular lenses.
        fun both(eyes:Int,kind:Projection):Boolean {
            val ew=if(eyes==StereoMatch.SBS) w/2 else w
            val eh=if(eyes==StereoMatch.TB) h/2 else h
            val ratio=aspect*(ew.toFloat()/w)/(eh.toFloat()/h)
            val target=if(kind==Projection.FULL) 2f else 1f
            if(abs(ratio/target-1f)>.055f) return false
            return (0..if(eyes==StereoMatch.MONO) 0 else 1).all { index ->
                val start=if(index==0) 0 else if(eyes==StereoMatch.SBS) ew else eh*w
                fun p(x:Int,y:Int)=gray[start+y*w+x]
                if(kind==Projection.FISH) {
                    var dark=0; var outside=0; var bright=0; var inside=0
                    for(y in 0 until eh step 3) for(x in 0 until ew step 3) {
                        val r=hypot((2f*x+1)/ew-1,(2f*y+1)/eh-1)
                        if(r>1.035f) { outside++; if(p(x,y)<24) dark++ }
                        if(r in .78f.. .93f) { inside++; if(p(x,y)>36) bright++ }
                    }
                    dark>outside*.965 && bright>inside*.6
                } else {
                    // A spherical image compresses horizontal detail at both poles.
                    fun texture(y:Int):Float {
                        var sum=0f
                        for(x in 4 until ew step 2) sum+=abs(p(x,y)-p(x-4,y))
                        return sum*2/ew
                    }
                    val middle=(2..6).map { texture(eh*it/8) }.average()
                    if(middle<9.0) return@all false
                    for(y in intArrayOf(1,eh-2)) {
                        if(texture(y)>middle*.4) return@all false
                        if((0 until ew step 4).map { p(it,y) }.average()<26) return@all false
                    }
                    if(kind==Projection.HALF) return@all eyes!=StereoMatch.MONO
                    var seam=0f; var interior=0f
                    for(y in eh/5 until 4*eh/5) {
                        seam+=abs(p(0,y)-p(ew-1,y))
                        interior+=abs(p(ew/4,y)-p(ew*3/4,y))
                    }
                    interior>eh*10 && seam<interior*.32
                }
            }
        }
        for(eyes in intArrayOf(StereoMatch.SBS,StereoMatch.TB,StereoMatch.MONO)) {
            if(both(eyes,Projection.FISH)) return ProjectionGuess(Projection.FISH,eyes)
        }
        val eyes=if(stereo==StereoMatch.SBS || stereo==StereoMatch.TB) stereo else StereoMatch.MONO
        if(both(eyes,Projection.FULL)) return ProjectionGuess(Projection.FULL,eyes)
        if(eyes!=StereoMatch.MONO && both(eyes,Projection.HALF)) return ProjectionGuess(Projection.HALF,eyes)
        return null
    }
}
