package com.qiyi.companion.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonaDao {
    @Query("SELECT * FROM personas ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<PersonaEntity>>

    @Query("SELECT * FROM personas ORDER BY createdAt ASC")
    suspend fun listAll(): List<PersonaEntity>

    @Query("SELECT * FROM personas WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): PersonaEntity?

    @Upsert
    suspend fun upsert(persona: PersonaEntity)

    @Query("DELETE FROM personas WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT COUNT(*) FROM personas")
    suspend fun count(): Int
}

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    suspend fun listAll(): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ConversationEntity?

    @Upsert
    suspend fun upsert(conversation: ConversationEntity)

    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateTitleAndTime(id: String, title: String, updatedAt: Long)

    @Query("UPDATE conversations SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touch(id: String, updatedAt: Long)

    @Query("UPDATE conversations SET userMood = :userMood, assistantStyle = :assistantStyle, relationshipStage = :relationshipStage, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateChatState(
        id: String,
        userMood: String,
        assistantStyle: String,
        relationshipStage: String,
        updatedAt: Long
    )

    @Query("UPDATE conversations SET contextSummary = :contextSummary, compactedUpToMessageId = :compactedUpToMessageId, compactedAt = :compactedAt, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateCompaction(
        id: String,
        contextSummary: String,
        compactedUpToMessageId: Long,
        compactedAt: Long,
        updatedAt: Long
    )

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ChatDraftDao {
    @Query("SELECT * FROM chat_drafts")
    suspend fun listAll(): List<ChatDraftEntity>

    @Upsert
    suspend fun upsert(draft: ChatDraftEntity)

    @Query("DELETE FROM chat_drafts WHERE scope = :scope")
    suspend fun delete(scope: String)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :id AND id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun newer(id: String, afterId: Long, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :id AND id < :beforeId ORDER BY id DESC LIMIT :limit")
    suspend fun earlier(id: String, beforeId: Long, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :id AND id > :afterId ORDER BY id DESC LIMIT :limit")
    suspend fun latestAfter(id: String, afterId: Long, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :id AND id > :afterId ORDER BY id ASC")
    suspend fun listAfter(id: String, afterId: Long): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :id AND id > :afterId")
    suspend fun countAfter(id: String, afterId: Long): Int

    @Query("""SELECT COUNT(*) AS total,
        (SELECT COUNT(*) FROM messages WHERE conversationId = :id AND id <=
            (SELECT compactedUpToMessageId FROM conversations WHERE id = :id AND contextSummary != '')) AS compacted
        FROM messages WHERE conversationId = :id""")
    fun observeCounts(id: String): Flow<MessageCounts>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY id ASC")
    fun observeByConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY id ASC")
    suspend fun listByConversation(conversationId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE conversationId = :id AND role = 'user' AND id < :before ORDER BY id DESC LIMIT 1")
    suspend fun questionBefore(id: String, before: Long): MessageEntity?

    @Query("""INSERT INTO messages (conversationId, role, content, reasoning, senderPersonaId, senderName,
        stickerId, citationsJson, toolTrace, imagePathsJson, createdAt)
        SELECT :destination, role, content, reasoning, senderPersonaId, senderName, stickerId,
            citationsJson, toolTrace, imagePathsJson, createdAt
        FROM messages WHERE conversationId = :source AND id <= :upTo ORDER BY id ASC""")
    suspend fun copyIntoBranch(source: String, destination: String, upTo: Long)

    @Query("SELECT * FROM messages ORDER BY id ASC")
    suspend fun listAll(): List<MessageEntity>

    @Query("SELECT content FROM messages WHERE role = 'user' AND createdAt >= :startMs AND createdAt < :endMs ORDER BY id ASC")
    suspend fun listUserContentsInRange(startMs: Long, endMs: Long): List<String>

    @Query("SELECT imagePathsJson FROM messages WHERE imagePathsJson != '' AND imagePathsJson != '[]'")
    suspend fun listNonEmptyImagePathsJson(): List<String>

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteByConversation(conversationId: String)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Insert
    suspend fun insert(message: MessageEntity): Long

    @Insert
    suspend fun insertAll(messages: List<MessageEntity>)

    @Query("""UPDATE messages
        SET content = :content, reasoning = :reasoning, stickerId = :stickerId,
            citationsJson = :citationsJson, toolTrace = :toolTrace
        WHERE id = :id""")
    suspend fun updateAssistantContent(
        id: Long,
        content: String,
        reasoning: String,
        stickerId: String,
        citationsJson: String,
        toolTrace: String
    )
}

data class MessageCounts(val total: Int, val compacted: Int)

@Dao
interface MessageFtsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: MessageFtsEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<MessageFtsEntity>)

    @Query("DELETE FROM messages_fts WHERE rowid = :messageId")
    suspend fun deleteByMessageId(messageId: Long)

    @Query("DELETE FROM messages_fts WHERE rowid IN (SELECT id FROM messages WHERE conversationId = :conversationId)")
    suspend fun deleteByConversation(conversationId: String)

    @Query("DELETE FROM messages_fts WHERE rowid NOT IN (SELECT id FROM messages)")
    suspend fun pruneOrphans()

    @Query("DELETE FROM messages_fts")
    suspend fun clearAll()

    @Query("""
        SELECT m.* FROM messages m
        WHERE NOT EXISTS (SELECT 1 FROM messages_fts f WHERE f.rowid = m.id)
        ORDER BY m.id ASC
        LIMIT :limit
    """)
    suspend fun listUnindexedMessages(limit: Int): List<MessageEntity>

    @Query("""
        SELECT m.* FROM messages m
        INNER JOIN conversations c ON c.id = m.conversationId
        WHERE m.id IN (SELECT rowid FROM messages_fts WHERE messages_fts MATCH :ftsQuery)
          AND (:personaId IS NULL OR c.personaId = :personaId)
          AND (:roleFilter IS NULL OR m.role = :roleFilter)
          AND (:sinceEpochMs <= 0 OR m.createdAt >= :sinceEpochMs)
        ORDER BY m.createdAt DESC, m.id DESC
        LIMIT :limit
    """)
    suspend fun searchMessages(
        ftsQuery: String,
        personaId: String?,
        roleFilter: String?,
        sinceEpochMs: Long,
        limit: Int
    ): List<MessageEntity>
}

@Dao
interface MessageVersionDao {
    @Query("SELECT * FROM message_versions WHERE conversationId = :conversationId ORDER BY messageId ASC, versionIndex ASC, id ASC")
    fun observeByConversation(conversationId: String): Flow<List<MessageVersionEntity>>

    @Query("SELECT * FROM message_versions WHERE messageId = :messageId ORDER BY versionIndex ASC, id ASC")
    suspend fun listByMessage(messageId: Long): List<MessageVersionEntity>

    @Query("SELECT * FROM message_versions ORDER BY id ASC")
    suspend fun listAll(): List<MessageVersionEntity>

    @Insert
    suspend fun insert(version: MessageVersionEntity): Long

    @Insert
    suspend fun insertAll(versions: List<MessageVersionEntity>)

    @Query("UPDATE message_versions SET isActive = 0 WHERE messageId = :messageId")
    suspend fun clearActiveForMessage(messageId: Long)

    @Query("UPDATE message_versions SET isActive = 1 WHERE id = :versionId")
    suspend fun markActive(versionId: Long)

    @Query("DELETE FROM message_versions WHERE conversationId = :conversationId")
    suspend fun deleteByConversation(conversationId: String)
}

@Dao
interface KnowledgeDao {
    @Query("SELECT * FROM knowledge_documents ORDER BY createdAt DESC")
    fun observeDocuments(): Flow<List<KnowledgeDocumentEntity>>

    @Query("SELECT * FROM knowledge_documents ORDER BY createdAt DESC")
    suspend fun listDocuments(): List<KnowledgeDocumentEntity>

    @Query("SELECT title FROM knowledge_documents WHERE createdAt >= :startMs AND createdAt < :endMs ORDER BY createdAt ASC")
    suspend fun listDocumentTitlesInRange(startMs: Long, endMs: Long): List<String>

    @Query("SELECT * FROM knowledge_chunks")
    suspend fun listAllChunks(): List<KnowledgeChunkEntity>

    @Query("SELECT * FROM knowledge_chunks WHERE documentId = :documentId ORDER BY chunkIndex ASC")
    suspend fun listChunksByDocument(documentId: String): List<KnowledgeChunkEntity>

    @Query("DELETE FROM knowledge_chunks WHERE documentId = :documentId")
    suspend fun deleteChunksByDocument(documentId: String)

    @Upsert
    suspend fun upsertDocument(doc: KnowledgeDocumentEntity)

    @Insert
    suspend fun insertChunks(chunks: List<KnowledgeChunkEntity>)

    @Query("DELETE FROM knowledge_documents WHERE id = :documentId")
    suspend fun deleteDocument(documentId: String)
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memories ORDER BY isPinned DESC, importance DESC, updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories ORDER BY isPinned DESC, importance DESC, updatedAt DESC")
    suspend fun listAll(): List<MemoryEntity>

    @Query("SELECT content FROM memories")
    suspend fun listAllContents(): List<String>

    @Query("SELECT content FROM memories WHERE (createdAt >= :startMs AND createdAt < :endMs) OR (updatedAt >= :startMs AND updatedAt < :endMs) ORDER BY id ASC")
    suspend fun listContentsInRange(startMs: Long, endMs: Long): List<String>

    @Query("SELECT * FROM memories WHERE personaId IS NULL OR personaId = :personaId ORDER BY isPinned DESC, importance DESC, updatedAt DESC")
    suspend fun listRelevantCandidates(personaId: String): List<MemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(memory: MemoryEntity)

    @Query("UPDATE memories SET isPinned = :pinned, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean, updatedAt: Long)

    @Query("UPDATE memories SET supersededBy = :supersededBy, updatedAt = :updatedAt WHERE id = :id")
    suspend fun markSuperseded(id: String, supersededBy: String, updatedAt: Long)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface MusicTrackDao {
    @Query("SELECT * FROM music_tracks ORDER BY isFavorite DESC, lastPlayedAt DESC, createdAt DESC")
    fun observeAll(): Flow<List<MusicTrackEntity>>

    @Query("SELECT * FROM music_tracks ORDER BY isFavorite DESC, lastPlayedAt DESC, createdAt DESC")
    suspend fun listAll(): List<MusicTrackEntity>

    @Query("SELECT * FROM music_tracks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MusicTrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(track: MusicTrackEntity)

    @Query("UPDATE music_tracks SET isFavorite = :isFavorite WHERE id = :id")
    suspend fun setFavorite(id: String, isFavorite: Boolean)

    @Query("UPDATE music_tracks SET lastPlayedAt = :playedAt WHERE id = :id")
    suspend fun touchPlayed(id: String, playedAt: Long)

    @Query("DELETE FROM music_tracks WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface UsageDao {
    @Query("SELECT * FROM usage_records ORDER BY createdAt DESC LIMIT 200")
    fun observeRecent(): Flow<List<UsageRecordEntity>>

    @Query("SELECT * FROM usage_records ORDER BY createdAt DESC")
    suspend fun listAll(): List<UsageRecordEntity>

    @Query("SELECT promptTokens FROM usage_records WHERE conversationId = :conversationId AND source = 'provider' ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestProviderPromptTokens(conversationId: String): Int?

    @Insert
    suspend fun insert(record: UsageRecordEntity)

    @Query("DELETE FROM usage_records")
    suspend fun clearAll()
}

@Dao
interface MemoryTripleDao {
    @Query("SELECT * FROM memory_triples ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<MemoryTripleEntity>>

    @Query("SELECT * FROM memory_triples ORDER BY createdAt DESC")
    suspend fun listAll(): List<MemoryTripleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(triple: MemoryTripleEntity)

    @Query("DELETE FROM memory_triples WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ScheduledTaskDao {
    @Query("SELECT * FROM scheduled_tasks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ScheduledTaskEntity>>

    @Query("SELECT * FROM scheduled_tasks ORDER BY createdAt DESC")
    suspend fun listAll(): List<ScheduledTaskEntity>

    @Query("DELETE FROM scheduled_tasks WHERE personaId = :personaId")
    suspend fun deleteByPersonaId(personaId: String)

    @Query("SELECT * FROM scheduled_tasks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ScheduledTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: ScheduledTaskEntity)

    @Query("UPDATE scheduled_tasks SET lastRunAt = :runAt, lastResult = :result WHERE id = :id")
    suspend fun recordRun(id: String, runAt: Long, result: String)

    @Query("DELETE FROM scheduled_tasks WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface MailDraftDao {
    @Query("SELECT * FROM mail_drafts ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MailDraftEntity>>

    @Query("SELECT * FROM mail_drafts ORDER BY updatedAt DESC")
    suspend fun listAll(): List<MailDraftEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(draft: MailDraftEntity)

    @Query("DELETE FROM mail_drafts WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ResumableRunDao {
    @Query("SELECT * FROM resumable_runs ORDER BY resumeAtEpochMs ASC")
    suspend fun listAll(): List<ResumableRunEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(run: ResumableRunEntity)

    @Query("DELETE FROM resumable_runs WHERE conversationId = :conversationId")
    suspend fun deleteByConversation(conversationId: String)
}

@Dao
interface AuthorizedDirectoryDao {
    @Query("SELECT * FROM authorized_directories ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<AuthorizedDirectoryEntity>>

    @Query("SELECT * FROM authorized_directories ORDER BY createdAt DESC")
    suspend fun listAll(): List<AuthorizedDirectoryEntity>

    @Query("SELECT * FROM authorized_directories WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AuthorizedDirectoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(dir: AuthorizedDirectoryEntity)

    @Query("DELETE FROM authorized_directories WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface FileSnapshotDao {
    @Query("SELECT * FROM file_snapshots ORDER BY createdAt DESC LIMIT 50")
    fun observeRecent(): Flow<List<FileSnapshotEntity>>

    @Query("SELECT * FROM file_snapshots ORDER BY createdAt DESC")
    suspend fun listAll(): List<FileSnapshotEntity>

    @Query("SELECT * FROM file_snapshots WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): FileSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snapshot: FileSnapshotEntity)

    @Query("UPDATE file_snapshots SET restoredAt = :restoredAt WHERE id = :id")
    suspend fun markRestored(id: String, restoredAt: Long)

    @Query("DELETE FROM file_snapshots WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AgentAuditLogDao {
    @Query("SELECT * FROM agent_audit_logs ORDER BY createdAt DESC LIMIT 100")
    fun observeRecent(): Flow<List<AgentAuditLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: AgentAuditLogEntity)

    @Query("DELETE FROM agent_audit_logs")
    suspend fun clearAll()
}

@Dao
interface AgentSkillDao {
    @Query("SELECT * FROM agent_skills ORDER BY slug ASC")
    fun observeAll(): Flow<List<AgentSkillEntity>>

    @Query("SELECT * FROM agent_skills ORDER BY slug ASC")
    suspend fun listAll(): List<AgentSkillEntity>

    @Query("SELECT * FROM agent_skills WHERE enabled = 1 ORDER BY slug ASC")
    suspend fun listEnabled(): List<AgentSkillEntity>

    @Query("SELECT * FROM agent_skills WHERE slug = :slug LIMIT 1")
    suspend fun getBySlug(slug: String): AgentSkillEntity?

    @Query("SELECT * FROM agent_skills WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AgentSkillEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(skill: AgentSkillEntity)

    @Query("UPDATE agent_skills SET enabled = :enabled, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean, updatedAt: Long)

    @Query("DELETE FROM agent_skills WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface McpServerDao {
    @Query("SELECT * FROM mcp_servers ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<McpServerEntity>>

    @Query("SELECT * FROM mcp_servers ORDER BY createdAt DESC")
    suspend fun listAll(): List<McpServerEntity>

    @Query("SELECT * FROM mcp_servers WHERE enabled = 1 ORDER BY createdAt DESC")
    suspend fun listEnabled(): List<McpServerEntity>

    @Query("SELECT * FROM mcp_servers WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): McpServerEntity?

    @Upsert
    suspend fun upsert(server: McpServerEntity)

    @Query("UPDATE mcp_servers SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("UPDATE mcp_servers SET lastSyncStatus = :status, lastSyncMessage = :message, lastSyncedAt = :syncedAt WHERE id = :id")
    suspend fun updateSyncStatus(id: String, status: String, message: String, syncedAt: Long)

    @Query("DELETE FROM mcp_servers WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface McpCachedToolDao {
    @Query("SELECT * FROM mcp_cached_tools ORDER BY exposedName ASC")
    fun observeAll(): Flow<List<McpCachedToolEntity>>

    @Query("SELECT * FROM mcp_cached_tools WHERE serverId = :serverId ORDER BY remoteName ASC")
    suspend fun listByServer(serverId: String): List<McpCachedToolEntity>

    @Query("SELECT * FROM mcp_cached_tools WHERE enabled = 1 ORDER BY exposedName ASC")
    suspend fun listEnabled(): List<McpCachedToolEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(tools: List<McpCachedToolEntity>)

    @Query("UPDATE mcp_cached_tools SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM mcp_cached_tools WHERE serverId = :serverId")
    suspend fun deleteByServer(serverId: String)
}

@Dao
interface SecretMetadataDao {
    @Query("SELECT * FROM secret_metadata ORDER BY name ASC")
    fun observeAll(): Flow<List<SecretMetadataEntity>>

    @Query("SELECT * FROM secret_metadata ORDER BY name ASC")
    suspend fun listAll(): List<SecretMetadataEntity>

    @Query("SELECT * FROM secret_metadata WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): SecretMetadataEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: SecretMetadataEntity)

    @Query("DELETE FROM secret_metadata WHERE name = :name")
    suspend fun deleteByName(name: String)
}

@Dao
interface CustomHttpToolDao {
    @Query("SELECT * FROM custom_http_tools ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<CustomHttpToolEntity>>

    @Query("SELECT * FROM custom_http_tools ORDER BY slug ASC")
    suspend fun listAll(): List<CustomHttpToolEntity>

    @Query("SELECT * FROM custom_http_tools WHERE enabled = 1 ORDER BY slug ASC")
    suspend fun listEnabled(): List<CustomHttpToolEntity>

    @Query("SELECT * FROM custom_http_tools WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CustomHttpToolEntity?

    @Query("SELECT * FROM custom_http_tools WHERE slug = :slug LIMIT 1")
    suspend fun getBySlug(slug: String): CustomHttpToolEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: CustomHttpToolEntity)

    @Query("UPDATE custom_http_tools SET enabled = :enabled, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean, updatedAt: Long)

    @Query("DELETE FROM custom_http_tools WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface MiniAppDao {
    @Query("SELECT * FROM mini_apps ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MiniAppEntity>>

    @Query("SELECT * FROM mini_apps ORDER BY slug ASC")
    suspend fun listAll(): List<MiniAppEntity>

    @Query("SELECT * FROM mini_apps WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MiniAppEntity?

    @Query("SELECT * FROM mini_apps WHERE slug = :slug LIMIT 1")
    suspend fun getBySlug(slug: String): MiniAppEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MiniAppEntity)

    @Query("DELETE FROM mini_apps WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface MiniAppKvDao {
    @Query("SELECT * FROM mini_app_kv WHERE appSlug = :appSlug ORDER BY entryKey ASC")
    suspend fun listByApp(appSlug: String): List<MiniAppKvEntity>

    @Query("SELECT * FROM mini_app_kv ORDER BY appSlug ASC, entryKey ASC")
    suspend fun listAll(): List<MiniAppKvEntity>

    @Query("SELECT * FROM mini_app_kv WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MiniAppKvEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: MiniAppKvEntity)

    @Query("DELETE FROM mini_app_kv WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM mini_app_kv WHERE appSlug = :appSlug")
    suspend fun clearByApp(appSlug: String)
}

@Dao
interface CustomThemeDao {
    @Query("SELECT * FROM custom_themes ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<CustomThemeEntity>>

    @Query("SELECT * FROM custom_themes ORDER BY slug ASC")
    suspend fun listAll(): List<CustomThemeEntity>

    @Query("SELECT * FROM custom_themes WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CustomThemeEntity?

    @Query("SELECT * FROM custom_themes WHERE slug = :slug LIMIT 1")
    suspend fun getBySlug(slug: String): CustomThemeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(theme: CustomThemeEntity)

    @Query("DELETE FROM custom_themes WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ExtensionRevisionDao {
    @Query("SELECT * FROM extension_revisions ORDER BY createdAt DESC")
    suspend fun listAll(): List<ExtensionRevisionEntity>

    @Query("SELECT * FROM extension_revisions WHERE assetKey = :assetKey ORDER BY createdAt DESC")
    suspend fun listByAssetKey(assetKey: String): List<ExtensionRevisionEntity>

    @Query("SELECT * FROM extension_revisions WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ExtensionRevisionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(revision: ExtensionRevisionEntity)

    @Query("DELETE FROM extension_revisions WHERE id = :id")
    suspend fun deleteById(id: String)
}
