package com.qiyi.companion.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "personas")
data class PersonaEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String = "",
    val systemPrompt: String,
    val tone: String = "",
    val greeting: String = "",
    val avatar: String = "",
    val model: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val voiceId: String = ""
)

@Entity(
    tableName = "conversations",
    foreignKeys = [
        ForeignKey(
            entity = PersonaEntity::class,
            parentColumns = ["id"],
            childColumns = ["personaId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("personaId"), Index("updatedAt")]
)
data class ConversationEntity(
    @PrimaryKey val id: String,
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
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val mode: String = "agent" // "chat" | "agent"
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId")]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String,
    val role: String, // "user" | "assistant"
    val content: String,
    val reasoning: String = "",
    val senderPersonaId: String? = null,
    val senderName: String? = null,
    val stickerId: String = "",
    val citationsJson: String = "",
    val toolTrace: String = "",
    val imagePathsJson: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "chat_drafts")
data class ChatDraftEntity(
    @PrimaryKey val scope: String,
    val body: String
)

@Fts4
@Entity(tableName = "messages_fts")
data class MessageFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val messageId: Long,
    val tokens: String
)

@Entity(
    tableName = "message_versions",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("messageId"), Index("conversationId")]
)
data class MessageVersionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val messageId: Long,
    val conversationId: String,
    val versionIndex: Int,
    val content: String,
    val reasoning: String = "",
    val stickerId: String = "",
    val citationsJson: String = "",
    val toolTrace: String = "",
    val isActive: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "knowledge_documents")
data class KnowledgeDocumentEntity(
    @PrimaryKey val id: String,
    val title: String,
    val sourceName: String = "",
    val chunkCount: Int = 0,
    val charCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "knowledge_chunks",
    foreignKeys = [
        ForeignKey(
            entity = KnowledgeDocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("documentId")]
)
data class KnowledgeChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: String,
    val documentTitle: String,
    val chunkIndex: Int,
    val content: String,
    val embeddingJson: String = ""
)

@Entity(
    tableName = "memories",
    indices = [Index("personaId"), Index("updatedAt")]
)
data class MemoryEntity(
    @PrimaryKey val id: String,
    val personaId: String? = null, // null = global user memory
    val category: String = "fact", // "fact" | "preference" | "event" | "relationship"
    val content: String,
    val importance: Int = 3, // 1..5
    val isPinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val scope: String = "persona", // "shared" | "persona" | "agent"
    val supersededBy: String? = null,
    val validFrom: Long? = null,
    val validUntil: Long? = null
)

@Entity(tableName = "music_tracks")
data class MusicTrackEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val source: String = "local", // "local" | "server" | "qq" | "netease"
    val localPath: String = "",
    val remoteUrl: String = "",
    val coverUrl: String = "",
    val durationMs: Long = 0L,
    val isFavorite: Boolean = false,
    val lastPlayedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "usage_records",
    indices = [Index("createdAt"), Index("model")]
)
data class UsageRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String,
    val personaId: String,
    val model: String,
    val promptTokens: Int = 0,
    val cachedPromptTokens: Int = 0,
    val completionTokens: Int = 0,
    val reasoningTokens: Int = 0,
    val totalTokens: Int = 0,
    val durationMs: Long = 0L,
    val source: String = "estimated", // "provider" | "estimated"
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "memory_triples")
data class MemoryTripleEntity(
    @PrimaryKey val id: String,
    val subject: String,
    val predicate: String,
    val objectValue: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "scheduled_tasks")
data class ScheduledTaskEntity(
    @PrimaryKey val id: String,
    val personaId: String,
    val title: String,
    val prompt: String,
    val intervalMinutes: Int = 60,
    val enabled: Boolean = true,
    val lastRunAt: Long = 0L,
    val lastResult: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "mail_drafts")
data class MailDraftEntity(
    @PrimaryKey val id: String,
    val recipient: String = "",
    val subject: String = "",
    val body: String = "",
    val status: String = "draft", // "draft" | "sent"
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "resumable_runs")
data class ResumableRunEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val pendingPersonaIds: String,
    val latestQuery: String,
    val isGroupChat: Boolean = false,
    val resumeAtEpochMs: Long,
    val reason: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "authorized_directories",
    indices = [Index("alias", unique = true)]
)
data class AuthorizedDirectoryEntity(
    @PrimaryKey val id: String,
    val alias: String,
    val treeUri: String,
    val displayName: String,
    val readOnly: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "file_snapshots",
    indices = [Index("createdAt"), Index("auditLogId")]
)
data class FileSnapshotEntity(
    @PrimaryKey val id: String,
    val auditLogId: String = "",
    val directoryId: String,
    val relativePath: String,
    val documentUri: String = "",
    val operation: String, // "create" | "modify" | "delete"
    val backupFilePath: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val restoredAt: Long = 0L
)

