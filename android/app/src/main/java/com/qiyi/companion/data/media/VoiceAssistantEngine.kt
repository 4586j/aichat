package com.qiyi.companion.data.media

import android.content.Context
import android.content.Intent
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale

/**
 * Zero-dependency Android native Voice Input (SpeechRecognizer) & Read-Aloud (TextToSpeech) engine.
 * Works offline when system speech/TTS language packs are installed, with graceful degradation otherwise.
 */
class VoiceAssistantEngine(context: Context) {
    private val appContext = context.applicationContext

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeak: Pair<Long, String>? = null

    private var recognizer: SpeechRecognizer? = null
    private var mediaRecorder: MediaRecorder? = null
    private var activeAudioFile: File? = null
    private var onAsrPartial: ((String) -> Unit)? = null
    private var onAsrFinal: ((String) -> Unit)? = null
    private var onAsrError: ((String) -> Unit)? = null

    private val _speakingMessageId = MutableStateFlow<Long?>(null)
    val speakingMessageId: StateFlow<Long?> = _speakingMessageId.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isRecordingAudio = MutableStateFlow(false)
    val isRecordingAudio: StateFlow<Boolean> = _isRecordingAudio.asStateFlow()

    fun toggleSpeak(messageId: Long, rawContent: String, onError: (String) -> Unit = {}) {
        if (_speakingMessageId.value == messageId) {
            stopSpeaking()
            return
        }
        val clean = sanitizeForSpeech(rawContent)
        if (clean.isEmpty()) {
            onError("该消息没有可朗读的文本内容。")
            return
        }
        if (tts == null) {
            pendingSpeak = messageId to clean
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    tts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) {
                            if (utteranceId?.endsWith("_last") == true) {
                                _speakingMessageId.value = null
                            }
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            _speakingMessageId.value = null
                        }
                    })
                    pendingSpeak?.let { (id, text) ->
                        pendingSpeak = null
                        speakChunks(id, text)
                    }
                } else {
                    ttsReady = false
                    pendingSpeak = null
                    _speakingMessageId.value = null
                    onError("当前设备未启用系统语音朗读引擎（TTS）。")
                }
            }
            return
        }
        if (!ttsReady) {
            pendingSpeak = messageId to clean
            return
        }
        speakChunks(messageId, clean)
    }

    private fun speakChunks(messageId: Long, cleanText: String) {
        val engine = tts ?: return
        val chunks = splitIntoSpeechChunks(cleanText)
        if (chunks.isEmpty()) return
        _speakingMessageId.value = messageId
        chunks.forEachIndexed { idx, piece ->
            val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val uid = if (idx == chunks.lastIndex) "qiyi_${messageId}_${idx}_last" else "qiyi_${messageId}_$idx"
            engine.speak(piece, mode, null, uid)
        }
    }

    fun stopSpeaking() {
        pendingSpeak = null
        runCatching { tts?.stop() }
        _speakingMessageId.value = null
    }

    fun startListening(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit,
        onFallbackToActivity: (() -> Unit)? = null
    ) {
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            if (onFallbackToActivity != null) {
                onFallbackToActivity()
            } else {
                onError("当前手机系统未启用内置语音识别服务，请直接点击键盘上的麦克风键语音输入。")
            }
            return
        }
        stopSpeaking()
        if (recognizer != null) {
            runCatching {
                recognizer?.cancel()
                recognizer?.destroy()
            }
            recognizer = null
        }

        onAsrPartial = onPartial
        onAsrFinal = onFinal
        onAsrError = onError

        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(appContext) }.getOrNull()
        if (sr == null) {
            if (onFallbackToActivity != null) {
                onFallbackToActivity()
            } else {
                onError("当前手机系统未启用内置语音识别服务，请直接点击键盘上的麦克风键语音输入。")
            }
            return
        }
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _isListening.value = true
            }
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                _isListening.value = false
            }
            override fun onError(error: Int) {
                _isListening.value = false
                // Error 5 (CLIENT), 8 (BUSY), 11 (SERVER_DISCONNECTED), 12/13/14 (LANGUAGE/SUPPORT):
                // Common on domestic Android ROMs without Google Speech Services; auto-fallback to system Activity.
                val shouldFallback = error in setOf(
                    SpeechRecognizer.ERROR_CLIENT,
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    11, // ERROR_SERVER_DISCONNECTED
                    12, // ERROR_LANGUAGE_NOT_SUPPORTED
                    13, // ERROR_LANGUAGE_UNAVAILABLE
                    14  // ERROR_CANNOT_CHECK_SUPPORT
                )
                if (shouldFallback && onFallbackToActivity != null) {
                    runCatching { recognizer?.destroy() }
                    recognizer = null
                    onFallbackToActivity()
                    return
                }
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "未听清内容，请再试一次。"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "请先授予麦克风录音权限。"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "语音识别网络超时，请检查网络或直接使用键盘语音键。"
                    else -> "当前手机系统语音识别服务不可用，请直接点击输入法键盘上的麦克风键语音输入。"
                }
                onAsrError?.invoke(msg)
            }
            override fun onResults(results: Bundle?) {
                _isListening.value = false
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    onAsrFinal?.invoke(text)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    onAsrPartial?.invoke(text)
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = buildSpeechActivityIntent(appContext)
        _isListening.value = true
        runCatching { sr.startListening(intent) }.onFailure {
            _isListening.value = false
            if (onFallbackToActivity != null) {
                onFallbackToActivity()
            } else {
                onError(it.message ?: "启动语音识别失败。")
            }
        }
    }

    fun stopListening() {
        _isListening.value = false
        runCatching {
            recognizer?.stopListening()
            recognizer?.destroy()
        }
        recognizer = null
    }

    @Suppress("DEPRECATION")
    fun startAudioRecording(onError: (String) -> Unit): Boolean {
        stopSpeaking()
        stopListening()
        cancelAudioRecording()
        return try {
            val dir = File(appContext.cacheDir, "voice_recordings").apply { mkdirs() }
            // Clean up stale recordings
            dir.listFiles()?.forEach { it.delete() }
            val outFile = File(dir, "rec_${System.currentTimeMillis()}.m4a")
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(appContext)
            } else {
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioSamplingRate(16000)
            mr.setAudioEncodingBitRate(32000)
            mr.setOutputFile(outFile.absolutePath)
            mr.prepare()
            mr.start()
            mediaRecorder = mr
            activeAudioFile = outFile
            _isRecordingAudio.value = true
            true
        } catch (err: Exception) {
            cancelAudioRecording()
            onError("启动本地录音失败：${err.message ?: "请检查麦克风权限"}")
            false
        }
    }

    fun stopAudioRecording(): File? {
        val mr = mediaRecorder
        val file = activeAudioFile
        mediaRecorder = null
        activeAudioFile = null
        _isRecordingAudio.value = false
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.release() }
        }
        return if (file != null && file.exists() && file.length() > 256L) {
            file
        } else {
            file?.delete()
            null
        }
    }

    fun cancelAudioRecording() {
        val mr = mediaRecorder
        val file = activeAudioFile
        mediaRecorder = null
        activeAudioFile = null
        _isRecordingAudio.value = false
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.release() }
        }
        runCatching { file?.delete() }
    }

    fun release() {
        cancelAudioRecording()
        stopListening()
        stopSpeaking()
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
    }

    companion object {
        private val CODE_FENCE_REGEX = Regex("""```[\s\S]*?```""")
        private val ACTION_TAG_REGEX = Regex("""\[(export|miniapp|music_list):[^\]]+]""", RegexOption.IGNORE_CASE)
        private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)]\([^)]+\)""")
        private val MARKDOWN_SYM_REGEX = Regex("""[*_`~#>]+""")

        fun buildSpeechActivityIntent(context: Context): Intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.CHINA.toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale.CHINA.toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "请说出你想问栖忆的内容…")
            }

        /**
         * Strips code blocks, rich-view/HTML blocks, action tags, and Markdown punctuation
         * so TTS reads clean natural prose.
         */
        fun sanitizeForSpeech(raw: String): String {
            var text = CODE_FENCE_REGEX.replace(raw, " ")
            text = ACTION_TAG_REGEX.replace(text, " ")
            text = MARKDOWN_LINK_REGEX.replace(text, "$1")
            text = text.replace(Regex("""\|"""), "，")
            text = text.replace(Regex("""(?m)^\s*[-•]\s+"""), "")
            text = MARKDOWN_SYM_REGEX.replace(text, "")
            return text.replace(Regex("""\s+"""), " ").trim()
        }

        /**
         * Splits long cleaned speech text into Android TTS-safe chunks (<= [maxChunkChars], default 600).
         */
        fun splitIntoSpeechChunks(cleanText: String, maxChunkChars: Int = 600): List<String> {
            val trimmed = cleanText.trim()
            if (trimmed.isEmpty()) return emptyList()
            val safeMax = maxChunkChars.coerceAtLeast(80)
            if (trimmed.length <= safeMax) return listOf(trimmed)

            val out = mutableListOf<String>()
            var start = 0
            while (start < trimmed.length) {
                val hardEnd = (start + safeMax).coerceAtMost(trimmed.length)
                var end = hardEnd
                if (hardEnd < trimmed.length) {
                    val minBound = start + safeMax / 2
                    for (i in hardEnd - 1 downTo minBound) {
                        val ch = trimmed[i]
                        if (ch == '。' || ch == '！' || ch == '？' || ch == '；' || ch == '.' || ch == '!' || ch == '?') {
                            end = i + 1
                            break
                        }
                    }
                }
                val piece = trimmed.substring(start, end).trim()
                if (piece.isNotEmpty()) out.add(piece)
                start = end
            }
            return out
        }
    }
}
