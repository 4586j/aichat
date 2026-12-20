package com.qiyi.companion.data.chat

import com.qiyi.companion.data.db.ChatDraftDao
import com.qiyi.companion.data.db.ChatDraftEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class DraftAttachment(
    val name: String,
    val content: String = "",
    val localPath: String = "",
    val truncated: Boolean = false
) {
    val isImage get() = localPath.isNotBlank()
}

@Serializable
data class ChatDraft(val text: String = "", val attachments: List<DraftAttachment> = emptyList()) {
    fun isEmpty() = text.isEmpty() && attachments.isEmpty()

    fun remainingAfter(sent: ChatDraft) = ChatDraft(
        text = if (text == sent.text) "" else text,
        attachments = attachments.filterNot { item -> sent.attachments.any { it === item } }
    )

    companion object {
        fun key(conversationId: String?, personaId: String?, mode: String = ""): String {
            if (conversationId != null) return conversationId
            val cleanMode = mode.trim()
            return if (cleanMode.isEmpty()) "new:${personaId.orEmpty()}" else "new:$cleanMode:${personaId.orEmpty()}"
        }
    }
}

/** Main-thread owner. Room stores private image paths, never the encoded image bytes. */
class ChatDraftStore(
    private val dao: ChatDraftDao,
    private val scope: CoroutineScope,
    private val shouldPersist: (String) -> Boolean = { true },
    private val onError: (String) -> Unit
) {
    private val entries = MutableStateFlow<Map<String, ChatDraft>>(emptyMap())
    val drafts = entries.asStateFlow()
    private class Write(val flush: CompletableDeferred<Unit>, val job: Job)
    private val pending = mutableMapOf<String, Write>()
    private val preparing = MutableStateFlow<Set<String>>(emptySet())
    val busy = preparing.asStateFlow()
    private val loaded = MutableStateFlow(false)
    val ready = loaded.asStateFlow()

    init {
        scope.launch {
            try {
                val restored = dao.listAll().mapNotNull { row ->
                    runCatching { row.scope to Json.decodeFromString(ChatDraft.serializer(), row.body) }
                        .getOrElse { onError("有一份草稿无法读取。"); null }
                }.toMap()
                entries.value = restored + entries.value
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onError("无法读取本地草稿。")
            } finally {
                loaded.value = true
            }
        }
    }

    operator fun get(key: String) = entries.value[key] ?: ChatDraft()

    fun update(key: String, draft: ChatDraft) {
        entries.value = if (draft.isEmpty()) entries.value - key else entries.value + (key to draft)
        pending.remove(key)?.job?.cancel()
        if (!shouldPersist(key)) return
        val flush = CompletableDeferred<Unit>()
        val job = scope.launch {
            if (!draft.isEmpty()) withTimeoutOrNull(250L) { flush.await() }
            try {
                if (draft.isEmpty()) dao.delete(key)
                else dao.upsert(ChatDraftEntity(key, Json.encodeToString(ChatDraft.serializer(), draft)))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onError("草稿暂时只保存在内存中。")
            } finally {
                if (pending[key]?.flush === flush) pending.remove(key)
            }
        }
        if (job.isActive) pending[key] = Write(flush, job)
    }

    fun flush() {
        pending.values.toList().forEach { it.flush.complete(Unit) }
    }

    fun tryBegin(key: String): Boolean {
        if (!ready.value || key in busy.value) return false
        preparing.value += key
        return true
    }

    fun finish(key: String) {
        preparing.value -= key
    }

    suspend fun awaitWrite(key: String) {
        val write = pending[key] ?: return
        write.flush.complete(Unit)
        write.job.join()
    }

    // Called only after the message insert and draft deletion have committed together.
    fun committed(key: String, conversationId: String, sent: ChatDraft) {
        val remaining = get(key).remainingAfter(sent)
        pending.remove(key)?.job?.cancel()
        entries.value -= key
        if (!remaining.isEmpty()) update(conversationId, remaining)
    }

    fun move(key: String, destination: String) {
        val draft = get(key)
        if (key == destination || draft.isEmpty()) return
        update(destination, draft)
        pending[destination]?.flush?.complete(Unit)
        update(key, ChatDraft())
    }

    fun forget(key: String) {
        pending.remove(key)?.job?.cancel()
        entries.value -= key
    }

    fun forgetMatching(predicate: (String) -> Boolean) {
        val keys = (entries.value.keys + pending.keys).filter(predicate).distinct()
        keys.forEach { forget(it) }
    }
}
