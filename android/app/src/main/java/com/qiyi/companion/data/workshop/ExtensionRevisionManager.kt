package com.qiyi.companion.data.workshop

import com.qiyi.companion.data.db.AgentSkillEntity
import com.qiyi.companion.data.db.CustomHttpToolEntity
import com.qiyi.companion.data.db.CustomThemeEntity
import com.qiyi.companion.data.db.ExtensionRevisionEntity
import com.qiyi.companion.data.db.MiniAppEntity
import com.qiyi.companion.data.db.PersonaEntity
import com.qiyi.companion.data.db.QiYiDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class SkillSnapshotPayload(
    val id: String,
    val slug: String,
    val name: String,
    val description: String,
    val instructions: String,
    val tagsJson: String,
    val allowedToolsJson: String,
    val source: String,
    val enabled: Boolean,
    val createdAt: Long
)

@Serializable
data class ThemeSnapshotPayload(
    val id: String,
    val slug: String,
    val name: String,
    val isDark: Boolean,
    val tokensJson: String,
    val bubbleCornerDp: Int,
    val fontStyle: String,
    val chatBackgroundPath: String,
    val chatBackgroundAlpha: Float,
    val createdAt: Long
)

@Serializable
data class HttpToolSnapshotPayload(
    val id: String,
    val slug: String,
    val name: String,
    val description: String,
    val method: String,
    val urlTemplate: String,
    val headersJson: String,
    val bodyTemplate: String,
    val parametersSchemaJson: String,
    val responseExtractMode: String,
    val responseExtractExpr: String,
    val riskMode: String,
    val enabled: Boolean,
    val createdAt: Long
)

@Serializable
data class MiniAppSnapshotPayload(
    val id: String,
    val slug: String,
    val name: String,
    val description: String,
    val icon: String,
    val htmlContent: String,
    val permissionsJson: String,
    val enabled: Boolean,
    val createdAt: Long
)

@Serializable
data class PersonaSnapshotPayload(
    val id: String,
    val name: String,
    val description: String,
    val systemPrompt: String,
    val tone: String,
    val greeting: String,
    val avatar: String,
    val model: String,
    val createdAt: Long
)

/**
 * Automatic pre-mutation revision store (`extension_revisions`) supporting one-click rollback
 * across Skills, Custom Themes, HTTP Tools, Mini-Apps and Personas.
 */
