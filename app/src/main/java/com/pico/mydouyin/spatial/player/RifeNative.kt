package com.pico.mydouyin.spatial.player

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import java.io.File
import java.nio.ByteBuffer

internal object RifeNative {
    @Volatile private var loaded = false
    @Volatile private var loadFailed = false
    @Volatile var modelRootDir: File? = null

    fun ensureLoaded(): Boolean {
        if (loaded) return true
        if (loadFailed) return false
        return synchronized(this) {
            if (loaded) return@synchronized true
            if (loadFailed) return@synchronized false
            try {
                System.loadLibrary("rife_jni")
                loaded = true
                true
            } catch (t: Throwable) {
                Log.e("RifeNative", "Failed to load librife_jni.so", t)
                loadFailed = true
                false
            }
        }
    }

    @JvmStatic external fun nativeCreate(modelDir: String, useGpu: Boolean): Long
    @JvmStatic external fun nativeProcess(
        handle: Long,
        in0: ByteBuffer,
        in1: ByteBuffer,
        out: ByteBuffer,
        width: Int,
        height: Int,
        timestep: Float,
    ): Int
    @JvmStatic external fun nativeRelease(handle: Long)
    @JvmStatic external fun nativeSrCreate(paramPath: String, binPath: String, useGpu: Boolean): Long
    @JvmStatic external fun nativeSrProcess(
        handle: Long,
        input: ByteBuffer,
        output: ByteBuffer,
        width: Int,
        height: Int,
    ): Int
    @JvmStatic external fun nativeSrRelease(handle: Long)
}

internal class SrSession(private val handle: Long) : AutoCloseable {
    @Volatile private var closed = false

    fun upscale2x(input: ByteBuffer, output: ByteBuffer, width: Int, height: Int): Boolean {
        if (closed || handle == 0L) return false
        return RifeNative.nativeSrProcess(handle, input, output, width, height) == 0
    }

    override fun close() {
        if (closed) return
        closed = true
        if (handle != 0L) RifeNative.nativeSrRelease(handle)
    }

    companion object {
        private const val MODEL_DIR = "esrgan-x2"
        private const val PARAM = "realesr-animevideov3-x2.param"
        private const val BIN = "realesr-animevideov3-x2.bin"

        fun prepareModelFiles(assets: AssetManager, baseDir: File): Pair<File, File> {
            val dir = File(baseDir, MODEL_DIR)
            if (!dir.exists()) dir.mkdirs()
            for (name in listOf(PARAM, BIN)) {
                val target = File(dir, name)
                if (target.isFile && target.length() > 0L) continue
                val tmp = File(dir, "$name.tmp")
                assets.open("esrgan/$name").use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
            return File(dir, PARAM) to File(dir, BIN)
        }

        fun create(assets: AssetManager, modelRootDir: File, useGpu: Boolean = true): SrSession? {
            if (!RifeNative.ensureLoaded()) return null
            return try {
                val (param, bin) = prepareModelFiles(assets, modelRootDir)
                val h = RifeNative.nativeSrCreate(param.absolutePath, bin.absolutePath, useGpu)
                if (h != 0L) SrSession(h) else null
            } catch (t: Throwable) {
                Log.e("SrSession", "Failed to initialize Real-ESRGAN x2", t)
                null
            }
        }

        fun create(context: Context, useGpu: Boolean = true): SrSession? =
            create(context.assets, context.noBackupFilesDir, useGpu)
    }
}

internal class RifeSession(private val handle: Long) : AutoCloseable {
    @Volatile private var closed = false

    fun interpolate(
        in0: ByteBuffer,
        in1: ByteBuffer,
        out: ByteBuffer,
        width: Int,
        height: Int,
        timestep: Float = 0.5f,
    ): Boolean {
        if (closed || handle == 0L) return false
        return RifeNative.nativeProcess(handle, in0, in1, out, width, height, timestep) == 0
    }

    override fun close() {
        if (closed) return
        closed = true
        if (handle != 0L) RifeNative.nativeRelease(handle)
    }

    companion object {
        private const val MODEL_DIR = "rife-v4.6"
        private val FILES = listOf("flownet.param", "flownet.bin")

        fun prepareModelDir(assets: AssetManager, baseDir: File): File {
            val dir = File(baseDir, MODEL_DIR)
            if (!dir.exists()) dir.mkdirs()
            for (name in FILES) {
                val target = File(dir, name)
                if (target.isFile && target.length() > 0L) continue
                val tmp = File(dir, "$name.tmp")
                assets.open("rife/$name").use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
            return dir
        }

        fun create(assets: AssetManager, modelRootDir: File, useGpu: Boolean = true): RifeSession? {
            if (!RifeNative.ensureLoaded()) return null
            return try {
                val dir = prepareModelDir(assets, modelRootDir)
                val h = RifeNative.nativeCreate(dir.absolutePath, useGpu)
                if (h != 0L) RifeSession(h) else null
            } catch (t: Throwable) {
                Log.e("RifeSession", "Failed to initialize RIFE v4.6", t)
                null
            }
        }

        fun create(context: Context, useGpu: Boolean = true): RifeSession? =
            create(context.assets, context.noBackupFilesDir, useGpu)
    }
}
