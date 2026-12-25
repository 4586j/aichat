package com.qiyi.companion.data.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class ModelProfile(
    val id: String,
    val name: String,
    val baseUrl: String,
    val defaultModel: String,
    val embeddingModel: String = "",
    val hasApiKey: Boolean = false
)

@Serializable
data class PromptSnippet(
    val id: String,
    val title: String,
    val content: String
)

enum class GardenThemeMode(val key: String, val label: String, val subtitle: String) {
    SPRING("spring", "春园", "暖宣青绿 · 日间"),
    AUTUMN("autumn", "秋庭", "霜枫暖金 · 傍晚"),
    NIGHT("night", "夜雨", "黑漆螺钿 · 护眼暗色");

    companion object {
        fun fromKey(key: String?): GardenThemeMode =
            entries.firstOrNull { it.key == key } ?: SPRING
    }
}

data class AppSettings(
    val baseUrl: String = "https://api.openai.com/v1",
    val defaultModel: String = "",
    val embeddingModel: String = "",
    val hasApiKey: Boolean = false,
    val themeMode: GardenThemeMode = GardenThemeMode.SPRING,
    val userAvatar: String = "",
    val musicEnabled: Boolean = true,
    val stickerEnabled: Boolean = true,
    val toolsEnabled: Boolean = true,
    val chatMode: String = "chat", // "chat" | "agent"
    val companionHelperEnabled: Boolean = true,
    val agentSystemPrompt: String = "",
    val musicBaseUrl: String = "",
    val musicSource: String = "local", // "local" | "qq" | "netease"
    val hasMusicApiKey: Boolean = false,
    val customInputPricePer1M: Double = 0.0,
    val customOutputPricePer1M: Double = 0.0,
    val contextWindowOverride: Int = 0,
    val deviceAgentEnabled: Boolean = false,
    val deviceSecurityMode: String = "standard", // "standard" | "strict"
    val allowDirectAppLaunch: Boolean = true,
    val floatingOrbEnabled: Boolean = false,
    val activeCustomThemeId: String = "",
    val safeModeActive: Boolean = false,
    val webSearchProvider: String = "auto", // "auto" | "tavily" | "brave" | "bocha" | "searxng" | "disabled"
    val webSearchEndpoint: String = "",
    val hasWebSearchApiKey: Boolean = false,
    val maxAgentRounds: Int = 15,
    val criticEnabled: Boolean = false,
    val backgroundTasksEnabled: Boolean = true,
    val autoCompactContext: Boolean = true,
    val modelProfiles: List<ModelProfile> = emptyList(),
    val activeProfileId: String = "",
    val lastBackupAt: Long = 0L,
    val fontScalePreset: String = "standard", // "compact" | "standard" | "large"
    val hapticFeedbackEnabled: Boolean = true,
    val pinnedConversationIds: Set<String> = emptySet(),
    val promptSnippets: List<PromptSnippet> = SecurePreferences.DEFAULT_PROMPT_SNIPPETS,
    val sttBaseUrl: String = "",
    val sttModel: String = "",
    val hasSttApiKey: Boolean = false,
    val composerSeasonMode: String = "auto", // "auto" | "spring" | "summer" | "autumn" | "winter" | "off"
    val userNickname: String = "",
    val onboardingCompleted: Boolean = false,
    val proactiveCompanionEnabled: Boolean = true,
    val quietHoursEnabled: Boolean = true,
    val quietStartHour: Int = 23,
    val quietEndHour: Int = 8,
    val dismissedFollowUpDate: String = "",
    val ttsProvider: String = "siliconflow",
    val ttsBaseUrl: String = "https://api.siliconflow.cn/v1/audio/speech",
    val ttsModel: String = "FunAudioLLM/CosyVoice2-0.5B",
    val ttsDefaultVoice: String = "",
    val ttsSpeed: Float = 1.0f,
    val ttsVoiceMode: String = "normal", // "normal" | "voice_only"
    val ttsAutoPlay: Boolean = false,
    val hasTtsApiKey: Boolean = false,
    val autoCheckUpdates: Boolean = true,
    val customUpdateManifestUrl: String = "",
    val hasUpdateAccessToken: Boolean = false,
    val ignoredUpdateVersionCode: Long = 0L,
    val lastUpdateCheckAt: Long = 0L
)

/**
 * Persists non-secret UI/model settings in standard SharedPreferences,
 * and stores all API keys exclusively inside Android Keystore-backed EncryptedSharedPreferences.
 * API keys are NEVER written into Room SQLite or backups.
 */
class SecurePreferences(context: Context) {
    private val appContext = context.applicationContext
    private val plainPrefs: SharedPreferences =
        appContext.getSharedPreferences("qiyi_settings", Context.MODE_PRIVATE)

    private val secretPrefs: SharedPreferences by lazy {
        createSafeSecretPrefs(appContext)
    }

    private fun createSafeSecretPrefs(context: Context): SharedPreferences {
        fun buildEncrypted(): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                SECURE_PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }

