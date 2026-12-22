package com.qiyi.companion.data.sync

import android.content.Context
import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.QiYiDatabase
import com.qiyi.companion.data.diary.DiaryEntry
import com.qiyi.companion.data.diary.DiaryJournalStore
import com.qiyi.companion.data.knowledge.MemoryLogicEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import com.qiyi.companion.data.network.QiYiHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit

data class LanSyncProbeResult(
    val reachable: Boolean,
    val message: String,
    val pcDocCount: Int = 0,
    val pcMemoryCount: Int = 0,
    val pcJournalCount: Int = 0
)

data class LanSyncSummary(
    val direction: String,
    val docsSynced: Int,
    val memoriesSynced: Int,
    val diariesSynced: Int,
    val skippedDuplicates: Int,
    val message: String
)

data class ParsedPcBackupSnapshot(
    val documents: List<Pair<String, String>>, // title to fullText
    val memories: List<Triple<String, String, Int>>, // content, category, importance
    val journals: List<DiaryEntry>
)

/**
 * LAN Bridge between Android QiYi and Desktop QiYi (`server.mjs`, default port 4317).
 * Uses desktop's existing `/api/backup/export`, `POST /api/documents`, and `POST /api/memories`
 * with strict deduplication so existing items on either side are never overwritten.
 */
