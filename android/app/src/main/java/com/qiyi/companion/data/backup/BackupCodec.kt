package com.qiyi.companion.data.backup

import com.qiyi.companion.data.db.AgentSkillEntity
import com.qiyi.companion.data.db.ConversationEntity
import com.qiyi.companion.data.db.CustomHttpToolEntity
import com.qiyi.companion.data.db.CustomThemeEntity
import com.qiyi.companion.data.db.ExtensionRevisionEntity
import com.qiyi.companion.data.db.KnowledgeChunkEntity
import com.qiyi.companion.data.db.KnowledgeDocumentEntity
import com.qiyi.companion.data.db.MailDraftEntity
import com.qiyi.companion.data.db.McpCachedToolEntity
import com.qiyi.companion.data.db.McpServerEntity
import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MemoryTripleEntity
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.MessageVersionEntity
import com.qiyi.companion.data.db.MiniAppEntity
import com.qiyi.companion.data.db.MiniAppKvEntity
import com.qiyi.companion.data.db.MusicTrackEntity
import com.qiyi.companion.data.db.PersonaEntity
import com.qiyi.companion.data.db.ScheduledTaskEntity
import com.qiyi.companion.data.db.SecretMetadataEntity
import com.qiyi.companion.data.diary.DiaryEntry
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.NavigableMap
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class QiYiEncryptedBackupEnvelope(
    val format: String = BackupCodec.ENCRYPTED_FORMAT_NAME,
    val version: Int = 1,
    val kdf: String = "PBKDF2WithHmacSHA256",
    val iterations: Int = 120_000,
    val saltBase64: String,
    val ivBase64: String,
    val cipherTextBase64: String
)

@Serializable
data class QiYiBackupEnvelope(
    val format: String = BackupCodec.FORMAT_NAME,
    val version: Int = BackupCodec.FORMAT_VERSION,
    val exportedAt: String = "",
    val personas: List<BackupPersona> = emptyList(),
    val conversations: List<BackupConversation> = emptyList(),
    val messages: List<BackupMessage> = emptyList(),
    val knowledgeDocuments: List<BackupKnowledgeDocument> = emptyList(),
    val knowledgeChunks: List<BackupKnowledgeChunk> = emptyList(),
    val memories: List<BackupMemory> = emptyList(),
    val memoryTriples: List<BackupMemoryTriple> = emptyList(),
    val scheduledTasks: List<BackupScheduledTask> = emptyList(),
    val mailDrafts: List<BackupMailDraft> = emptyList(),
    val musicTracks: List<BackupMusicTrack> = emptyList(),
    val agentSkills: List<BackupSkill> = emptyList(),
    val mcpServers: List<BackupMcpServer> = emptyList(),
    val mcpCachedTools: List<BackupMcpTool> = emptyList(),
    val secretMetadata: List<BackupSecretMeta> = emptyList(),
    val customHttpTools: List<BackupCustomHttpTool> = emptyList(),
    val miniApps: List<BackupMiniApp> = emptyList(),
    val miniAppKv: List<BackupMiniAppKv> = emptyList(),
    val customThemes: List<BackupCustomTheme> = emptyList(),
    val extensionRevisions: List<BackupExtensionRevision> = emptyList(),
    val diaries: List<DiaryEntry> = emptyList(),
    val knowledgeDocTags: Map<String, List<String>> = emptyMap(),
    val conversationScopeTags: Map<String, List<String>> = emptyMap(),
    val userAvatar: String = "",
    val messageVersions: List<BackupMessageVersion> = emptyList()
)

@Serializable
data class BackupPersona(
    val id: String,
    val name: String,
    val description: String = "",
    val systemPrompt: String,
    val tone: String = "",
    val greeting: String = "",
    val avatar: String = "",
    val model: String = "",
    val createdAt: Long = 0L
)

@Serializable
data class BackupConversation(
    val id: String,
    val personaId: String,
    val title: String,
    val parentConversationId: String? = null,
    val branchedFromMessageId: Long? = null,
    val isGroup: Boolean = false,
    val participantIds: String = "",
    val userMood: String = "",
    val assistantStyle: String = "",
    val relationshipStage: String = "初识",
    val contextSummary: String = "",
    val compactedUpToMessageId: Long = 0L,
    val compactedAt: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val mode: String = "agent"
)

