package com.pico.mydouyin.spatial.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Offline Chinese TTS speaker powered by the bundled sherpa-onnx OfflineTts runtime
 * and the `vits-icefall-zh-aishell3` model stored in `noBackupFilesDir/tts/vits-icefall-zh-aishell3`.
 */
internal class CaptionSpeaker(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onDuckChanged: (Boolean) -> Unit,
) {
    private val modelDir = File(context.noBackupFilesDir, "tts/$MODEL_NAME")
    private val loadMutex = Mutex()
    private val synthMutex = Mutex()
    private val cache = LruCache<String, GeneratedAudio>(32)
    private val http = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    @Volatile private var tts: OfflineTts? = null
    @Volatile private var activeTrack: AudioTrack? = null
    private var loadJob: Job? = null
    private var speakJob: Job? = null
    private var prefetchJob: Job? = null

    var status by mutableStateOf("")
        private set

    fun hasModel(): Boolean = REQUIRED_FILES.all { name ->
        val f = File(modelDir, name)
        f.isFile && f.length() > 0L
    }

    fun ensureReady() {
        if (tts != null || loadJob?.isActive == true) return
        loadJob = scope.launch(Dispatchers.IO) {
            loadMutex.withLock {
                if (tts != null) return@withLock
                try {
                    if (!hasModel()) {
                        downloadModel()
                    }
                    withContext(Dispatchers.Main) { status = "正在加载离线语音包…" }
                    val fsts = OPTIONAL_FSTS
                        .map { File(modelDir, it) }
                        .filter { it.isFile && it.length() > 0L }
                        .joinToString(",") { it.absolutePath }
                    val vits = OfflineTtsVitsModelConfig(
                        model = File(modelDir, "model.onnx").absolutePath,
                        lexicon = File(modelDir, "lexicon.txt").absolutePath,
                        tokens = File(modelDir, "tokens.txt").absolutePath,
                    )
                    val config = OfflineTtsConfig(
                        model = OfflineTtsModelConfig(
                            vits = vits,
                            numThreads = 2,
                        ),
                        ruleFsts = fsts,
                    )
                    val engine = OfflineTts(assetManager = null, config = config)
                    tts = engine
                    withContext(Dispatchers.Main) { status = "" }
                    Log.i(TAG, "OfflineTts ready (sr=${engine.sampleRate()}, speakers=${engine.numSpeakers()})")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed to init OfflineTts", t)
                    withContext(Dispatchers.Main) { status = "离线语音包加载失败，点击重试" }
                }
            }
        }
    }

    private suspend fun downloadModel() {
        modelDir.mkdirs()
        for (name in REQUIRED_FILES) {
            val target = File(modelDir, name)
            if (target.isFile && target.length() > 0L) continue
            downloadSingleFile(name, target, required = true)
        }
        for (name in OPTIONAL_FSTS) {
            val target = File(modelDir, name)
            if (target.isFile && target.length() > 0L) continue
            runCatching { downloadSingleFile(name, target, required = false) }
        }
    }

    private suspend fun downloadSingleFile(name: String, target: File, required: Boolean) {
        val urls = MIRROR_BASES.map { "$it/$name" }
        var lastError: Throwable? = null
        for (url in urls) {
            val part = File(modelDir, "$name.part")
            try {
                if (name == "model.onnx") {
                    withContext(Dispatchers.Main) { status = "正在下载离线语音包 0%…" }
                } else {
                    withContext(Dispatchers.Main) { status = "正在下载语音组件…" }
                }
                val req = Request.Builder().url(url).build()
                http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) error("HTTP ${res.code} for $url")
                    val body = res.body ?: error("Empty body for $url")
                    val total = body.contentLength()
                    var read = 0L
                    var lastPct = -1
                    body.byteStream().use { input ->
                        FileOutputStream(part).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                read += n
                                if (name == "model.onnx" && total > 0L) {
                                    val pct = ((read * 100L) / total).toInt().coerceIn(0, 100)
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        withContext(Dispatchers.Main) {
                                            status = "正在下载离线语音包 $pct%…"
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (part.length() <= 0L) error("Downloaded empty file: $name")
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                part.delete()
                throw e
            } catch (t: Throwable) {
                part.delete()
                lastError = t
                Log.w(TAG, "Download failed from $url: ${t.message}")
            }
        }
        if (required) throw (lastError ?: IllegalStateException("Failed to download $name"))
    }

    private fun cleanForSpeech(raw: String): String =
        raw.replace(Regex("[\\r\\n]+"), " ")
            .replace(Regex("\\([^)]*\\)|（[^）]*）|\\[[^]]*]|【[^】]*】"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun cacheKey(sid: Int, speed: Float, text: String): String =
        "$sid/${(speed * 100).roundToInt()}/$text"

    fun prefetch(rawText: String, sid: Int, speed: Float) {
        val engine = tts ?: return
        val text = cleanForSpeech(rawText)
        if (text.isEmpty()) return
        val clampedSpeed = speed.coerceIn(0.8f, 1.6f)
        val key = cacheKey(sid, clampedSpeed, text)
        if (cache.get(key) != null) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(Dispatchers.Default) {
            synthMutex.withLock {
                if (!isActive || cache.get(key) != null) return@withLock
                runCatching { engine.generate(text, sid, clampedSpeed) }
                    .onSuccess { audio ->
                        if (audio.samples.isNotEmpty()) cache.put(key, audio)
                    }
                    .onFailure { Log.w(TAG, "Prefetch synth failed: ${it.message}") }
            }
        }
    }

    fun speak(rawText: String, sid: Int, speed: Float, availableMs: Long) {
        val text = cleanForSpeech(rawText)
        if (text.isEmpty()) return
        stopSpeaking()
        val engine = tts
        if (engine == null) {
            ensureReady()
            return
        }
        val estimatedMs = (text.length * 260L).coerceAtLeast(600L)
        val boost = if (availableMs > 600L && estimatedMs > availableMs) {
            (estimatedMs.toFloat() / availableMs.toFloat()).coerceIn(1.0f, 1.3f)
        } else 1.0f
        val effSpeed = (speed * boost).coerceIn(0.8f, 1.6f)
        val baseKey = cacheKey(sid, speed.coerceIn(0.8f, 1.6f), text)
        val effKey = cacheKey(sid, effSpeed, text)
        speakJob = scope.launch(Dispatchers.Default) {
            var track: AudioTrack? = null
            var ducked = false
            try {
                val audio = cache.get(effKey) ?: cache.get(baseKey) ?: synthMutex.withLock {
                    if (!isActive) return@launch
                    cache.get(effKey) ?: engine.generate(text, sid, effSpeed).also {
                        if (it.samples.isNotEmpty()) cache.put(effKey, it)
                    }
                }
                if (!isActive || audio.samples.isEmpty()) return@launch
                val samples = audio.samples
                val pcm = ShortArray(samples.size) { i ->
                    (samples[i].coerceIn(-1f, 1f) * 0.95f * Short.MAX_VALUE).toInt().toShort()
                }
                val sr = audio.sampleRate.coerceAtLeast(8000)
                val minBuf = AudioTrack.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(4096)
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(minBuf, 4096 * 2))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                activeTrack = track
                withContext(Dispatchers.Main) {
                    ducked = true
                    onDuckChanged(true)
                }
                track.play()
                val chunk = 2048
                var offset = 0
                while (isActive && offset < pcm.size) {
                    val count = minOf(chunk, pcm.size - offset)
                    val written = track.write(pcm, offset, count)
                    if (written <= 0) break
                    offset += written
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "TTS playback failed: ${t.message}")
            } finally {
                if (activeTrack === track) activeTrack = null
                track?.let {
                    runCatching { it.pause(); it.flush(); it.stop(); it.release() }
                }
                if (ducked) {
                    withContext(Dispatchers.Main.immediate) { onDuckChanged(false) }
                }
            }
        }
    }

    fun stopSpeaking() {
        speakJob?.cancel()
        speakJob = null
        activeTrack?.let { t ->
            activeTrack = null
            runCatching { t.pause(); t.flush(); t.stop() }
        }
        onDuckChanged(false)
    }

    fun release() {
        stopSpeaking()
        prefetchJob?.cancel()
        prefetchJob = null
        loadJob?.cancel()
        loadJob = null
        http.dispatcher.cancelAll()
        val old = tts
        tts = null
        cache.evictAll()
        scope.launch(Dispatchers.Default) {
            runCatching { old?.release() }
        }
    }

    companion object {
        private const val TAG = "CaptionSpeaker"
        private const val MODEL_NAME = "vits-icefall-zh-aishell3"
        val VOICES = listOf(
            "女声1" to 66,
            "女声2" to 99,
            "男声" to 21,
        )
        private val REQUIRED_FILES = listOf("model.onnx", "lexicon.txt", "tokens.txt")
        private val OPTIONAL_FSTS = listOf("phone.fst", "date.fst", "number.fst")
        private val MIRROR_BASES = listOf(
            "https://hf-mirror.com/csukuangfj/vits-icefall-zh-aishell3/resolve/main",
            "https://huggingface.co/csukuangfj/vits-icefall-zh-aishell3/resolve/main",
        )
    }
}
