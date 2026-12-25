package com.pico.mydouyin.spatial.player

import android.content.Context
import android.util.Log
import java.nio.ByteBuffer

internal object RvmNative {
    @Volatile var loaded = false

    init {
        try {
            System.loadLibrary("MNN")
            runCatching { System.loadLibrary("MNN_CL") }
                .onFailure { Log.w("RvmMatting", "MNN_CL unavailable, will use CPU") }
            System.loadLibrary("spacetv_mnn_cl")
            loaded = true
        } catch (t: Throwable) {
            Log.w("RvmMatting", "Failed to load libspacetv_mnn_cl", t)
        }
    }

    external fun nativeCreate(modelBytes: ByteArray): Long
    external fun nativeBackend(handle: Long): String
    external fun nativeReset(handle: Long)
    external fun nativeRun(
        handle: Long,
        rgba: ByteBuffer,
        activeW: Int,
        activeH: Int,
        alphaOut: ByteBuffer,
    ): Boolean
    external fun nativeRelease(handle: Long)
}

/**
 * Real-time Robust Video Matting (RVM MobileNetV3) powered by native MNN 3.6.2 OpenCL FP16
 * (`libspacetv_mnn_cl.so`) with safe GPU/CPU tensor staging (`copyFromHostTensor` /
 * `copyToHostTensor`) and motion-adaptive temporal smoothing in C++.
 */
internal object RvmMatting {
    const val MODEL_NAME = "rvm_mobilenetv3_384_fp16.mnn"
    private const val ASSET_PATH = "rvm/$MODEL_NAME"
    const val SIZE = 384
    const val PLANE = SIZE * SIZE

    @Volatile var appContext: Context? = null

    fun hasAsset(context: Context): Boolean = runCatching {
        context.assets.open(ASSET_PATH).use { it.available() > 0 }
    }.getOrDefault(false)

    fun isAvailable(context: Context): Boolean = hasAsset(context)

    fun create(context: Context): RvmSession? {
        if (!RvmNative.loaded) {
            Log.w("RvmMatting", "Native MNN RVM bridge not loaded")
            return null
        }
        val bytes = runCatching {
            context.assets.open(ASSET_PATH).use { it.readBytes() }
        }.onFailure {
            Log.w("RvmMatting", "Failed to read $ASSET_PATH", it)
        }.getOrNull() ?: return null
        Log.i("RvmMatting", "Loading native MNN OpenCL RVM model (${bytes.size} bytes)...")
        val handle = RvmNative.nativeCreate(bytes)
        if (handle == 0L) {
            Log.w("RvmMatting", "nativeCreate returned 0")
            return null
        }
        return RvmSession(handle).also {
            Log.i("RvmMatting", "RVM session ready (backend=${it.backendName})")
        }
    }
}

internal class RvmSession(private var handle: Long) : AutoCloseable {
    val backendName: String = RvmNative.nativeBackend(handle)

    fun resetState() {
        val h = handle
        if (h != 0L) RvmNative.nativeReset(h)
    }

    fun segmentSquare(
        rgba: ByteBuffer,
        activeW: Int,
        activeH: Int,
        alphaOut: ByteBuffer,
    ): Boolean {
        val h = handle
        if (h == 0L) return false
        alphaOut.rewind()
        val ok = RvmNative.nativeRun(h, rgba, activeW, activeH, alphaOut)
        alphaOut.rewind()
        return ok
    }

    override fun close() {
        val h = handle
        if (h != 0L) {
            handle = 0L
            RvmNative.nativeRelease(h)
        }
    }
}
