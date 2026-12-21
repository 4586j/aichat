package com.qiyi.companion.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PersonaEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        MessageFtsEntity::class,
        MessageVersionEntity::class,
        ChatDraftEntity::class,
        KnowledgeDocumentEntity::class,
        KnowledgeChunkEntity::class,
        MemoryEntity::class,
        MusicTrackEntity::class,
        UsageRecordEntity::class,
        MemoryTripleEntity::class,
        ScheduledTaskEntity::class,
        MailDraftEntity::class,
        ResumableRunEntity::class,
        AuthorizedDirectoryEntity::class,
        FileSnapshotEntity::class,
        AgentAuditLogEntity::class,
        AgentSkillEntity::class,
        McpServerEntity::class,
        McpCachedToolEntity::class,
        SecretMetadataEntity::class,
        CustomHttpToolEntity::class,
        MiniAppEntity::class,
        MiniAppKvEntity::class,
        CustomThemeEntity::class,
        ExtensionRevisionEntity::class
    ],
    version = 18,
    exportSchema = true
)
abstract class QiYiDatabase : RoomDatabase() {
    abstract fun personaDao(): PersonaDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun messageFtsDao(): MessageFtsDao
    abstract fun messageVersionDao(): MessageVersionDao
    abstract fun chatDraftDao(): ChatDraftDao
    abstract fun knowledgeDao(): KnowledgeDao
    abstract fun memoryDao(): MemoryDao
    abstract fun musicTrackDao(): MusicTrackDao
    abstract fun usageDao(): UsageDao
    abstract fun memoryTripleDao(): MemoryTripleDao
    abstract fun scheduledTaskDao(): ScheduledTaskDao
    abstract fun mailDraftDao(): MailDraftDao
    abstract fun resumableRunDao(): ResumableRunDao
    abstract fun authorizedDirectoryDao(): AuthorizedDirectoryDao
    abstract fun fileSnapshotDao(): FileSnapshotDao
    abstract fun agentAuditLogDao(): AgentAuditLogDao
    abstract fun agentSkillDao(): AgentSkillDao
    abstract fun mcpServerDao(): McpServerDao
    abstract fun mcpCachedToolDao(): McpCachedToolDao
    abstract fun secretMetadataDao(): SecretMetadataDao
    abstract fun customHttpToolDao(): CustomHttpToolDao
    abstract fun miniAppDao(): MiniAppDao
    abstract fun miniAppKvDao(): MiniAppKvDao
    abstract fun customThemeDao(): CustomThemeDao
    abstract fun extensionRevisionDao(): ExtensionRevisionDao

