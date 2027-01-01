package com.pico.mydouyin.spatial.ui

import android.content.res.AssetManager
import com.pico.mydouyin.spatial.player.VideoColor
import android.graphics.SurfaceTexture
import android.opengl.EGL14.*
import android.opengl.GLES20.*
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Surface
import com.taobao.android.mnn.MNNNetNative.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

private const val W = 320
private const val H = 192
private const val N = W * H
private const val EDGE_GRID = 32

/** Owns the decoder input. The caller owns the PICO output surface. */
internal class StereoRenderer(
    private val assets: AssetManager,
    private val target: Surface,
    private val ready: (Surface) -> Unit,
    private val fallback: () -> Unit,
    private val packedMode: Int = 0,
    private val cinema: CinemaFrame? = null,
    private val videoColor: () -> VideoColor,
    private val onPresented: (() -> Unit)? = null
) {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("StereoGL").apply { start() }
    private val gl = Handler(thread.looper)
    private val worker = Executors.newSingleThreadExecutor()
    private val rifeWorker = Executors.newSingleThreadExecutor()
    @Volatile private var rifeSession: com.pico.mydouyin.spatial.player.RifeSession? = null
    @Volatile private var rifeInitStarted = false
    @Volatile private var rifeFailed = false
    @Volatile private var rifeBusy = false
    private val rifeIn0 = ByteBuffer.allocateDirect(W * H * 4)
    private val rifeIn1 = ByteBuffer.allocateDirect(W * H * 4)
    private val rifeOut = ByteBuffer.allocateDirect(W * H * 4)
    private var rifeFlip = 0
    private var rifeFrames = 0
    private var rifeTex = 0
    // Live Qualcomm QuickSRNetSmall (150 KB) 4x AI super-resolution state.
    private val srWorker = Executors.newSingleThreadExecutor()
    @Volatile private var srSession: com.pico.mydouyin.spatial.player.QuickSr? = null
    @Volatile private var srInitStarted = false
    @Volatile private var srFailed = false
    @Volatile private var srBusy = false
    @Volatile private var srHasTexture = false
    private val srIn = ByteBuffer.allocateDirect(com.pico.mydouyin.spatial.player.QuickSr.IN_W * com.pico.mydouyin.spatial.player.QuickSr.IN_H * 4)
    private val srOut = ByteBuffer.allocateDirect(com.pico.mydouyin.spatial.player.QuickSr.OUT_W * com.pico.mydouyin.spatial.player.QuickSr.OUT_H * 4)
    private var srTex = 0
    // Real-time Robust Video Matting (RVM MobileNetV3 ONNX) foreground alpha state.
    private val rvmWorker = Executors.newSingleThreadExecutor()
    @Volatile private var rvmSession: com.pico.mydouyin.spatial.player.RvmSession? = null
    @Volatile private var rvmInitStarted = false
    @Volatile private var rvmFailed = false
    @Volatile private var rvmBusy = false
    @Volatile private var rvmHasTexture = false
    private var lastRvmMs = 0L
    private val rvmIn = ByteBuffer.allocateDirect(com.pico.mydouyin.spatial.player.RvmMatting.PLANE * 4)
    private val rvmOut = ByteBuffer.allocateDirect(com.pico.mydouyin.spatial.player.RvmMatting.PLANE)
    private var rvmFbo = 0
    private var rvmTex = 0
    private var rvmTexW = 0
    private var rvmTexH = 0
    @Volatile private var closed = false
    private var display = EGL_NO_DISPLAY
    private var context = EGL_NO_CONTEXT
    private var window = EGL_NO_SURFACE
    private var decoder: Surface? = null
    private var source: SurfaceTexture? = null
    private var program = 0
    private val matrix = FloatArray(16)
    private val vertices = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder())
        .asFloatBuffer().apply { put(floatArrayOf(-1f,-1f, 1f,-1f, -1f,1f, 1f,1f)); rewind() }
    private val pixels = ByteBuffer.allocateDirect(N * 4)
    private val map = ByteBuffer.allocateDirect(N)
    private val cropGrid = ByteBuffer.allocateDirect(EDGE_GRID * EDGE_GRID * 4)
    private var lastCropMs = 0L
    private val crop = floatArrayOf(0f, 0f, 1f, 1f)
    private var newest = 1
    private var depthTime = 0L
    private var frameId = 0L
    private var outputWidth = 0
    private var outputHeight = 0
    private var sampleFbo = 0
    private var lastTimestamp = Long.MIN_VALUE
    private var busy = true
    private var hasDepth = false
    private var lastSample = 0L
    private var model: DepthModel? = null

    private var correction=EyeCorrection()
    // Lazy OpenGL ES MEMC 2x frame interpolation state (zero overhead when disabled).
    private var interpProgram = 0
    private var interpFbo = 0
    private val interpTex = IntArray(2)
    private var interpW = 0
    private var interpH = 0
    private var interpIdx = 0
    private var interpFrames = 0
    private var interpPrevTime = 0L
    private var interpIntervalMs = 33.3f
    private var interpPending: Runnable? = null

    private fun releaseInterp() {
        interpPending?.let { gl.removeCallbacks(it) }
        interpPending = null
        if (interpFbo != 0) { glDeleteFramebuffers(1, intArrayOf(interpFbo), 0); interpFbo = 0 }
        if (interpTex[0] != 0) { glDeleteTextures(2, interpTex, 0); interpTex[0] = 0; interpTex[1] = 0 }
        if (interpProgram != 0) { glDeleteProgram(interpProgram); interpProgram = 0 }
        if (rifeTex != 0) { glDeleteTextures(1, intArrayOf(rifeTex), 0); rifeTex = 0 }
        interpW = 0; interpH = 0; interpFrames = 0; interpPrevTime = 0L; rifeFrames = 0
    }

    private fun ensureInterp() {
        val targetW = outputWidth.coerceAtMost(1920).coerceAtLeast(64)
        val targetH = (cinema?.height ?: outputHeight).coerceAtMost(1080).coerceAtLeast(64)
        if (interpProgram != 0 && interpW == targetW && interpH == targetH) return
        releaseInterp()
        interpW = targetW
        interpH = targetH
        val p = glCreateProgram()
        fun compile(type: Int, src: String) {
            val s = glCreateShader(type)
            glShaderSource(s, src)
            glCompileShader(s)
            val st = IntArray(1)
            glGetShaderiv(s, GL_COMPILE_STATUS, st, 0)
            check(st[0] == 1) { glGetShaderInfoLog(s) }
            glAttachShader(p, s)
            glDeleteShader(s)
        }
        compile(GL_VERTEX_SHADER, """
            attribute vec2 position;
            varying highp vec2 uv;
            void main(){ uv=position*0.5+0.5; gl_Position=vec4(position,0.,1.); }
        """)
        compile(GL_FRAGMENT_SHADER, """
            precision highp float;
            varying vec2 uv;
            uniform sampler2D prevTex;
            uniform sampler2D currTex;
            uniform vec2 texel;
            uniform float t;
            float luma(vec3 c){ return dot(c,vec3(.2126,.7152,.0722)); }
            float patchErr(vec2 p, vec2 mv){
                vec3 a0=texture2D(prevTex,clamp(p-mv,0.,1.)).rgb;
                vec3 b0=texture2D(currTex,clamp(p+mv,0.,1.)).rgb;
                vec3 a1=texture2D(prevTex,clamp(p-mv+vec2(texel.x*2.,0.),0.,1.)).rgb;
                vec3 b1=texture2D(currTex,clamp(p+mv+vec2(texel.x*2.,0.),0.,1.)).rgb;
                vec3 a2=texture2D(prevTex,clamp(p-mv+vec2(0.,texel.y*2.),0.,1.)).rgb;
                vec3 b2=texture2D(currTex,clamp(p+mv+vec2(0.,texel.y*2.),0.,1.)).rgb;
                return abs(luma(a0)-luma(b0))+abs(luma(a1)-luma(b1))+abs(luma(a2)-luma(b2));
            }
            void main(){
                vec3 c0=texture2D(prevTex,uv).rgb;
                vec3 c1=texture2D(currTex,uv).rgb;
                float staticDiff=abs(luma(c0)-luma(c1));
                // Fast exit for stationary regions or hard scene cuts.
                if(staticDiff<.012){ gl_FragColor=vec4(mix(c0,c1,t),1.); return; }
                if(staticDiff>.42){ gl_FragColor=vec4(c1,1.); return; }
                vec2 step1=texel*6.;
                vec2 bestMv=vec2(0.);
                float bestErr=patchErr(uv,bestMv);
                for(int j=-1;j<=1;j++) for(int i=-1;i<=1;i++){
                    if(i==0 && j==0) continue;
                    vec2 mv=vec2(float(i),float(j))*step1;
                    float e=patchErr(uv,mv);
                    if(e<bestErr){ bestErr=e; bestMv=mv; }
                }
                // Local refinement around best coarse motion vector.
                vec2 step2=texel*2.5;
                vec2 baseMv=bestMv;
                for(int j=-1;j<=1;j++) for(int i=-1;i<=1;i++){
                    if(i==0 && j==0) continue;
                    vec2 mv=baseMv+vec2(float(i),float(j))*step2;
                    float e=patchErr(uv,mv);
                    if(e<bestErr){ bestErr=e; bestMv=mv; }
                }
                vec3 warpedPrev=texture2D(prevTex,clamp(uv-bestMv*(2.*t),0.,1.)).rgb;
                vec3 warpedCurr=texture2D(currTex,clamp(uv+bestMv*(2.*(1.-t)),0.,1.)).rgb;
                vec3 mc=mix(warpedPrev,warpedCurr,t);
                // Blend back cleanly when motion residual is high (occlusion/uncertainty).
                float conf=1.-smoothstep(.08,.36,bestErr/3.);
                vec3 outRgb=mix(mix(c0,c1,t),mc,conf);
                gl_FragColor=vec4(outRgb,1.);
            }
        """)
        glLinkProgram(p)
        val st = IntArray(1)
        glGetProgramiv(p, GL_LINK_STATUS, st, 0)
        check(st[0] == 1) { glGetProgramInfoLog(p) }
        interpProgram = p
        glGenTextures(2, interpTex, 0)
        for (i in 0..1) {
            glActiveTexture(GL_TEXTURE3 + i)
            glBindTexture(GL_TEXTURE_2D, interpTex[i])
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, interpW, interpH, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        }
        glActiveTexture(GL_TEXTURE0)
        val fb = IntArray(1)
        glGenFramebuffers(1, fb, 0)
        interpFbo = fb[0]
        glUseProgram(interpProgram)
        val pos = glGetAttribLocation(interpProgram, "position")
        glEnableVertexAttribArray(pos)
        glVertexAttribPointer(pos, 2, GL_FLOAT, false, 0, vertices)
        glUseProgram(program)
        val mainPos = glGetAttribLocation(program, "position")
        glEnableVertexAttribArray(mainPos)
        glVertexAttribPointer(mainPos, 2, GL_FLOAT, false, 0, vertices)
    }

    private fun drawInterpFrame(tVal: Float, drawGlow: Boolean) {
        val prevTex = interpTex[1 - interpIdx]
        val currTex = interpTex[interpIdx]
        val movieH = cinema?.height ?: outputHeight
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        if (drawGlow && cinema != null) {
            val eyes = if (packedMode == 9 || packedMode == 10) 2 else 1
            glUseProgram(program)
            val mainPos = glGetAttribLocation(program, "position")
            glEnableVertexAttribArray(mainPos)
            glVertexAttribPointer(mainPos, 2, GL_FLOAT, false, 0, vertices)
            glUniform2f(glGetUniformLocation(program, "screenHalf"), cinema.x, cinema.y)
            glUniform1f(glGetUniformLocation(program, "glow"), correction.glow)
            glUniform1i(glGetUniformLocation(program, "glowStyle"), correction.glowStyle)
            glUniform1f(glGetUniformLocation(program, "edgeFeather"), correction.edgeFeather)
            glUniform1f(glGetUniformLocation(program, "videoScale"), (cinema.height + VIDEO_GUARD).toFloat() / cinema.height)
            glUniform1i(glGetUniformLocation(program, "lightPacking"), packedMode)
            repeat(eyes) { eye ->
                glUniform1i(glGetUniformLocation(program, "cinemaEye"), eye)
                glViewport(eye * cinema.width, cinema.height + VIDEO_GUARD, LIGHT_SIZE, LIGHT_SIZE)
                glUniform1i(glGetUniformLocation(program, "mode"), 7)
                glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
            }
        }
        glViewport(0, 0, outputWidth, movieH)
        glUseProgram(interpProgram)
        val pos = glGetAttribLocation(interpProgram, "position")
        glEnableVertexAttribArray(pos)
        glVertexAttribPointer(pos, 2, GL_FLOAT, false, 0, vertices)
        glActiveTexture(GL_TEXTURE3)
        glBindTexture(GL_TEXTURE_2D, prevTex)
        glUniform1i(glGetUniformLocation(interpProgram, "prevTex"), 3)
        glActiveTexture(GL_TEXTURE4)
        glBindTexture(GL_TEXTURE_2D, currTex)
        glUniform1i(glGetUniformLocation(interpProgram, "currTex"), 4)
        glUniform2f(glGetUniformLocation(interpProgram, "texel"), 1f / interpW, 1f / interpH)
        glUniform1f(glGetUniformLocation(interpProgram, "t"), tVal)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        glActiveTexture(GL_TEXTURE0)
        glUseProgram(program)
        val mainPos = glGetAttribLocation(program, "position")
        glEnableVertexAttribArray(mainPos)
        glVertexAttribPointer(mainPos, 2, GL_FLOAT, false, 0, vertices)
        check(glGetError() == GL_NO_ERROR && eglSwapBuffers(display, window))
    }

    private fun renderInterpReal(scheduledId: Long) {
        if (closed || !correction.interp || frameId != scheduledId || interpProgram == 0) return
        // Always advance strictly forward in time: midpoint (N-0.5) was presented first,
        // now present real frame (N) with full enhance/cinema pass.
        render(false, forceDirect = true)
    }

    fun adjust(next:EyeCorrection) {
        gl.post {
            guarded {
                if(correction!=next) {
                    correction=next
                    if(frameId>0) render(false)
                }
            }
        }
    }

    /** Captures the current video region (left eye if SBS) as a Bitmap for seamless freeze-frame transitions. */
    fun captureSnapshot(callback: (android.graphics.Bitmap?) -> Unit) {
        gl.post {
            val result = runCatching {
                if (closed || outputWidth <= 0 || outputHeight <= 0) return@runCatching null
                val srcW = if (packedMode == 9 && cinema != null) (outputWidth / 2).coerceAtLeast(1) else outputWidth
                val srcH = (cinema?.height ?: outputHeight).coerceIn(1, outputHeight)
                // Re-render current frame to default framebuffer so glReadPixels always grabs valid pixels.
                if (frameId > 0) {
                    glBindFramebuffer(GL_FRAMEBUFFER, 0)
                    render(false)
                }
                val buf = ByteBuffer.allocateDirect(srcW * srcH * 4).order(java.nio.ByteOrder.nativeOrder())
                glBindFramebuffer(GL_FRAMEBUFFER, 0)
                glReadPixels(0, 0, srcW, srcH, GL_RGBA, GL_UNSIGNED_BYTE, buf)
                buf.rewind()
                val full = android.graphics.Bitmap.createBitmap(srcW, srcH, android.graphics.Bitmap.Config.ARGB_8888)
                full.copyPixelsFromBuffer(buf)
                // Flip vertically from GL bottom-left origin to Android top-left Bitmap origin & scale down to 768px wide.
                val scaleW = srcW.coerceAtMost(768)
                val scaleH = (srcH.toFloat() * scaleW / srcW).toInt().coerceAtLeast(1)
                val m = android.graphics.Matrix().apply {
                    preScale(scaleW.toFloat() / srcW, -scaleH.toFloat() / srcH)
                    postTranslate(0f, scaleH.toFloat())
                }
                val out = android.graphics.Bitmap.createBitmap(scaleW, scaleH, android.graphics.Bitmap.Config.ARGB_8888)
                android.graphics.Canvas(out).drawBitmap(full, m, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                full.recycle()
                android.util.Log.i("StereoRenderer", "Snapshot captured ${out.width}x${out.height} (packed=$packedMode)")
                out
            }.getOrNull()
            main.post { callback(result) }
        }
    }

    fun start() {
        gl.post {
            guarded {
                initGL()
                if (packedMode != 0) {
                    main.post { if (!closed) ready(decoder!!) }
                    return@guarded
                }
                worker.execute {
                    guarded {
                        model = DepthModel(assets)
                        gl.post { if (!closed) { busy = false; main.post { if (!closed) ready(decoder!!) } } }
                    }
                }
            }
        }
    }

    private inline fun guarded(block: () -> Unit) {
        if (closed) return
        try { block() } catch (e: Throwable) {
            Log.e("StereoRenderer", "Stereo unavailable", e)
            main.post { if (!closed) fallback() }
        }
    }

    fun close(after: () -> Unit) {
        closed = true
        gl.post {
            worker.execute { model?.close() }
            worker.shutdown()
            rifeWorker.execute { rifeSession?.close(); rifeSession = null }
            rifeWorker.shutdown()
            srWorker.execute { srSession?.close(); srSession = null }
            srWorker.shutdown()
            if (srTex != 0) { glDeleteTextures(1, intArrayOf(srTex), 0); srTex = 0 }
            rvmWorker.execute { rvmSession?.close(); rvmSession = null }
            rvmWorker.shutdown()
            if (rvmTex != 0) { glDeleteTextures(1, intArrayOf(rvmTex), 0); rvmTex = 0 }
            releaseInterp()
            source?.setOnFrameAvailableListener(null)
            decoder?.release()
            source?.release()
            if (display != EGL_NO_DISPLAY) {
                eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
                if (window != EGL_NO_SURFACE) eglDestroySurface(display, window)
                if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context)
                eglTerminate(display)
                eglReleaseThread()
            }
            main.post { after() }
            thread.quitSafely()
        }
    }

    private fun initGL() {
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
        check(eglInitialize(display, null, 0, null, 0))
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val attrs = intArrayOf(EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,
            EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE)
        check(eglChooseConfig(display,attrs,0,configs,0,1,IntArray(1),0) && configs[0] != null)
        context = eglCreateContext(display,configs[0],EGL_NO_CONTEXT,intArrayOf(EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE),0)
        window = eglCreateWindowSurface(display,configs[0],target,intArrayOf(EGL_NONE),0)
        check(eglMakeCurrent(display,window,window,context))
        val dimension = IntArray(1)
        check(eglQuerySurface(display,window,EGL_WIDTH,dimension,0))
        outputWidth = dimension[0]
        check(eglQuerySurface(display,window,EGL_HEIGHT,dimension,0))
        outputHeight = dimension[0]
        check(outputWidth > 0 && outputHeight > 0)
        Log.i("StereoRenderer","SBS ${outputWidth}x$outputHeight")
        program = glCreateProgram()
        fun attach(type: Int, code: String) {
            val shader = glCreateShader(type)
            glShaderSource(shader,code)
            glCompileShader(shader)
            val status = IntArray(1)
            glGetShaderiv(shader, GL_COMPILE_STATUS,status,0)
            check(status[0] == 1) { glGetShaderInfoLog(shader) }
            glAttachShader(program,shader)
            glDeleteShader(shader)
        }
        attach(GL_VERTEX_SHADER, """
            attribute vec2 position;
            varying highp vec2 uv;
            void main(){ uv=position*0.5+0.5; gl_Position=vec4(position,0.,1.); }
        """)
        attach(GL_FRAGMENT_SHADER, """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            varying vec2 uv;
            uniform highp samplerExternalOES video;
            uniform int sourceColor;

            // PQ is absolute (0-10000 nits). HLG uses a 1000-nit reference display.
            vec3 toLinear(vec3 v) {
                if(sourceColor==1){
                    vec3 p=pow(v,vec3(32./2523.));
                    vec3 t=max(p-3424./4096.,vec3(0.))/(2413./128.-2392./128.*p);
                    return 10000.*pow(t,vec3(16384./2610.));
                }
                if(sourceColor==2){
                    vec3 scene=mix(v*v/3.,(exp((v-.55991073)/.17883277)+.28466892)/12.,step(.5,v));
                    float light=dot(scene,vec3(.2627,.6780,.0593));
                    return 1000.*scene*pow(light,.2);
                }
                return mix(v/4.5,pow((v+.0993)/1.0993,vec3(1./.45)),step(.08145,v));
            }
            vec3 displayRGB(vec3 encoded){
                if(sourceColor==0) return encoded;
                if(sourceColor==4){
                    // PICO Dolby Vision decoder outputs BT.2020 tone-mapped with gamma 2.16.
                    vec3 lin=pow(max(encoded,0.),vec3(2.16));
                    vec3 outRgb=clamp(vec3(dot(lin,vec3(1.660491,-.587641,-.072850)),
                                           dot(lin,vec3(-.124550,1.132900,-.008350)),
                                           dot(lin,vec3(-.018151,-.100579,1.118730))),0.,1.);
                    return mix(12.92*outRgb,1.055*pow(outRgb,vec3(1./2.4))-.055,step(.0031308,outRgb));
                }
                vec3 v=toLinear(clamp(encoded,0.,1.));
                // Linear BT.2020 to BT.709, with one common luminance shoulder for both eyes.
                vec3 rgb=vec3(dot(v,vec3(1.660491,-.587641,-.072850)),
                              dot(v,vec3(-.124550,1.132900,-.008350)),
                              dot(v,vec3(-.018151,-.100579,1.118730)));
                float y=dot(v,vec3(.2627,.6780,.0593));
                float l=y;
                if(sourceColor!=3){
                    float x=y/230.;
                    float excess=max(0.,x-.55);
                    // A long shoulder reserves distinct output levels even above 4000 nits.
                    float shoulder=sourceColor==2 ? .621 : .486;
                    l=min(1.,min(x,.55)+shoulder*(1.-inversesqrt(1.+2.*excess/shoulder)));
                }
                // Pull out-of-gamut colours toward neutral without clipping individual channels.
                vec3 chroma=rgb*(l/max(y,1.e-7))-l;
                float hi=max(max(chroma.r,chroma.g),chroma.b);
                float lo=min(min(chroma.r,chroma.g),chroma.b);
                float k=min(1.,min((1.-l)/max(hi,1.e-7),l/max(-lo,1.e-7)));
                vec3 outRgb=clamp(l+chroma*k,0.,1.);
                return mix(12.92*outRgb,1.055*pow(outRgb,vec3(1./2.4))-.055,step(.0031308,outRgb));
            }
            uniform sampler2D depthMap;
            uniform sampler2D previousMap;
            uniform sampler2D srMap;
            uniform int srReady;
            uniform float phase;
            uniform mat4 transform;
            uniform int mode;
            uniform vec2 pixel;
            uniform vec2 alignment;
            uniform float sharpen;
            uniform int enhance;
            uniform int alphaMode;
            uniform float alphaEdge;
            uniform int rvmPackMode;
            uniform int rvmReady;
            uniform sampler2D rvmMap;
            uniform vec2 rvmStep;
            uniform int exchange;
            uniform int singleEye;
            uniform int cinemaEye;
            uniform vec2 screenHalf;
            uniform float glow;
            uniform int glowStyle;
            uniform float edgeFeather;
            uniform int lightPacking;
            uniform float videoScale;
            uniform float depthScale;
            uniform int fitOutlines;
            uniform vec4 cropRect;
            float readDepth(vec2 uvD){
                float z=texture2D(depthMap,uvD).r;
                if(phase<1.) z=mix(texture2D(previousMap,uvD).r,z,phase);
                return z;
            }
            float fitDepth(vec2 uvD){
                float z0=readDepth(uvD);
                if(fitOutlines==0) return z0;
                // Joint bilateral outline fitting (inspired by Thru3D Fit outlines):
                // weights neighboring depth taps by color similarity so 3D edges snap tightly
                // to real foreground silhouettes instead of bleeding into backgrounds.
                vec3 c0=texture2D(video,(transform*vec4(uvD,0.,1.)).xy).rgb;
                float sum=z0*1.4;
                float wt=1.4;
                vec2 step=vec2(.012);
                for(int i=0;i<4;i++){
                    vec2 off=i==0 ? vec2(step.x,0.) : (i==1 ? vec2(-step.x,0.) : (i==2 ? vec2(0.,step.y) : vec2(0.,-step.y)));
                    vec2 qd=clamp(uvD+off,vec2(.005),vec2(.995));
                    vec3 ci=texture2D(video,(transform*vec4(qd,0.,1.)).xy).rgb;
                    vec3 dc=ci-c0;
                    float w=exp(-dot(dc,dc)/.018);
                    sum+=readDepth(qd)*w;
                    wt+=w;
                }
                return sum/wt;
            }
            // Joint bilateral RGB-guided edge refinement for RVM alpha masks.
            // Fast-paths solid foreground (>0.96) and solid background (<0.04) with a single tap,
            // and snaps semi-transparent hair/clothing edges cleanly to real video RGB boundaries.
            float sampleRvmGuided(vec2 muv, vec2 sp, vec2 vLo, vec2 vHi, vec2 extent, vec3 rawCenterRgb){
                float mCenter=texture2D(rvmMap,muv).r;
                if(mCenter>.95 || mCenter<.05) return mCenter;
                vec2 ms=rvmStep*1.0;
                float sum=mCenter*2.4;
                float wt=2.4;
                // Tight RGB color sigma so background near similar clothing hues stops bleeding in.
                const float invSigmaSq=1.0/0.009;
                for(int ix=-1;ix<=1;ix++){
                    for(int iy=-1;iy<=1;iy++){
                        if(ix==0 && iy==0) continue;
                        vec2 d=vec2(float(ix),float(iy));
                        vec2 qm=clamp(muv+d*ms,0.,1.);
                        vec2 qv=clamp(sp+vec2(d.x*ms.x*extent.x,-d.y*ms.y*extent.y),vLo,vHi);
                        vec3 nbRgb=texture2D(video,(transform*vec4(qv,0.,1.)).xy).rgb;
                        vec3 dc=nbRgb-rawCenterRgb;
                        float spatialW=(ix==0 || iy==0) ? 1.0 : 0.65;
                        float colorW=exp(-dot(dc,dc)*invSigmaSq);
                        float w=spatialW*colorW;
                        sum+=texture2D(rvmMap,qm).r*w;
                        wt+=w;
                    }
                }
                return sum/wt;
            }
            float refineRvmAlpha(float m){
                // Slightly inward threshold + crisp transition removes foggy low-res halo.
                float loEdge=clamp(alphaEdge+.08,.22,.56);
                float a=smoothstep(loEdge,loEdge+.10,m);
                if(a<.06) return 0.;
                if(a>.94) return 1.;
                return a;
            }
            // q is measured in screen half-extents. Sample the actual perimeter
            // pigments at the closest screen edge and radiate them outward.
            // Smooth C-infinity ambient field inspired by XRDROID/Vision spatial players:
            // tanh(q) maps screen coordinates smoothly outward with ZERO clamp creases, ZERO
            // 45° corners, ZERO radial stripes, and ZERO rectangular outline around the movie.
            vec3 sampleBlur2D(vec2 center, float radius){
                vec3 sum=vec3(0.);
                float total=0.;
                for(int ix=-2;ix<=2;ix++){
                    for(int iy=-2;iy<=2;iy++){
                        vec2 g=vec2(float(ix),float(iy))*.5;
                        float w=exp(-1.75*dot(g,g));
                        vec2 uvTap=clamp(center+g*radius,vec2(.02),vec2(.98));
                        sum+=texture2D(depthMap,uvTap).rgb*w;
                        total+=w;
                    }
                }
                return sum/total;
            }
            float cinemaRadius(){ return .085*min(screenHalf.x,screenHalf.y); }
            float cinemaSd(vec2 q, out vec2 corner){
                float radius=cinemaRadius();
                corner=(abs(q)-1.)*screenHalf+radius;
                return length(max(corner,vec2(0.)))+min(max(corner.x,corner.y),0.)-radius;
            }
            // 拾色模式: sample the real pigments hugging the screen's four edges and let each side's
            // colour spill outward, diffusing into a soft wash as it travels further from the frame.
            vec4 pickSurround(vec2 q){
                // Nearest point on the screen rectangle (screen spans [-1,1] in q units).
                vec2 s=clamp(q,vec2(-1.),vec2(1.));
                // Tight pick right at the rim, kept just inside the frame border.
                vec2 rimUv=.5+.5*s*.94;
                vec3 rim=sampleBlur2D(rimUv,.052);
                // A wider swath of the same side blends the colours of neighbouring edges together.
                vec3 swath=sampleBlur2D(mix(vec2(.5),rimUv,.72),.17);
                // Further out the local pick dissolves into that diffused colour wash.
                float outDist=length(max(abs(q)-vec2(1.),vec2(0.)));
                vec3 light=mix(rim,swath,smoothstep(.05,1.30,outDist));
                float r=length(q*vec2(.66,.72));
                // Near the back wall everything settles into the frame's average colour.
                vec3 amb=sampleBlur2D(vec2(.5),.24);
                light=mix(light,amb,smoothstep(1.60,3.70,r));
                float luma=dot(light,vec3(.2126,.7152,.0722));
                light=max(vec3(0.),mix(vec3(luma),light,1.68));
                float falloff=exp(-.20*r);
                light*=min(glow,1.48)*mix(.22,1.88,falloff);
                float lumaPeak=max(light.r,max(light.g,light.b));
                float lightAlpha=smoothstep(.01,.16,lumaPeak);
                float coverage=smoothstep(.85,1.45,glow);
                float distAlpha=exp(-.26*r)*(1.-smoothstep(1.85,3.85,r));
                float alpha=clamp(distAlpha*min(glow/.68,1.28)*lightAlpha*1.28,0.,.96);
                alpha=mix(alpha,max(alpha,.94)*lightAlpha,coverage);
                return vec4(clamp(light,0.,1.)*alpha,alpha);
            }
            vec4 surround(vec2 q){
                if(glowStyle==4) return pickSurround(q);
                // Use a pure smooth elliptical Gaussian radius (NO cinemaSd flat plateau or
                // rectangular ridge!), so there is ZERO glowing rectangle sticking out behind the screen.
                vec2 p=q*screenHalf;
                float r=length(q*vec2(.66,.72));
                float r2=r*r;
                float spreadRate=glowStyle==1 ? .45 : (glowStyle==2 ? 1.15 : (glowStyle==3 ? .65 : .58));
                float fallRate=glowStyle==1 ? .22 : (glowStyle==2 ? .95 : (glowStyle==3 ? .36 : .28));
                float sat=glowStyle==1 ? 1.32 : (glowStyle==2 ? 1.08 : (glowStyle==3 ? 1.58 : 1.22));
                float baseGain=glowStyle==3 ? 1.24 : (glowStyle==1 ? 1.16 : 1.14);
                vec2 e=exp(clamp(q*1.55,vec2(-10.),vec2(10.)));
                vec2 th=(e-1.)/(e+1.);
                vec2 softUv=.5+.48*th;
                float blurNear=.12+.08*(1.-exp(-spreadRate*r2));
                float blurFar=.24+.12*(1.-exp(-spreadRate*.5*r2));
                vec3 nearBlur=sampleBlur2D(softUv,blurNear);
                vec3 farBlur=sampleBlur2D(mix(vec2(.5),softUv,.60),blurFar);
                vec3 light=mix(nearBlur,farBlur,smoothstep(.3,2.4,r)*.62);
                float luma=dot(light,vec3(.2126,.7152,.0722));
                light=max(vec3(0.),mix(vec3(luma),light,sat));
                float coverage=smoothstep(.85,1.45,glow);
                float falloff=exp(-fallRate*r);
                float edgeGlow=mix(glowStyle==2 ? .02 : .12,baseGain,falloff);
                float farGain=mix(.06,.22,coverage);
                float wallDist=max(abs(p.x),abs(p.y));
                float wallBlend=smoothstep(3.45,3.96,wallDist);
                light*=min(glow,1.15)*mix(edgeGlow,farGain,wallBlend);
                float lumaPeak=max(light.r,max(light.g,light.b));
                float lightAlpha=smoothstep(.01,.16,lumaPeak);
                float alphaRate=glowStyle==1 ? .36 : (glowStyle==2 ? 1.15 : (glowStyle==3 ? .46 : .46));
                float distAlpha=exp(-alphaRate*r)*(1.-smoothstep(1.55,3.45,r));
                float alpha=distAlpha*min(glow/.85,1.)*lightAlpha;
                alpha=mix(alpha,max(alpha,.975)*lightAlpha,coverage);
                return vec4(clamp(light,0.,1.)*alpha,alpha);
            }
            vec4 cinemaEdge(vec2 q,vec3 rgb,bool guardRow){
                if(edgeFeather<=.002 || guardRow) return vec4(rgb,1.);
                // Desktop2Stereo screen_light_curtain: independent per-axis smoothstep ramps
                // multiplied together so corners round organically with zero diagonal crease,
                // then raised to 1.6 to read smoothly across the full band in linear light.
                vec2 uv01=clamp(q*.5+.5,0.,1.);
                vec2 distEdge=min(uv01,1.-uv01);
                float shortSide=min(screenHalf.x,screenHalf.y);
                float bottomKeep=mix(.58,1.,smoothstep(-1.,-.48,q.y));
                vec2 band=vec2(edgeFeather*shortSide*bottomKeep)/max(screenHalf,vec2(1.e-4));
                vec2 ramp=smoothstep(vec2(0.),vec2(1.),distEdge/max(band,vec2(1.e-4)));
                float softAlpha=pow(clamp(ramp.x*ramp.y,0.,1.),1.6);
                return vec4(rgb*softAlpha,softAlpha);
            }
            vec4 readEye(vec2 p, vec2 lo, vec2 hi){
                vec2 q=clamp(p,lo,hi);
                return texture2D(video,(transform*vec4(q,0.,1.)).xy);
            }
            float lumaOf(vec3 c){ return dot(c,vec3(.2126,.7152,.0722)); }
            // AMD FidelityFX CAS-style 5-tap contrast-adaptive sharpening (anti-ringing).
            vec3 applyCAS(vec2 p, vec2 lo, vec2 hi, vec3 c){
                vec2 h=vec2(pixel.x,0.);
                vec2 v=vec2(0.,pixel.y);
                vec3 n=readEye(p+v,lo,hi).rgb;
                vec3 s=readEye(p-v,lo,hi).rgb;
                vec3 e=readEye(p+h,lo,hi).rgb;
                vec3 w=readEye(p-h,lo,hi).rgb;
                vec3 mn=min(c,min(min(n,s),min(e,w)));
                vec3 mx=max(c,max(max(n,s),max(e,w)));
                // Stronger where local contrast is moderate; backs off near clipped/flat edges.
                vec3 amp=sqrt(clamp(min(mn,2.-mx)/max(mx,vec3(1.e-4)),0.,1.));
                vec3 weight=amp*(-1./mix(8.,5.,.55));
                vec3 outRgb=(c+(n+s+e+w)*weight)/(1.+4.*weight);
                return clamp(outRgb,mn,mx);
            }
            // Snapdragon GSR 1-inspired single-pass edge-directed upscale + adaptive sharpening.
            vec3 applySGSR(vec2 p, vec2 lo, vec2 hi, vec3 c){
                vec2 h=vec2(pixel.x,0.);
                vec2 v=vec2(0.,pixel.y);
                vec3 n=readEye(p+v,lo,hi).rgb;
                vec3 s=readEye(p-v,lo,hi).rgb;
                vec3 e=readEye(p+h,lo,hi).rgb;
                vec3 w=readEye(p-h,lo,hi).rgb;
                vec3 ne=readEye(p+h+v,lo,hi).rgb;
                vec3 nw=readEye(p-h+v,lo,hi).rgb;
                vec3 se=readEye(p+h-v,lo,hi).rgb;
                vec3 sw=readEye(p-h-v,lo,hi).rgb;
                float lC=lumaOf(c);
                float lN=lumaOf(n); float lS=lumaOf(s);
                float lE=lumaOf(e); float lW=lumaOf(w);
                float stdY=abs(lN-lC)+abs(lS-lC);
                float stdX=abs(lE-lC)+abs(lW-lC);
                // Directional edge-aligned blur for soft diagonal reconstruction.
                float dirBlend=clamp(abs(stdX-stdY)/max(stdX+stdY,1.e-4),0.,1.);
                vec3 smoothBase=mix(.25*(n+s+e+w),
                    stdX<stdY ? .5*(e+w) : .5*(n+s), dirBlend);
                vec3 diag=.25*(ne+nw+se+sw);
                vec3 lowPass=mix(smoothBase,diag,.25);
                vec3 mn=min(c,min(min(n,s),min(e,w)));
                vec3 mx=max(c,max(max(n,s),max(e,w)));
                float edge=clamp((stdX+stdY)*1.8,0.,1.);
                // Adaptive boost: crisper on edges, gentle on flat areas to avoid amplifying noise.
                float gain=mix(.35,1.05,edge);
                vec3 sharp=c+(c-lowPass)*gain;
                vec3 clamped=clamp(sharp,mn-vec3(.02),mx+vec3(.02));
                return clamp(clamped,0.,1.);
            }
            // Anime4K-inspired single-pass cel-line refinement & highlight clamping:
            // tightens blurry dark anime outlines along the gradient without adding noise to flat fills.
            vec3 applyAnime4K(vec2 p, vec2 lo, vec2 hi, vec3 c){
                vec2 h=vec2(pixel.x,0.);
                vec2 v=vec2(0.,pixel.y);
                vec3 n=readEye(p+v,lo,hi).rgb;
                vec3 s=readEye(p-v,lo,hi).rgb;
                vec3 e=readEye(p+h,lo,hi).rgb;
                vec3 w=readEye(p-h,lo,hi).rgb;
                vec3 ne=readEye(p+h+v,lo,hi).rgb;
                vec3 nw=readEye(p-h+v,lo,hi).rgb;
                vec3 se=readEye(p+h-v,lo,hi).rgb;
                vec3 sw=readEye(p-h-v,lo,hi).rgb;
                float lC=lumaOf(c);
                float lN=lumaOf(n); float lS=lumaOf(s);
                float lE=lumaOf(e); float lW=lumaOf(w);
                float lNE=lumaOf(ne); float lNW=lumaOf(nw);
                float lSE=lumaOf(se); float lSW=lumaOf(sw);
                // Sobel edge gradient & strength.
                float gx=(lNE+2.*lE+lSE)-(lNW+2.*lW+lSW);
                float gy=(lNW+2.*lN+lNE)-(lSW+2.*lS+lSE);
                float grad=sqrt(gx*gx+gy*gy);
                float edge=smoothstep(.08,.45,grad);
                // Find local darkest neighbor (to tighten anime ink lines) & brightest (for clamp).
                vec3 d1=lN<lS ? n : s;
                vec3 d2=lE<lW ? e : w;
                vec3 darkest=lumaOf(d1)<lumaOf(d2) ? d1 : d2;
                vec3 brightest=max(c,max(max(n,s),max(e,w)));
                // Push blurry edge pixels slightly toward the dark ink center + mild crisp unsharp.
                float inkMask=edge*clamp((lumaOf(brightest)-lC)*2.2,0.,1.);
                vec3 thinned=mix(c,darkest,inkMask*.38);
                vec3 blur=.25*(n+s+e+w);
                vec3 crisp=thinned+(thinned-blur)*(.55*edge);
                vec3 mn=min(c,min(min(n,s),min(e,w)));
                return clamp(clamp(crisp,mn,brightest),0.,1.);
            }
            vec3 applyEnhance(vec2 p, vec2 lo, vec2 hi, vec3 c){
                if(enhance==4){
                    if(srReady==1){
                        vec2 uvEye=(p-lo)/max(hi-lo,vec2(1.e-4));
                        vec3 ai=texture2D(srMap,clamp(uvEye,0.,1.)).rgb;
                        return applyCAS(p,lo,hi,mix(c,ai,.75));
                    }
                    return applySGSR(p,lo,hi,c);
                }
                if(enhance==3) return applyAnime4K(p,lo,hi,c);
                if(enhance==2) return applySGSR(p,lo,hi,c);
                if(enhance==1) return applyCAS(p,lo,hi,c);
                if(sharpen>0.){
                    vec2 h=vec2(pixel.x,0.);
                    vec2 v=vec2(0.,pixel.y);
                    vec3 blur=.25*(readEye(p+h,lo,hi).rgb+readEye(p-h,lo,hi).rgb+
                                   readEye(p+v,lo,hi).rgb+readEye(p-v,lo,hi).rgb);
                    return c+clamp((c-blur)*sharpen,vec3(-.045),vec3(.045));
                }
                return c;
            }
            void main(){
                vec2 movieUV=uv;
                if(mode==8 || mode==9 || mode==10) movieUV.y=min(1.,uv.y*videoScale);
                vec2 p=movieUV;
                if(mode==6){
                    vec2 cp=mix(cropRect.xy,cropRect.zw,p);
                    vec3 avg=vec3(0.);
                    for(int i=-1;i<=1;i++) for(int j=-1;j<=1;j++){
                        vec2 q=clamp(cp+vec2(float(i),float(j))*(.33/32.),0.,1.);
                        if(lightPacking==9) q.x*=.5;
                        if(lightPacking==10) q.y=.5+.5*q.y;
                        avg+=texture2D(video,(transform*vec4(q,0.,1.)).xy).rgb;
                    }
                    gl_FragColor=vec4(displayRGB(avg/9.),1.);
                    return;
                }
                if(mode==7){
                    if(alphaMode!=0){
                        gl_FragColor=vec4(0.);
                        return;
                    }
                    gl_FragColor=surround((uv-.5)*8./screenHalf);
                    return;
                }
                if(mode==9 || mode==10){
                    float eye=singleEye==1 ? 0. : float(cinemaEye);
                    if(exchange==1) eye=1.-eye;
                    vec2 extent=mode==9 ? vec2(.5,1.) : vec2(1.,.5);
                    vec2 origin=(1.-extent)*vec2(eye,1.-eye);
                    vec2 q=movieUV*2.-1.;
                    vec2 local=clamp(movieUV+alignment*(.5-eye),pixel*.5,1.-pixel*.5);
                    vec2 sp=origin+local*extent;
                    vec4 color=readEye(sp,origin,origin+extent);
                    color.rgb=applyEnhance(sp,origin,origin+extent,color.rgb);
                    color.rgb=displayRGB(color.rgb);
                    if(alphaMode==3 && rvmReady==1){
                        vec2 muv=clamp(vec2(local.x,1.-local.y),0.,1.);
                        vec3 rawCenterRgb=texture2D(video,(transform*vec4(sp,0.,1.)).xy).rgb;
                        float m=sampleRvmGuided(muv,sp,origin+.5*pixel,origin+extent-.5*pixel,extent,rawCenterRgb);
                        float a=refineRvmAlpha(m);
                        color.rgb=mix(color.rgb*.90,color.rgb,smoothstep(.06,.55,a));
                        bool guardRow=(uv.y*videoScale)>=1.;
                        vec4 outC=cinemaEdge(q,color.rgb,guardRow);
                        gl_FragColor=vec4(outC.rgb*a,outC.a*a);
                        return;
                    }
                    bool guardRow=(uv.y*videoScale)>=1.;
                    gl_FragColor=cinemaEdge(q,color.rgb,guardRow);
                    return;
                }
                if(mode==11){
                    gl_FragColor=vec4(displayRGB(texture2D(video,(transform*vec4(p,0.,1.)).xy).rgb),1.);
                    return;
                }
                if(mode==12){
                    // Single-eye RVM capture: crop SBS (1) / TB (2) to the active eye so RVM gets 2x detail and aligned UVs.
                    vec2 sp=rvmPackMode==1 ? vec2(p.x*.5,p.y) : (rvmPackMode==2 ? vec2(p.x,.5+.5*p.y) : p);
                    gl_FragColor=vec4(displayRGB(texture2D(video,(transform*vec4(sp,0.,1.)).xy).rgb),1.);
                    return;
                }
                if(mode>=3){
                    // SourceTexture has a bottom-left UV origin. Top is the first view for TB.
                    // Stacked Alpha modes (alphaMode==1 TB, alphaMode==2 SBS):
                    // sample RGB from primary half and alpha mask luma from secondary half.
                    if(alphaMode==1 || alphaMode==2){
                        vec2 rgbUV=alphaMode==1 ? vec2(p.x,.5+.5*p.y) : vec2(.5*p.x,p.y);
                        vec2 maskUV=alphaMode==1 ? vec2(p.x,.5*p.y) : vec2(.5+.5*p.x,p.y);
                        vec2 rLo=vec2(0.,alphaMode==1 ? .5 : 0.)+.5*pixel;
                        vec2 rHi=vec2(alphaMode==2 ? .5 : 1.,1.)-.5*pixel;
                        vec4 color=readEye(rgbUV,rLo,rHi);
                        color.rgb=applyEnhance(rgbUV,rLo,rHi,color.rgb);
                        color.rgb=displayRGB(color.rgb);
                        float m=lumaOf(texture2D(video,(transform*vec4(maskUV,0.,1.)).xy).rgb);
                        float a=smoothstep(alphaEdge,alphaEdge+.12,m);
                        if(mode==8){
                            vec2 q=movieUV*2.-1.;
                            bool guardRow=(uv.y*videoScale)>=1.;
                            vec4 outC=cinemaEdge(q,color.rgb,guardRow);
                            gl_FragColor=vec4(outC.rgb*a,outC.a*a);
                            return;
                        }
                        gl_FragColor=vec4(color.rgb*a,a);
                        return;
                    }
                    vec2 extent=mode==3 ? vec2(.5,1.) : (mode==4 ? vec2(1.,.5) : vec2(1.));
                    float eye=mode==3 ? step(.5,p.x) : 1.-step(.5,p.y);
                    if(mode==5 || singleEye==1) eye=0.;
                    vec2 local=mode==8 ? p : fract(p/extent);
                    if(singleEye==0 && mode!=5) local+=alignment*(.5-eye);
                    if(exchange==1) eye=1.-eye;
                    vec2 origin=(1.-extent)*vec2(eye,1.-eye);
                    vec2 lo=origin+.5*pixel;
                    vec2 hi=origin+extent-.5*pixel;
                    p=origin+local*extent;
                    if(mode==8) p=mix(cropRect.xy,cropRect.zw,p);
                    vec4 color=readEye(p,lo,hi);
                    color.rgb=applyEnhance(p,lo,hi,color.rgb);
                    color.rgb=displayRGB(color.rgb);
                    if(alphaMode==3 && rvmReady==1){
                        vec2 muv=clamp(vec2(local.x,1.-local.y),0.,1.);
                        vec3 rawCenterRgb=texture2D(video,(transform*vec4(p,0.,1.)).xy).rgb;
                        float m=sampleRvmGuided(muv,p,lo,hi,extent,rawCenterRgb);
                        float a=refineRvmAlpha(m);
                        color.rgb=mix(color.rgb*.90,color.rgb,smoothstep(.06,.55,a));
                        gl_FragColor=vec4(color.rgb*a,a);
                        return;
                    }
                    if(mode==8 || mode==9 || mode==10){
                        vec2 q=movieUV*2.-1.;
                        bool guardRow=(uv.y*videoScale)>=1.;
                        gl_FragColor=cinemaEdge(q,color.rgb,guardRow);
                        return;
                    }
                    gl_FragColor=vec4(color.rgb,1.);
                    return;
                }
                else if(mode!=0){
                    float eye=uv.x<0.5 ? -1.0 : 1.0;
                    p.x=fract(uv.x*2.0);
                    if(mode==2){
                        float z=fitDepth(p);
                        float edge=smoothstep(0.,0.05,min(p.x,1.-p.x));
                        // Bottom subtitles and top station labels stay at screen depth.
                        float safe=smoothstep(0.21,0.32,p.y)*smoothstep(0.10,0.19,1.-p.y);
                        p.x+=eye*(z-0.5)*0.007*depthScale*edge*safe;
                    }
                }
                gl_FragColor=vec4(displayRGB(texture2D(video,(transform*vec4(p,0.,1.)).xy).rgb),1.);
            }
        """)
        glLinkProgram(program)
        val status = IntArray(1)
        glGetProgramiv(program,GL_LINK_STATUS,status,0)
        check(status[0] == 1) { glGetProgramInfoLog(program) }
        glUseProgram(program)
        val pos = glGetAttribLocation(program,"position")
        glEnableVertexAttribArray(pos)
        glVertexAttribPointer(pos,2,GL_FLOAT,false,0,vertices)
        fun texture(unit: Int, kind: Int, name: String): Int {
            val id = IntArray(1)
            glGenTextures(1,id,0)
            glActiveTexture(GL_TEXTURE0+unit)
            glBindTexture(kind,id[0])
            glTexParameteri(kind,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
            glTexParameteri(kind,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
            glTexParameteri(kind,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
            glTexParameteri(kind,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
            glUniform1i(glGetUniformLocation(program,name),unit)
            return id[0]
        }
        for (unit in 1..2) {
            texture(unit,GL_TEXTURE_2D,if (unit == 1) "depthMap" else "previousMap")
            if(cinema!=null && unit==1) glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,EDGE_GRID,EDGE_GRID,0,GL_RGBA,GL_UNSIGNED_BYTE,null)
            else glTexImage2D(GL_TEXTURE_2D,0,GL_LUMINANCE,W,H,0,GL_LUMINANCE,GL_UNSIGNED_BYTE,null)
        }
        // Bind srMap to its own dedicated unit 6 with a valid 1x1 texture so it NEVER
        // collides with samplerExternalOES 'video' on unit 0 (GL_INVALID_OPERATION on Adreno!).
        srTex = texture(6, GL_TEXTURE_2D, "srMap")
        val dummyPx = ByteBuffer.allocateDirect(4).apply { put(byteArrayOf(0,0,0,255.toByte())); rewind() }
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, dummyPx)
        rvmTex = texture(7, GL_TEXTURE_2D, "rvmMap")
        val whitePx = ByteBuffer.allocateDirect(1).apply { put(255.toByte()); rewind() }
        glTexImage2D(GL_TEXTURE_2D, 0, GL_LUMINANCE, 1, 1, 0, GL_LUMINANCE, GL_UNSIGNED_BYTE, whitePx)
        glActiveTexture(GL_TEXTURE0)
        val fb = IntArray(1)
        glGenFramebuffers(1,fb,0)
        sampleFbo = fb[0]
        glBindFramebuffer(GL_FRAMEBUFFER,sampleFbo)
        val rb = IntArray(1)
        glGenRenderbuffers(1,rb,0)
        glBindRenderbuffer(GL_RENDERBUFFER,rb[0])
        glRenderbufferStorage(GL_RENDERBUFFER,android.opengl.GLES30.GL_RGBA8,W,H)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_RENDERBUFFER,rb[0])
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE)
        // Dedicated 384x384 letterboxed FBO for MNN OpenCL FP16 RVM matting.
        val rfb = IntArray(1)
        glGenFramebuffers(1,rfb,0)
        rvmFbo = rfb[0]
        glBindFramebuffer(GL_FRAMEBUFFER,rvmFbo)
        val rrb = IntArray(1)
        glGenRenderbuffers(1,rrb,0)
        glBindRenderbuffer(GL_RENDERBUFFER,rrb[0])
        val rs = com.pico.mydouyin.spatial.player.RvmMatting.SIZE
        glRenderbufferStorage(GL_RENDERBUFFER,android.opengl.GLES30.GL_RGBA8,rs,rs)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_RENDERBUFFER,rrb[0])
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE)
        glBindFramebuffer(GL_FRAMEBUFFER,0)
        source = SurfaceTexture(texture(0,GL_TEXTURE_EXTERNAL_OES,"video")).apply {
            setDefaultBufferSize(if(packedMode==0) outputWidth/2 else outputWidth,cinema?.height ?: outputHeight)
            setOnFrameAvailableListener({ guarded {
                updateTexImage()
                val color=videoColor().frame(dataSpace)
                glUniform1i(glGetUniformLocation(program,"sourceColor"),color.shader)
                if (timestamp > 0 && timestamp == lastTimestamp) return@guarded
                lastTimestamp = timestamp
                frameId++
                getTransformMatrix(matrix)
                glUniformMatrix4fv(glGetUniformLocation(program,"transform"),1,false,matrix,0)
                render(true)
            } },gl)
        }
        decoder = Surface(source)
        check(glGetError() == GL_NO_ERROR)
    }

    private fun updateAutoCrop() {
        fun isBlackRow(y:Int):Boolean {
            var dark=0
            for(x in 0 until EDGE_GRID) {
                val idx=(y*EDGE_GRID+x)*4
                val r=cropGrid.get(idx).toInt() and 255
                val g=cropGrid.get(idx+1).toInt() and 255
                val b=cropGrid.get(idx+2).toInt() and 255
                if(maxOf(r,g,b)<20) dark++
            }
            return dark>=EDGE_GRID*9/10
        }
        fun isBlackCol(x:Int):Boolean {
            var dark=0
            for(y in 0 until EDGE_GRID) {
                val idx=(y*EDGE_GRID+x)*4
                val r=cropGrid.get(idx).toInt() and 255
                val g=cropGrid.get(idx+1).toInt() and 255
                val b=cropGrid.get(idx+2).toInt() and 255
                if(maxOf(r,g,b)<20) dark++
            }
            return dark>=EDGE_GRID*9/10
        }
        val maxBar=7 // ~22% max per edge so dark night scenes never over-crop
        var loY=0; while(loY<maxBar && isBlackRow(loY)) loY++
        var hiY=0; while(hiY<maxBar && isBlackRow(EDGE_GRID-1-hiY)) hiY++
        var loX=0; while(loX<maxBar && isBlackCol(loX)) loX++
        var hiX=0; while(hiX<maxBar && isBlackCol(EDGE_GRID-1-hiX)) hiX++
        val target=floatArrayOf(
            loX.toFloat()/EDGE_GRID,
            loY.toFloat()/EDGE_GRID,
            1f-hiX.toFloat()/EDGE_GRID,
            1f-hiY.toFloat()/EDGE_GRID
        )
        for(i in 0..3) crop[i]+=(target[i]-crop[i])*.30f
    }

    private fun render(sample: Boolean, forceDirect: Boolean = false) {
        fun draw(mode: Int, width: Int, height: Int, bottom:Int=0, left:Int=0) {
            glViewport(left,bottom,width,height)
            glUniform1i(glGetUniformLocation(program,"mode"),mode)
            if(mode>=3) {
                glUniform2f(glGetUniformLocation(program,"pixel"),1f/width,1f/height)
                glUniform2f(glGetUniformLocation(program,"alignment"),correction.horizontal*.0005f,correction.vertical*.00025f)
                glUniform1i(glGetUniformLocation(program,"exchange"),if(correction.swap) 1 else 0)
                glUniform1i(glGetUniformLocation(program,"singleEye"),if(correction.flat) 1 else 0)
                glUniform1f(glGetUniformLocation(program,"sharpen"),if(correction.sharp) .55f else 0f)
                glUniform1i(glGetUniformLocation(program,"enhance"),correction.enhance)
        glUniform1i(glGetUniformLocation(program,"alphaMode"),correction.alphaMode)
        glUniform1f(glGetUniformLocation(program,"alphaEdge"),correction.alphaEdge)
            }
            glDrawArrays(GL_TRIANGLE_STRIP,0,4)
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (sample && !busy && now-lastSample >= 80) {
            lastSample = now
            busy = true
            val sampledFrame = frameId
            glBindFramebuffer(GL_FRAMEBUFFER,sampleFbo)
            draw(0,W,H)
            glReadPixels(0,0,W,H,GL_RGBA,GL_UNSIGNED_BYTE,pixels)
            glBindFramebuffer(GL_FRAMEBUFFER,0)
            worker.execute {
                guarded {
                    model!!.infer(pixels,map)
                    gl.post {
                        guarded {
                            newest = 3 - newest
                            glActiveTexture(GL_TEXTURE0 + newest)
                            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,W,H,GL_LUMINANCE,GL_UNSIGNED_BYTE,map)
                            glActiveTexture(GL_TEXTURE0)
                            glUniform1i(glGetUniformLocation(program,"depthMap"),newest)
                            glUniform1i(glGetUniformLocation(program,"previousMap"),3-newest)
                            depthTime = if (hasDepth) android.os.SystemClock.elapsedRealtime() else 0L
                            busy = false
                            hasDepth = true
                            // Refresh only a stationary frame. Never submit an extra
                            // display frame just because inference just finished.
                            gl.postDelayed({
                                if (frameId == sampledFrame) guarded { render(false) }
                            }, 160)
                        }
                    }
                }
            }
        }
        glUniform1i(glGetUniformLocation(program,"enhance"),correction.enhance)
        glUniform1i(glGetUniformLocation(program,"alphaMode"),correction.alphaMode)
        glUniform1f(glGetUniformLocation(program,"alphaEdge"),correction.alphaEdge)
        glUniform1i(glGetUniformLocation(program,"rvmReady"),if(correction.alphaMode==3 && rvmHasTexture) 1 else 0)
        glUniform2f(
            glGetUniformLocation(program,"rvmStep"),
            1f / rvmTexW.coerceAtLeast(1),
            1f / rvmTexH.coerceAtLeast(1),
        )
        if(sample && correction.alphaMode==3) {
            if(!rvmInitStarted && !rvmFailed) {
                val appCtx=com.pico.mydouyin.spatial.player.RvmMatting.appContext
                if(appCtx!=null) {
                    rvmInitStarted=true
                    rvmWorker.execute {
                        val s=com.pico.mydouyin.spatial.player.RvmMatting.create(appCtx)
                        if(s!=null && !closed) rvmSession=s
                        else { s?.close(); rvmFailed=true }
                    }
                }
            }
            val activeRvm=rvmSession
            if(activeRvm!=null && !rvmBusy && !rvmFailed && now-lastRvmMs>=8L) {
                lastRvmMs=now
                rvmBusy=true
                val s=com.pico.mydouyin.spatial.player.RvmMatting.SIZE
                val rvmPack=when(packedMode) { 3, 9 -> 1; 4, 10 -> 2; else -> 0 }
                glUniform1i(glGetUniformLocation(program,"rvmPackMode"),rvmPack)
                // Fill the entire 384x384 RVM tensor (no wasted black letterbox bars -> +78% effective pixels).
                // The fragment shader maps local UV [0..1] directly onto [0..1] of rvmTex so aspect stays exact.
                val aw=s
                val ah=s
                glBindFramebuffer(GL_FRAMEBUFFER,rvmFbo)
                glViewport(0,0,s,s)
                draw(12,aw,ah,0,0)
                rvmIn.rewind()
                glReadPixels(0,0,s,s,GL_RGBA,GL_UNSIGNED_BYTE,rvmIn)
                glBindFramebuffer(GL_FRAMEBUFFER,0)
                glViewport(0,0,outputWidth,outputHeight)
                rvmWorker.execute {
                    val ok=try { activeRvm.segmentSquare(rvmIn,aw,ah,rvmOut) } catch(t:Throwable) {
                        android.util.Log.w("StereoRenderer","RVM segment failed",t)
                        false
                    }
                    if(ok && !closed) {
                        gl.post {
                            try {
                                if(!closed && correction.alphaMode==3) guarded {
                                    if(!rvmHasTexture || rvmTexW!=aw || rvmTexH!=ah) {
                                        glActiveTexture(GL_TEXTURE7)
                                        glBindTexture(GL_TEXTURE_2D,rvmTex)
                                        glTexImage2D(GL_TEXTURE_2D,0,GL_LUMINANCE,aw,ah,0,GL_LUMINANCE,GL_UNSIGNED_BYTE,null)
                                        glUniform1i(glGetUniformLocation(program,"rvmMap"),7)
                                        rvmTexW=aw; rvmTexH=ah
                                    }
                                    glActiveTexture(GL_TEXTURE7)
                                    glBindTexture(GL_TEXTURE_2D,rvmTex)
                                    rvmOut.rewind()
                                    glTexSubImage2D(GL_TEXTURE_2D,0,0,0,aw,ah,GL_LUMINANCE,GL_UNSIGNED_BYTE,rvmOut)
                                    glActiveTexture(GL_TEXTURE0)
                                    rvmHasTexture=true
                                    render(false)
                                }
                            } finally { rvmBusy=false }
                        }
                    } else {
                        rvmHasTexture=false
                        rvmBusy=false
                    }
                }
            }
        }
        glUniform1i(glGetUniformLocation(program,"srReady"),if(correction.enhance==4 && srHasTexture) 1 else 0)
        if(sample && correction.enhance==4) {
            if(!srInitStarted && !srFailed) {
                val rootDir=com.pico.mydouyin.spatial.player.RifeNative.modelRootDir
                if(rootDir!=null) {
                    srInitStarted=true
                    srWorker.execute {
                        val s=com.pico.mydouyin.spatial.player.QuickSr.create(assets,rootDir)
                        if(s!=null) srSession=s else srFailed=true
                    }
                }
            }
            val activeSr=srSession
            if(activeSr!=null && !srBusy && !srFailed) {
                srBusy=true
                val inW=com.pico.mydouyin.spatial.player.QuickSr.IN_W
                val inH=com.pico.mydouyin.spatial.player.QuickSr.IN_H
                glBindFramebuffer(GL_FRAMEBUFFER,sampleFbo)
                draw(11,inW,inH)
                srIn.rewind()
                glReadPixels(0,0,inW,inH,GL_RGBA,GL_UNSIGNED_BYTE,srIn)
                glBindFramebuffer(GL_FRAMEBUFFER,0)
                srWorker.execute {
                    val ok=try { activeSr.upscale(srIn,srOut) } catch(t:Throwable) {
                        android.util.Log.w("StereoRenderer","QuickSR upscale failed",t)
                        false
                    }
                    if(ok && !closed) {
                        gl.post {
                            try {
                                if(!closed && correction.enhance==4) guarded {
                                    if(!srHasTexture) {
                                        glActiveTexture(GL_TEXTURE6)
                                        glBindTexture(GL_TEXTURE_2D,srTex)
                                        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,com.pico.mydouyin.spatial.player.QuickSr.OUT_W,com.pico.mydouyin.spatial.player.QuickSr.OUT_H,0,GL_RGBA,GL_UNSIGNED_BYTE,null)
                                        glUniform1i(glGetUniformLocation(program,"srMap"),6)
                                    }
                                    glActiveTexture(GL_TEXTURE6)
                                    glBindTexture(GL_TEXTURE_2D,srTex)
                                    srOut.rewind()
                                    glTexSubImage2D(GL_TEXTURE_2D,0,0,0,com.pico.mydouyin.spatial.player.QuickSr.OUT_W,com.pico.mydouyin.spatial.player.QuickSr.OUT_H,GL_RGBA,GL_UNSIGNED_BYTE,srOut)
                                    glActiveTexture(GL_TEXTURE0)
                                    srHasTexture=true
                                }
                            } finally { srBusy=false }
                        }
                    } else {
                        srBusy=false
                    }
                }
            }
        }
        glUniform1f(glGetUniformLocation(program,"phase"),((now-depthTime)/72f).coerceIn(0f,1f))
        glUniform1f(glGetUniformLocation(program,"depthScale"),correction.aiDepth.coerceIn(.25f,2.5f))
        glUniform1i(glGetUniformLocation(program,"fitOutlines"),if(correction.fitOutlines) 1 else 0)
        if(!correction.autoCrop) {
            crop[0]=0f; crop[1]=0f; crop[2]=1f; crop[3]=1f
        }
        glUniform4f(glGetUniformLocation(program,"cropRect"),crop[0],crop[1],crop[2],crop[3])
        if(cinema!=null) {
            val eyes=if(packedMode==9 || packedMode==10) 2 else 1
            check(outputWidth==cinema.width*eyes && outputHeight==cinema.totalHeight)
            glUniform2f(glGetUniformLocation(program,"screenHalf"),cinema.x,cinema.y)
            glUniform1f(glGetUniformLocation(program,"glow"),correction.glow)
            glUniform1i(glGetUniformLocation(program,"glowStyle"),correction.glowStyle)
            glUniform1f(glGetUniformLocation(program,"edgeFeather"),correction.edgeFeather)
            glBindFramebuffer(GL_FRAMEBUFFER,sampleFbo)
            glUniform1f(glGetUniformLocation(program,"videoScale"),(cinema.height+VIDEO_GUARD).toFloat()/cinema.height)
            glUniform1i(glGetUniformLocation(program,"lightPacking"),packedMode)
            // Always capture uncropped grid once when probing black bars, otherwise use active crop.
            if(correction.autoCrop && now-lastCropMs>=450L) {
                lastCropMs=now
                glUniform4f(glGetUniformLocation(program,"cropRect"),0f,0f,1f,1f)
                draw(6,EDGE_GRID,EDGE_GRID)
                cropGrid.rewind()
                glReadPixels(0,0,EDGE_GRID,EDGE_GRID,GL_RGBA,GL_UNSIGNED_BYTE,cropGrid)
                updateAutoCrop()
                glUniform4f(glGetUniformLocation(program,"cropRect"),crop[0],crop[1],crop[2],crop[3])
            }
            draw(6,EDGE_GRID,EDGE_GRID)
            glActiveTexture(GL_TEXTURE1)
            glCopyTexSubImage2D(GL_TEXTURE_2D,0,0,0,0,0,EDGE_GRID,EDGE_GRID)
            glActiveTexture(GL_TEXTURE0)
            glBindFramebuffer(GL_FRAMEBUFFER,0)
            repeat(eyes) { eye ->
                glUniform1i(glGetUniformLocation(program,"cinemaEye"),eye)
                draw(7,LIGHT_SIZE,LIGHT_SIZE,cinema.height+VIDEO_GUARD,eye*cinema.width)
                draw(packedMode,cinema.width,cinema.height+VIDEO_GUARD,0,eye*cinema.width)
            }
        } else draw(if (packedMode!=0) packedMode else if (hasDepth) 2 else 1,outputWidth,outputHeight)

        // Monotonic forward-in-time MEMC:
        // When real frame N arrives, capture it into interpTex, emit midpoint (N-0.5) FIRST,
        // then schedule real frame (N) half an interval later -> N-0.5, N, N+0.5, N+1 (ZERO backward jump!).
        if (sample && !forceDirect && correction.interp && packedMode != 0) {
            ensureInterp()
            if (interpPrevTime > 0L) {
                val delta = (now - interpPrevTime).toFloat()
                if (delta in 14f..120f) interpIntervalMs = interpIntervalMs * 0.72f + delta * 0.28f
            }
            interpPrevTime = now
            // Kick off lazy RIFE v4.6 Vulkan init when user selects RIFE AI (interpMode == 2).
            if (correction.interpMode == 2 && !rifeInitStarted && !rifeFailed) {
                val rootDir = com.pico.mydouyin.spatial.player.RifeNative.modelRootDir
                if (rootDir != null) {
                    rifeInitStarted = true
                    rifeWorker.execute {
                        val s = com.pico.mydouyin.spatial.player.RifeSession.create(assets, rootDir, useGpu = true)
                        if (s != null) rifeSession = s else rifeFailed = true
                    }
                }
            }
            interpIdx = 1 - interpIdx
            glBindFramebuffer(GL_FRAMEBUFFER, interpFbo)
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, interpTex[interpIdx], 0)
            glViewport(0, 0, interpW, interpH)
            glUseProgram(program)
            glUniform1i(glGetUniformLocation(program, "mode"), 11)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            interpFrames++
            val useRife = correction.interpMode == 2 && rifeSession != null && !rifeFailed
            if (useRife) {
                val bufCurr = if (rifeFlip == 0) rifeIn0 else rifeIn1
                val bufPrev = if (rifeFlip == 0) rifeIn1 else rifeIn0
                rifeFlip = 1 - rifeFlip
                glBindFramebuffer(GL_FRAMEBUFFER, sampleFbo)
                draw(11, W, H)
                glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, bufCurr)
                glBindFramebuffer(GL_FRAMEBUFFER, 0)
                rifeFrames++
                if (rifeFrames >= 2 && !rifeBusy) {
                    rifeBusy = true
                    val scheduledId = frameId
                    rifeWorker.execute {
                        val ok = try {
                            rifeSession?.interpolate(bufPrev, bufCurr, rifeOut, W, H, 0.5f) == true
                        } catch (t: Throwable) {
                            android.util.Log.w("StereoRenderer", "RIFE interpolate failed", t)
                            false
                        }
                        if (ok && !closed) {
                            gl.post {
                                try {
                                    if (!closed && correction.interpMode == 2 && frameId == scheduledId) guarded {
                                        if (rifeTex == 0) {
                                            val ids = IntArray(1)
                                            glGenTextures(1, ids, 0)
                                            rifeTex = ids[0]
                                            glActiveTexture(GL_TEXTURE5)
                                            glBindTexture(GL_TEXTURE_2D, rifeTex)
                                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
                                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
                                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
                                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
                                            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
                                        }
                                        glActiveTexture(GL_TEXTURE5)
                                        glBindTexture(GL_TEXTURE_2D, rifeTex)
                                        rifeOut.rewind()
                                        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, rifeOut)
                                        // Upload into interpTex[1 - interpIdx] so next draw shows RIFE AI frame cleanly
                                        glActiveTexture(GL_TEXTURE0)
                                    }
                                } finally { rifeBusy = false }
                            }
                        } else {
                            rifeBusy = false
                        }
                    }
                }
            }
            interpPending?.let { gl.removeCallbacks(it) }
            if (interpFrames >= 2 && interpIntervalMs in 26f..85f) {
                drawInterpFrame(0.5f, drawGlow = cinema != null)
                val scheduledId = frameId
                val r = Runnable { guarded { renderInterpReal(scheduledId) } }
                interpPending = r
                val delayMs = (interpIntervalMs * 0.5f).toLong().coerceIn(13L, 40L)
                gl.postDelayed(r, delayMs)
                if(sample && frameId==1L && onPresented!=null) main.post { if(!closed) onPresented.invoke() }
                return
            }
        }
        val glErr = glGetError()
        val swapped = eglSwapBuffers(display, window)
        check(glErr == GL_NO_ERROR && swapped) { "GL error=$glErr swapped=$swapped eglErr=${eglGetError()}" }
        if(sample && frameId==1L && onPresented!=null) main.post { if(!closed) onPresented.invoke() }
    }
}