@Serializable
data class BackupMessage(
    val id: Long = 0L,
    val conversationId: String,
    val role: String,
    val content: String,
    val reasoning: String = "",
    val senderPersonaId: String? = null,
    val senderName: String? = null,
    val stickerId: String = "",
    val citationsJson: String = "",
    val toolTrace: String = "",
    val imagePathsJson: String = "",
    val createdAt: Long = 0L
)

@Serializable
data class BackupKnowledgeDocument(
    val id: String,
    val title: String,
    val sourceName: String = "",
    val chunkCount: Int = 0,
    val charCount: Int = 0,
    val createdAt: Long = 0L
)

@Serializable
data class BackupKnowledgeChunk(
    val documentId: String,
    val documentTitle: String,
    val chunkIndex: Int,
    val content: String,
    val embeddingJson: String = ""
)

@Serializable
data class BackupMemory(
    val id: String,
    val personaId: String? = null,
    val category: String = "fact",
    val content: String,
    val importance: Int = 3,
    val isPinned: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupMemoryTriple(
    val id: String,
    val subject: String,
    val predicate: String,
    val objectValue: String,
    val createdAt: Long = 0L
)

@Serializable
data class BackupScheduledTask(
    val id: String,
    val personaId: String,
    val title: String,
    val prompt: String,
    val intervalMinutes: Int = 60,
    val enabled: Boolean = true,
    val lastRunAt: Long = 0L,
    val lastResult: String = "",
    val createdAt: Long = 0L
)

@Serializable
data class BackupMailDraft(
    val id: String,
    val recipient: String = "",
    val subject: String = "",
    val body: String = "",
    val status: String = "draft",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupMusicTrack(
    val id: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val source: String = "local",
    val localPath: String = "",
    val remoteUrl: String = "",
    val coverUrl: String = "",
    val durationMs: Long = 0L,
    val isFavorite: Boolean = false,
    val lastPlayedAt: Long = 0L,
    val createdAt: Long = 0L
)

@Serializable
data class BackupSkill(
    val id: String,
    val slug: String,
    val name: String,
    val description: String = "",
    val instructions: String,
    val tagsJson: String = "[]",
    val allowedToolsJson: String = "[]",
    val source: String = "custom",
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupMcpServer(
    val id: String,
    val slug: String,
    val name: String,
    val endpointUrl: String,
    val transportType: String = "auto",
    val authHeaderName: String = "Authorization",
    val authSchemePrefix: String = "Bearer ",
    val trustPolicy: String = "auto_readonly",
    val enabled: Boolean = true,
    val lastSyncStatus: String = "idle",
    val lastSyncMessage: String = "",
    val lastSyncedAt: Long = 0L,
    val createdAt: Long = 0L
)

@Serializable
data class BackupMcpTool(
    val id: String,
    val serverId: String,
    val remoteName: String,
    val exposedName: String,
    val description: String = "",
    val inputSchemaJson: String = "{}",
    val readOnlyHint: Boolean = false,
    val destructiveHint: Boolean = false,
    val enabled: Boolean = true
)

@Serializable
data class BackupSecretMeta(
    val name: String,
    val description: String = "",
    val allowedHostsJson: String = "[]",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupCustomHttpTool(
    val id: String,
    val slug: String,
    val name: String,
    val description: String = "",
    val method: String = "GET",
    val urlTemplate: String,
    val headersJson: String = "{}",
    val bodyTemplate: String = "",
    val parametersSchemaJson: String = """{"type":"object","properties":{}}""",
    val responseExtractMode: String = "raw",
    val responseExtractExpr: String = "",
    val riskMode: String = "auto",
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupMiniApp(
    val id: String,
    val slug: String,
    val name: String,
    val description: String = "",
    val icon: String = "🪴",
    val htmlContent: String,
    val permissionsJson: String = "[]",
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupMiniAppKv(
    val id: String,
    val appSlug: String,
    val entryKey: String,
    val entryValue: String,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupCustomTheme(
    val id: String,
    val slug: String,
    val name: String,
    val isDark: Boolean = false,
    val tokensJson: String = "{}",
    val bubbleCornerDp: Int = 18,
    val fontStyle: String = "serif",
    val chatBackgroundPath: String = "",
    val chatBackgroundAlpha: Float = 0.16f,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupMessageVersion(
    val messageId: Long,
    val conversationId: String,
    val versionIndex: Int,
    val content: String,
    val reasoning: String = "",
    val stickerId: String = "",
    val citationsJson: String = "",
    val toolTrace: String = "",
    val isActive: Boolean = false,
    val createdAt: Long = 0L
)

@Serializable
data class BackupExtensionRevision(
    val id: String,
    val assetKey: String,
    val assetType: String,
    val assetId: String,
    val assetSlug: String = "",
    val summary: String = "",
    val snapshotJson: String,
    val createdAt: Long = 0L
)

data class BackupPayload(
    val personas: List<PersonaEntity>,
    val conversations: List<ConversationEntity>,
    val messages: List<MessageEntity>,
    val knowledgeDocuments: List<KnowledgeDocumentEntity>,
    val knowledgeChunks: List<KnowledgeChunkEntity>,
    val memories: List<MemoryEntity>,
    val memoryTriples: List<MemoryTripleEntity> = emptyList(),
    val scheduledTasks: List<ScheduledTaskEntity> = emptyList(),
    val mailDrafts: List<MailDraftEntity> = emptyList(),
    val musicTracks: List<MusicTrackEntity> = emptyList(),
    val agentSkills: List<AgentSkillEntity> = emptyList(),
    val mcpServers: List<McpServerEntity> = emptyList(),
    val mcpCachedTools: List<McpCachedToolEntity> = emptyList(),
    val secretMetadata: List<SecretMetadataEntity> = emptyList(),
    val customHttpTools: List<CustomHttpToolEntity> = emptyList(),
    val miniApps: List<MiniAppEntity> = emptyList(),
    val miniAppKv: List<MiniAppKvEntity> = emptyList(),
    val customThemes: List<CustomThemeEntity> = emptyList(),
    val extensionRevisions: List<ExtensionRevisionEntity> = emptyList(),
    val diaries: List<DiaryEntry> = emptyList(),
    val knowledgeDocTags: Map<String, List<String>> = emptyMap(),
    val conversationScopeTags: Map<String, List<String>> = emptyMap(),
    val userAvatar: String = "",
    val messageVersions: List<MessageVersionEntity> = emptyList()
)

/**
 * Encodes/decodes full local offline backups (STRICTLY excluding API keys & credentials)
 * and formats conversations into clean Markdown files.
 */
object BackupCodec {
    const val FORMAT_NAME = "qiyi-android-backup"
    const val FORMAT_VERSION = 4

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    internal fun isPortableArchivePath(path: String): Boolean {
        val clean = path.trim()
        return clean.startsWith("media/") && !clean.contains("..") && !clean.contains('\\')
    }

    internal fun isDeviceFilePath(value: String): Boolean {
        val v = value.trim()
        return v.startsWith("/") || v.startsWith("file://") ||
            (v.length >= 3 && v[1] == ':' && (v[2] == '\\' || v[2] == '/'))
    }

    private fun sanitizeAvatarForExport(raw: String): String {
        val clean = raw.trim()
        if (clean.isEmpty()) return ""
        if (isPortableArchivePath(clean)) return clean
        if (isDeviceFilePath(clean)) return ""
        return clean
    }

    private fun sanitizeImagePathsJsonForExport(raw: String): String {
        if (raw.isBlank()) return ""
        val paths = runCatching {
            json.decodeFromString(ListSerializer(String.serializer()), raw)
        }.getOrDefault(emptyList())
        val portable = paths.map { it.trim() }.filter { isPortableArchivePath(it) }
        return if (portable.isEmpty()) "" else json.encodeToString(ListSerializer(String.serializer()), portable)
    }

    private fun sanitizeThemeBgForExport(raw: String): String {
        val clean = raw.trim()
        return if (isPortableArchivePath(clean)) clean else ""
    }

    fun encodeBackup(payload: BackupPayload): String {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())

        val envelope = QiYiBackupEnvelope(
            format = FORMAT_NAME,
            version = FORMAT_VERSION,
            exportedAt = iso,
            personas = payload.personas.map {
                BackupPersona(it.id, it.name, it.description, it.systemPrompt, it.tone, it.greeting, sanitizeAvatarForExport(it.avatar), it.model, it.createdAt)
            },
            conversations = payload.conversations.map {
                BackupConversation(
                    it.id,
                    it.personaId,
                    it.title,
                    it.parentConversationId,
                    it.branchedFromMessageId,
                    it.isGroup,
                    it.participantIds,
                    it.userMood,
                    it.assistantStyle,
                    it.relationshipStage,
                    it.contextSummary,
                    it.compactedUpToMessageId,
                    it.compactedAt,
                    it.createdAt,
                    it.updatedAt,
                    it.mode
                )
            },
            messages = payload.messages.map {
                BackupMessage(
                    id = it.id,
                    conversationId = it.conversationId,
                    role = it.role,
                    content = it.content,
                    reasoning = it.reasoning,
                    senderPersonaId = it.senderPersonaId,
                    senderName = it.senderName,
                    stickerId = it.stickerId,
                    citationsJson = it.citationsJson,
                    toolTrace = it.toolTrace,
                    imagePathsJson = sanitizeImagePathsJsonForExport(it.imagePathsJson),
                    createdAt = it.createdAt
                )
            },
            knowledgeDocuments = payload.knowledgeDocuments.map {
                BackupKnowledgeDocument(it.id, it.title, it.sourceName, it.chunkCount, it.charCount, it.createdAt)
            },
            knowledgeChunks = payload.knowledgeChunks.map {
                BackupKnowledgeChunk(it.documentId, it.documentTitle, it.chunkIndex, it.content, it.embeddingJson)
            },
            memories = payload.memories.map {
                BackupMemory(it.id, it.personaId, it.category, it.content, it.importance, it.isPinned, it.createdAt, it.updatedAt)
            },
            memoryTriples = payload.memoryTriples.map {
                BackupMemoryTriple(it.id, it.subject, it.predicate, it.objectValue, it.createdAt)
            },
            scheduledTasks = payload.scheduledTasks.map {
                BackupScheduledTask(it.id, it.personaId, it.title, it.prompt, it.intervalMinutes, it.enabled, it.lastRunAt, it.lastResult, it.createdAt)
            },
            mailDrafts = payload.mailDrafts.map {
                BackupMailDraft(it.id, it.recipient, it.subject, it.body, it.status, it.createdAt, it.updatedAt)
            },
            musicTracks = payload.musicTracks.map {
                BackupMusicTrack(
                    id = it.id,
                    title = it.title,
                    artist = it.artist,
                    album = it.album,
                    source = it.source,
                    localPath = "",
                    remoteUrl = it.remoteUrl,
                    coverUrl = it.coverUrl,
                    durationMs = it.durationMs,
                    isFavorite = it.isFavorite,
                    lastPlayedAt = it.lastPlayedAt,
                    createdAt = it.createdAt
                )
            },
            agentSkills = payload.agentSkills.map {
                BackupSkill(
                    id = it.id,
                    slug = it.slug,
                    name = it.name,
                    description = it.description,
                    instructions = it.instructions,
                    tagsJson = it.tagsJson,
                    allowedToolsJson = it.allowedToolsJson,
                    source = it.source,
                    enabled = it.enabled,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt
                )
            },
            mcpServers = payload.mcpServers.map {
                BackupMcpServer(
                    id = it.id,
                    slug = it.slug,
                    name = it.name,
                    endpointUrl = it.endpointUrl,
                    transportType = it.transportType,
                    authHeaderName = it.authHeaderName,
                    authSchemePrefix = it.authSchemePrefix,
                    trustPolicy = it.trustPolicy,
                    enabled = it.enabled,
                    lastSyncStatus = it.lastSyncStatus,
                    lastSyncMessage = it.lastSyncMessage,
                    lastSyncedAt = it.lastSyncedAt,
                    createdAt = it.createdAt
                )
            },
            mcpCachedTools = payload.mcpCachedTools.map {
                BackupMcpTool(
                    id = it.id,
                    serverId = it.serverId,
                    remoteName = it.remoteName,
                    exposedName = it.exposedName,
                    description = it.description,
                    inputSchemaJson = it.inputSchemaJson,
                    readOnlyHint = it.readOnlyHint,
                    destructiveHint = it.destructiveHint,
                    enabled = it.enabled
                )
            },
            secretMetadata = payload.secretMetadata.map {
                BackupSecretMeta(it.name, it.description, it.allowedHostsJson, it.createdAt, it.updatedAt)
            },
            customHttpTools = payload.customHttpTools.map {
                BackupCustomHttpTool(
                    it.id, it.slug, it.name, it.description, it.method, it.urlTemplate,
                    it.headersJson, it.bodyTemplate, it.parametersSchemaJson,
                    it.responseExtractMode, it.responseExtractExpr, it.riskMode,
                    it.enabled, it.createdAt, it.updatedAt
                )
            },
            miniApps = payload.miniApps.map {
                BackupMiniApp(it.id, it.slug, it.name, it.description, it.icon, it.htmlContent, it.permissionsJson, it.enabled, it.createdAt, it.updatedAt)
            },
            miniAppKv = payload.miniAppKv.map {
                BackupMiniAppKv(it.id, it.appSlug, it.entryKey, it.entryValue, it.updatedAt)
            },
            customThemes = payload.customThemes.map {
                BackupCustomTheme(it.id, it.slug, it.name, it.isDark, it.tokensJson, it.bubbleCornerDp, it.fontStyle, sanitizeThemeBgForExport(it.chatBackgroundPath), it.chatBackgroundAlpha, it.createdAt, it.updatedAt)
            },
            extensionRevisions = payload.extensionRevisions.map {
                BackupExtensionRevision(it.id, it.assetKey, it.assetType, it.assetId, it.assetSlug, it.summary, it.snapshotJson, it.createdAt)
            },
            diaries = payload.diaries,
            knowledgeDocTags = payload.knowledgeDocTags,
            conversationScopeTags = payload.conversationScopeTags,
            userAvatar = sanitizeAvatarForExport(payload.userAvatar),
            messageVersions = payload.messageVersions.map {
                BackupMessageVersion(
                    messageId = it.messageId,
                    conversationId = it.conversationId,
                    versionIndex = it.versionIndex,
                    content = it.content,
                    reasoning = it.reasoning,
                    stickerId = it.stickerId,
                    citationsJson = it.citationsJson,
                    toolTrace = it.toolTrace,
                    isActive = it.isActive,
                    createdAt = it.createdAt
                )
            }
        )
        return json.encodeToString(QiYiBackupEnvelope.serializer(), envelope)
    }

    fun decodeBackup(rawJson: String): BackupPayload {
        val envelope = runCatching {
            json.decodeFromString(QiYiBackupEnvelope.serializer(), rawJson)
        }.getOrElse {
            throw IllegalArgumentException("备份文件 JSON 格式无效，无法解析。")
        }
        require(envelope.format == FORMAT_NAME) { "不是有效的栖忆备份文件（format=${envelope.format}）。" }
        require(envelope.version in 1..FORMAT_VERSION) { "不支持的备份文件版本（version=${envelope.version}）。" }

        return BackupPayload(
            personas = envelope.personas.map {
                PersonaEntity(it.id, it.name, it.description, it.systemPrompt, it.tone, it.greeting, it.avatar, it.model, it.createdAt)
            },
            conversations = envelope.conversations.map {
                ConversationEntity(
                    it.id,
                    it.personaId,
                    it.title,
                    it.parentConversationId,
                    it.branchedFromMessageId,
                    it.isGroup,
                    it.participantIds,
                    it.userMood,
                    it.assistantStyle,
                    it.relationshipStage,
                    it.contextSummary,
                    it.compactedUpToMessageId,
                    it.compactedAt,
                    it.createdAt,
                    it.updatedAt,
                    it.mode
                )
            },
            messages = envelope.messages.map {
                MessageEntity(
                    id = it.id,
                    conversationId = it.conversationId,
                    role = it.role,
                    content = it.content,
                    reasoning = it.reasoning,
                    senderPersonaId = it.senderPersonaId,
                    senderName = it.senderName,
                    stickerId = it.stickerId,
                    citationsJson = it.citationsJson,
                    toolTrace = it.toolTrace,
                    imagePathsJson = it.imagePathsJson,
                    createdAt = it.createdAt
                )
            },
            knowledgeDocuments = envelope.knowledgeDocuments.map {
                KnowledgeDocumentEntity(it.id, it.title, it.sourceName, it.chunkCount, it.charCount, it.createdAt)
            },
            knowledgeChunks = envelope.knowledgeChunks.map {
                KnowledgeChunkEntity(
                    id = 0L,
                    documentId = it.documentId,
                    documentTitle = it.documentTitle,
                    chunkIndex = it.chunkIndex,
                    content = it.content,
                    embeddingJson = it.embeddingJson
                )
            },
            memories = envelope.memories.map {
                MemoryEntity(
                    id = it.id,
                    personaId = it.personaId,
                    category = it.category,
                    content = it.content,
                    importance = it.importance,
                    isPinned = it.isPinned,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt
                )
            },
            memoryTriples = envelope.memoryTriples.map {
                MemoryTripleEntity(it.id, it.subject, it.predicate, it.objectValue, it.createdAt)
            },
            scheduledTasks = envelope.scheduledTasks.map {
                ScheduledTaskEntity(it.id, it.personaId, it.title, it.prompt, it.intervalMinutes, it.enabled, it.lastRunAt, it.lastResult, it.createdAt)
            },
            mailDrafts = envelope.mailDrafts.map {
                MailDraftEntity(it.id, it.recipient, it.subject, it.body, it.status, it.createdAt, it.updatedAt)
            },
            musicTracks = envelope.musicTracks.map {
                val validLocalPath = if (it.localPath.isNotBlank() && File(it.localPath).exists()) it.localPath else ""
                MusicTrackEntity(
                    id = it.id,
                    title = it.title,
                    artist = it.artist,
                    album = it.album,
                    source = it.source,
                    localPath = validLocalPath,
                    remoteUrl = it.remoteUrl,
                    coverUrl = it.coverUrl,
                    durationMs = it.durationMs,
                    isFavorite = it.isFavorite,
                    lastPlayedAt = it.lastPlayedAt,
                    createdAt = it.createdAt
                )
            },
            agentSkills = envelope.agentSkills.map {
                AgentSkillEntity(
                    id = it.id,
                    slug = it.slug,
                    name = it.name,
                    description = it.description,
                    instructions = it.instructions,
                    tagsJson = it.tagsJson,
                    allowedToolsJson = it.allowedToolsJson,
                    source = it.source,
                    enabled = it.enabled,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt
                )
            },
            mcpServers = envelope.mcpServers.map {
                McpServerEntity(
                    id = it.id,
                    slug = it.slug,
                    name = it.name,
                    endpointUrl = it.endpointUrl,
                    transportType = it.transportType,
                    authHeaderName = it.authHeaderName,
                    authSchemePrefix = it.authSchemePrefix,
                    trustPolicy = it.trustPolicy,
                    enabled = it.enabled,
                    lastSyncStatus = it.lastSyncStatus,
                    lastSyncMessage = it.lastSyncMessage,
                    lastSyncedAt = it.lastSyncedAt,
                    createdAt = it.createdAt
                )
            },
            mcpCachedTools = envelope.mcpCachedTools.map {
                McpCachedToolEntity(
                    id = it.id,
                    serverId = it.serverId,
                    remoteName = it.remoteName,
                    exposedName = it.exposedName,
                    description = it.description,
                    inputSchemaJson = it.inputSchemaJson,
                    readOnlyHint = it.readOnlyHint,
                    destructiveHint = it.destructiveHint,
                    enabled = it.enabled
                )
            },
            secretMetadata = envelope.secretMetadata.map {
                SecretMetadataEntity(it.name, it.description, it.allowedHostsJson, it.createdAt, it.updatedAt)
            },
            customHttpTools = envelope.customHttpTools.map {
                CustomHttpToolEntity(
                    it.id, it.slug, it.name, it.description, it.method, it.urlTemplate,
                    it.headersJson, it.bodyTemplate, it.parametersSchemaJson,
                    it.responseExtractMode, it.responseExtractExpr, it.riskMode,
                    it.enabled, it.createdAt, it.updatedAt
                )
            },
            miniApps = envelope.miniApps.map {
                MiniAppEntity(it.id, it.slug, it.name, it.description, it.icon, it.htmlContent, it.permissionsJson, it.enabled, it.createdAt, it.updatedAt)
            },
            miniAppKv = envelope.miniAppKv.map {
                MiniAppKvEntity(it.id, it.appSlug, it.entryKey, it.entryValue, it.updatedAt)
            },
            customThemes = envelope.customThemes.map {
                val validBg = when {
                    isPortableArchivePath(it.chatBackgroundPath) -> it.chatBackgroundPath.trim()
                    it.chatBackgroundPath.isNotBlank() && File(it.chatBackgroundPath).exists() -> it.chatBackgroundPath
                    else -> ""
                }
                CustomThemeEntity(it.id, it.slug, it.name, it.isDark, it.tokensJson, it.bubbleCornerDp, it.fontStyle, validBg, it.chatBackgroundAlpha, it.createdAt, it.updatedAt)
            },
            extensionRevisions = envelope.extensionRevisions.map {
                ExtensionRevisionEntity(it.id, it.assetKey, it.assetType, it.assetId, it.assetSlug, it.summary, it.snapshotJson, it.createdAt)
            },
            diaries = envelope.diaries,
            knowledgeDocTags = envelope.knowledgeDocTags,
            conversationScopeTags = envelope.conversationScopeTags,
            userAvatar = envelope.userAvatar,
            messageVersions = envelope.messageVersions.map {
                MessageVersionEntity(
                    id = 0L,
                    messageId = it.messageId,
                    conversationId = it.conversationId,
                    versionIndex = it.versionIndex,
                    content = it.content,
                    reasoning = it.reasoning,
                    stickerId = it.stickerId,
                    citationsJson = it.citationsJson,
                    toolTrace = it.toolTrace,
                    isActive = it.isActive,
                    createdAt = it.createdAt
                )
            }
        )
    }

    private fun findNearestFloorValue(map: Map<Long, Long>, boundary: Long): Long? {
        if (map.isEmpty()) return null
        if (map is NavigableMap<Long, Long>) {
            return map.floorEntry(boundary)?.value
        }
        var found = false
        var bestKey = Long.MIN_VALUE
        var bestVal = 0L
        for ((k, v) in map) {
            if (k <= boundary && (!found || k > bestKey)) {
                found = true
                bestKey = k
                bestVal = v
            }
        }
        return if (found) bestVal else null
    }

    /**
     * Remaps [ConversationEntity.compactedUpToMessageId] and [ConversationEntity.branchedFromMessageId]
     * from old exported message IDs to newly auto-generated SQLite IDs after backup import.
     */
    fun remapConversationMessageReferences(
        conversation: ConversationEntity,
        oldToNewMessageIds: Map<Long, Long>,
        parentOldToNewMessageIds: Map<Long, Long> = oldToNewMessageIds
    ): ConversationEntity {
        val remappedCompactedId = if (conversation.compactedUpToMessageId > 0L) {
            oldToNewMessageIds[conversation.compactedUpToMessageId]
                ?: findNearestFloorValue(oldToNewMessageIds, conversation.compactedUpToMessageId)
                ?: 0L
        } else {
            0L
        }
        val remappedSummary = if (remappedCompactedId > 0L) conversation.contextSummary else ""
        val remappedCompactedAt = if (remappedCompactedId > 0L) conversation.compactedAt else 0L

        val oldBranchId = conversation.branchedFromMessageId
        val remappedBranchId = if (oldBranchId != null && oldBranchId > 0L) {
            parentOldToNewMessageIds[oldBranchId]
                ?: findNearestFloorValue(parentOldToNewMessageIds, oldBranchId)
        } else {
            oldBranchId
        }

        return conversation.copy(
            compactedUpToMessageId = remappedCompactedId,
            contextSummary = remappedSummary,
            compactedAt = remappedCompactedAt,
            branchedFromMessageId = remappedBranchId
        )
    }

    fun formatConversationMarkdown(
        conversation: ConversationEntity,
        messages: List<MessageEntity>,
        defaultSpeakerName: String
    ): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        return buildString {
            append("# ").append(conversation.title).append("\n\n")
            append("- 类型：").append(if (conversation.isGroup) "多角色群聊" else "单聊").append('\n')
            append("- 导出时间：").append(formatter.format(Date())).append("\n\n")
            append("---\n\n")
            for (msg in messages) {
                val speaker = if (msg.role == "user") {
                    "我"
                } else {
                    msg.senderName?.ifBlank { null } ?: defaultSpeakerName
                }
                append("### ").append(speaker).append("（").append(formatter.format(Date(msg.createdAt))).append("）\n\n")
                if (msg.reasoning.isNotBlank()) {
                    append("<details>\n<summary>思考过程</summary>\n\n")
                    append(msg.reasoning.trim()).append("\n\n</details>\n\n")
                }
                append(msg.content.trim()).append("\n\n")
            }
        }
    }

    const val ENCRYPTED_FORMAT_NAME = "qiyi-companion-encrypted-backup"

    fun isEncryptedBackup(raw: String): Boolean {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{")) return false
        val root = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull() ?: return false
        return root["format"]?.jsonPrimitive?.contentOrNull == ENCRYPTED_FORMAT_NAME
    }

    fun encryptBackupJson(plainJson: String, passphrase: String): String {
        val cleanPass = passphrase.trim()
        require(cleanPass.length >= 4) { "加密口令至少需要 4 位字符。" }
        val rng = SecureRandom()
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val iterations = 120_000
        val keySpec = PBEKeySpec(cleanPass.toCharArray(), salt, iterations, 256)
        val keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(keySpec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val cipherBytes = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val b64 = Base64.getEncoder()
        val envelope = QiYiEncryptedBackupEnvelope(
            format = ENCRYPTED_FORMAT_NAME,
            version = 1,
            kdf = "PBKDF2WithHmacSHA256",
            iterations = iterations,
            saltBase64 = b64.encodeToString(salt),
            ivBase64 = b64.encodeToString(iv),
            cipherTextBase64 = b64.encodeToString(cipherBytes)
        )
        return json.encodeToString(QiYiEncryptedBackupEnvelope.serializer(), envelope)
    }

    fun decryptBackupJson(rawEncrypted: String, passphrase: String): String {
        val cleanPass = passphrase.trim()
        require(cleanPass.isNotEmpty()) { "请输入备份解密口令。" }
        val envelope = runCatching {
            json.decodeFromString(QiYiEncryptedBackupEnvelope.serializer(), rawEncrypted.trim())
        }.getOrElse { throw IllegalArgumentException("无法解析加密备份文件格式。") }
        require(envelope.format == ENCRYPTED_FORMAT_NAME) { "不支持的加密备份格式。" }
        return try {
            val b64 = Base64.getDecoder()
            val salt = b64.decode(envelope.saltBase64)
            val iv = b64.decode(envelope.ivBase64)
            val cipherBytes = b64.decode(envelope.cipherTextBase64)
            require(salt.isNotEmpty() && iv.size in 12..16 && cipherBytes.size >= 16)
            val keySpec = PBEKeySpec(cleanPass.toCharArray(), salt, envelope.iterations.coerceIn(10_000, 500_000), 256)
            val keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(keySpec).encoded
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (_: Exception) {
            throw IllegalArgumentException("解密失败：口令错误或备份文件已损坏。")
        }
    }
}