        return runCatching { buildEncrypted() }.getOrElse {
            // Self-heal corrupted Keystore/EncryptedSharedPreferences (e.g. ROM upgrade / lockscreen reset)
            runCatching { context.deleteSharedPreferences(SECURE_PREFS_NAME) }
            runCatching {
                val ks = KeyStore.getInstance("AndroidKeyStore")
                ks.load(null)
                ks.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            }
            runCatching { buildEncrypted() }.getOrElse {
                // Absolute last-resort in-memory fallback: NEVER persist secrets in plaintext on disk
                InMemorySharedPreferences()
            }
        }
    }

    private val _settings = MutableStateFlow(readSnapshot())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun readSnapshot(): AppSettings = AppSettings(
        baseUrl = plainPrefs.getString(KEY_BASE_URL, "https://api.openai.com/v1") ?: "https://api.openai.com/v1",
        defaultModel = plainPrefs.getString(KEY_DEFAULT_MODEL, "") ?: "",
        embeddingModel = plainPrefs.getString(KEY_EMBEDDING_MODEL, "") ?: "",
        hasApiKey = getApiKey().isNotBlank(),
        themeMode = GardenThemeMode.fromKey(plainPrefs.getString(KEY_THEME, GardenThemeMode.SPRING.key)),
        userAvatar = plainPrefs.getString(KEY_USER_AVATAR, "") ?: "",
        musicEnabled = plainPrefs.getBoolean(KEY_MUSIC_ENABLED, true),
        stickerEnabled = plainPrefs.getBoolean(KEY_STICKER_ENABLED, true),
        toolsEnabled = plainPrefs.getBoolean(KEY_TOOLS_ENABLED, true),
        chatMode = normalizeChatMode(plainPrefs.getString(KEY_CHAT_MODE, "chat")),
        companionHelperEnabled = plainPrefs.getBoolean(KEY_COMPANION_HELPER_ENABLED, true),
        agentSystemPrompt = plainPrefs.getString(KEY_AGENT_SYSTEM_PROMPT, "") ?: "",
        musicBaseUrl = plainPrefs.getString(KEY_MUSIC_BASE_URL, "") ?: "",
        musicSource = plainPrefs.getString(KEY_MUSIC_SOURCE, "local") ?: "local",
        hasMusicApiKey = getMusicApiKey().isNotBlank(),
        customInputPricePer1M = plainPrefs.getFloat(KEY_INPUT_PRICE, 0f).toDouble(),
        customOutputPricePer1M = plainPrefs.getFloat(KEY_OUTPUT_PRICE, 0f).toDouble(),
        contextWindowOverride = plainPrefs.getInt(KEY_CONTEXT_WINDOW_OVERRIDE, 0),
        deviceAgentEnabled = plainPrefs.getBoolean(KEY_DEVICE_AGENT_ENABLED, false),
        deviceSecurityMode = plainPrefs.getString(KEY_DEVICE_SECURITY_MODE, "standard") ?: "standard",
        allowDirectAppLaunch = plainPrefs.getBoolean(KEY_ALLOW_DIRECT_APP_LAUNCH, true),
        floatingOrbEnabled = plainPrefs.getBoolean(KEY_FLOATING_ORB_ENABLED, false),
        activeCustomThemeId = plainPrefs.getString(KEY_ACTIVE_CUSTOM_THEME_ID, "") ?: "",
        safeModeActive = plainPrefs.getBoolean(KEY_SAFE_MODE_ACTIVE, false),
        webSearchProvider = plainPrefs.getString(KEY_WEB_SEARCH_PROVIDER, "auto") ?: "auto",
        webSearchEndpoint = plainPrefs.getString(KEY_WEB_SEARCH_ENDPOINT, "") ?: "",
        hasWebSearchApiKey = getWebSearchApiKey().isNotBlank(),
        maxAgentRounds = plainPrefs.getInt(KEY_MAX_AGENT_ROUNDS, 15).coerceIn(0, 50),
        criticEnabled = plainPrefs.getBoolean(KEY_CRITIC_ENABLED, false),
        backgroundTasksEnabled = plainPrefs.getBoolean(KEY_BACKGROUND_TASKS_ENABLED, true),
        autoCompactContext = plainPrefs.getBoolean(KEY_AUTO_COMPACT_CONTEXT, true),
        modelProfiles = readModelProfilesInternal(),
        activeProfileId = plainPrefs.getString(KEY_ACTIVE_PROFILE_ID, "") ?: "",
        lastBackupAt = plainPrefs.getLong(KEY_LAST_BACKUP_AT, 0L),
        fontScalePreset = plainPrefs.getString(KEY_FONT_SCALE_PRESET, "standard") ?: "standard",
        hapticFeedbackEnabled = plainPrefs.getBoolean(KEY_HAPTIC_FEEDBACK_ENABLED, true),
        pinnedConversationIds = plainPrefs.getStringSet(KEY_PINNED_CONVERSATION_IDS, emptySet()).orEmpty().toSet(),
        promptSnippets = readPromptSnippetsInternal(),
        sttBaseUrl = plainPrefs.getString(KEY_STT_BASE_URL, "") ?: "",
        sttModel = plainPrefs.getString(KEY_STT_MODEL, "") ?: "",
        hasSttApiKey = getSttApiKey().isNotBlank(),
        composerSeasonMode = plainPrefs.getString(KEY_COMPOSER_SEASON_MODE, "auto") ?: "auto",
        userNickname = plainPrefs.getString(KEY_USER_NICKNAME, "") ?: "",
        onboardingCompleted = plainPrefs.getBoolean(KEY_ONBOARDING_COMPLETED, false),
        proactiveCompanionEnabled = plainPrefs.getBoolean(KEY_PROACTIVE_COMPANION_ENABLED, true),
        quietHoursEnabled = plainPrefs.getBoolean(KEY_QUIET_HOURS_ENABLED, true),
        quietStartHour = plainPrefs.getInt(KEY_QUIET_START_HOUR, 23).coerceIn(0, 23),
        quietEndHour = plainPrefs.getInt(KEY_QUIET_END_HOUR, 8).coerceIn(0, 23),
        dismissedFollowUpDate = plainPrefs.getString(KEY_DISMISSED_FOLLOWUP_DATE, "") ?: "",
        ttsProvider = plainPrefs.getString(KEY_TTS_PROVIDER, "siliconflow") ?: "siliconflow",
        ttsBaseUrl = plainPrefs.getString(KEY_TTS_BASE_URL, "https://api.siliconflow.cn/v1/audio/speech")
            ?: "https://api.siliconflow.cn/v1/audio/speech",
        ttsModel = plainPrefs.getString(KEY_TTS_MODEL, "FunAudioLLM/CosyVoice2-0.5B")
            ?: "FunAudioLLM/CosyVoice2-0.5B",
        ttsDefaultVoice = plainPrefs.getString(KEY_TTS_DEFAULT_VOICE, "") ?: "",
        ttsSpeed = plainPrefs.getFloat(KEY_TTS_SPEED, 1.0f).coerceIn(0.5f, 2.0f),
        ttsVoiceMode = plainPrefs.getString(KEY_TTS_VOICE_MODE, "normal").let {
            if (it == "voice_only") "voice_only" else "normal"
        },
        ttsAutoPlay = plainPrefs.getBoolean(KEY_TTS_AUTO_PLAY, false),
        hasTtsApiKey = getTtsApiKey().isNotBlank(),
        autoCheckUpdates = plainPrefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true),
        customUpdateManifestUrl = plainPrefs.getString(KEY_CUSTOM_UPDATE_MANIFEST_URL, "") ?: "",
        hasUpdateAccessToken = getUpdateAccessToken().isNotBlank(),
        ignoredUpdateVersionCode = plainPrefs.getLong(KEY_IGNORED_UPDATE_VERSION_CODE, 0L),
        lastUpdateCheckAt = plainPrefs.getLong(KEY_LAST_UPDATE_CHECK_AT, 0L)
    )

    fun setUserNickname(nickname: String) {
        val clean = nickname.trim().take(24)
        plainPrefs.edit().putString(KEY_USER_NICKNAME, clean).apply()
        _settings.update { it.copy(userNickname = clean) }
    }

    fun markOnboardingCompleted(nickname: String? = null) {
        val editor = plainPrefs.edit().putBoolean(KEY_ONBOARDING_COMPLETED, true)
        val cleanNick = nickname?.trim()?.take(24)
        if (cleanNick != null) {
            editor.putString(KEY_USER_NICKNAME, cleanNick)
        }
        editor.apply()
        _settings.update {
            it.copy(
                onboardingCompleted = true,
                userNickname = cleanNick ?: it.userNickname
            )
        }
    }

    fun setCompanionCareSettings(
        proactiveEnabled: Boolean? = null,
        quietHoursEnabled: Boolean? = null,
        quietStartHour: Int? = null,
        quietEndHour: Int? = null
    ) {
        val editor = plainPrefs.edit()
        if (proactiveEnabled != null) editor.putBoolean(KEY_PROACTIVE_COMPANION_ENABLED, proactiveEnabled)
        if (quietHoursEnabled != null) editor.putBoolean(KEY_QUIET_HOURS_ENABLED, quietHoursEnabled)
        val s = quietStartHour?.coerceIn(0, 23)
        val e = quietEndHour?.coerceIn(0, 23)
        if (s != null) editor.putInt(KEY_QUIET_START_HOUR, s)
        if (e != null) editor.putInt(KEY_QUIET_END_HOUR, e)
        editor.apply()
        _settings.update {
            it.copy(
                proactiveCompanionEnabled = proactiveEnabled ?: it.proactiveCompanionEnabled,
                quietHoursEnabled = quietHoursEnabled ?: it.quietHoursEnabled,
                quietStartHour = s ?: it.quietStartHour,
                quietEndHour = e ?: it.quietEndHour
            )
        }
    }

    fun dismissFollowUpForDate(dateKey: String) {
        val clean = dateKey.trim().take(16)
        plainPrefs.edit().putString(KEY_DISMISSED_FOLLOWUP_DATE, clean).apply()
        _settings.update { it.copy(dismissedFollowUpDate = clean) }
    }

    fun setComposerSeasonMode(mode: String) {
        val clean = if (mode in setOf("auto", "spring", "summer", "autumn", "winter", "off")) mode else "auto"
        plainPrefs.edit().putString(KEY_COMPOSER_SEASON_MODE, clean).apply()
        _settings.update { it.copy(composerSeasonMode = clean) }
    }

    fun getSttApiKey(): String = secretPrefs.getString(KEY_STT_API_KEY, "") ?: ""

    fun getTtsApiKey(): String = secretPrefs.getString(KEY_TTS_API_KEY, "") ?: ""

    fun setTtsVoiceMode(mode: String) {
        val clean = if (mode == "voice_only") "voice_only" else "normal"
        plainPrefs.edit().putString(KEY_TTS_VOICE_MODE, clean).apply()
        _settings.update { it.copy(ttsVoiceMode = clean) }
    }

    fun saveTtsSettings(
        provider: String,
        baseUrl: String,
        model: String,
        defaultVoice: String,
        speed: Float,
        voiceMode: String,
        autoPlay: Boolean,
        newApiKey: String?,
        clearApiKey: Boolean
    ) {
        val cleanProvider = provider.trim().lowercase().let {
            if (it in setOf("siliconflow", "minimax", "fish", "openai")) it else "siliconflow"
        }
        val cleanUrl = baseUrl.trim().take(500)
        val cleanModel = model.trim().take(160)
        val cleanVoice = defaultVoice.trim().take(240)
        val safeSpeed = speed.coerceIn(0.5f, 2.0f)
        val cleanMode = if (voiceMode == "voice_only") "voice_only" else "normal"
        plainPrefs.edit()
            .putString(KEY_TTS_PROVIDER, cleanProvider)
            .putString(KEY_TTS_BASE_URL, cleanUrl)
            .putString(KEY_TTS_MODEL, cleanModel)
            .putString(KEY_TTS_DEFAULT_VOICE, cleanVoice)
            .putFloat(KEY_TTS_SPEED, safeSpeed)
            .putString(KEY_TTS_VOICE_MODE, cleanMode)
            .putBoolean(KEY_TTS_AUTO_PLAY, autoPlay)
            .apply()
        if (clearApiKey) {
            secretPrefs.edit().remove(KEY_TTS_API_KEY).apply()
        } else if (!newApiKey.isNullOrBlank()) {
            secretPrefs.edit().putString(KEY_TTS_API_KEY, newApiKey.trim().take(2000)).apply()
        }
        _settings.update {
            it.copy(
                ttsProvider = cleanProvider,
                ttsBaseUrl = cleanUrl,
                ttsModel = cleanModel,
                ttsDefaultVoice = cleanVoice,
                ttsSpeed = safeSpeed,
                ttsVoiceMode = cleanMode,
                ttsAutoPlay = autoPlay,
                hasTtsApiKey = when {
                    clearApiKey -> false
                    !newApiKey.isNullOrBlank() -> true
                    else -> it.hasTtsApiKey
                }
            )
        }
    }

    fun saveSttSettings(
        baseUrl: String,
        model: String,
        newApiKey: String?,
        clearApiKey: Boolean
    ) {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val cleanModel = model.trim()
        plainPrefs.edit()
            .putString(KEY_STT_BASE_URL, cleanUrl)
            .putString(KEY_STT_MODEL, cleanModel)
            .apply()
        if (clearApiKey) {
            secretPrefs.edit().remove(KEY_STT_API_KEY).apply()
        } else if (!newApiKey.isNullOrBlank()) {
            secretPrefs.edit().putString(KEY_STT_API_KEY, newApiKey.trim()).apply()
        }
        _settings.update {
            it.copy(
                sttBaseUrl = cleanUrl,
                sttModel = cleanModel,
                hasSttApiKey = when {
                    clearApiKey -> false
                    !newApiKey.isNullOrBlank() -> true
                    else -> it.hasSttApiKey
                }
            )
        }
    }

    private fun readPromptSnippetsInternal(): List<PromptSnippet> {
        val raw = plainPrefs.getString(KEY_PROMPT_SNIPPETS_JSON, "").orEmpty()
        if (raw.isBlank()) return DEFAULT_PROMPT_SNIPPETS
        return runCatching {
            profileJson.decodeFromString(ListSerializer(PromptSnippet.serializer()), raw)
        }.getOrDefault(DEFAULT_PROMPT_SNIPPETS)
    }

    fun setFontScalePreset(preset: String) {
        val clean = if (preset in setOf("compact", "standard", "large")) preset else "standard"
        plainPrefs.edit().putString(KEY_FONT_SCALE_PRESET, clean).apply()
        _settings.update { it.copy(fontScalePreset = clean) }
    }

    fun setHapticFeedbackEnabled(enabled: Boolean) {
        plainPrefs.edit().putBoolean(KEY_HAPTIC_FEEDBACK_ENABLED, enabled).apply()
        _settings.update { it.copy(hapticFeedbackEnabled = enabled) }
    }

    fun togglePinConversation(conversationId: String): Boolean {
        val clean = conversationId.trim()
        if (clean.isEmpty()) return false
        val current = plainPrefs.getStringSet(KEY_PINNED_CONVERSATION_IDS, emptySet()).orEmpty().toMutableSet()
        val pinned = if (clean in current) {
            current.remove(clean)
            false
        } else {
            current.add(clean)
            true
        }
        val nextSet = current.toSet()
        plainPrefs.edit().putStringSet(KEY_PINNED_CONVERSATION_IDS, nextSet).apply()
        _settings.update { it.copy(pinnedConversationIds = nextSet) }
        return pinned
    }

    fun upsertPromptSnippet(title: String, content: String): PromptSnippet {
        val cleanTitle = title.trim().ifEmpty { "快捷短语" }.take(24)
        val cleanContent = content.trim().take(1000)
        require(cleanContent.isNotEmpty()) { "短语内容不能为空。" }
        val list = readPromptSnippetsInternal().toMutableList()
        val item = PromptSnippet(
            id = UUID.randomUUID().toString().take(10),
            title = cleanTitle,
            content = cleanContent
        )
        list.add(0, item)
        val capped = list.take(24)
        val encoded = profileJson.encodeToString(ListSerializer(PromptSnippet.serializer()), capped)
        plainPrefs.edit().putString(KEY_PROMPT_SNIPPETS_JSON, encoded).apply()
        _settings.update { it.copy(promptSnippets = capped) }
        return item
    }

    fun deletePromptSnippet(snippetId: String) {
        val list = readPromptSnippetsInternal().filterNot { it.id == snippetId }
        val encoded = profileJson.encodeToString(ListSerializer(PromptSnippet.serializer()), list)
        plainPrefs.edit().putString(KEY_PROMPT_SNIPPETS_JSON, encoded).apply()
        _settings.update { it.copy(promptSnippets = list) }
    }

    private fun readModelProfilesInternal(): List<ModelProfile> {
        val raw = plainPrefs.getString(KEY_MODEL_PROFILES_JSON, "").orEmpty()
        val parsed = if (raw.isNotBlank()) {
            runCatching {
                profileJson.decodeFromString(ListSerializer(ModelProfile.serializer()), raw)
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val list = if (parsed.isEmpty()) {
            val baseUrl = plainPrefs.getString(KEY_BASE_URL, "https://api.openai.com/v1") ?: "https://api.openai.com/v1"
            val model = plainPrefs.getString(KEY_DEFAULT_MODEL, "") ?: ""
            val emb = plainPrefs.getString(KEY_EMBEDDING_MODEL, "") ?: ""
            if (model.isNotBlank() || getApiKey().isNotBlank()) {
                listOf(
                    ModelProfile(
                        id = DEFAULT_PROFILE_ID,
                        name = "默认配置",
                        baseUrl = baseUrl,
                        defaultModel = model,
                        embeddingModel = emb,
                        hasApiKey = getApiKey().isNotBlank()
                    )
                )
            } else {
                emptyList()
            }
        } else {
            parsed
        }
        return list.map { p ->
            val keyPresent = if (p.id == DEFAULT_PROFILE_ID) {
                getProfileApiKey(p.id).isNotBlank() || getApiKey().isNotBlank()
            } else {
                getProfileApiKey(p.id).isNotBlank()
            }
            p.copy(hasApiKey = keyPresent)
        }
    }

    private fun writeModelProfilesInternal(profiles: List<ModelProfile>, activeId: String) {
        val sanitized = profiles.map { it.copy(hasApiKey = false) }
        val encoded = profileJson.encodeToString(ListSerializer(ModelProfile.serializer()), sanitized)
        plainPrefs.edit()
            .putString(KEY_MODEL_PROFILES_JSON, encoded)
            .putString(KEY_ACTIVE_PROFILE_ID, activeId)
            .apply()
    }

    fun getProfileApiKey(profileId: String): String {
        if (profileId.isBlank()) return ""
        return secretPrefs.getString("$KEY_PROFILE_API_KEY_PREFIX$profileId", "") ?: ""
    }

    fun upsertModelProfile(
        existingId: String?,
        name: String,
        baseUrl: String,
        defaultModel: String,
        embeddingModel: String = "",
        newApiKey: String? = null,
        clearApiKey: Boolean = false,
        activate: Boolean = true
    ): ModelProfile {
        val cleanName = name.trim().ifEmpty { "自定义预设" }.take(40)
        val cleanUrl = baseUrl.trim().trimEnd('/').ifEmpty { "https://api.openai.com/v1" }
        val cleanModel = defaultModel.trim()
        val cleanEmb = embeddingModel.trim()
        val currentList = readModelProfilesInternal().toMutableList()
        val targetId = existingId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString().take(12)

        if (clearApiKey) {
            secretPrefs.edit().remove("$KEY_PROFILE_API_KEY_PREFIX$targetId").apply()
        } else if (!newApiKey.isNullOrBlank()) {
            secretPrefs.edit().putString("$KEY_PROFILE_API_KEY_PREFIX$targetId", newApiKey.trim()).apply()
        } else if (targetId == DEFAULT_PROFILE_ID && getProfileApiKey(targetId).isBlank() && getApiKey().isNotBlank()) {
            secretPrefs.edit().putString("$KEY_PROFILE_API_KEY_PREFIX$targetId", getApiKey()).apply()
        }

        val item = ModelProfile(
            id = targetId,
            name = cleanName,
            baseUrl = cleanUrl,
            defaultModel = cleanModel,
            embeddingModel = cleanEmb,
            hasApiKey = getProfileApiKey(targetId).isNotBlank()
        )
        val idx = currentList.indexOfFirst { it.id == targetId }
        if (idx >= 0) currentList[idx] = item else currentList.add(item)

        val nextActiveId = if (activate) targetId else (plainPrefs.getString(KEY_ACTIVE_PROFILE_ID, "").orEmpty().ifEmpty { targetId })
        writeModelProfilesInternal(currentList, nextActiveId)
        if (activate) {
            applyProfileToActiveSettings(item)
        } else {
            _settings.value = readSnapshot()
        }
        return item
    }

    fun activateModelProfile(profileId: String): Boolean {
        val list = readModelProfilesInternal()
        val target = list.firstOrNull { it.id == profileId } ?: return false
        writeModelProfilesInternal(list, target.id)
        applyProfileToActiveSettings(target)
        return true
    }

    fun deleteModelProfile(profileId: String) {
        val list = readModelProfilesInternal().filterNot { it.id == profileId }
        secretPrefs.edit().remove("$KEY_PROFILE_API_KEY_PREFIX$profileId").apply()
        val curActive = plainPrefs.getString(KEY_ACTIVE_PROFILE_ID, "").orEmpty()
        val nextActive = if (curActive == profileId) list.firstOrNull()?.id.orEmpty() else curActive
        writeModelProfilesInternal(list, nextActive)
        val nextProfile = list.firstOrNull { it.id == nextActive }
        if (nextProfile != null && curActive == profileId) {
            applyProfileToActiveSettings(nextProfile)
        } else {
            _settings.value = readSnapshot()
        }
    }

    fun quickSwitchDefaultModel(modelId: String) {
        val clean = modelId.trim()
        if (clean.isEmpty()) return
        plainPrefs.edit().putString(KEY_DEFAULT_MODEL, clean).apply()
        val activeId = plainPrefs.getString(KEY_ACTIVE_PROFILE_ID, "").orEmpty()
        if (activeId.isNotBlank()) {
            val list = readModelProfilesInternal().map {
                if (it.id == activeId) it.copy(defaultModel = clean) else it
            }
            writeModelProfilesInternal(list, activeId)
        }
        _settings.value = readSnapshot()
    }

    fun recordLastBackupNow() {
        val now = System.currentTimeMillis()
        plainPrefs.edit().putLong(KEY_LAST_BACKUP_AT, now).apply()
        _settings.update { it.copy(lastBackupAt = now) }
    }

    private fun applyProfileToActiveSettings(profile: ModelProfile) {
        plainPrefs.edit()
            .putString(KEY_BASE_URL, profile.baseUrl)
            .putString(KEY_DEFAULT_MODEL, profile.defaultModel)
            .putString(KEY_EMBEDDING_MODEL, profile.embeddingModel)
            .apply()
        val key = getProfileApiKey(profile.id)
        if (key.isNotBlank()) {
            secretPrefs.edit().putString(KEY_API_KEY, key).apply()
        } else if (profile.id != DEFAULT_PROFILE_ID) {
            secretPrefs.edit().remove(KEY_API_KEY).apply()
        }
        _settings.value = readSnapshot()
    }

    fun getApiKey(): String = secretPrefs.getString(KEY_API_KEY, "") ?: ""

    fun getMusicApiKey(): String = secretPrefs.getString(KEY_MUSIC_API_KEY, "") ?: ""

    fun getWebSearchApiKey(): String = secretPrefs.getString(KEY_WEB_SEARCH_API_KEY, "") ?: ""

    fun saveModelSettings(
        baseUrl: String,
        defaultModel: String,
        newApiKey: String?,
        clearApiKey: Boolean,
        embeddingModel: String? = null
    ) {
        val editor = plainPrefs.edit()
            .putString(KEY_BASE_URL, baseUrl.trim().trimEnd('/'))
            .putString(KEY_DEFAULT_MODEL, defaultModel.trim())
        if (embeddingModel != null) {
            editor.putString(KEY_EMBEDDING_MODEL, embeddingModel.trim())
        }
        editor.apply()

        if (clearApiKey) {
            secretPrefs.edit().remove(KEY_API_KEY).apply()
        } else if (!newApiKey.isNullOrBlank()) {
            secretPrefs.edit().putString(KEY_API_KEY, newApiKey.trim()).apply()
        }
        _settings.value = readSnapshot()
    }

    fun saveMusicServiceSettings(
        baseUrl: String,
        source: String,
        newApiKey: String?,
        clearApiKey: Boolean
    ) {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val cleanSource = source.trim().ifEmpty { "local" }
        plainPrefs.edit()
            .putString(KEY_MUSIC_BASE_URL, cleanUrl)
            .putString(KEY_MUSIC_SOURCE, cleanSource)
            .apply()
        if (clearApiKey) {
            secretPrefs.edit().remove(KEY_MUSIC_API_KEY).apply()
        } else if (!newApiKey.isNullOrBlank()) {
            secretPrefs.edit().putString(KEY_MUSIC_API_KEY, newApiKey.trim()).apply()
        }
        _settings.update {
            it.copy(
                musicBaseUrl = cleanUrl,
                musicSource = cleanSource,
                hasMusicApiKey = when {
                    clearApiKey -> false
                    !newApiKey.isNullOrBlank() -> true
                    else -> it.hasMusicApiKey
                }
            )
        }
    }

    fun setLinkageFlags(
        musicEnabled: Boolean? = null,
        stickerEnabled: Boolean? = null,
        toolsEnabled: Boolean? = null
    ) {
        val editor = plainPrefs.edit()
        if (musicEnabled != null) editor.putBoolean(KEY_MUSIC_ENABLED, musicEnabled)
        if (stickerEnabled != null) editor.putBoolean(KEY_STICKER_ENABLED, stickerEnabled)
        if (toolsEnabled != null) editor.putBoolean(KEY_TOOLS_ENABLED, toolsEnabled)
        editor.apply()
        _settings.update {
            it.copy(
                musicEnabled = musicEnabled ?: it.musicEnabled,
                stickerEnabled = stickerEnabled ?: it.stickerEnabled,
                toolsEnabled = toolsEnabled ?: it.toolsEnabled
            )
        }
    }

    fun setChatMode(mode: String) {
        val clean = normalizeChatMode(mode)
        plainPrefs.edit().putString(KEY_CHAT_MODE, clean).apply()
        _settings.update { it.copy(chatMode = clean) }
    }

    fun setCompanionHelperEnabled(enabled: Boolean) {
        plainPrefs.edit().putBoolean(KEY_COMPANION_HELPER_ENABLED, enabled).apply()
        _settings.update { it.copy(companionHelperEnabled = enabled) }
    }

    fun setAgentSystemPrompt(prompt: String) {
        val clean = prompt.trim().take(2000)
        plainPrefs.edit().putString(KEY_AGENT_SYSTEM_PROMPT, clean).apply()
        _settings.update { it.copy(agentSystemPrompt = clean) }
    }

    fun setThemeMode(mode: GardenThemeMode) {
        plainPrefs.edit().putString(KEY_THEME, mode.key).apply()
        _settings.update { it.copy(themeMode = mode) }
    }

    fun setUserAvatar(avatar: String) {
        val clean = avatar.trim().take(512)
        plainPrefs.edit().putString(KEY_USER_AVATAR, clean).apply()
        _settings.update { it.copy(userAvatar = clean) }
    }

    fun setCustomPricing(inputPer1M: Double, outputPer1M: Double) {
        val inFloat = inputPer1M.coerceAtLeast(0.0).toFloat()
        val outFloat = outputPer1M.coerceAtLeast(0.0).toFloat()
        plainPrefs.edit()
            .putFloat(KEY_INPUT_PRICE, inFloat)
            .putFloat(KEY_OUTPUT_PRICE, outFloat)
            .apply()
        _settings.update {
            it.copy(
                customInputPricePer1M = inFloat.toDouble(),
                customOutputPricePer1M = outFloat.toDouble()
            )
        }
    }

    fun setContextWindowOverride(tokens: Int) {
        val clean = tokens.coerceAtLeast(0)
        plainPrefs.edit()
            .putInt(KEY_CONTEXT_WINDOW_OVERRIDE, clean)
            .apply()
        _settings.update { it.copy(contextWindowOverride = clean) }
    }

    fun setDeviceAgentSettings(
        enabled: Boolean? = null,
        securityMode: String? = null,
        allowDirectAppLaunch: Boolean? = null,
        floatingOrbEnabled: Boolean? = null
    ) {
        val cleanSecurityMode = securityMode?.let { if (it == "strict") "strict" else "standard" }
        val editor = plainPrefs.edit()
        if (enabled != null) editor.putBoolean(KEY_DEVICE_AGENT_ENABLED, enabled)
        if (cleanSecurityMode != null) editor.putString(KEY_DEVICE_SECURITY_MODE, cleanSecurityMode)
        if (allowDirectAppLaunch != null) editor.putBoolean(KEY_ALLOW_DIRECT_APP_LAUNCH, allowDirectAppLaunch)
        if (floatingOrbEnabled != null) editor.putBoolean(KEY_FLOATING_ORB_ENABLED, floatingOrbEnabled)
        editor.apply()
        _settings.update {
            it.copy(
                deviceAgentEnabled = enabled ?: it.deviceAgentEnabled,
                deviceSecurityMode = cleanSecurityMode ?: it.deviceSecurityMode,
                allowDirectAppLaunch = allowDirectAppLaunch ?: it.allowDirectAppLaunch,
                floatingOrbEnabled = floatingOrbEnabled ?: it.floatingOrbEnabled
            )
        }
    }

    fun getLastActivePersonaId(): String =
        plainPrefs.getString(KEY_LAST_ACTIVE_PERSONA_ID, "") ?: ""

    fun setLastActivePersonaId(personaId: String) {
        if (personaId.isBlank()) return
        plainPrefs.edit().putString(KEY_LAST_ACTIVE_PERSONA_ID, personaId.trim()).apply()
    }

    fun hasSeededStarterSkills(): Boolean =
        plainPrefs.getBoolean(KEY_STARTER_SKILLS_SEEDED, false)

    fun markStarterSkillsSeeded() {
        plainPrefs.edit().putBoolean(KEY_STARTER_SKILLS_SEEDED, true).apply()
    }

    fun saveMcpSecret(serverId: String, newSecret: String?, clearSecret: Boolean = false) {
        val key = "$KEY_MCP_SECRET_PREFIX$serverId"
        if (clearSecret) {
            secretPrefs.edit().remove(key).apply()
        } else if (!newSecret.isNullOrBlank()) {
            secretPrefs.edit().putString(key, newSecret.trim()).apply()
        }
    }

    fun getMcpSecret(serverId: String): String {
        if (serverId.isBlank()) return ""
        return secretPrefs.getString("$KEY_MCP_SECRET_PREFIX$serverId", "") ?: ""
    }

    fun hasMcpSecret(serverId: String): Boolean = getMcpSecret(serverId).isNotBlank()

    fun deleteMcpSecret(serverId: String) {
        if (serverId.isBlank()) return
        secretPrefs.edit().remove("$KEY_MCP_SECRET_PREFIX$serverId").apply()
    }

    fun setActiveCustomThemeId(themeId: String) {
        val clean = themeId.trim()
        plainPrefs.edit().putString(KEY_ACTIVE_CUSTOM_THEME_ID, clean).apply()
        _settings.update { it.copy(activeCustomThemeId = clean) }
    }

    fun hasSeededStarterMiniApps(): Boolean =
        plainPrefs.getBoolean(KEY_STARTER_MINI_APPS_SEEDED, false)

    fun markStarterMiniAppsSeeded() {
        plainPrefs.edit().putBoolean(KEY_STARTER_MINI_APPS_SEEDED, true).apply()
    }

    fun getSystemGuideVersion(): Int =
        plainPrefs.getInt(KEY_SYSTEM_GUIDE_VERSION, 0)

    fun setSystemGuideVersion(version: Int) {
        plainPrefs.edit().putInt(KEY_SYSTEM_GUIDE_VERSION, version).apply()
    }

    fun saveVaultSecret(name: String, secretValue: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        if (secretValue.isBlank()) {
            secretPrefs.edit().remove("$KEY_VAULT_SECRET_PREFIX$clean").apply()
        } else {
            secretPrefs.edit().putString("$KEY_VAULT_SECRET_PREFIX$clean", secretValue.trim()).apply()
        }
    }

    fun getVaultSecret(name: String): String {
        val clean = name.trim()
        if (clean.isEmpty()) return ""
        return secretPrefs.getString("$KEY_VAULT_SECRET_PREFIX$clean", "") ?: ""
    }

    fun hasVaultSecret(name: String): Boolean = getVaultSecret(name).isNotBlank()

    fun deleteVaultSecret(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        secretPrefs.edit().remove("$KEY_VAULT_SECRET_PREFIX$clean").apply()
    }

    /**
     * Dedicated SSH Keystore namespace (`ssh_secret_*`), strictly isolated from `vault_secret_*`
     * so HTTP custom tools / SecretVaultManager can NEVER reference SSH passwords or private keys.
     */
    fun saveSshSecret(key: String, secretValue: String) {
        val clean = key.trim()
        if (clean.isEmpty()) return
        val editor = secretPrefs.edit()
        if (secretValue.isBlank()) {
            editor.remove("$KEY_SSH_SECRET_PREFIX$clean")
        } else {
            editor.putString("$KEY_SSH_SECRET_PREFIX$clean", secretValue.trim())
        }
        // Clean up any legacy key stored under the old vault namespace
        editor.remove("$KEY_VAULT_SECRET_PREFIX$clean").apply()
    }

    fun getSshSecret(key: String): String {
        val clean = key.trim()
        if (clean.isEmpty()) return ""
        val isolated = secretPrefs.getString("$KEY_SSH_SECRET_PREFIX$clean", "").orEmpty()
        if (isolated.isNotBlank()) return isolated
        // One-time transparent migration from legacy vault_secret_ namespace
        val legacy = secretPrefs.getString("$KEY_VAULT_SECRET_PREFIX$clean", "").orEmpty()
        if (legacy.isNotBlank()) {
            secretPrefs.edit()
                .putString("$KEY_SSH_SECRET_PREFIX$clean", legacy)
                .remove("$KEY_VAULT_SECRET_PREFIX$clean")
                .apply()
        }
        return legacy
    }

    fun deleteSshSecret(key: String) {
        val clean = key.trim()
        if (clean.isEmpty()) return
        secretPrefs.edit()
            .remove("$KEY_SSH_SECRET_PREFIX$clean")
            .remove("$KEY_VAULT_SECRET_PREFIX$clean")
            .apply()
    }

    fun onAppLaunchStarted() {
        val pending = plainPrefs.getInt(KEY_PENDING_LAUNCH_CRASHES, 0)
        if (pending >= 2) {
            plainPrefs.edit()
                .putBoolean(KEY_SAFE_MODE_ACTIVE, true)
                .putInt(KEY_PENDING_LAUNCH_CRASHES, 0)
                .commit()
            _settings.update { it.copy(safeModeActive = true) }
        } else {
            plainPrefs.edit()
                .putInt(KEY_PENDING_LAUNCH_CRASHES, pending + 1)
                .commit()
        }
    }

    fun markAppLaunchHealthy() {
        if (plainPrefs.getInt(KEY_PENDING_LAUNCH_CRASHES, 0) != 0) {
            plainPrefs.edit().putInt(KEY_PENDING_LAUNCH_CRASHES, 0).apply()
        }
    }

    fun exitSafeMode() {
        plainPrefs.edit()
            .putBoolean(KEY_SAFE_MODE_ACTIVE, false)
            .putInt(KEY_PENDING_LAUNCH_CRASHES, 0)
            .apply()
        _settings.update { it.copy(safeModeActive = false) }
    }

    fun saveWebSearchSettings(
        provider: String,
        endpoint: String,
        newApiKey: String?,
        clearApiKey: Boolean
    ) {
        val cleanProvider = provider.trim().lowercase().takeIf {
            it in setOf("auto", "tavily", "brave", "bocha", "searxng", "disabled")
        } ?: "auto"
        val cleanEndpoint = endpoint.trim().trimEnd('/')
        plainPrefs.edit()
            .putString(KEY_WEB_SEARCH_PROVIDER, cleanProvider)
            .putString(KEY_WEB_SEARCH_ENDPOINT, cleanEndpoint)
            .apply()
        if (clearApiKey) {
            secretPrefs.edit().remove(KEY_WEB_SEARCH_API_KEY).apply()
        } else if (!newApiKey.isNullOrBlank()) {
            secretPrefs.edit().putString(KEY_WEB_SEARCH_API_KEY, newApiKey.trim()).apply()
        }
        _settings.update {
            it.copy(
                webSearchProvider = cleanProvider,
                webSearchEndpoint = cleanEndpoint,
                hasWebSearchApiKey = when {
                    clearApiKey -> false
                    !newApiKey.isNullOrBlank() -> true
                    else -> it.hasWebSearchApiKey
                }
            )
        }
    }

    fun setAgentTuningSettings(
        maxAgentRounds: Int? = null,
        criticEnabled: Boolean? = null,
        backgroundTasksEnabled: Boolean? = null,
        autoCompactContext: Boolean? = null
    ) {
        val cleanRounds = maxAgentRounds?.coerceIn(0, 50)
        val editor = plainPrefs.edit()
        if (cleanRounds != null) editor.putInt(KEY_MAX_AGENT_ROUNDS, cleanRounds)
        if (criticEnabled != null) editor.putBoolean(KEY_CRITIC_ENABLED, criticEnabled)
        if (backgroundTasksEnabled != null) editor.putBoolean(KEY_BACKGROUND_TASKS_ENABLED, backgroundTasksEnabled)
        if (autoCompactContext != null) editor.putBoolean(KEY_AUTO_COMPACT_CONTEXT, autoCompactContext)
        editor.apply()
        _settings.update {
            it.copy(
                maxAgentRounds = cleanRounds ?: it.maxAgentRounds,
                criticEnabled = criticEnabled ?: it.criticEnabled,
                backgroundTasksEnabled = backgroundTasksEnabled ?: it.backgroundTasksEnabled,
                autoCompactContext = autoCompactContext ?: it.autoCompactContext
            )
        }
    }

    fun getUpdateAccessToken(): String =
        secretPrefs.getString(KEY_UPDATE_ACCESS_TOKEN, "").orEmpty()

    fun setUpdateSettings(
        autoCheckUpdates: Boolean? = null,
        customManifestUrl: String? = null,
        newAccessToken: String? = null,
        clearAccessToken: Boolean = false
    ) {
        val cleanUrl = customManifestUrl?.trim()
        val editor = plainPrefs.edit()
        if (autoCheckUpdates != null) editor.putBoolean(KEY_AUTO_CHECK_UPDATES, autoCheckUpdates)
        if (cleanUrl != null) editor.putString(KEY_CUSTOM_UPDATE_MANIFEST_URL, cleanUrl)
        editor.apply()

        if (clearAccessToken) {
            secretPrefs.edit().remove(KEY_UPDATE_ACCESS_TOKEN).apply()
        } else if (!newAccessToken.isNullOrBlank()) {
            secretPrefs.edit().putString(KEY_UPDATE_ACCESS_TOKEN, newAccessToken.trim()).apply()
        }

        _settings.update {
            it.copy(
                autoCheckUpdates = autoCheckUpdates ?: it.autoCheckUpdates,
                customUpdateManifestUrl = cleanUrl ?: it.customUpdateManifestUrl,
                hasUpdateAccessToken = when {
                    clearAccessToken -> false
                    !newAccessToken.isNullOrBlank() -> true
                    else -> it.hasUpdateAccessToken
                }
            )
        }
    }

    fun setIgnoredUpdateVersionCode(versionCode: Long) {
        val clean = versionCode.coerceAtLeast(0L)
        plainPrefs.edit().putLong(KEY_IGNORED_UPDATE_VERSION_CODE, clean).apply()
        _settings.update { it.copy(ignoredUpdateVersionCode = clean) }
    }

    fun setLastUpdateCheckAt(timestampMs: Long) {
        val clean = timestampMs.coerceAtLeast(0L)
        plainPrefs.edit().putLong(KEY_LAST_UPDATE_CHECK_AT, clean).apply()
        _settings.update { it.copy(lastUpdateCheckAt = clean) }
    }

    fun getOrCreateUpdateRolloutBucket(): Int {
        val existing = plainPrefs.getInt(KEY_UPDATE_ROLLOUT_BUCKET, -1)
        if (existing in 0..99) return existing
        val generated = java.security.SecureRandom().nextInt(100)
        plainPrefs.edit().putInt(KEY_UPDATE_ROLLOUT_BUCKET, generated).apply()
        return generated
    }

    companion object {
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_DEFAULT_MODEL = "default_model"
        private const val KEY_EMBEDDING_MODEL = "embedding_model"
        private const val KEY_THEME = "garden_theme"
        private const val KEY_USER_AVATAR = "user_avatar"
        private const val KEY_API_KEY = "model_api_key"
        private const val KEY_MUSIC_ENABLED = "music_enabled"
        private const val KEY_STICKER_ENABLED = "sticker_enabled"
        private const val KEY_TOOLS_ENABLED = "tools_enabled"
        private const val KEY_MUSIC_BASE_URL = "music_base_url"
        private const val KEY_MUSIC_SOURCE = "music_source"
        private const val KEY_MUSIC_API_KEY = "music_api_key"
        private const val KEY_INPUT_PRICE = "usage_input_price_1m"
        private const val KEY_OUTPUT_PRICE = "usage_output_price_1m"
        private const val KEY_CONTEXT_WINDOW_OVERRIDE = "context_window_override"
        private const val KEY_DEVICE_AGENT_ENABLED = "device_agent_enabled"
        private const val KEY_DEVICE_SECURITY_MODE = "device_security_mode"
        private const val KEY_ALLOW_DIRECT_APP_LAUNCH = "allow_direct_app_launch"
        private const val KEY_FLOATING_ORB_ENABLED = "floating_orb_enabled"
        private const val SECURE_PREFS_NAME = "qiyi_secure_keys"
        private const val KEY_LAST_ACTIVE_PERSONA_ID = "last_active_persona_id"
        private const val KEY_STARTER_SKILLS_SEEDED = "starter_skills_seeded"
        private const val KEY_MCP_SECRET_PREFIX = "mcp_secret_"
        private const val KEY_ACTIVE_CUSTOM_THEME_ID = "active_custom_theme_id"
        private const val KEY_STARTER_MINI_APPS_SEEDED = "starter_mini_apps_seeded"
        private const val KEY_VAULT_SECRET_PREFIX = "vault_secret_"
        private const val KEY_SSH_SECRET_PREFIX = "ssh_secret_"
        private const val KEY_PENDING_LAUNCH_CRASHES = "pending_launch_crashes"
        private const val KEY_SAFE_MODE_ACTIVE = "safe_mode_active"
        private const val KEY_WEB_SEARCH_PROVIDER = "web_search_provider"
        private const val KEY_WEB_SEARCH_ENDPOINT = "web_search_endpoint"
        private const val KEY_WEB_SEARCH_API_KEY = "web_search_api_key"
        private const val KEY_MAX_AGENT_ROUNDS = "max_agent_rounds"
        private const val KEY_CRITIC_ENABLED = "critic_enabled"
        private const val KEY_BACKGROUND_TASKS_ENABLED = "background_tasks_enabled"
        private const val KEY_AUTO_COMPACT_CONTEXT = "auto_compact_context"
        private const val KEY_SYSTEM_GUIDE_VERSION = "system_guide_version"
        private const val KEY_MODEL_PROFILES_JSON = "model_profiles_json"
        private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
        private const val KEY_PROFILE_API_KEY_PREFIX = "profile_api_key_"
        private const val KEY_LAST_BACKUP_AT = "last_backup_at"
        private const val KEY_FONT_SCALE_PRESET = "font_scale_preset"
        private const val KEY_HAPTIC_FEEDBACK_ENABLED = "haptic_feedback_enabled"
        private const val KEY_PINNED_CONVERSATION_IDS = "pinned_conversation_ids"
        private const val KEY_PROMPT_SNIPPETS_JSON = "prompt_snippets_json"
        private const val KEY_STT_BASE_URL = "stt_base_url"
        private const val KEY_STT_MODEL = "stt_model"
        private const val KEY_STT_API_KEY = "stt_api_key"
        private const val KEY_COMPOSER_SEASON_MODE = "composer_season_mode"
        private const val KEY_USER_NICKNAME = "user_nickname"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        private const val KEY_PROACTIVE_COMPANION_ENABLED = "proactive_companion_enabled"
        private const val KEY_QUIET_HOURS_ENABLED = "quiet_hours_enabled"
        private const val KEY_QUIET_START_HOUR = "quiet_start_hour"
        private const val KEY_QUIET_END_HOUR = "quiet_end_hour"
        private const val KEY_DISMISSED_FOLLOWUP_DATE = "dismissed_followup_date"
        private const val KEY_TTS_PROVIDER = "tts_provider"
        private const val KEY_TTS_BASE_URL = "tts_base_url"
        private const val KEY_TTS_MODEL = "tts_model"
        private const val KEY_TTS_DEFAULT_VOICE = "tts_default_voice"
        private const val KEY_TTS_SPEED = "tts_speed"
        private const val KEY_TTS_VOICE_MODE = "tts_voice_mode"
        private const val KEY_TTS_AUTO_PLAY = "tts_auto_play"
        private const val KEY_TTS_API_KEY = "tts_api_key"
        private const val KEY_CHAT_MODE = "chat_mode"
        private const val KEY_COMPANION_HELPER_ENABLED = "companion_helper_enabled"
        private const val KEY_AGENT_SYSTEM_PROMPT = "agent_system_prompt"
        private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates"
        private const val KEY_CUSTOM_UPDATE_MANIFEST_URL = "custom_update_manifest_url"
        private const val KEY_UPDATE_ACCESS_TOKEN = "update_access_token"
        private const val KEY_IGNORED_UPDATE_VERSION_CODE = "ignored_update_version_code"
        private const val KEY_LAST_UPDATE_CHECK_AT = "last_update_check_at"
        private const val KEY_UPDATE_ROLLOUT_BUCKET = "update_rollout_bucket"

        fun normalizeChatMode(raw: String?): String =
            if (raw?.trim()?.lowercase() == "agent") "agent" else "chat"
        const val DEFAULT_PROFILE_ID = "default"
        private val profileJson = com.qiyi.companion.data.QiYiJson.WithDefaults

        val DEFAULT_PROMPT_SNIPPETS = listOf(
            PromptSnippet("snip_summary", "提炼3条要点", "请用 3 条简洁要点总结上面的核心结论与下一步行动："),
            PromptSnippet("snip_polish", "润色职场回复", "请帮我将下面这段话润色为得体、简洁、有礼貌的职场沟通表达：\n"),
            PromptSnippet("snip_debug", "逐行排错分析", "请帮我逐行分析下面这段代码的逻辑，指出潜在 Bug 并给出修复方案：\n"),
            PromptSnippet("snip_compare", "生成对比表格", "请将以下选项的核心优缺点、适用场景与推荐结论整理成清晰的对比表格：\n")
        )
    }
}

/**
 * Pure in-memory SharedPreferences fallback used only if Android Keystore is permanently unavailable.
 * Guarantees zero crash on cold start and zero plaintext key persistence on disk.
 */
private class InMemorySharedPreferences : SharedPreferences {
    private val map = ConcurrentHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = HashMap(map)
    override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = key != null && map.containsKey(key)
    override fun edit(): SharedPreferences.Editor = InMemoryEditor(map)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private class InMemoryEditor(private val target: ConcurrentHashMap<String, Any?>) : SharedPreferences.Editor {
        private val pending = HashMap<String, Any?>()
        private var clearAll = false

        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
            if (key != null) pending[key] = values?.toSet()
        }
        override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
        override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
        override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
        override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
        override fun clear() = apply { clearAll = true }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clearAll) target.clear()
            for ((k, v) in pending) {
                if (v == null) target.remove(k) else target[k] = v
            }
            pending.clear()
        }
    }
}