    companion object {
        @Volatile
        private var instance: QiYiDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `knowledge_documents` (
                        `id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `sourceName` TEXT NOT NULL,
                        `chunkCount` INTEGER NOT NULL,
                        `charCount` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `knowledge_chunks` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `documentId` TEXT NOT NULL,
                        `documentTitle` TEXT NOT NULL,
                        `chunkIndex` INTEGER NOT NULL,
                        `content` TEXT NOT NULL,
                        FOREIGN KEY(`documentId`) REFERENCES `knowledge_documents`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_knowledge_chunks_documentId` ON `knowledge_chunks` (`documentId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `memories` (
                        `id` TEXT NOT NULL,
                        `personaId` TEXT,
                        `category` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `importance` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_personaId` ON `memories` (`personaId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_updatedAt` ON `memories` (`updatedAt`)")
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `isGroup` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `participantIds` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `senderPersonaId` TEXT")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `senderName` TEXT")
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `userMood` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `assistantStyle` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `relationshipStage` TEXT NOT NULL DEFAULT '初识'")
            }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `stickerId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `citationsJson` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `toolTrace` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `knowledge_chunks` ADD COLUMN `embeddingJson` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `memories` ADD COLUMN `isPinned` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `music_tracks` (
                        `id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `localPath` TEXT NOT NULL,
                        `remoteUrl` TEXT NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `usage_records` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `conversationId` TEXT NOT NULL,
                        `personaId` TEXT NOT NULL,
                        `model` TEXT NOT NULL,
                        `promptTokens` INTEGER NOT NULL,
                        `completionTokens` INTEGER NOT NULL,
                        `totalTokens` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_usage_records_createdAt` ON `usage_records` (`createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_usage_records_model` ON `usage_records` (`model`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `memory_triples` (
                        `id` TEXT NOT NULL,
                        `subject` TEXT NOT NULL,
                        `predicate` TEXT NOT NULL,
                        `objectValue` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `scheduled_tasks` (
                        `id` TEXT NOT NULL,
                        `personaId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `prompt` TEXT NOT NULL,
                        `intervalMinutes` INTEGER NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `lastRunAt` INTEGER NOT NULL,
                        `lastResult` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `mail_drafts` (
                        `id` TEXT NOT NULL,
                        `recipient` TEXT NOT NULL,
                        `subject` TEXT NOT NULL,
                        `body` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `resumable_runs` (
                        `id` TEXT NOT NULL,
                        `conversationId` TEXT NOT NULL,
                        `pendingPersonaIds` TEXT NOT NULL,
                        `latestQuery` TEXT NOT NULL,
                        `isGroupChat` INTEGER NOT NULL,
                        `resumeAtEpochMs` INTEGER NOT NULL,
                        `reason` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `usage_records` ADD COLUMN `cachedPromptTokens` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `usage_records` ADD COLUMN `reasoningTokens` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `usage_records` ADD COLUMN `durationMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `usage_records` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'estimated'")
            }
        }

        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `imagePathsJson` TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `contextSummary` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `compactedUpToMessageId` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `compactedAt` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `music_tracks` ADD COLUMN `album` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `music_tracks` ADD COLUMN `coverUrl` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `music_tracks` ADD COLUMN `isFavorite` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `music_tracks` ADD COLUMN `lastPlayedAt` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_9_10: Migration = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `authorized_directories` (
                        `id` TEXT NOT NULL,
                        `alias` TEXT NOT NULL,
                        `treeUri` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `readOnly` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_authorized_directories_alias` ON `authorized_directories` (`alias`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `file_snapshots` (
                        `id` TEXT NOT NULL,
                        `auditLogId` TEXT NOT NULL,
                        `directoryId` TEXT NOT NULL,
                        `relativePath` TEXT NOT NULL,
                        `documentUri` TEXT NOT NULL,
                        `operation` TEXT NOT NULL,
                        `backupFilePath` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `restoredAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_file_snapshots_createdAt` ON `file_snapshots` (`createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_file_snapshots_auditLogId` ON `file_snapshots` (`auditLogId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `agent_audit_logs` (
                        `id` TEXT NOT NULL,
                        `conversationId` TEXT NOT NULL,
                        `toolName` TEXT NOT NULL,
                        `riskLevel` TEXT NOT NULL,
                        `argsSummary` TEXT NOT NULL,
                        `decision` TEXT NOT NULL,
                        `resultSummary` TEXT NOT NULL,
                        `snapshotId` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_audit_logs_createdAt` ON `agent_audit_logs` (`createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_audit_logs_conversationId` ON `agent_audit_logs` (`conversationId`)")
            }
        }

        val MIGRATION_10_11: Migration = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `agent_skills` (
                        `id` TEXT NOT NULL,
                        `slug` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `instructions` TEXT NOT NULL,
                        `tagsJson` TEXT NOT NULL,
                        `allowedToolsJson` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_agent_skills_slug` ON `agent_skills` (`slug`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `mcp_servers` (
                        `id` TEXT NOT NULL,
                        `slug` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `endpointUrl` TEXT NOT NULL,
                        `transportType` TEXT NOT NULL,
                        `authHeaderName` TEXT NOT NULL,
                        `authSchemePrefix` TEXT NOT NULL,
                        `trustPolicy` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `lastSyncStatus` TEXT NOT NULL,
                        `lastSyncMessage` TEXT NOT NULL,
                        `lastSyncedAt` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_mcp_servers_slug` ON `mcp_servers` (`slug`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `mcp_cached_tools` (
                        `id` TEXT NOT NULL,
                        `serverId` TEXT NOT NULL,
                        `remoteName` TEXT NOT NULL,
                        `exposedName` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `inputSchemaJson` TEXT NOT NULL,
                        `readOnlyHint` INTEGER NOT NULL,
                        `destructiveHint` INTEGER NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`serverId`) REFERENCES `mcp_servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_mcp_cached_tools_serverId` ON `mcp_cached_tools` (`serverId`)")
            }
        }

        val MIGRATION_11_12: Migration = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `secret_metadata` (
                        `name` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `allowedHostsJson` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`name`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `custom_http_tools` (
                        `id` TEXT NOT NULL,
                        `slug` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `method` TEXT NOT NULL,
                        `urlTemplate` TEXT NOT NULL,
                        `headersJson` TEXT NOT NULL,
                        `bodyTemplate` TEXT NOT NULL,
                        `parametersSchemaJson` TEXT NOT NULL,
                        `responseExtractMode` TEXT NOT NULL,
                        `responseExtractExpr` TEXT NOT NULL,
                        `riskMode` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_custom_http_tools_slug` ON `custom_http_tools` (`slug`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `mini_apps` (
                        `id` TEXT NOT NULL,
                        `slug` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `icon` TEXT NOT NULL,
                        `htmlContent` TEXT NOT NULL,
                        `permissionsJson` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_mini_apps_slug` ON `mini_apps` (`slug`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `mini_app_kv` (
                        `id` TEXT NOT NULL,
                        `appSlug` TEXT NOT NULL,
                        `entryKey` TEXT NOT NULL,
                        `entryValue` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_mini_app_kv_appSlug` ON `mini_app_kv` (`appSlug`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `custom_themes` (
                        `id` TEXT NOT NULL,
                        `slug` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `isDark` INTEGER NOT NULL,
                        `tokensJson` TEXT NOT NULL,
                        `bubbleCornerDp` INTEGER NOT NULL,
                        `fontStyle` TEXT NOT NULL,
                        `chatBackgroundPath` TEXT NOT NULL,
                        `chatBackgroundAlpha` REAL NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_custom_themes_slug` ON `custom_themes` (`slug`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `extension_revisions` (
                        `id` TEXT NOT NULL,
                        `assetKey` TEXT NOT NULL,
                        `assetType` TEXT NOT NULL,
                        `assetId` TEXT NOT NULL,
                        `assetSlug` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `snapshotJson` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_extension_revisions_assetKey` ON `extension_revisions` (`assetKey`)")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS chat_drafts (scope TEXT NOT NULL PRIMARY KEY, body TEXT NOT NULL)")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `messages_fts` USING FTS4(`tokens` TEXT NOT NULL)")
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `message_versions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `messageId` INTEGER NOT NULL,
                        `conversationId` TEXT NOT NULL,
                        `versionIndex` INTEGER NOT NULL,
                        `content` TEXT NOT NULL,
                        `reasoning` TEXT NOT NULL,
                        `stickerId` TEXT NOT NULL,
                        `citationsJson` TEXT NOT NULL,
                        `toolTrace` TEXT NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        FOREIGN KEY(`messageId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_message_versions_messageId` ON `message_versions` (`messageId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_message_versions_conversationId` ON `message_versions` (`conversationId`)")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `personas` ADD COLUMN `voiceId` TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `mode` TEXT NOT NULL DEFAULT 'agent'")
            }
        }

        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `memories` ADD COLUMN `scope` TEXT NOT NULL DEFAULT 'persona'")
                db.execSQL("ALTER TABLE `memories` ADD COLUMN `supersededBy` TEXT")
                db.execSQL("ALTER TABLE `memories` ADD COLUMN `validFrom` INTEGER")
                db.execSQL("ALTER TABLE `memories` ADD COLUMN `validUntil` INTEGER")
                db.execSQL("UPDATE `memories` SET `scope` = 'shared' WHERE `personaId` IS NULL")
            }
        }

        fun getInstance(context: Context): QiYiDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    QiYiDatabase::class.java,
                    "qiyi_companion.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13,
                        MIGRATION_13_14,
                        MIGRATION_14_15,
                        MIGRATION_15_16,
                        MIGRATION_16_17,
                        MIGRATION_17_18
                    )
                    .build()
                    .also { instance = it }
            }
        }
    }
}