@Entity(
    tableName = "agent_audit_logs",
    indices = [Index("createdAt"), Index("conversationId")]
)
data class AgentAuditLogEntity(
    @PrimaryKey val id: String,
    val conversationId: String = "",
    val toolName: String,
    val riskLevel: String, // "SAFE" | "SENSITIVE" | "FORBIDDEN"
    val argsSummary: String = "",
    val decision: String, // "auto" | "approved" | "rejected" | "timeout" | "blocked"
    val resultSummary: String = "",
    val snapshotId: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "agent_skills",
    indices = [Index("slug", unique = true)]
)
data class AgentSkillEntity(
    @PrimaryKey val id: String,
    val slug: String,
    val name: String,
    val description: String,
    val instructions: String,
    val tagsJson: String = "[]",
    val allowedToolsJson: String = "[]",
    val source: String = "custom", // "builtin" | "imported" | "saf" | "custom"
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "mcp_servers",
    indices = [Index("slug", unique = true)]
)
data class McpServerEntity(
    @PrimaryKey val id: String,
    val slug: String,
    val name: String,
    val endpointUrl: String,
    val transportType: String = "auto", // "auto" | "streamable_http" | "sse"
    val authHeaderName: String = "Authorization",
    val authSchemePrefix: String = "Bearer ",
    val trustPolicy: String = "auto_readonly", // "confirm_all" | "auto_readonly" | "trust_all"
    val enabled: Boolean = true,
    val lastSyncStatus: String = "idle", // "idle" | "ok" | "error"
    val lastSyncMessage: String = "",
    val lastSyncedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "mcp_cached_tools",
    foreignKeys = [
        ForeignKey(
            entity = McpServerEntity::class,
            parentColumns = ["id"],
            childColumns = ["serverId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("serverId")]
)
data class McpCachedToolEntity(
    @PrimaryKey val id: String,
    val serverId: String,
    val remoteName: String,
    val exposedName: String,
    val description: String = "",
    val inputSchemaJson: String = "{}",
    val readOnlyHint: Boolean = false,
    val destructiveHint: Boolean = false,
    val enabled: Boolean = true
)

@Entity(tableName = "secret_metadata")
data class SecretMetadataEntity(
    @PrimaryKey val name: String,
    val description: String = "",
    val allowedHostsJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "custom_http_tools",
    indices = [Index("slug", unique = true)]
)
data class CustomHttpToolEntity(
    @PrimaryKey val id: String,
    val slug: String,
    val name: String,
    val description: String = "",
    val method: String = "GET",
    val urlTemplate: String,
    val headersJson: String = "{}",
    val bodyTemplate: String = "",
    val parametersSchemaJson: String = """{"type":"object","properties":{}}""",
    val responseExtractMode: String = "raw", // "raw" | "json_path" | "regex"
    val responseExtractExpr: String = "",
    val riskMode: String = "auto", // "auto" | "confirm"
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "mini_apps",
    indices = [Index("slug", unique = true)]
)
data class MiniAppEntity(
    @PrimaryKey val id: String,
    val slug: String,
    val name: String,
    val description: String = "",
    val icon: String = "🪴",
    val htmlContent: String,
    val permissionsJson: String = "[]",
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "mini_app_kv",
    indices = [Index("appSlug")]
)
data class MiniAppKvEntity(
    @PrimaryKey val id: String, // "$appSlug:$entryKey"
    val appSlug: String,
    val entryKey: String,
    val entryValue: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "custom_themes",
    indices = [Index("slug", unique = true)]
)
data class CustomThemeEntity(
    @PrimaryKey val id: String,
    val slug: String,
    val name: String,
    val isDark: Boolean = false,
    val tokensJson: String = "{}",
    val bubbleCornerDp: Int = 18,
    val fontStyle: String = "serif", // "serif" | "sans" | "mono"
    val chatBackgroundPath: String = "",
    val chatBackgroundAlpha: Float = 0.16f,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "extension_revisions",
    indices = [Index("assetKey")]
)
data class ExtensionRevisionEntity(
    @PrimaryKey val id: String,
    val assetKey: String, // "$assetType:$assetId"
    val assetType: String, // "skill" | "theme" | "http_tool" | "mini_app" | "persona"
    val assetId: String,
    val assetSlug: String = "",
    val summary: String = "",
    val snapshotJson: String,
    val createdAt: Long = System.currentTimeMillis()
)
