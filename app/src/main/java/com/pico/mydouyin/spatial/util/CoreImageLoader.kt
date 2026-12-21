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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.pico.mydouyin.spatial.state.SpatialAppStore
import dev.margbug.mydouyin.tv.core.Mode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

object CoreImageLoader {
    private val cache = object : LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.width * value.height * 4
    }

    suspend fun load(rawUrl: String, source: Mode): ImageBitmap? {
        if (rawUrl.isBlank()) return null
        val hpp = source.id == "hghub"
        val client = SpatialAppStore.client
        val resolvedUrl = if (hpp) rawUrl else client?.imageUrl(rawUrl, source) ?: return null
        val http = if (hpp) com.pico.mydouyin.spatial.ui.HppJs.http else checkNotNull(client).http
        cache.get(resolvedUrl)?.let { return it }

        return withContext(Dispatchers.IO) {
            cache.get(resolvedUrl)?.let { return@withContext it }
            runCatching {
                val request = Request.Builder().url(resolvedUrl).build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val bytes = response.body?.bytes() ?: return@use null
                    val opts = BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                        ?: return@use null
                    bmp.asImageBitmap().also { cache.put(resolvedUrl, it) }
                }
            }.getOrNull()
        }
    }

    fun clear() {
        cache.evictAll()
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
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = url, key2 = source.id) {
        value = CoreImageLoader.load(url, source)
    }

    val loaded = bitmap
    if (loaded != null) {
        Image(
            bitmap = loaded,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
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