class ExtensionRevisionManager(
    private val db: QiYiDatabase
) {
    fun observeRevisions(assetType: String, assetId: String): Flow<List<ExtensionRevisionEntity>> =
        db.extensionRevisionDao().observeByAssetKey(assetKey(assetType, assetId))

    suspend fun listRevisions(assetType: String, assetId: String): List<ExtensionRevisionEntity> =
        withContext(Dispatchers.IO) {
            db.extensionRevisionDao().listByAssetKey(assetKey(assetType, assetId))
        }

    suspend fun recordRevision(
        assetType: String,
        assetId: String,
        assetSlug: String,
        summary: String,
        snapshotJson: String
    ) = withContext(Dispatchers.IO) {
        val key = assetKey(assetType, assetId)
        db.extensionRevisionDao().insert(
            ExtensionRevisionEntity(
                id = UUID.randomUUID().toString(),
                assetKey = key,
                assetType = assetType,
                assetId = assetId,
                assetSlug = assetSlug,
                summary = summary.trim().take(120),
                snapshotJson = snapshotJson,
                createdAt = System.currentTimeMillis()
            )
        )
        val existing = db.extensionRevisionDao().listByAssetKey(key)
        if (existing.size > MAX_REVISIONS_PER_ASSET) {
            for (stale in existing.drop(MAX_REVISIONS_PER_ASSET)) {
                db.extensionRevisionDao().deleteById(stale.id)
            }
        }
    }

    suspend fun restoreRevision(revisionId: String): String = withContext(Dispatchers.IO) {
        val rev = db.extensionRevisionDao().getById(revisionId)
            ?: throw IllegalArgumentException("未找到该历史快照。")
        val now = System.currentTimeMillis()
        when (rev.assetType) {
            TYPE_SKILL -> {
                val p = json.decodeFromString(SkillSnapshotPayload.serializer(), rev.snapshotJson)
                db.agentSkillDao().getById(p.id)?.let { cur ->
                    recordRevision(TYPE_SKILL, cur.id, cur.slug, "回滚前自动备份", encodeSkillSnapshot(cur))
                }
                db.agentSkillDao().upsert(
                    AgentSkillEntity(
                        id = p.id, slug = p.slug, name = p.name, description = p.description,
                        instructions = p.instructions, tagsJson = p.tagsJson, allowedToolsJson = p.allowedToolsJson,
                        source = p.source, enabled = p.enabled, createdAt = p.createdAt, updatedAt = now
                    )
                )
                "已恢复技能「${p.name}」到历史快照。"
            }
            TYPE_THEME -> {
                val p = json.decodeFromString(ThemeSnapshotPayload.serializer(), rev.snapshotJson)
                db.customThemeDao().getById(p.id)?.let { cur ->
                    recordRevision(TYPE_THEME, cur.id, cur.slug, "回滚前自动备份", encodeThemeSnapshot(cur))
                }
                db.customThemeDao().upsert(
                    CustomThemeEntity(
                        id = p.id, slug = p.slug, name = p.name, isDark = p.isDark,
                        tokensJson = p.tokensJson, bubbleCornerDp = p.bubbleCornerDp, fontStyle = p.fontStyle,
                        chatBackgroundPath = p.chatBackgroundPath, chatBackgroundAlpha = p.chatBackgroundAlpha,
                        createdAt = p.createdAt, updatedAt = now
                    )
                )
                "已恢复主题「${p.name}」到历史快照。"
            }
            TYPE_HTTP_TOOL -> {
                val p = json.decodeFromString(HttpToolSnapshotPayload.serializer(), rev.snapshotJson)
                db.customHttpToolDao().getById(p.id)?.let { cur ->
                    recordRevision(TYPE_HTTP_TOOL, cur.id, cur.slug, "回滚前自动备份", encodeHttpToolSnapshot(cur))
                }
                db.customHttpToolDao().upsert(
                    CustomHttpToolEntity(
                        id = p.id, slug = p.slug, name = p.name, description = p.description,
                        method = p.method, urlTemplate = p.urlTemplate, headersJson = p.headersJson,
                        bodyTemplate = p.bodyTemplate, parametersSchemaJson = p.parametersSchemaJson,
                        responseExtractMode = p.responseExtractMode, responseExtractExpr = p.responseExtractExpr,
                        riskMode = p.riskMode, enabled = p.enabled, createdAt = p.createdAt, updatedAt = now
                    )
                )
                "已恢复 HTTP 工具「${p.name}」到历史快照。"
            }
            TYPE_MINI_APP -> {
                val p = json.decodeFromString(MiniAppSnapshotPayload.serializer(), rev.snapshotJson)
                db.miniAppDao().getById(p.id)?.let { cur ->
                    recordRevision(TYPE_MINI_APP, cur.id, cur.slug, "回滚前自动备份", encodeMiniAppSnapshot(cur))
                }
                db.miniAppDao().upsert(
                    MiniAppEntity(
                        id = p.id, slug = p.slug, name = p.name, description = p.description,
                        icon = p.icon, htmlContent = p.htmlContent, permissionsJson = p.permissionsJson,
                        enabled = p.enabled, createdAt = p.createdAt, updatedAt = now
                    )
                )
                "已恢复小应用「${p.name}」到历史快照。"
            }
            TYPE_PERSONA -> {
                val p = json.decodeFromString(PersonaSnapshotPayload.serializer(), rev.snapshotJson)
                db.personaDao().getById(p.id)?.let { cur ->
                    recordRevision(TYPE_PERSONA, cur.id, cur.name, "回滚前自动备份", encodePersonaSnapshot(cur))
                }
                db.personaDao().upsert(
                    PersonaEntity(
                        id = p.id, name = p.name, description = p.description,
                        systemPrompt = p.systemPrompt, tone = p.tone, greeting = p.greeting,
                        avatar = p.avatar, model = p.model, createdAt = p.createdAt
                    )
                )
                "已恢复人设「${p.name}」到历史快照。"
            }
            else -> throw IllegalArgumentException("未知的快照类型：${rev.assetType}")
        }
    }

    companion object {
        const val TYPE_SKILL = "skill"
        const val TYPE_THEME = "theme"
        const val TYPE_HTTP_TOOL = "http_tool"
        const val TYPE_MINI_APP = "mini_app"
        const val TYPE_PERSONA = "persona"
        private const val MAX_REVISIONS_PER_ASSET = 20

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun assetKey(assetType: String, assetId: String): String = "$assetType:$assetId"

        fun encodeSkillSnapshot(s: AgentSkillEntity): String = json.encodeToString(
            SkillSnapshotPayload.serializer(),
            SkillSnapshotPayload(s.id, s.slug, s.name, s.description, s.instructions, s.tagsJson, s.allowedToolsJson, s.source, s.enabled, s.createdAt)
        )

        fun encodeThemeSnapshot(t: CustomThemeEntity): String = json.encodeToString(
            ThemeSnapshotPayload.serializer(),
            ThemeSnapshotPayload(t.id, t.slug, t.name, t.isDark, t.tokensJson, t.bubbleCornerDp, t.fontStyle, t.chatBackgroundPath, t.chatBackgroundAlpha, t.createdAt)
        )

        fun encodeHttpToolSnapshot(t: CustomHttpToolEntity): String = json.encodeToString(
            HttpToolSnapshotPayload.serializer(),
            HttpToolSnapshotPayload(t.id, t.slug, t.name, t.description, t.method, t.urlTemplate, t.headersJson, t.bodyTemplate, t.parametersSchemaJson, t.responseExtractMode, t.responseExtractExpr, t.riskMode, t.enabled, t.createdAt)
        )

        fun encodeMiniAppSnapshot(m: MiniAppEntity): String = json.encodeToString(
            MiniAppSnapshotPayload.serializer(),
            MiniAppSnapshotPayload(m.id, m.slug, m.name, m.description, m.icon, m.htmlContent, m.permissionsJson, m.enabled, m.createdAt)
        )

        fun encodePersonaSnapshot(p: PersonaEntity): String = json.encodeToString(
            PersonaSnapshotPayload.serializer(),
            PersonaSnapshotPayload(p.id, p.name, p.description, p.systemPrompt, p.tone, p.greeting, p.avatar, p.model, p.createdAt)
        )
    }
}
