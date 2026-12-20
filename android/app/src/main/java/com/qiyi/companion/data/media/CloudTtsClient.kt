package com.qiyi.companion.data.media

import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import com.qiyi.companion.data.prefs.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import com.qiyi.companion.data.network.QiYiHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

enum class TtsProviderPreset(
    val key: String,
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val defaultVoice: String,
    val voiceIdHint: String
) {
    SILICONFLOW(
        key = "siliconflow",
        label = "硅基流动 CosyVoice2",
        defaultBaseUrl = "https://api.siliconflow.cn/v1/audio/speech",
        defaultModel = "FunAudioLLM/CosyVoice2-0.5B",
        defaultVoice = "FunAudioLLM/CosyVoice2-0.5B:bella",
        voiceIdHint = "填复刻得到的 speech:xxx URI"
    ),
    MINIMAX(
        key = "minimax",
        label = "MiniMax 海螺语音",
        defaultBaseUrl = "https://api.minimaxi.com/v1/t2a_v2",
        defaultModel = "speech-02-hd",
        defaultVoice = "",
        voiceIdHint = "填海螺控制台复刻的 voice_id"
    ),
    FISH(
        key = "fish",
        label = "Fish Audio",
        defaultBaseUrl = "https://api.fish.audio/v1/tts",
        defaultModel = "s3-pro",
        defaultVoice = "",
        voiceIdHint = "填 Fish Audio 的 reference_id"
    ),
    OPENAI(
        key = "openai",
        label = "OpenAI 兼容",
        defaultBaseUrl = "https://api.openai.com/v1/audio/speech",
        defaultModel = "tts-1",
        defaultVoice = "alloy",
        voiceIdHint = "填服务商支持的 voice 名称或 ID"
    );

    companion object {
        fun fromKey(key: String?): TtsProviderPreset =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: SILICONFLOW
    }
}

data class TtsPreparedRequest(
    val endpoint: String,
    val bodyJson: String,
    val extraHeaders: Map<String, String>
)

object CloudTtsProtocol {
    private val json = com.qiyi.companion.data.QiYiJson.Loose
    private val codeBlockRegex = Regex("```[\\s\\S]*?```")
    private val inlineCodeRegex = Regex("`([^`]+)`")
    private val markdownLinkRegex = Regex("\\[([^\\]]+)\\]\\((https?://[^\\s)]+)\\)")
    private val urlRegex = Regex("https?://\\S+")
    private val stickerRegex = Regex("\\[表情:[^\\]\\n]{1,24}\\]")
    private val citationRegex = Regex("\\[\\d{1,2}\\]")
    private val bubbleSplitRegex = Regex("\\s*\\|\\|\\|\\s*")
    private val markdownNoiseRegex = Regex("[*#_>~]+")
    private val multiSpaceRegex = Regex("\\s+")

    fun sanitizeTextForSpeech(raw: String): String {
        val cleaned = raw
            .replace(codeBlockRegex, " ")
            .replace(inlineCodeRegex, "$1")
            .replace(markdownLinkRegex, "$1")
            .replace(urlRegex, " ")
            .replace(stickerRegex, "")
            .replace(citationRegex, "")
            .replace(bubbleSplitRegex, "，")
            .replace(markdownNoiseRegex, " ")
            .replace(multiSpaceRegex, " ")
            .trim()
        return cleaned.take(1200)
    }

    fun estimateVoiceSeconds(raw: String): Int {
        val len = sanitizeTextForSpeech(raw).length
        if (len <= 0) return 1
        return (len / 4.2).roundToInt().coerceIn(1, 60)
    }

    fun validateUrl(raw: String): String {
        val clean = raw.trim()
        if (clean.isEmpty()) return ""
        require(clean.length <= 500) { "TTS 接口地址不能超过 500 个字符。" }
        val uri = runCatching { URI(clean) }.getOrNull()
            ?: throw IllegalArgumentException("TTS 接口地址格式无效，请填写完整的 http:// 或 https:// 地址。")
        val scheme = uri.scheme?.lowercase().orEmpty()
        require(scheme == "http" || scheme == "https") { "TTS 接口地址仅支持 http:// 或 https:// 协议。" }
        require(!uri.host.isNullOrBlank()) { "TTS 接口地址缺少有效域名。" }
        return clean
    }

