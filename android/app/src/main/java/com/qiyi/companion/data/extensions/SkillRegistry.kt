package com.qiyi.companion.data.extensions

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.qiyi.companion.data.agent.MobileInstructionInspector
import com.qiyi.companion.data.db.AgentSkillEntity
import com.qiyi.companion.data.db.QiYiDatabase
import com.qiyi.companion.data.prefs.SecurePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * Manages persisted `SKILL.md` skills, starter-skill seeding, SAF directory skill discovery,
 * and on-demand `load_skill` tool execution (with per-turn deduplication).
 */
class SkillRegistry(
    private val db: QiYiDatabase,
    private val prefs: SecurePreferences
) {
    val allSkills: Flow<List<AgentSkillEntity>> = db.agentSkillDao().observeAll()

    suspend fun ensureStarterSkillsSeeded() = withContext(Dispatchers.IO) {
        if (prefs.hasSeededStarterSkills()) return@withContext
        val existing = db.agentSkillDao().listAll()
        if (existing.isEmpty()) {
            SkillMarkdownCodec.starterSkills().forEach { db.agentSkillDao().upsert(it) }
        }
        prefs.markStarterSkillsSeeded()
    }

    suspend fun listAll(): List<AgentSkillEntity> = db.agentSkillDao().listAll()

    suspend fun listEnabled(): List<AgentSkillEntity> = db.agentSkillDao().listEnabled()

    suspend fun saveSkill(
        existingId: String?,
        slugInput: String,
        name: String,
        description: String,
        instructions: String,
        tags: List<String> = emptyList(),
        allowedTools: List<String> = emptyList(),
        source: String = "custom",
        enabled: Boolean = true
    ): AgentSkillEntity = withContext(Dispatchers.IO) {
        val cleanName = name.trim().take(60)
        val cleanInst = instructions.trim().take(24_000)
        require(cleanName.isNotEmpty() && cleanInst.isNotEmpty()) { "技能名称和指令正文不能为空。" }

        val existing = existingId?.let { db.agentSkillDao().getById(it) }
        val baseSlug = SkillMarkdownCodec.normalizeSlug(slugInput.ifBlank { cleanName }, "skill")
        var finalSlug = baseSlug
        if (existing == null || !existing.slug.equals(baseSlug, ignoreCase = true)) {
            var suffix = 2
            while (db.agentSkillDao().getBySlug(finalSlug)?.let { it.id != existing?.id } == true) {
                finalSlug = "${baseSlug.take(34)}-$suffix"
                suffix++
            }
        }

        val effectiveSource = if (existing?.source == "builtin" && source != "builtin") {
            source
        } else {
            existing?.source ?: source
        }
        val now = System.currentTimeMillis()
        val entity = AgentSkillEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            slug = finalSlug,
            name = cleanName,
            description = description.trim().ifEmpty { "自定义技能：$cleanName" }.take(240),
            instructions = cleanInst,
            tagsJson = SkillMarkdownCodec.encodeStringList(tags),
            allowedToolsJson = SkillMarkdownCodec.encodeStringList(allowedTools),
            source = effectiveSource,
            enabled = enabled,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        db.agentSkillDao().upsert(entity)
        entity
    }

    suspend fun upsertParsedSkill(parsed: ParsedSkill, source: String): AgentSkillEntity =
        withContext(Dispatchers.IO) {
            val existing = db.agentSkillDao().getBySlug(parsed.slug)
            saveSkill(
                existingId = existing?.id,
                slugInput = parsed.slug,
                name = parsed.name,
                description = parsed.description,
                instructions = parsed.instructions,
                tags = parsed.tags,
                allowedTools = parsed.allowedTools,
                source = source,
                enabled = existing?.enabled ?: true
            )
        }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        db.agentSkillDao().setEnabled(id, enabled, System.currentTimeMillis())
    }

    suspend fun delete(id: String) {
        db.agentSkillDao().deleteById(id)
    }

    /**
     * Scans user-authorized SAF folders for `.agents/skills/<name>/SKILL.md`, `.claude/skills/<name>/SKILL.md`,
     * or `skills/<name>/SKILL.md`.
     */
    suspend fun scanAuthorizedDirectoriesForSkills(appContext: Context): Int = withContext(Dispatchers.IO) {
        val dirs = db.authorizedDirectoryDao().listAll()
        if (dirs.isEmpty()) {
            throw IllegalStateException("请先在「04 手机助理」中至少添加一个授权文件夹，再扫描技能。")
        }
        var importedCount = 0
        for (dir in dirs) {
            val treeUri = Uri.parse(dir.treeUri)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val foundFiles = mutableListOf<Pair<String, Uri>>() // (parentSkillDirName, fileUri)

            fun walk(parentDocId: String, pathPrefix: String, depth: Int) {
                if (depth > 4 || foundFiles.size >= 40) return
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                )
                runCatching {
                    appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                        while (cursor.moveToNext() && foundFiles.size < 40) {
                            val docId = cursor.getString(0) ?: continue
                            val name = cursor.getString(1) ?: continue
                            val mime = cursor.getString(2)
                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                val nextPrefix = if (pathPrefix.isEmpty()) name else "$pathPrefix/$name"
                                walk(docId, nextPrefix, depth + 1)
                            } else if (name.equals("SKILL.md", ignoreCase = true)) {
                                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                                val parentFolder = pathPrefix.substringAfterLast('/', dir.alias)
                                foundFiles.add(parentFolder to docUri)
                            }
                        }
                    }
                }
            }

            walk(rootDocId, "", 1)
            for ((folderName, fileUri) in foundFiles) {
                val raw = runCatching {
                    appContext.contentResolver.openInputStream(fileUri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(4096)
                        while (out.size() < 200_000) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                        out.toString(Charsets.UTF_8.name())
                    }.orEmpty()
                }.getOrDefault("")
                if (raw.isNotBlank()) {
                    val parsed = SkillMarkdownCodec.parseSkillMarkdown(raw, fallbackName = folderName)
                    upsertParsedSkill(parsed, source = "saf")
                    importedCount++
                }
            }
        }
        importedCount
    }

    fun loadSkillToolDefinition(): JsonObject = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", LOAD_SKILL_TOOL_NAME)
            put(
                "description",
                "按需加载指定已启用技能（Skill）的完整操作指引。先对照 <available_skills> 目录确认匹配后再调用。"
            )
            put("parameters", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("name", buildJsonObject {
                        put("type", "string")
                        put("description", "技能标识 slug 或名称，例如 doc-summary 或 daily-review")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("name")) })
            })
        })
    }

    suspend fun executeLoadSkill(
        nameOrSlug: String,
        alreadyLoadedSlugs: MutableSet<String>
    ): String {
        val clean = nameOrSlug.trim().removePrefix("/")
        require(clean.isNotEmpty()) { "请提供要加载的技能标识（slug 或名称）。" }
        val enabled = listEnabled()
        val match = enabled.firstOrNull { it.slug.equals(clean, ignoreCase = true) }
            ?: enabled.firstOrNull { it.name.equals(clean, ignoreCase = true) }
            ?: enabled.firstOrNull {
                it.slug.contains(clean, ignoreCase = true) || it.name.contains(clean, ignoreCase = true)
            }
            ?: throw IllegalArgumentException(
                "未找到已启用的技能「$clean」。当前可用技能：${enabled.joinToString("、") { it.slug }.ifEmpty { "无" }}"
            )

        if (!alreadyLoadedSlugs.add(match.slug)) {
            return "技能「${match.slug} (${match.name})」已在本轮上下文加载，请直接按其步骤继续执行。"
        }

        val allowed = SkillMarkdownCodec.decodeStringList(match.allowedToolsJson)
        val body = buildString {
            append("已加载技能：${match.name} (/").append(match.slug).append(")\n")
            if (allowed.isNotEmpty()) {
                append("推荐配合工具：").append(allowed.joinToString(", ")).append("\n")
            }
            append("\n").append(match.instructions)
        }
        return if (match.source == "builtin") {
            body
        } else {
            MobileInstructionInspector.wrapUntrustedDeviceData("skill:${match.slug}", body, maxChars = 16000)
        }
    }

    companion object {
        const val LOAD_SKILL_TOOL_NAME = "load_skill"
    }
}
