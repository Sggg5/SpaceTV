package com.pico.mydouyin.spatial.player

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Push-to-talk offline voice command controller using the bundled SenseVoice ONNX model.
 * Records up to 3.5s of 16 kHz mono PCM16, runs local recognition, and dispatches [VoiceCommand].
 */
internal class VoiceControl(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onStatus: (String) -> Unit,
    private val onCommand: (VoiceCommand, String) -> Unit
) {
    var listening by mutableStateOf(false)
        private set

    private var job: Job? = null
    @Volatile private var stopRequested = false
    private val modelLock = Mutex()
    private var recognizer: OfflineRecognizer? = null

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun toggle(requestPermission: () -> Unit) {
        if (listening) {
            stopRequested = true
            return
        }
        if (!hasPermission()) {
            requestPermission()
            onStatus("请允许麦克风权限后再试")
            return
        }
        stopRequested = false
        listening = true
        onStatus("正在听… 再点一次结束")
        job = scope.launch {
            try {
                val samples = withContext(Dispatchers.IO) { recordSamples() }
                if (samples.size < 3200) {
                    onStatus("未录到有效语音")
                    return@launch
                }
                onStatus("识别中…")
                val text = withContext(Dispatchers.Default) {
                    val rec = ensureRecognizer()
                    val stream = rec.createStream()
                    try {
                        stream.acceptWaveform(samples, SAMPLE_RATE)
                        rec.decode(stream)
                        rec.getResult(stream).text.trim()
                    } finally {
                        stream.release()
                    }
                }
                if (text.isBlank()) {
                    onStatus("未识别到指令")
                    return@launch
                }
                val cmd = VoiceCommandParser.parse(text)
                if (cmd == null) {
                    onStatus("未识别指令：$text")
                } else {
                    onCommand(cmd, text)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                onStatus("语音识别不可用：${t.message?.take(40) ?: t.javaClass.simpleName}")
            } finally {
                listening = false
                job = null
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun recordSamples(): FloatArray {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SAMPLE_RATE / 2)
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )
        check(record.state == AudioRecord.STATE_INITIALIZED) { "麦克风初始化失败" }
        val maxSamples = (SAMPLE_RATE * MAX_SECONDS).toInt()
        val shortBuf = ShortArray(1600)
        val out = FloatArray(maxSamples)
        var written = 0
        try {
            record.startRecording()
            while (written < maxSamples && !stopRequested && !Thread.currentThread().isInterrupted) {
                val n = record.read(shortBuf, 0, minOf(shortBuf.size, maxSamples - written))
                if (n <= 0) break
                for (i in 0 until n) out[written + i] = shortBuf[i] / 32768f
                written += n
            }
        } finally {
            runCatching { record.stop() }
            runCatching { record.release() }
        }
        return if (written == out.size) out else out.copyOf(written)
    }

    private suspend fun ensureRecognizer(): OfflineRecognizer = modelLock.withLock {
        recognizer?.let { return@withLock it }
        val cfg = OfflineRecognizerConfig()
        cfg.modelConfig.apply {
            numThreads = 2
            tokens = "sensevoice/tokens.txt"
            senseVoice = OfflineSenseVoiceModelConfig().apply {
                model = "sensevoice/model.int8.onnx"
                language = "auto"
                useInverseTextNormalization = true
            }
        }
        return@withLock OfflineRecognizer(context.assets, cfg).also { recognizer = it }
    }

    fun release() {
        job?.cancel()
        job = null
        listening = false
        val rec = recognizer
        recognizer = null
        runCatching { rec?.release() }
    }

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val MAX_SECONDS = 3.5f
    }
}
