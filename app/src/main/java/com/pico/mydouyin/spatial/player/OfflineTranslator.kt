package com.pico.mydouyin.spatial.player

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.nio.LongBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Pure offline MarianMT (Opus-MT) translator using ONNX Runtime Android.
 * Supports Japanese -> Simplified Chinese (ja-zh) and English -> Simplified Chinese (en-zh).
 * Models live in [Context.getNoBackupFilesDir]/mt/{ja-zh,en-zh}/ so the APK stays fast to install.
 */
internal class OfflineTranslator(private val mtRootDir: File) {
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val lock = Mutex()
    private val sessions = ConcurrentHashMap<String, MarianModel>()

    fun hasModel(pair: String): Boolean {
        val dir = File(mtRootDir, pair)
        return File(dir, "encoder_model.onnx").isFile &&
            File(dir, "decoder_model.onnx").isFile &&
            File(dir, "source.spm").isFile &&
            File(dir, "vocab.json").isFile
    }

    suspend fun translate(text: String, pair: String): String? = lock.withLock {
        val clean = text.trim()
        if (clean.isEmpty()) return@withLock null
        if (!hasModel(pair)) return@withLock null
        return@withLock try {
            val model = sessions.getOrPut(pair) { loadModel(pair) }
            model.translate(clean)
        } catch (t: Throwable) {
            Log.e(TAG, "Offline translate failed for $pair", t)
            null
        }
    }

    private fun loadModel(pair: String): MarianModel {
        val dir = File(mtRootDir, pair)
        Log.i(TAG, "Loading offline MT model: $pair from ${dir.absolutePath}")
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
        }
        val enc = env.createSession(File(dir, "encoder_model.onnx").absolutePath, opts)
        val dec = env.createSession(File(dir, "decoder_model.onnx").absolutePath, opts)
        val vocabJson = JSONObject(File(dir, "vocab.json").readText(Charsets.UTF_8))
        val idToToken = HashMap<Int, String>(vocabJson.length())
        val tokenToId = HashMap<String, Int>(vocabJson.length())
        val keys = vocabJson.keys()
        while (keys.hasNext()) {
            val tok = keys.next()
            val id = vocabJson.getInt(tok)
            idToToken[id] = tok
            tokenToId[tok] = id
        }
        val spmScores = SentencePieceLite.readScores(File(dir, "source.spm").readBytes())
        Log.i(TAG, "Loaded offline MT model: $pair (vocab=${tokenToId.size}, spm=${spmScores.size})")
        return MarianModel(env, enc, dec, tokenToId, idToToken, spmScores)
    }

    fun close() {
        sessions.values.forEach { runCatching { it.close() } }
        sessions.clear()
    }

    companion object {
        private const val TAG = "OfflineMT"
        private const val MODEL_ROOT = "mt"
        fun defaultRoot(context: Context): File = File(context.noBackupFilesDir, MODEL_ROOT)
        fun detectSourcePair(text: String, preferJapanese: Boolean): String {
            if (preferJapanese) return "ja-zh"
            val hasKana = text.any { it in '\u3040'..'\u30ff' }
            if (hasKana) return "ja-zh"
            val asciiLetters = text.count { it in 'a'..'z' || it in 'A'..'Z' }
            if (asciiLetters >= 2) return "en-zh"
            return "ja-zh"
        }
    }
}

private class MarianModel(
    private val env: OrtEnvironment,
    private val enc: OrtSession,
    private val dec: OrtSession,
    private val tokenToId: Map<String, Int>,
    private val idToToken: Map<Int, String>,
    private val spmScores: Map<String, Float>,
) : AutoCloseable {
    private val startId = 65000L
    private val eosId = 0L
    private val padId = 65000L
    private val unkId = (tokenToId["<unk>"] ?: 1).toLong()
    private val maxNewTokens = 64

    fun translate(text: String): String {
        val ids = SentencePieceLite.encode(text, tokenToId, spmScores, unkId) + eosId
        val seqLen = ids.size
        val mask = LongArray(seqLen) { 1L }
        val inputShape = longArrayOf(1L, seqLen.toLong())

        OnnxTensor.createTensor(env, LongBuffer.wrap(ids), inputShape).use { inputIdsTensor ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(mask), inputShape).use { maskTensor ->
                val encOut = enc.run(mapOf("input_ids" to inputIdsTensor, "attention_mask" to maskTensor))
                encOut.use { encRes ->
                    val hiddenTensor = encRes.get(0) as OnnxTensor
                    val decIds = ArrayList<Long>(maxNewTokens + 1).apply { add(startId) }
                    for (step in 0 until maxNewTokens) {
                        val decArr = LongArray(decIds.size) { decIds[it] }
                        val decShape = longArrayOf(1L, decIds.size.toLong())
                        val nextId = OnnxTensor.createTensor(env, LongBuffer.wrap(decArr), decShape).use { decTensor ->
                            val decInputs = mapOf(
                                "input_ids" to decTensor,
                                "encoder_hidden_states" to hiddenTensor,
                                "encoder_attention_mask" to maskTensor,
                            )
                            dec.run(decInputs).use { decRes ->
                                @Suppress("UNCHECKED_CAST")
                                val logits = decRes.get(0).value as Array<Array<FloatArray>>
                                val last = logits[0][logits[0].lastIndex]
                                var bestIdx = 0
                                var bestVal = Float.NEGATIVE_INFINITY
                                for (i in last.indices) {
                                    if (i == padId.toInt()) continue // bad_words_ids = [[65000]]
                                    val v = last[i]
                                    if (v > bestVal) {
                                        bestVal = v
                                        bestIdx = i
                                    }
                                }
                                bestIdx.toLong()
                            }
                        }
                        if (nextId == eosId) break
                        decIds.add(nextId)
                    }
                    return decIds.drop(1)
                        .mapNotNull { idToToken[it.toInt()] }
                        .filter { it != "</s>" && it != "<pad>" && it != "<unk>" }
                        .joinToString("")
                        .replace("▁", " ")
                        .trim()
                }
            }
        }
    }

    override fun close() {
        enc.close()
        dec.close()
    }
}

