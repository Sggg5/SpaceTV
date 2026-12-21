package com.pico.mydouyin.spatial.player

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.util.Collections

/**
 * Qualcomm QuickSRNetSmall (150 KB) real-time 4x AI super-resolution on ONNX Runtime.
 * Input:  128x128 RGBA -> NCHW float32 [0,1]
 * Output: 512x512 RGBA (4x upscaled)
 */
internal class QuickSr(
    private val env: OrtEnvironment,
    private val session: OrtSession,
) : AutoCloseable {
    private val inFloats = FloatArray(3 * IN_W * IN_H)
    private val inBuf = FloatBuffer.wrap(inFloats)
    private val inShape = longArrayOf(1L, 3L, IN_H.toLong(), IN_W.toLong())
    @Volatile private var closed = false

    fun upscale(rgbaIn: ByteBuffer, rgbaOut: ByteBuffer): Boolean {
        if (closed) return false
        val inPlane = IN_W * IN_H
        for (i in 0 until inPlane) {
            val p = i * 4
            inFloats[i] = (rgbaIn.get(p).toInt() and 0xff) * INV_255
            inFloats[inPlane + i] = (rgbaIn.get(p + 1).toInt() and 0xff) * INV_255
            inFloats[2 * inPlane + i] = (rgbaIn.get(p + 2).toInt() and 0xff) * INV_255
        }
        inBuf.rewind()
        return OnnxTensor.createTensor(env, inBuf, inShape).use { tensor ->
            session.run(Collections.singletonMap("image", tensor)).use { res ->
                val outTensor = res.get(0) as OnnxTensor
                val fb = outTensor.floatBuffer
                val outPlane = OUT_W * OUT_H
                for (i in 0 until outPlane) {
                    val r = (fb.get(i) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                    val g = (fb.get(outPlane + i) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                    val b = (fb.get(2 * outPlane + i) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                    val p = i * 4
                    rgbaOut.put(p, r)
                    rgbaOut.put(p + 1, g)
                    rgbaOut.put(p + 2, b)
                    rgbaOut.put(p + 3, 255.toByte())
                }
                true
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        session.close()
    }

    companion object {
        const val IN_W = 128
        const val IN_H = 128
        const val OUT_W = 512
        const val OUT_H = 512
        private const val INV_255 = 1f / 255f
        private const val MODEL_DIR = "quicksrnet"
        private val FILES = listOf("quicksrnetsmall.onnx", "quicksrnetsmall.data")

        fun prepareModelDir(assets: AssetManager, baseDir: File): File {
            val dir = File(baseDir, MODEL_DIR)
            if (!dir.exists()) dir.mkdirs()
            for (name in FILES) {
                val target = File(dir, name)
                if (target.isFile && target.length() > 0L) continue
                val tmp = File(dir, "$name.tmp")
                assets.open("quicksrnet/$name").use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
            return dir
        }

        fun create(assets: AssetManager, baseDir: File): QuickSr? = try {
            val dir = prepareModelDir(assets, baseDir)
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            val session = env.createSession(File(dir, "quicksrnetsmall.onnx").absolutePath, opts)
            Log.i("QuickSR", "QuickSRNetSmall loaded OK from ${dir.absolutePath}")
            QuickSr(env, session)
        } catch (t: Throwable) {
            Log.e("QuickSR", "Failed to load QuickSRNetSmall", t)
            null
        }

        fun create(context: Context): QuickSr? = create(context.assets, context.noBackupFilesDir)
    }
}
