package com.qiyi.companion.data.knowledge

import com.qiyi.companion.data.db.KnowledgeChunkEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
private data class KnowledgeTagStoreData(
    val docTags: Map<String, List<String>> = emptyMap(),
    val conversationScopeTags: Map<String, List<String>> = emptyMap()
)

/**
 * Lightweight zero-migration sidecar store for:
 * 1. Per-document category tags (e.g. 工作 / 财务 / 学习 / 技术)
 * 2. Per-conversation scoped knowledge retrieval tags (empty = search entire library)
 */
class KnowledgeTagStore(private val storeFile: File? = null) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private var state: KnowledgeTagStoreData = load()

    private fun load(): KnowledgeTagStoreData {
        val f = storeFile ?: return KnowledgeTagStoreData()
        if (!f.exists()) return KnowledgeTagStoreData()
        return runCatching {
            json.decodeFromString(KnowledgeTagStoreData.serializer(), f.readText(Charsets.UTF_8))
        }.getOrDefault(KnowledgeTagStoreData())
    }

    private fun persistLocked() {
        val f = storeFile ?: return
        runCatching {
            f.parentFile?.mkdirs()
            f.writeText(json.encodeToString(KnowledgeTagStoreData.serializer(), state), Charsets.UTF_8)
        }
    }

    fun tagsForDocument(docId: String): List<String> = synchronized(lock) {
        state.docTags[docId].orEmpty()
    }

    fun allDocTagsMap(): Map<String, List<String>> = synchronized(lock) {
        state.docTags.toMap()
    }

    fun allConversationScopeTagsMap(): Map<String, List<String>> = synchronized(lock) {
        state.conversationScopeTags.toMap()
    }

    fun mergeFromBackup(
        docTags: Map<String, List<String>>,
        conversationScopeTags: Map<String, List<String>>
    ) = synchronized(lock) {
        if (docTags.isEmpty() && conversationScopeTags.isEmpty()) return@synchronized
        val nextDocs = state.docTags.toMutableMap()
        for ((docId, tags) in docTags) {
            val clean = tags.map { normalizeTag(it) }.filter { it.isNotEmpty() }.distinct().take(8)
            if (docId.isNotBlank() && clean.isNotEmpty()) {
                nextDocs[docId] = clean
            }
        }
        val nextScopes = state.conversationScopeTags.toMutableMap()
        for ((convId, tags) in conversationScopeTags) {
            val clean = tags.map { normalizeTag(it) }.filter { it.isNotEmpty() }.distinct().sorted()
            if (convId.isNotBlank() && clean.isNotEmpty()) {
                nextScopes[convId] = clean
            }
        }
        state = state.copy(docTags = nextDocs, conversationScopeTags = nextScopes)
        persistLocked()
    }

    fun allTags(): List<String> = synchronized(lock) {
        state.docTags.values.flatten().distinct().sorted()
    }

    fun addTagToDocument(docId: String, rawTag: String): List<String> = synchronized(lock) {
        val clean = normalizeTag(rawTag)
        if (clean.isEmpty()) return@synchronized state.docTags[docId].orEmpty()
        val existing = state.docTags[docId].orEmpty()
        if (clean in existing) return@synchronized existing
        val updated = (existing + clean).take(8)
        val nextMap = state.docTags.toMutableMap().apply { put(docId, updated) }
        state = state.copy(docTags = nextMap)
        persistLocked()
        updated
    }

    fun removeTagFromDocument(docId: String, tag: String): List<String> = synchronized(lock) {
        val existing = state.docTags[docId].orEmpty()
        val updated = existing.filterNot { it == tag }
        val nextMap = state.docTags.toMutableMap()
        if (updated.isEmpty()) nextMap.remove(docId) else nextMap[docId] = updated
        state = state.copy(docTags = nextMap)
        persistLocked()
        updated
    }

    fun removeDocument(docId: String) = synchronized(lock) {
        if (!state.docTags.containsKey(docId)) return@synchronized
        val nextMap = state.docTags.toMutableMap().apply { remove(docId) }
        state = state.copy(docTags = nextMap)
        persistLocked()
    }

    fun scopeTagsForConversation(conversationId: String): Set<String> = synchronized(lock) {
        if (conversationId.isBlank()) return@synchronized emptySet()
        state.conversationScopeTags[conversationId].orEmpty().toSet()
    }

    fun setConversationScopeTags(conversationId: String, tags: Set<String>) = synchronized(lock) {
        if (conversationId.isBlank()) return@synchronized
        val clean = tags.map { normalizeTag(it) }.filter { it.isNotEmpty() }.distinct().sorted()
        val nextScopes = state.conversationScopeTags.toMutableMap()
        if (clean.isEmpty()) nextScopes.remove(conversationId) else nextScopes[conversationId] = clean
        state = state.copy(conversationScopeTags = nextScopes)
        persistLocked()
    }

    fun filterChunksByScope(
        chunks: List<KnowledgeChunkEntity>,
        allowedTags: Set<String>
    ): List<KnowledgeChunkEntity> = synchronized(lock) {
        if (allowedTags.isEmpty()) return@synchronized chunks
        val allowedDocIds = state.docTags
            .filterValues { tags -> tags.any { it in allowedTags } }
            .keys
        if (allowedDocIds.isEmpty()) return@synchronized emptyList()
        chunks.filter { it.documentId in allowedDocIds }
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("""\s+""")

        fun normalizeTag(raw: String): String =
            raw.trim().trimStart('#').replace(WHITESPACE_REGEX, "").take(16)
    }
}
