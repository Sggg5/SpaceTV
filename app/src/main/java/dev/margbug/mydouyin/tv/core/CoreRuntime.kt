package dev.margbug.mydouyin.tv.core

import android.content.Context
import android.os.Build
import com.pico.mydouyin.spatial.BuildConfig
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface CoreStart {
    data class Ready(val endpoint: CoreEndpoint) : CoreStart
    data class LibraryMissing(val reason: String) : CoreStart
    data class Failed(val message: String) : CoreStart
}

/**
 * Starts and stops the in-process Go core via [CoreBridge].
 */
object CoreRuntime {
    private const val STARTING = "starting"
    private const val CRASH_LOG = "crash.log"
    private const val PREF_NAME = "mydouyin_core_prefs"
    private const val KEY_DEVICE_ID = "device_id"

    fun dataDir(context: Context): File = context.filesDir.resolve("core").apply { mkdirs() }

    suspend fun start(context: Context, systemProxy: String = ""): CoreStart = withContext(Dispatchers.IO) {
        val dataDir = dataDir(context)
        val marker = dataDir.resolve(STARTING)
        dataDir.resolve(CRASH_LOG).delete()
        marker.writeText("load")
        try {
            CoreBridge.load(dataDir)?.let {
                return@withContext CoreStart.LibraryMissing(it.message ?: it.toString())
            }
            marker.writeText("start")
            val config = CoreStartConfig(
                deviceId = deviceId(context),
                deviceName = "PICO ${Build.MODEL}".trim(),
                appVersion = BuildConfig.VERSION_NAME,
                systemProxy = systemProxy,
                enableRemoteWeb = true,
            )
            val raw = runCatching {
                CoreBridge.startCore(
                    dataDir.absolutePath,
                    context.cacheDir.resolve("core").apply { mkdirs() }.absolutePath,
                    CoreJson.encodeToString(CoreStartConfig.serializer(), config),
                )
            }.getOrElse {
                return@withContext CoreStart.Failed(it.message ?: it.toString())
            }
            parse(raw)
        } finally {
            marker.delete()
        }
    }

    fun stop() {
        if (CoreBridge.isLoaded) {
            runCatching { CoreBridge.stopCore() }
        }
    }

    fun trimMemory(level: Int) {
        if (CoreBridge.isLoaded) {
            runCatching { CoreBridge.trimMemory(level) }
        }
    }

    internal fun parse(raw: String): CoreStart {
        val endpoint = runCatching {
            CoreJson.decodeFromString(CoreEndpoint.serializer(), raw)
        }.getOrElse {
            return CoreStart.Failed("核心返回解析失败: ${it.message}")
        }
        if (endpoint.error.isNotBlank()) {
            return CoreStart.Failed(endpoint.error)
        }
        if (endpoint.apiBaseUrl.isBlank() || endpoint.token.isBlank()) {
            return CoreStart.Failed("核心返回缺少 API 地址或 Token")
        }
        return CoreStart.Ready(endpoint)
    }

    private fun deviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = "pico-" + UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }
}