/**
 * Minimal zero-dependency SentencePiece Unigram Viterbi tokenizer.
 * Reads piece strings and log-prob scores straight from SentencePiece ModelProto (.spm).
 */
internal object SentencePieceLite {
    private const val SPIECE_UNDERLINE = '▁'

    private fun readVarint(data: ByteArray, state: IntArray): Long {
        var result = 0L
        var shift = 0
        while (state[0] < data.size) {
            val b = data[state[0]++].toInt() and 0xff
            result = result or ((b and 0x7f).toLong() shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        return result
    }

    fun readScores(data: ByteArray): Map<String, Float> {
        val scores = HashMap<String, Float>(65536)
        val st = intArrayOf(0)
        while (st[0] < data.size) {
            val tag = readVarint(data, st).toInt()
            val field = tag ushr 3
            val wire = tag and 7
            if (field == 1 && wire == 2) {
                val len = readVarint(data, st).toInt()
                val end = (st[0] + len).coerceAtMost(data.size)
                var piece: String? = null
                var score = -10f
                while (st[0] < end) {
                    val pTag = readVarint(data, st).toInt()
                    val pField = pTag ushr 3
                    val pWire = pTag and 7
                    when {
                        pField == 1 && pWire == 2 -> {
                            val sLen = readVarint(data, st).toInt()
                            piece = String(data, st[0], sLen, Charsets.UTF_8)
                            st[0] += sLen
                        }
                        pField == 2 && pWire == 5 -> {
                            val bits = (data[st[0]].toInt() and 0xff) or
                                ((data[st[0] + 1].toInt() and 0xff) shl 8) or
                                ((data[st[0] + 2].toInt() and 0xff) shl 16) or
                                ((data[st[0] + 3].toInt() and 0xff) shl 24)
                            score = Float.fromBits(bits)
                            st[0] += 4
                        }
                        pWire == 0 -> readVarint(data, st)
                        pWire == 2 -> {
                            val skip = readVarint(data, st).toInt()
                            st[0] += skip
                        }
                        pWire == 5 -> st[0] += 4
                        pWire == 1 -> st[0] += 8
                        else -> st[0] = end
                    }
                }
                st[0] = end
                if (piece != null) scores[piece] = score
            } else {
                when (wire) {
                    0 -> readVarint(data, st)
                    2 -> {
                        val skip = readVarint(data, st).toInt()
                        st[0] += skip
                    }
                    5 -> st[0] += 4
                    1 -> st[0] += 8
                    else -> break
                }
            }
        }
        return scores
    }

    fun encode(
        raw: String,
        tokenToId: Map<String, Int>,
        scores: Map<String, Float>,
        unkId: Long,
    ): LongArray {
        val normalized = (SPIECE_UNDERLINE.toString() + raw.trim().replace(Regex("\\s+"), SPIECE_UNDERLINE.toString()))
        val n = normalized.length
        if (n == 0) return LongArray(0)
        val bestScore = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
        val prevIdx = IntArray(n + 1) { -1 }
        val prevToken = LongArray(n + 1) { unkId }
        bestScore[0] = 0f
        val maxPieceLen = 32
        for (i in 0 until n) {
            if (bestScore[i].isInfinite()) continue
            val limit = minOf(n, i + maxPieceLen)
            for (j in i + 1..limit) {
                val sub = normalized.substring(i, j)
                val id = tokenToId[sub]
                if (id != null) {
                    val sc = bestScore[i] + (scores[sub] ?: -8f)
                    if (sc > bestScore[j]) {
                        bestScore[j] = sc
                        prevIdx[j] = i
                        prevToken[j] = id.toLong()
                    }
                } else if (j == i + 1) {
                    val sc = bestScore[i] - 18f
                    if (sc > bestScore[j]) {
                        bestScore[j] = sc
                        prevIdx[j] = i
                        prevToken[j] = unkId
                    }
                }
            }
        }
        val out = ArrayList<Long>(n)
        var cur = n
        while (cur > 0) {
            out.add(prevToken[cur])
            cur = prevIdx[cur]
        }
        out.reverse()
        return out.toLongArray()
    }
}
