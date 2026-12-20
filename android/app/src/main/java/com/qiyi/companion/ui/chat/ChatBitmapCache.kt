package com.qiyi.companion.ui.chat

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Zero-dependency asynchronous file-to-ImageBitmap decoder with bounded LruCache.
 *
 * - Keeps all BitmapFactory file decoding off the Compose main thread (Dispatchers.IO)
 * - Downsamples via two-pass `inSampleSize` according to each display slot's pixel budget
 * - Automatically trims/evicts on Android `onTrimMemory` / background transitions
 */
object ChatBitmapCache {
    private data class CachedEntry(
        val image: ImageBitmap,
        val sizeKb: Int
    )

    private val maxCacheKb: Int = run {
        val maxHeapKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt().coerceAtLeast(32 * 1024)
        (maxHeapKb / 8).coerceIn(8 * 1024, 32 * 1024)
    }

    private val cache = object : LruCache<String, CachedEntry>(maxCacheKb) {
        override fun sizeOf(key: String, value: CachedEntry): Int = value.sizeKb.coerceAtLeast(1)
    }

    internal fun computeInSampleSize(rawWidth: Int, rawHeight: Int, reqMaxDim: Int): Int {
        if (rawWidth <= 0 || rawHeight <= 0 || reqMaxDim <= 0) return 1
        var sample = 1
        val maxSide = maxOf(rawWidth, rawHeight)
        while (maxSide / (sample * 2) >= reqMaxDim) {
            sample *= 2
        }
        return sample
    }

    internal fun buildCacheKey(path: String, maxDimPx: Int, lastModified: Long): String =
        "$path|$maxDimPx|$lastModified"

    fun getCached(path: String, maxDimPx: Int): ImageBitmap? {
        if (path.isBlank()) return null
        val file = File(path)
        val key = buildCacheKey(path, maxDimPx, file.lastModified())
        return cache.get(key)?.image
    }

    fun getCachedByKey(cacheKey: String): ImageBitmap? =
        if (cacheKey.isBlank()) null else cache.get(cacheKey)?.image

    suspend fun loadBytes(cacheKey: String, bytes: ByteArray, maxDimPx: Int): ImageBitmap? {
        if (cacheKey.isBlank() || bytes.isEmpty()) return null
        cache.get(cacheKey)?.let { return it.image }
        return withContext(Dispatchers.IO) {
            cache.get(cacheKey)?.let { return@withContext it.image }
            val decoded = decodeSampledBytes(bytes, maxDimPx) ?: return@withContext null
            val sizeKb = (decoded.allocationByteCount / 1024).coerceAtLeast(1)
            val image = decoded.asImageBitmap()
            cache.put(cacheKey, CachedEntry(image, sizeKb))
            image
        }
    }

    fun evictPrefix(prefix: String) {
        if (prefix.isBlank()) return
        val keys = cache.snapshot().keys
        for (k in keys) {
            if (k.startsWith(prefix)) cache.remove(k)
        }
    }

    suspend fun load(path: String, maxDimPx: Int): ImageBitmap? {
        val clean = path.trim()
        if (clean.isEmpty()) return null
        val file = File(clean)
        val mtime = file.lastModified()
        val key = buildCacheKey(clean, maxDimPx, mtime)
        cache.get(key)?.let { return it.image }

        return withContext(Dispatchers.IO) {
            cache.get(key)?.let { return@withContext it.image }
            if (!file.exists() || !file.isFile) return@withContext null
            val decoded = decodeSampledBitmap(file.absolutePath, maxDimPx) ?: return@withContext null
            val sizeKb = (decoded.allocationByteCount / 1024).coerceAtLeast(1)
            val image = decoded.asImageBitmap()
            cache.put(key, CachedEntry(image, sizeKb))
            image
        }
    }

    private fun decodeSampledBitmap(path: String, reqMaxDim: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return null

            val sample = computeInSampleSize(rawW, rawH, reqMaxDim)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            // Prefer ARGB_8888 for transparent formats (PNG/WebP), RGB_565 for opaque JPEG thumbnails
            val lower = path.lowercase()
            if (lower.endsWith(".png") || lower.endsWith(".webp") || reqMaxDim >= 1080) {
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(path, opts)
        }.getOrNull()
    }

    private fun decodeSampledBytes(bytes: ByteArray, reqMaxDim: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return null
            val sample = computeInSampleSize(rawW, rawH, reqMaxDim)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }.getOrNull()
    }

    fun trim(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> cache.evictAll()
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> cache.trimToSize(maxCacheKb / 3)
        }
    }

    fun clearAll() {
        cache.evictAll()
    }
}

@Composable
fun rememberAsyncBitmap(
    path: String?,
    maxDimPx: Int
): ImageBitmap? {
    val clean = path?.trim().orEmpty()
    val initial = remember(clean, maxDimPx) {
        if (clean.isEmpty()) null else ChatBitmapCache.getCached(clean, maxDimPx)
    }
    val bitmap by produceState<ImageBitmap?>(initialValue = initial, key1 = clean, key2 = maxDimPx) {
        value = if (clean.isEmpty()) {
            null
        } else {
            ChatBitmapCache.getCached(clean, maxDimPx) ?: ChatBitmapCache.load(clean, maxDimPx)
        }
    }
    return bitmap
}