    fun buildRequest(
        providerKey: String,
        baseUrl: String,
        model: String,
        speed: Float,
        text: String,
        voiceId: String,
        defaultVoice: String
    ): TtsPreparedRequest {
        val preset = TtsProviderPreset.fromKey(providerKey)
        val spoken = sanitizeTextForSpeech(text)
        require(spoken.isNotEmpty()) { "没有可供朗读的有效文字内容。" }
        val endpoint = validateUrl(baseUrl.ifBlank { preset.defaultBaseUrl })
        require(endpoint.isNotEmpty()) { "请先在「设置 → 云端声音复刻」填写语音接口地址。" }

        val effectiveVoice = voiceId.trim()
            .ifBlank { defaultVoice.trim() }
            .ifBlank { preset.defaultVoice }
        if (effectiveVoice.isBlank() && preset != TtsProviderPreset.FISH) {
            throw IllegalArgumentException("请先在「人设编辑」或「设置 → 云端声音复刻」填写复刻音色 ID（voiceId）。")
        }
        val safeSpeed = (if (speed.isFinite()) speed else 1.0f).coerceIn(0.5f, 2.0f).toDouble()
        val effectiveModel = model.trim().ifBlank { preset.defaultModel }
        val extraHeaders = LinkedHashMap<String, String>()

        val payload = when (preset) {
            TtsProviderPreset.MINIMAX -> buildJsonObject {
                put("model", effectiveModel)
                put("text", spoken)
                put("stream", false)
                put("output_format", "hex")
                put("voice_setting", buildJsonObject {
                    put("voice_id", effectiveVoice)
                    put("speed", safeSpeed)
                })
                put("audio_setting", buildJsonObject {
                    put("sample_rate", 32000)
                    put("bitrate", 128000)
                    put("format", "mp3")
                    put("channel", 1)
                })
            }
            TtsProviderPreset.FISH -> {
                if (effectiveModel.isNotBlank()) extraHeaders["model"] = effectiveModel
                buildJsonObject {
                    put("text", spoken)
                    put("format", "mp3")
                    put("mp3_bitrate", 128)
                    if (effectiveVoice.isNotBlank()) put("reference_id", effectiveVoice)
                }
            }
            TtsProviderPreset.SILICONFLOW, TtsProviderPreset.OPENAI -> buildJsonObject {
                put("model", effectiveModel)
                put("input", spoken)
                put("voice", effectiveVoice)
                put("response_format", "mp3")
                put("speed", safeSpeed)
            }
        }

        return TtsPreparedRequest(
            endpoint = endpoint,
            bodyJson = payload.toString(),
            extraHeaders = extraHeaders
        )
    }

    fun parseMiniMaxHexAudio(responseJson: String): ByteArray {
        val root = runCatching { json.parseToJsonElement(responseJson).jsonObject }.getOrNull()
            ?: throw IOException("MiniMax 语音接口返回格式异常。")
        val baseResp = root["base_resp"]?.jsonObject
        val statusCode = baseResp?.get("status_code")?.jsonPrimitive?.intOrNull
        if (statusCode != null && statusCode != 0) {
            val msg = baseResp["status_msg"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "错误码 $statusCode" }
            throw IOException("MiniMax 语音合成失败：$msg")
        }
        val hex = root["data"]?.jsonObject?.get("audio")?.jsonPrimitive?.contentOrNull.orEmpty()
        if (hex.length < 16) {
            throw IOException("MiniMax 语音接口未返回有效音频数据。")
        }
        return decodeHex(hex)
    }

    fun decodeHex(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length >= 2 && clean.length % 2 == 0) { "十六进制音频数据长度无效。" }
        val out = ByteArray(clean.length / 2)
        var i = 0
        while (i < clean.length) {
            val hi = Character.digit(clean[i], 16)
            val lo = Character.digit(clean[i + 1], 16)
            if (hi < 0 || lo < 0) throw IllegalArgumentException("十六进制音频数据包含非法字符。")
            out[i / 2] = ((hi shl 4) or lo).toByte()
            i += 2
        }
        return out
    }
}

private class ByteArrayMediaDataSource(private val bytes: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0 || position >= bytes.size) return -1
        val available = (bytes.size - position).toInt()
        val count = minOf(size, available)
        System.arraycopy(bytes, position.toInt(), buffer, offset, count)
        return count
    }

    override fun getSize(): Long = bytes.size.toLong()
    override fun close() = Unit
}

/**
 * In-memory cloud voice-cloning TTS player.
 * Uses Android API 26+ MediaDataSource so private synthesized audio NEVER touches plaintext disk storage.
 */
