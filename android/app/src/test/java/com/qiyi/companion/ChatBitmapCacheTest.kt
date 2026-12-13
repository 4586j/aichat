package com.qiyi.companion

import com.qiyi.companion.ui.chat.ChatBitmapCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ChatBitmapCacheTest {

    @Test
    fun computeInSampleSizeDownsamplesByPowersOfTwoSafely() {
        assertEquals(1, ChatBitmapCache.computeInSampleSize(400, 300, 560))
        assertEquals(1, ChatBitmapCache.computeInSampleSize(1000, 800, 560))
        assertEquals(2, ChatBitmapCache.computeInSampleSize(1280, 960, 560))
        assertEquals(4, ChatBitmapCache.computeInSampleSize(4096, 3072, 560))
        assertEquals(16, ChatBitmapCache.computeInSampleSize(4096, 3072, 256))
        assertEquals(8, ChatBitmapCache.computeInSampleSize(3000, 2000, 256))
        assertEquals(1, ChatBitmapCache.computeInSampleSize(0, 0, 256))
        assertEquals(1, ChatBitmapCache.computeInSampleSize(-10, 500, 256))
    }

    @Test
    fun cacheKeySeparatesResolutionSlotsAndFileModifications() {
        val thumbKey = ChatBitmapCache.buildCacheKey("/a/img.jpg", 560, 1000L)
        val fullKey = ChatBitmapCache.buildCacheKey("/a/img.jpg", 2048, 1000L)
        val modifiedKey = ChatBitmapCache.buildCacheKey("/a/img.jpg", 560, 2000L)

        assertNotEquals(thumbKey, fullKey)
        assertNotEquals(thumbKey, modifiedKey)
    }
}
