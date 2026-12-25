package com.pico.mydouyin.spatial.player

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer

/**
 * Optional on-device Robust Video Matting (RVM) session powered by ONNX Runtime Android.
 * Expects `rvm_mobilenetv3.onnx` inside [Context.getNoBackupFilesDir]/rvm/.
 * Never bundled directly in the APK to keep install size fast and clean.
 */
internal object RvmMatting {
    const val MODEL_NAME = "rvm_mobilenetv3.onnx"
    private const val ASSET_PATH = "rvm/$MODEL_NAME"
    const val IN_W = 384
    const val IN_H = 216

    @Volatile var appContext: Context? = null

    fun modelFile(context: Context): File =
        File(File(context.noBackupFilesDir, "rvm"), MODEL_NAME)

    fun hasAsset(context: Context): Boolean = runCatching {
        context.assets.open(ASSET_PATH).use { it.available() > 0 }
    }.getOrDefault(false)

    fun isAvailable(context: Context): Boolean =
        modelFile(context).let { it.isFile && it.length() > 1024L } || hasAsset(context)

    fun ensureModelFile(context: Context): File? {
        val dst = modelFile(context)
        if (dst.isFile && dst.length() > 1024L) return dst
        return runCatching {
            dst.parentFile?.mkdirs()
            val tmp = File(dst.parentFile, "$MODEL_NAME.tmp")
            context.assets.open(ASSET_PATH).use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            if (tmp.length() > 1024L) {
                if (dst.exists()) dst.delete()
                check(tmp.renameTo(dst)) { "Failed to rename RVM model" }
                dst
            } else {
                tmp.delete()
                null
            }
        }.onFailure { Log.w("RvmMatting", "Failed to extract RVM asset", it) }.getOrNull()
    }

    fun create(context: Context): RvmSession? {
        val file = ensureModelFile(context) ?: run {
            Log.w("RvmMatting", "RVM model file unavailable")
            return null
        }
        Log.i("RvmMatting", "Loading RVM model from ${file.absolutePath} (${file.length()} bytes)")
        return runCatching { RvmSession(file) }
            .onSuccess { Log.i("RvmMatting", "RVM session ready") }
            .onFailure { Log.w("RvmMatting", "Failed to load RVM model", it) }
            .getOrNull()
    }
}

internal class RvmSession(modelFile: File) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val opts = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(2)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
    }
    private val session = env.createSession(modelFile.absolutePath, opts)
    private val srcShape = longArrayOf(1, 3, RvmMatting.IN_H.toLong(), RvmMatting.IN_W.toLong())
    private val srcFloats = FloatArray(3 * RvmMatting.IN_W * RvmMatting.IN_H)
    private val zeroState = FloatArray(1)
    private val stateShape = longArrayOf(1, 1, 1, 1)
    private var r1: FloatArray = zeroState
    private var r2: FloatArray = zeroState
    private var r3: FloatArray = zeroState
    private var r4: FloatArray = zeroState
    private var rShapes = arrayOf(stateShape, stateShape, stateShape, stateShape)
    private val downsample = floatArrayOf(0.5f)

    fun resetState() {
        r1 = zeroState; r2 = zeroState; r3 = zeroState; r4 = zeroState
        rShapes = arrayOf(stateShape, stateShape, stateShape, stateShape)
    }

    /**
     * Reads [rgba] ([RvmMatting.IN_W]x[RvmMatting.IN_H] RGBA8888) and writes single-channel
     * foreground alpha mask (0..255) into [alphaOut].
     */
    fun segment(rgba: ByteBuffer, alphaOut: ByteBuffer): Boolean {
        return try {
            val w = RvmMatting.IN_W
            val h = RvmMatting.IN_H
            val plane = w * h
            // GL glReadPixels rows start at the bottom; RVM expects top-first planar RGB.
            for (y in 0 until h) {
                val srcRow = (h - 1 - y) * w * 4
                val dstRow = y * w
                for (x in 0 until w) {
                    val p = srcRow + x * 4
                    val dst = dstRow + x
                    srcFloats[dst] = (rgba.get(p).toInt() and 0xFF) / 255f
                    srcFloats[plane + dst] = (rgba.get(p + 1).toInt() and 0xFF) / 255f
                    srcFloats[plane * 2 + dst] = (rgba.get(p + 2).toInt() and 0xFF) / 255f
                }
            }
            val inputs = HashMap<String, OnnxTensor>(6)
            inputs["src"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(srcFloats), srcShape)
            inputs["r1i"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(r1), rShapes[0])
            inputs["r2i"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(r2), rShapes[1])
            inputs["r3i"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(r3), rShapes[2])
            inputs["r4i"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(r4), rShapes[3])
            inputs["downsample_ratio"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(downsample), longArrayOf(1))
            try {
                session.run(inputs).use { out ->
                    val pha = out.get("pha").orElse(null) as? OnnxTensor ?: return false
                    val buf = pha.floatBuffer
                    alphaOut.rewind()
                    val count = minOf(plane, buf.remaining())
                    for (i in 0 until count) {
                        val v = (buf.get(i).coerceIn(0f, 1f) * 255f).toInt()
                        alphaOut.put(v.toByte())
                    }
                    alphaOut.rewind()
                    fun capture(name: String, idx: Int): FloatArray? {
                        val t = out.get(name).orElse(null) as? OnnxTensor ?: return null
                        val info = t.info as? ai.onnxruntime.TensorInfo ?: return null
                        rShapes[idx] = info.shape
                        val fb = t.floatBuffer
                        val copy = FloatArray(fb.remaining())
                        fb.get(copy)
                        return copy
                    }
                    capture("r1o", 0)?.let { r1 = it }
                    capture("r2o", 1)?.let { r2 = it }
                    capture("r3o", 2)?.let { r3 = it }
                    capture("r4o", 3)?.let { r4 = it }
                }
                true
            } finally {
                inputs.values.forEach { runCatching { it.close() } }
            }
        } catch (t: Throwable) {
            Log.w("RvmMatting", "RVM segment failed", t)
            resetState()
            false
        }
    }

    override fun close() {
        runCatching { session.close() }
        runCatching { opts.close() }
    }
}