private class DepthModel(assets: AssetManager) {
    private val net = nativeCreateNetFromBuffer(assets.open("stereo/depth_cpu.mnn").use { it.readBytes() })
    private val session: Long
    private val input: Long
    private val output: Long
    private val rgb = FloatArray(3*N)
    private val depth = FloatArray(N)
    private val smooth = FloatArray(N)
    private val temp = FloatArray(N)
    // Two sliding box passes smooth the displacement only. Never blur the video.
    private fun soften(input: FloatArray, output: FloatArray, length: Int, stride: Int, lines: Int, step: Int) {
        val radius = 4
        for (line in 0 until lines) {
            val base = line * step
            var sum = 0f
            for (i in -radius..radius) sum += input[base + maxOf(0,i)*stride]
            for (i in 0 until length) {
                output[base + i*stride] = sum / (2*radius+1)
                sum += input[base + minOf(length-1,i+radius+1)*stride] -
                       input[base + maxOf(0,i-radius)*stride]
            }
        }
    }
    private val ordered = FloatArray(N/8)
    private var floor = 0f
    private var range = 0f

    init {
        check(net != 0L)
        try {
            session = nativeCreateSession(net,0,3,null,null)
            check(session != 0L)
            input = nativeGetSessionInput(net,session,"src")
            output = nativeGetSessionOutput(net,session,"depth")
            check(input != 0L && output != 0L)
            check(nativeTensorGetDimensions(input).contentEquals(intArrayOf(1,3,H,W)))
            check(nativeTensorGetData(output,null) == N)
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    fun infer(pixels: ByteBuffer, map: ByteBuffer) {
        // GL rows start at the bottom. ZipDepth expects top-first planar RGB.
        for (i in 0 until N) {
            val p = ((H-1-i/W)*W+i%W)*4
            for (c in 0..2) rgb[c*N+i] = (pixels[p+c].toInt() and 255)/255f
        }
        nativeSetInputFloatData(net,input,rgb)
        check(nativeRunSession(net,session) == 0)
        nativeTensorGetData(output,depth)
        // Estimate a robust range from the central 96% of sampled depths.
        for (i in ordered.indices) ordered[i] = depth[i*8]
        ordered.sort()
        val low = ordered[ordered.size/50]
        val span = (ordered[ordered.size-1-ordered.size/50]-low).coerceAtLeast(0.003f)
        check(span.isFinite() && low.isFinite())
        val gain = if (range == 0f || kotlin.math.abs(low-floor) > range) 1f else 0.22f
        floor += gain*(low-floor)
        range += gain*(span-range)
        for (i in 0 until N) smooth[i] = ((depth[i]-floor)/range).coerceIn(0f,1f)
        repeat(2) {
            soften(smooth,temp,W,1,H,W)
            soften(temp,smooth,H,W,W,1)
        }
        for (i in 0 until N) {
            val p = (H-1-i/W)*W+i%W
            map.put(p,(smooth[i]*255f+0.5f).toInt().coerceIn(0,255).toByte())
        }
    }

    fun close() { nativeReleaseNet(net) }
}















