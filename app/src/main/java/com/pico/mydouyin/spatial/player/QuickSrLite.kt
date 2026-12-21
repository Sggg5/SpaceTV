package com.pico.mydouyin.spatial.player

import android.content.res.AssetManager
import android.util.Log
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Hardware-accelerated Qualcomm QuickSRNetSmall (4x AI super-resolution) via TFLite.
 * Supports:
 * - Adreno 840 GPU delegate (OpenCL, float32 NHWC 128x128x3 -> 512x512x3)
 * - NNAPI / XNNPACK (W8A8 UINT8 NHWC 128x128x3 -> 512x512x3)
 */
internal class QuickSrLite(
    private val interpreter: Interpreter,
    private val gpuDelegate: GpuDelegate?,
    private val quantized: Boolean,
    val backend: String,
) : AutoCloseable {
    private val inBytes = if (quantized) IN_W * IN_H * 3 else IN_W * IN_H * 3 * 4
    private val outBytes = if (quantized) OUT_W * OUT_H * 3 else OUT_W * OUT_H * 3 * 4
    private val inBuf = ByteBuffer.allocateDirect(inBytes).order(ByteOrder.nativeOrder())
    private val outBuf = ByteBuffer.allocateDirect(outBytes).order(ByteOrder.nativeOrder())
    @Volatile private var closed = false

    fun upscale(rgbaIn: ByteBuffer, rgbaOut: ByteBuffer): Boolean {
        if (closed) return false
        val inPx = IN_W * IN_H
        val outPx = OUT_W * OUT_H
        inBuf.rewind()
        outBuf.rewind()
        if (quantized) {
            for (i in 0 until inPx) {
                val p = i * 4
                inBuf.put(rgbaIn.get(p))
                inBuf.put(rgbaIn.get(p + 1))
                inBuf.put(rgbaIn.get(p + 2))
            }
            inBuf.rewind()
            interpreter.run(inBuf, outBuf)
            outBuf.rewind()
            for (i in 0 until outPx) {
                val p = i * 4
                rgbaOut.put(p, outBuf.get())
                rgbaOut.put(p + 1, outBuf.get())
                rgbaOut.put(p + 2, outBuf.get())
                rgbaOut.put(p + 3, 255.toByte())
            }
        } else {
            val inv = 1f / 255f
            for (i in 0 until inPx) {
                val p = i * 4
                inBuf.putFloat((rgbaIn.get(p).toInt() and 0xff) * inv)
                inBuf.putFloat((rgbaIn.get(p + 1).toInt() and 0xff) * inv)
                inBuf.putFloat((rgbaIn.get(p + 2).toInt() and 0xff) * inv)
            }
            inBuf.rewind()
            interpreter.run(inBuf, outBuf)
            outBuf.rewind()
            for (i in 0 until outPx) {
                val r = (outBuf.float * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                val g = (outBuf.float * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                val b = (outBuf.float * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                val p = i * 4
                rgbaOut.put(p, r)
                rgbaOut.put(p + 1, g)
                rgbaOut.put(p + 2, b)
                rgbaOut.put(p + 3, 255.toByte())
            }
        }
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { interpreter.close() }
        runCatching { gpuDelegate?.close() }
    }

    companion object {
        const val IN_W = 128
        const val IN_H = 128
        const val OUT_W = 512
        const val OUT_H = 512

        private fun loadAsset(assets: AssetManager, name: String): ByteBuffer {
            val bytes = assets.open("quicksrnet/$name").use { it.readBytes() }
            return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
                put(bytes)
                rewind()
            }
        }

        fun createGpu(assets: AssetManager): QuickSrLite? = try {
            val model = loadAsset(assets, "quicksrnetsmall_fp.tflite")
            val delegate = GpuDelegate()
            val opts = Interpreter.Options().apply { addDelegate(delegate) }
            val interp = Interpreter(model, opts)
            Log.i("QuickSRLite", "Created GPU delegate backend (Adreno OpenCL)")
            QuickSrLite(interp, delegate, quantized = false, backend = "TFLite-GPU")
        } catch (t: Throwable) {
            Log.w("QuickSRLite", "GPU delegate unavailable", t)
            null
        }

        fun createQuantized(assets: AssetManager, useNnapi: Boolean): QuickSrLite? = try {
            val model = loadAsset(assets, "quicksrnetsmall_w8a8.tflite")
            val opts = Interpreter.Options().apply {
                setNumThreads(4)
                setUseNNAPI(useNnapi)
            }
            val interp = Interpreter(model, opts)
            val label = if (useNnapi) "TFLite-W8A8-NNAPI" else "TFLite-W8A8-CPU"
            Log.i("QuickSRLite", "Created $label backend")
            QuickSrLite(interp, null, quantized = true, backend = label)
        } catch (t: Throwable) {
            Log.w("QuickSRLite", "Quantized backend (nnapi=$useNnapi) unavailable", t)
            null
        }
    }
}
