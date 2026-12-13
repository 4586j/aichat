package com.qiyi.companion.data.chat

import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.MessageVersionEntity

data class MessageVersionSummary(
    val activeOrdinal: Int, // 1-based position shown in UI (e.g., 2 of 3)
    val totalCount: Int
)

/**
 * Pure domain helpers for in-place multi-version assistant replies (`‹ 2 / 3 ›`).
 */
object MessageVersionLogic {
    /**
     * Computes the new rows to insert when appending a regenerated reply to [originalMessage].
     * If [existingVersions] is empty, archives the original reply as version 1 before appending version 2.
     */
    fun planAppendVersion(
        originalMessage: MessageEntity,
        existingVersions: List<MessageVersionEntity>,
        newContent: String,
        newReasoning: String,
        newStickerId: String,
        newCitationsJson: String,
        newToolTrace: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<MessageVersionEntity> {
        val toInsert = mutableListOf<MessageVersionEntity>()
        val nextIndex = if (existingVersions.isEmpty()) {
            toInsert.add(
                MessageVersionEntity(
                    messageId = originalMessage.id,
                    conversationId = originalMessage.conversationId,
                    versionIndex = 1,
                    content = originalMessage.content,
                    reasoning = originalMessage.reasoning,
                    stickerId = originalMessage.stickerId,
                    citationsJson = originalMessage.citationsJson,
                    toolTrace = originalMessage.toolTrace,
                    isActive = false,
                    createdAt = originalMessage.createdAt
                )
            )
            2
        } else {
            (existingVersions.maxOf { it.versionIndex } + 1).coerceAtLeast(2)
        }
        toInsert.add(
            MessageVersionEntity(
                messageId = originalMessage.id,
                conversationId = originalMessage.conversationId,
                versionIndex = nextIndex,
                content = newContent,
                reasoning = newReasoning,
                stickerId = newStickerId,
                citationsJson = newCitationsJson,
                toolTrace = newToolTrace,
                isActive = true,
                createdAt = nowMs
            )
        )
        return toInsert
    }

    /** Selects the target version when user taps previous (-1) or next (+1). Returns null if no change. */
    fun resolveTargetVersion(
        versions: List<MessageVersionEntity>,
        delta: Int
    ): MessageVersionEntity? {
        if (versions.size < 2 || delta == 0) return null
        val sorted = versions.sortedWith(compareBy<MessageVersionEntity> { it.versionIndex }.thenBy { it.id })
        val currentIdx = sorted.indexOfFirst { it.isActive }.takeIf { it >= 0 } ?: (sorted.size - 1)
        val targetIdx = (currentIdx + delta).coerceIn(0, sorted.lastIndex)
        if (targetIdx == currentIdx) return null
        return sorted[targetIdx]
    }

    /** Summarizes per-message `(activeOrdinal, totalCount)` for bubbles with >= 2 versions. */
    fun summarizeByMessage(versions: List<MessageVersionEntity>): Map<Long, MessageVersionSummary> {
        if (versions.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Long, MessageVersionSummary>()
        versions.groupBy { it.messageId }.forEach { (msgId, list) ->
            if (list.size >= 2) {
                val sorted = list.sortedWith(compareBy<MessageVersionEntity> { it.versionIndex }.thenBy { it.id })
                val activePos = sorted.indexOfFirst { it.isActive }.takeIf { it >= 0 } ?: (sorted.size - 1)
                result[msgId] = MessageVersionSummary(activeOrdinal = activePos + 1, totalCount = sorted.size)
            }
        }
        return result
    }
}
