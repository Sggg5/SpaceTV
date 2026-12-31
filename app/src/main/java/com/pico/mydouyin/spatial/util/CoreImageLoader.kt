package com.pico.mydouyin.spatial.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.pico.mydouyin.spatial.state.SpatialAppStore
import dev.margbug.mydouyin.tv.core.Mode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

object CoreImageLoader {
    private const val MAX_DECODE_DIM = 1600
    private val cache = object : LruCache<String, ImageBitmap>(160 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.width * value.height * 4
    }
    // Cap concurrent cover fetches/decodes so fast flings never saturate CPU or starve UI frames.
    private val loadLimiter = Semaphore(6)
    private val resolvedCache = ConcurrentHashMap<String, String>(256)

    private fun resolveUrl(rawUrl: String, source: Mode): String? {
        if (rawUrl.isBlank()) return null
        val key = "${source.id}|$rawUrl"
        resolvedCache[key]?.let { return it }
        val url = if (source.id == "hghub") {
            rawUrl
        } else {
            SpatialAppStore.client?.imageUrl(rawUrl, source) ?: return null
        }
        if (resolvedCache.size > 512) resolvedCache.clear()
        resolvedCache[key] = url
        return url
    }

    /** Instant synchronous memory-cache hit check to avoid placeholder flash during scroll. */
    fun getCached(rawUrl: String, source: Mode): ImageBitmap? {
        val resolved = resolveUrl(rawUrl, source) ?: return null
        return cache.get(resolved)
    }

    suspend fun load(rawUrl: String, source: Mode): ImageBitmap? {
        if (rawUrl.isBlank()) return null
        val hpp = source.id == "hghub"
        val resolvedUrl = resolveUrl(rawUrl, source) ?: return null
        cache.get(resolvedUrl)?.let { return it }
        val http = if (hpp) {
            com.pico.mydouyin.spatial.ui.HppJs.http
        } else {
            SpatialAppStore.client?.http ?: return null
        }

        return withContext(Dispatchers.IO) {
            cache.get(resolvedUrl)?.let { return@withContext it }
            loadLimiter.withPermit {
                cache.get(resolvedUrl)?.let { return@withPermit it }
                runCatching {
                    val request = Request.Builder().url(resolvedUrl).build()
                    http.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@use null
                        val bytes = response.body?.bytes() ?: return@use null
                        val bmp = decodeDownsampled(bytes, MAX_DECODE_DIM) ?: return@use null
                        android.util.Log.d("CoreImageLoader", "${source.id} decoded ${bmp.width}x${bmp.height}")
                        bmp.asImageBitmap().also { cache.put(resolvedUrl, it) }
                    }
                }.getOrNull()
            }
        }
    }

    private fun decodeDownsampled(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val outW = bounds.outWidth
        val outH = bounds.outHeight
        if (outW <= 0 || outH <= 0) return null
        var sample = 1
        while (outW / (sample * 2) >= maxDim && outH / (sample * 2) >= maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    fun clear() {
        cache.evictAll()
        resolvedCache.clear()
    }
}

@Composable
fun CoreAsyncImage(
    url: String,
    source: Mode,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    placeholderColor: Color = Color(0xFF1D2230),
    placeholder: (@Composable () -> Unit)? = null,
) {
    val cached = remember(url, source.id) { CoreImageLoader.getCached(url, source) }
    val bitmap by produceState<ImageBitmap?>(initialValue = cached, key1 = url, key2 = source.id) {
        if (value == null) {
            value = CoreImageLoader.load(url, source)
        }
    }

    val loaded = bitmap
    if (loaded != null) {
        Image(
            bitmap = loaded,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
            filterQuality = FilterQuality.High,
        )
    } else {
        Box(
            modifier = modifier.background(placeholderColor),
            contentAlignment = Alignment.Center,
        ) {
            placeholder?.invoke()
        }
    }
}
