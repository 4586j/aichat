package com.qiyi.companion

import com.qiyi.companion.data.agent.DocumentExporter
import com.qiyi.companion.data.db.MusicTrackEntity
import com.qiyi.companion.data.media.MusicCandidateStore
import com.qiyi.companion.data.media.MusicIntentDetector
import com.qiyi.companion.data.media.StickerCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class MediaFeaturesTest {

    @Test
    fun extractsChineseAndEnglishMusicRequests() {
        assertEquals("稻香", MusicIntentDetector.extractSongQuery("帮我放一首《稻香》吧"))
        assertEquals("夜曲", MusicIntentDetector.extractSongQuery("来一首夜曲"))
        assertEquals("River Flows In You", MusicIntentDetector.extractSongQuery("play song River Flows In You"))
        assertNull(MusicIntentDetector.extractSongQuery("帮我解释一下 Kotlin 协程原理"))
    }

    @Test
    fun matchesLocalTracksByTitleOrArtist() {
        val tracks = listOf(
            MusicTrackEntity(id = "1", title = "青花瓷", artist = "周杰伦"),
            MusicTrackEntity(id = "2", title = "高山流水", artist = "古琴")
        )
        val matched = MusicIntentDetector.matchLocalTracks("青花瓷", tracks)
        assertEquals(1, matched.size)
        assertEquals("1", matched.first().id)
    }

    @Test
    fun matchesAppropriateBuiltinStickerFromMoodKeywords() {
        val hug = StickerCatalog.matchSticker("今天好累好辛苦", "抱抱你，先别担心")
        assertNotNull(hug)
        assertEquals("leaf-hug", hug?.id)

        val cheer = StickerCatalog.matchSticker("终于搞定了！", "太棒了，好耶！")
        assertNotNull(cheer)
        assertEquals("leaf-cheer", cheer?.id)
    }

    @Test
    fun exactVsFuzzyMusicEvaluationAndCandidateStorePersistence() {
        val candidates = listOf(
            MusicTrackEntity(id = "t_accompaniment", title = "稻香 (伴奏)", artist = "周杰伦", source = "qq"),
            MusicTrackEntity(id = "t_original", title = "稻香", artist = "周杰伦", source = "netease"),
            MusicTrackEntity(id = "t_qingtian", title = "晴天", artist = "周杰伦", source = "qq"),
            MusicTrackEntity(id = "t_blue_white", title = "青花瓷", artist = "周杰伦", source = "qq")
        )

        // Exact title matches original over accompaniment
        val exactByTitle = MusicIntentDetector.evaluateSearchMatch("稻香", candidates)
        assertEquals("t_original", exactByTitle.exactMatch?.id)
        assertEquals("t_original", exactByTitle.rankedTracks.first().id)

        // Exact artist + title matches cleanly
        val exactByArtistTitle = MusicIntentDetector.evaluateSearchMatch("周杰伦 晴天", candidates)
        assertEquals("t_qingtian", exactByArtistTitle.exactMatch?.id)

        // Fuzzy or misremembered lyrics / typo must NEVER auto-play (exactMatch == null)
        val wrongLyricEval = MusicIntentDetector.evaluateSearchMatch("天青色等烟雨而我在等你", candidates)
        assertNull(wrongLyricEval.exactMatch)
        assertFalse(wrongLyricEval.rankedTracks.isEmpty())

        val typoEval = MusicIntentDetector.evaluateSearchMatch("稻箱", candidates)
        assertNull(typoEval.exactMatch)
        assertFalse(typoEval.rankedTracks.isEmpty())

        // Persistence round-trip + [music_list:...] tag parsing/stripping
        val tmpDir = Files.createTempDirectory("qiyi_music_picks_test").toFile()
        try {
            val store1 = MusicCandidateStore(tmpDir)
            val batchId = store1.saveBatch("天青色等烟雨", candidates)
            assertEquals(4, store1.getBatch(batchId).size)

            val store2 = MusicCandidateStore(tmpDir)
            val reloaded = store2.getBatch(batchId)
            assertEquals(4, reloaded.size)
            assertEquals("t_original", store2.findTrackById("t_original")?.id)

            val reply = "帮你找到这些可能符合的歌曲：\n\n[music_list:$batchId]"
            assertEquals(listOf(batchId), DocumentExporter.extractMusicListBatchIds(reply))
            assertEquals("帮你找到这些可能符合的歌曲：", DocumentExporter.stripActionTagsForDisplay(reply))
            assertTrue(DocumentExporter.MUSIC_LIST_TAG_REGEX.containsMatchIn(reply))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