class LanSyncEngine(
    context: Context,
    private val db: QiYiDatabase,
    private val diaryStore: DiaryJournalStore,
    private val importDocumentFn: suspend (title: String, rawContent: String, sourceName: String) -> Unit
) {
    private val appContext = context.applicationContext ?: context
    private val prefs by lazy { appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val json = com.qiyi.companion.data.QiYiJson.Loose
    private val http by lazy {
        QiYiHttp.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun getSavedPcUrl(): String = prefs.getString(KEY_PC_URL, "http://192.168.1.100:4317").orEmpty()

    fun savePcUrl(url: String) {
        prefs.edit().putString(KEY_PC_URL, url.trim()).apply()
    }

    fun getSavedPairingToken(): String = prefs.getString(KEY_SYNC_TOKEN, "").orEmpty()

    fun savePairingToken(token: String) {
        prefs.edit().putString(KEY_SYNC_TOKEN, token.trim()).apply()
    }

    private fun Request.Builder.withSyncAuth(): Request.Builder {
        val token = getSavedPairingToken()
        if (token.isNotBlank()) header("Authorization", "Bearer $token")
        return this
    }

    suspend fun probePcBridge(rawUrl: String): LanSyncProbeResult = withContext(Dispatchers.IO) {
        val baseUrl = normalizeLanBaseUrl(rawUrl)
        savePcUrl(baseUrl)
        runCatching {
            val req = Request.Builder().url("$baseUrl/api/backup/export").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@use LanSyncProbeResult(false, "电脑端返回 HTTP ${resp.code}，请确认服务已启动。")
                }
                val body = resp.body?.string().orEmpty()
                val snap = parsePcBackupJsonStrict(body)
                LanSyncProbeResult(
                    reachable = true,
                    message = "已连接电脑端栖忆！检测到书阁 ${snap.documents.size} 篇 · 记忆 ${snap.memories.size} 条 · 日记 ${snap.journals.size} 篇",
                    pcDocCount = snap.documents.size,
                    pcMemoryCount = snap.memories.size,
                    pcJournalCount = snap.journals.size
                )
            }
        }.getOrElse { err ->
            LanSyncProbeResult(false, "无法连接 $baseUrl：${err.message ?: err.javaClass.simpleName}")
        }
    }

    /**
     * Pulls documents, memories, and daily journals from PC -> Android (incremental, deduplicated).
     */
    suspend fun pullFromPc(rawUrl: String): LanSyncSummary = withContext(Dispatchers.IO) {
        val baseUrl = normalizeLanBaseUrl(rawUrl)
        savePcUrl(baseUrl)
        val req = Request.Builder().url("$baseUrl/api/backup/export").get().build()
        val body = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("拉取失败：HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        val snap = parsePcBackupJsonStrict(body)

        val existingDocTitles = db.knowledgeDao().listDocuments()
            .map { it.title.trim().lowercase() }.toMutableSet()
        val existingMemContents = db.memoryDao().listAll()
            .map { it.content.trim().lowercase() }.toMutableSet()
        val existingDiaryDates = diaryStore.listEntries()
            .map { it.dateKey }.toMutableSet()

        var docsAdded = 0
        var memsAdded = 0
        var diariesAdded = 0
        var skipped = 0

        for ((title, content) in snap.documents) {
            if (title.isBlank() || content.isBlank()) continue
            if (existingDocTitles.add(title.lowercase())) {
                runCatching { importDocumentFn(title, content, "lan_sync_pc") }
                    .onSuccess { docsAdded++ }
            } else {
                skipped++
            }
        }

        val now = System.currentTimeMillis()
        for ((content, category, importance) in snap.memories) {
            val trimmedContent = content.trim().take(500)
            if (trimmedContent.isEmpty()) continue
            if (existingMemContents.add(trimmedContent.lowercase())) {
                db.memoryDao().upsert(
                    MemoryEntity(
                        id = "lan_" + UUID.randomUUID().toString().replace("-", "").take(10),
                        category = category,
                        content = trimmedContent,
                        importance = importance.coerceIn(1, 5),
                        isPinned = false,
                        createdAt = now,
                        updatedAt = now
                    )
                )
                memsAdded++
            } else {
                skipped++
            }
        }

        for (diary in snap.journals) {
            if (existingDiaryDates.add(diary.dateKey)) {
                diaryStore.upsert(diary)
                diariesAdded++
            } else {
                skipped++
            }
        }

        LanSyncSummary(
            direction = "电脑 → 手机",
            docsSynced = docsAdded,
            memoriesSynced = memsAdded,
            diariesSynced = diariesAdded,
            skippedDuplicates = skipped,
            message = "拉取完成：新增书阁 $docsAdded 篇、记忆 $memsAdded 条、日记 $diariesAdded 篇（跳过已存在 $skipped 项）"
        )
    }

    /**
     * Pushes new local Android documents and memories to PC (incremental, deduplicated).
     */
    suspend fun pushToPc(rawUrl: String): LanSyncSummary = withContext(Dispatchers.IO) {
        val baseUrl = normalizeLanBaseUrl(rawUrl)
        savePcUrl(baseUrl)

        // Prefer /api/sync/v1/snapshot (minimal payload), falling back to /api/backup/export for older PC builds.
        val pcSnap = runCatching {
            val req = Request.Builder().url("$baseUrl/api/sync/v1/snapshot").withSyncAuth().get().build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) parsePcBackupJsonStrict(resp.body?.string().orEmpty()) else null
            }
        }.getOrNull() ?: runCatching {
            val req = Request.Builder().url("$baseUrl/api/backup/export").get().build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) parsePcBackupJsonStrict(resp.body?.string().orEmpty()) else null
            }
        }.getOrNull() ?: throw IllegalStateException("无法连接电脑端栖忆，或目标地址并非有效的栖忆同步接口。")

        val pcDocTitles = pcSnap.documents.map { it.first.trim().lowercase() }.toMutableSet()
        val pcMemContents = pcSnap.memories.map { it.first.trim().lowercase() }.toMutableSet()

        val localDocs = db.knowledgeDao().listDocuments()
        val allChunks = db.knowledgeDao().listAllChunks().groupBy { it.documentId }
        val localMemories = db.memoryDao().listAll()

        var docsPushed = 0
        var memsPushed = 0
        var skipped = 0
        var failed = 0
        val jsonMedia = "application/json; charset=utf-8".toMediaType()
        val validExt = Regex("""\.(txt|md|json|pdf|docx)$""", RegexOption.IGNORE_CASE)

        for (doc in localDocs) {
            val title = doc.title.trim()
            if (title.isEmpty()) continue
            val fileName = if (validExt.containsMatchIn(title)) title else "$title.md"
            if (!pcDocTitles.add(title.lowercase()) || !pcDocTitles.add(fileName.lowercase())) {
                skipped++
                continue
            }
            val fullText = allChunks[doc.id].orEmpty()
                .sortedBy { it.chunkIndex }
                .joinToString("\n\n") { it.content }
                .trim()
            if (fullText.isEmpty()) continue

            val base64Data = Base64.getEncoder().encodeToString(fullText.take(180_000).toByteArray(Charsets.UTF_8))
            val payload = buildJsonObject {
                put("name", fileName)
                put("data", base64Data)
            }.toString()
            val req = Request.Builder()
                .url("$baseUrl/api/sync/v1/documents")
                .withSyncAuth()
                .post(payload.toRequestBody(jsonMedia))
                .build()
            val ok = runCatching {
                http.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (ok) docsPushed++ else failed++
        }

        for (mem in localMemories) {
            val content = mem.content.trim()
            if (content.isEmpty()) continue
            if (!pcMemContents.add(content.lowercase())) {
                skipped++
                continue
            }
            val scope = MemoryLogicEngine.effectiveScope(mem)
            val normCategory = if (mem.category in setOf("fact", "preference", "goal", "constraint", "summary")) mem.category else "fact"
            val normImportance = (mem.importance.coerceIn(1, 5) / 5.0)
            val payload = buildJsonObject {
                put("content", content)
                put("category", normCategory)
                put("importance", normImportance)
                put("scope", scope)
                put("pinned", mem.isPinned)
                mem.validFrom?.let { put("validFrom", it) }
                mem.validUntil?.let { put("validUntil", it) }
            }.toString()
            val req = Request.Builder()
                .url("$baseUrl/api/sync/v1/memories")
                .withSyncAuth()
                .post(payload.toRequestBody(jsonMedia))
                .build()
            val ok = runCatching {
                http.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (ok) memsPushed++ else failed++
        }

        val failSuffix = if (failed > 0) "，失败 $failed 项" else ""
        LanSyncSummary(
            direction = "手机 → 电脑",
            docsSynced = docsPushed,
            memoriesSynced = memsPushed,
            diariesSynced = 0,
            skippedDuplicates = skipped,
            message = "推送完成：同步书阁 $docsPushed 篇、记忆 $memsPushed 条到电脑端（跳过已存在 $skipped 项$failSuffix）"
        )
    }

    companion object {
        private const val PREFS_NAME = "qiyi_lan_sync_v1"
        private const val KEY_PC_URL = "pc_bridge_url"
        private const val KEY_SYNC_TOKEN = "pc_sync_token"

        fun normalizeLanBaseUrl(raw: String): String {
            var s = raw.trim().trimEnd('/')
            require(s.isNotEmpty()) { "请输入电脑端栖忆地址（如 http://192.168.1.8:4317）。" }
            if (!s.startsWith("http://") && !s.startsWith("https://")) {
                s = "http://$s"
            }
            val uri = runCatching { URI(s) }.getOrNull()
                ?: throw IllegalArgumentException("地址格式无效：$raw")
            val scheme = uri.scheme?.lowercase().orEmpty()
            require(scheme == "http" || scheme == "https") { "局域网同步仅支持 http:// 或 https:// 地址。" }
            val host = uri.host?.trim().orEmpty()
            require(host.isNotEmpty()) { "地址中缺少主机 IP 或域名。" }
            require(com.qiyi.companion.data.network.OpenAiClient.isPrivateOrLocalHost(host)) {
                "安全阻断：局域网同步仅允许连接局域网私有 IP 或本机域名（禁止连接公网主机 $host）。"
            }
            val portPart = when {
                uri.port > 0 -> ":${uri.port}"
                scheme == "http" -> ":4317"
                else -> ""
            }
            return "$scheme://$host$portPart"
        }

        fun parsePcBackupJsonStrict(rawJson: String): ParsedPcBackupSnapshot {
            val root = runCatching {
                com.qiyi.companion.data.QiYiJson.Loose.parseToJsonElement(rawJson.trim()) as? JsonObject
            }.getOrNull() ?: throw IllegalArgumentException("目标服务未返回有效的栖忆 JSON 备份格式。")
            val format = root["format"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
            val data = (root["data"] as? JsonObject) ?: root
            val hasQiYiSignature = format.startsWith("qiyi") ||
                data["documents"] is JsonArray ||
                data["memories"] is JsonArray ||
                data["journals"] is JsonArray ||
                data["conversations"] is JsonArray
            require(hasQiYiSignature) { "目标地址响应缺少栖忆备份结构签名，已拒绝同步以防误推私密数据。" }
            return parsePcBackupJson(rawJson)
        }

        fun parsePcBackupJson(rawJson: String): ParsedPcBackupSnapshot {
            val root = runCatching {
                com.qiyi.companion.data.QiYiJson.Loose.parseToJsonElement(rawJson).jsonObject
            }.getOrNull() ?: return ParsedPcBackupSnapshot(emptyList(), emptyList(), emptyList())

            val data = (root["data"] as? JsonObject) ?: root

            // Reconstruct documents from documents + chunks
            val chunksByDoc = LinkedHashMap<String, MutableList<Pair<Int, String>>>()
            (data["chunks"] as? JsonArray)?.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val docId = obj["documentId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val idx = obj["chunkIndex"]?.jsonPrimitive?.intOrNull ?: 0
                val text = obj["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (docId.isNotBlank() && text.isNotBlank()) {
                    chunksByDoc.getOrPut(docId) { mutableListOf() }.add(idx to text)
                }
            }

            val docs = mutableListOf<Pair<String, String>>()
            (data["documents"] as? JsonArray)?.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val title = (obj["title"] ?: obj["name"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val directContent = obj["content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val joinedChunks = chunksByDoc[id]
                    ?.sortedBy { it.first }
                    ?.joinToString("\n\n") { it.second }
                    .orEmpty()
                val body = directContent.ifBlank { joinedChunks }
                if (title.isNotEmpty() && body.isNotEmpty()) {
                    docs.add(title to body)
                }
            }

            val memories = mutableListOf<Triple<String, String, Int>>()
            (data["memories"] as? JsonArray)?.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val content = obj["content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (content.isEmpty()) return@forEach
                val rawCat = (obj["category"] ?: obj["kind"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val cat = if (rawCat in setOf("fact", "preference", "event", "relationship", "habit", "plan")) rawCat else "fact"
                val rawImpEl = (obj["importance"] ?: obj["weight"])?.jsonPrimitive
                val rawImp = rawImpEl?.doubleOrNull
                val imp = when {
                    rawImp == null -> 3
                    rawImp in 0.0..1.0 -> (rawImp * 5.0).toInt().coerceIn(1, 5)
                    else -> rawImp.toInt().coerceIn(1, 5)
                }
                memories.add(Triple(content, cat, imp))
            }

            val journals = mutableListOf<DiaryEntry>()
            (data["journals"] as? JsonArray)?.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val dateKey = (obj["date"] ?: obj["dateKey"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val body = (obj["summary"] ?: obj["content"] ?: obj["body"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (dateKey.length == 10 && body.isNotEmpty()) {
                    journals.add(
                        DiaryEntry(
                            dateKey = dateKey,
                            title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "$dateKey · 电脑端日记" },
                            mood = obj["mood"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "宁静" },
                            summary = body
                        )
                    )
                }
            }

            return ParsedPcBackupSnapshot(docs, memories, journals)
        }
    }
}