class CloudTtsPlayer(
    private val httpClient: OkHttpClient = QiYiHttp.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cacheLock = Any()
    private val audioCache = object : LinkedHashMap<String, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean {
            if (size > 28) {
                eldest?.value?.fill(0)
                return true
            }
            return false
        }
    }

    private var activeJob: Job? = null
    private var mediaPlayer: MediaPlayer? = null

    private val _playingKey = MutableStateFlow<String?>(null)
    val playingKey: StateFlow<String?> = _playingKey.asStateFlow()

    private val _loadingKey = MutableStateFlow<String?>(null)
    val loadingKey: StateFlow<String?> = _loadingKey.asStateFlow()

    fun playOrToggle(
        key: String,
        rawText: String,
        settings: AppSettings,
        apiKey: String,
        voiceIdOverride: String = "",
        onError: (String) -> Unit = {}
    ) {
        if (_playingKey.value == key || _loadingKey.value == key) {
            stop()
            return
        }
        val cleanText = CloudTtsProtocol.sanitizeTextForSpeech(rawText)
        if (cleanText.isEmpty()) {
            onError("这条消息没有可供朗读的文字内容。")
            return
        }
        val cleanApiKey = apiKey.trim()
        if (cleanApiKey.isEmpty()) {
            onError("请先在「设置 → 云端声音复刻 (TTS)」填写语音服务商的 API Key。")
            return
        }

        stop()
        val prepared = try {
            CloudTtsProtocol.buildRequest(
                providerKey = settings.ttsProvider,
                baseUrl = settings.ttsBaseUrl,
                model = settings.ttsModel,
                speed = settings.ttsSpeed,
                text = cleanText,
                voiceId = voiceIdOverride,
                defaultVoice = settings.ttsDefaultVoice
            )
        } catch (err: Exception) {
            onError(err.message ?: "TTS 配置无效。")
            return
        }

        val cacheKey = "${settings.ttsProvider}|${settings.ttsModel}|${settings.ttsSpeed}|$voiceIdOverride|${settings.ttsDefaultVoice}|$cleanText"
        val cachedBytes = synchronized(cacheLock) { audioCache[cacheKey] }
        if (cachedBytes != null) {
            startInMemoryPlayback(key, cachedBytes, onError)
            return
        }

        _loadingKey.value = key
        val job = scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    synthesizeBytes(
                        preset = TtsProviderPreset.fromKey(settings.ttsProvider),
                        prepared = prepared,
                        apiKey = cleanApiKey
                    )
                }
                synchronized(cacheLock) {
                    audioCache[cacheKey] = bytes
                }
                if (_loadingKey.value == key) {
                    _loadingKey.value = null
                    startInMemoryPlayback(key, bytes, onError)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                if (_loadingKey.value == key) _loadingKey.value = null
                onError(err.message ?: "云端语音合成失败。")
            }
        }
        activeJob = job
    }

    private suspend fun synthesizeBytes(
        preset: TtsProviderPreset,
        prepared: TtsPreparedRequest,
        apiKey: String
    ): ByteArray {
        val reqBuilder = Request.Builder()
            .url(prepared.endpoint)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(prepared.bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
        for ((k, v) in prepared.extraHeaders) {
            reqBuilder.addHeader(k, v)
        }
        val call = httpClient.newCall(reqBuilder.build())
        val response = awaitOkHttp(call)
        response.use { res ->
            if (!res.isSuccessful) {
                val snippet = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(180)
                throw IOException("云端语音合成失败（HTTP ${res.code}）${if (snippet.isNotBlank()) "：$snippet" else ""}")
            }
            val body = res.body ?: throw IOException("云端语音服务返回了空响应。")
            if (preset == TtsProviderPreset.MINIMAX) {
                return CloudTtsProtocol.parseMiniMaxHexAudio(body.string())
            }
            val contentType = res.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("application/json")) {
                val errText = body.string().take(180)
                throw IOException("云端语音服务返回错误：$errText")
            }
            val bytes = body.bytes()
            if (bytes.isEmpty()) throw IOException("云端语音服务返回了空音频。")
            return bytes
        }
    }

    private suspend fun awaitOkHttp(call: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { call.cancel() } }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCompleted) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (!cont.isCompleted) cont.resume(response) else response.close()
            }
        })
    }

    private fun startInMemoryPlayback(key: String, bytes: ByteArray, onError: (String) -> Unit) {
        releasePlayerOnly()
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            mp.setDataSource(ByteArrayMediaDataSource(bytes))
            mp.setOnCompletionListener {
                if (mediaPlayer === mp) {
                    releasePlayerOnly()
                    _playingKey.value = null
                }
            }
            mp.setOnErrorListener { _, _, _ ->
                if (mediaPlayer === mp) {
                    releasePlayerOnly()
                    _playingKey.value = null
                }
                onError("音频播放失败，请重试。")
                true
            }
            mp.prepare()
            mediaPlayer = mp
            _playingKey.value = key
            mp.start()
        } catch (err: Exception) {
            releasePlayerOnly()
            _playingKey.value = null
            onError("音频解码播放失败：${err.message ?: "格式不支持"}")
        }
    }

    private fun releasePlayerOnly() {
        val current = mediaPlayer
        mediaPlayer = null
        if (current != null) {
            runCatching { if (current.isPlaying) current.stop() }
            runCatching { current.reset() }
            runCatching { current.release() }
        }
    }

    fun stop() {
        activeJob?.cancel()
        activeJob = null
        releasePlayerOnly()
        _loadingKey.value = null
        _playingKey.value = null
    }

    /** Stops playback and zeroes out all in-memory synthesized voice clips (called on vault lock). */
    fun purgeCache() {
        stop()
        synchronized(cacheLock) {
            audioCache.values.forEach { it.fill(0) }
            audioCache.clear()
        }
    }
}
