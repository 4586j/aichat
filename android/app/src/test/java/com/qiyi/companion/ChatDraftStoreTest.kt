package com.qiyi.companion

import com.qiyi.companion.data.chat.ChatDraft
import com.qiyi.companion.data.chat.ChatDraftStore
import com.qiyi.companion.data.chat.DraftAttachment
import com.qiyi.companion.data.db.ChatDraftDao
import com.qiyi.companion.data.db.ChatDraftEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ChatDraftStoreTest {
    private class Storage : ChatDraftDao {
        val rows = mutableMapOf<String, ChatDraftEntity>()
        override suspend fun listAll() = rows.values.toList()
        override suspend fun upsert(draft: ChatDraftEntity) { rows[draft.scope] = draft }
        override suspend fun delete(scope: String) { rows.remove(scope) }
    }

    @Test fun independentDraftsSurviveRestartAndFailedSend() = runTest {
        val db = Storage()
        val store = ChatDraftStore(db, this) { fail(it) }
        testScheduler.advanceUntilIdle()
        val key = ChatDraft.key(null, "p")
        val first = ChatDraft("长草稿", listOf(DraftAttachment("图", localPath = "/chat_images/a.jpg")))
        store.update(key, first)
        store.update("b", ChatDraft("B", listOf(DraftAttachment("文", "正文"))))
        assertTrue(store.tryBegin(key))
        assertFalse(store.tryBegin(key))
        assertTrue(store.tryBegin("b"))
        store.finish(key)
        assertEquals(first, store[key])
        testScheduler.advanceUntilIdle()
        val afterRestart = ChatDraftStore(db, this) { fail(it) }
        testScheduler.advanceUntilIdle()
        assertEquals(first, afterRestart[key])
        assertEquals("正文", afterRestart["b"].attachments.single().content)
        assertTrue(afterRestart[ChatDraft.key(null, "other")].isEmpty())
        afterRestart.update("b", ChatDraft())
        testScheduler.advanceUntilIdle()
        assertEquals(setOf(key), db.rows.keys)
    }

    @Test fun leavingTheScreenFlushesOnlyTheNewestRevisionWithoutWaiting() = runTest {
        val db = Storage()
        val store = ChatDraftStore(db, this) { fail(it) }
        testScheduler.runCurrent()
        store.update("c", ChatDraft("old"))
        store.update("c", ChatDraft("new"))
        store.flush()
        testScheduler.runCurrent()
        assertTrue(db.rows.getValue("c").body.contains("new"))
        testScheduler.advanceUntilIdle()
        assertFalse(db.rows.getValue("c").body.contains("old"))
    }

    @Test fun firstCommitOnlyConsumesSubmittedItemsAndKeepsLateInput() = runTest {
        val db = Storage()
        val store = ChatDraftStore(db, this) { fail(it) }
        testScheduler.advanceUntilIdle()
        val sent = ChatDraft("one", listOf(DraftAttachment("a", "1")))
        store.update("new:p", sent)
        store.update("other", ChatDraft("unchanged"))
        store.awaitWrite("new:p")
        db.delete("new:p")
        val late = DraftAttachment("a", "1")
        store.update("new:p", ChatDraft("two", sent.attachments + late))
        store.committed("new:p", "c", sent)
        testScheduler.advanceUntilIdle()
        assertEquals(ChatDraft("two", listOf(late)), store["c"])
        assertTrue(store["new:p"].isEmpty())
        assertEquals("unchanged", store["other"].text)
        assertEquals(setOf("c", "other"), db.rows.keys)
    }
}
