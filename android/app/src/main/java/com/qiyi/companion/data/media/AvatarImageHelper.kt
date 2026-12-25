package com.qiyi.companion.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * Center-crops uploaded avatar images to a crisp 256x256 square JPEG in `filesDir/avatars/`,
 * performs memory-safe two-pass Bitmap downsampling for chat images,
 * and provides bounded UTF-8 text reading from SAF URIs.
 */
object AvatarImageHelper {

    private const val MAX_ATTACHMENT_FILE_BYTES = 10L * 1024L * 1024L

    fun isImageAvatar(value: String?): Boolean {
        val v = value?.trim().orEmpty()
        return v.startsWith("data:image/") || v.startsWith("/") || v.startsWith("file://")
    }

    fun queryDisplayName(context: Context, uri: Uri, fallback: String = "文件"): String {
        var name = fallback
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val candidate = cursor.getString(idx)
                        if (!candidate.isNullOrBlank()) name = candidate
                    }
                }
            }
        }
        return name
    }

    fun decodeSampledBitmapFromUri(context: Context, uri: Uri, reqMaxDim: Int): Bitmap {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        } ?: throw IllegalStateException("无法打开所选图片流。")

        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        require(rawW > 0 && rawH > 0) { "无法解码所选图片，请确认文件格式有效。" }

        var inSampleSize = 1
        val maxSide = maxOf(rawW, rawH)
        while (maxSide / (inSampleSize * 2) >= reqMaxDim) {
            inSampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            this.inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sampled = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: throw IllegalStateException("无法解码所选图片。")

        val scale = minOf(1f, reqMaxDim.toFloat() / maxOf(sampled.width, sampled.height).coerceAtLeast(1))
        if (scale >= 1f) return sampled

        val targetW = (sampled.width * scale).toInt().coerceAtLeast(1)
        val targetH = (sampled.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(sampled, targetW, targetH, true)
        if (scaled !== sampled) {
            sampled.recycle()
        }
        return scaled
    }

    fun encodeChatImageFromUri(
        context: Context,
        uri: Uri,
        maxDim: Int = 1280
    ): Triple<String, String, String> {
        val displayName = queryDisplayName(context, uri, "图片.jpg")
        val scaled = decodeSampledBitmapFromUri(context, uri, maxDim)
        val jpegBytes = try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
            out.toByteArray()
        } finally {
            scaled.recycle()
        }
        val imgDir = File(context.filesDir, "chat_images").apply { mkdirs() }
        val destFile = File(imgDir, "img_${UUID.randomUUID()}.jpg")
        destFile.writeBytes(jpegBytes)
        val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        return Triple(displayName, "data:image/jpeg;base64,$b64", destFile.absolutePath)
    }

    fun readBoundedUtf8FromUri(
        context: Context,
        uri: Uri,
        maxChars: Int,
        fallbackName: String = "附件.txt"
    ): Pair<String, String> {
        val displayName = queryDisplayName(context, uri, fallbackName)
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        val size = cursor.getLong(idx)
                        require(size <= MAX_ATTACHMENT_FILE_BYTES) {
                            "文件「$displayName」超过 10MB 上限，暂不支持直接作为文本读取。"
                        }
                    }
                }
            }
        }.getOrElse { throw it }

        val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
            val sb = StringBuilder()
            val buf = CharArray(8192)
            while (sb.length < maxChars + 1) {
                val read = reader.read(buf, 0, minOf(buf.size, maxChars + 1 - sb.length))
                if (read <= 0) break
                sb.append(buf, 0, read)
            }
            val truncated = sb.length > maxChars
            val body = if (truncated) sb.substring(0, maxChars) else sb.toString()
            require(!body.contains('\u0000')) { "「$displayName」疑似二进制文件，仅支持文本/Markdown/代码文档。" }
            if (truncated) "$body\n...（文件超出读取上限，已截断至前 $maxChars 字符）" else body
        } ?: throw IllegalStateException("无法读取所选文件。")

        return displayName to text
    }

    fun saveSquareAvatar(context: Context, sourceUri: Uri, prefix: String = "avatar"): String {
        val raw = decodeSampledBitmapFromUri(context, sourceUri, 512)
        val side = minOf(raw.width, raw.height).coerceAtLeast(1)
        val x = (raw.width - side) / 2
        val y = (raw.height - side) / 2
        val square = Bitmap.createBitmap(raw, x, y, side, side)
        if (square !== raw) raw.recycle()
        val scaled = if (side > 256) {
            Bitmap.createScaledBitmap(square, 256, 256, true).also {
                if (it !== square) square.recycle()
            }
        } else {
            square
        }

        val bytes = try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 86, out)
            out.toByteArray()
        } finally {
            scaled.recycle()
        }

        val dir = File(context.filesDir, "avatars").apply { mkdirs() }
        val file = File(dir, "${prefix}_${UUID.randomUUID()}.jpg")
        file.writeBytes(bytes)
        return file.absolutePath
    }

    private val avatarCacheLock = Any()
    private val avatarBitmapCache = object : LinkedHashMap<String, ImageBitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > 48
    }

    fun getCachedAvatarBitmap(avatarValue: String?): ImageBitmap? {
        val v = avatarValue?.trim().orEmpty()
        if (v.isEmpty()) return null
        val cacheKey = if (v.startsWith("data:image/")) "b64:${v.length}:${v.hashCode()}" else v
        synchronized(avatarCacheLock) {
            return avatarBitmapCache[cacheKey]
        }
    }

    fun decodeAvatarBitmap(avatarValue: String?): ImageBitmap? {
        val v = avatarValue?.trim().orEmpty()
        if (v.isEmpty()) return null
        val cacheKey = if (v.startsWith("data:image/")) "b64:${v.length}:${v.hashCode()}" else v
        synchronized(avatarCacheLock) {
            avatarBitmapCache[cacheKey]?.let { return it }
        }
        val decoded = runCatching {
            when {
                v.startsWith("data:image/") -> {
                    val comma = v.indexOf(',')
                    if (comma <= 0) return null
                    val bytes = Base64.decode(v.substring(comma + 1), Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
                v.startsWith("file://") -> {
                    val path = v.removePrefix("file://")
                    if (File(path).exists()) BitmapFactory.decodeFile(path)?.asImageBitmap() else null
                }
                v.startsWith("/") -> {
                    if (File(v).exists()) BitmapFactory.decodeFile(v)?.asImageBitmap() else null
                }
                else -> null
            }
        }.getOrNull()
        if (decoded != null) {
            synchronized(avatarCacheLock) {
                avatarBitmapCache[cacheKey] = decoded
            }
        }
        return decoded
    }
}
