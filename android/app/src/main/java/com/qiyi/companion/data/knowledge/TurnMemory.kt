package com.qiyi.companion.data.knowledge

import com.qiyi.companion.data.QiYiRepository
import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MessageEntity

/** Automatic recall is narrower than an explicit memory_search request. */
object TurnMemory {
    private val fillers = setOf(
        "我的", "我是", "我想", "我在", "我有", "我会", "我很", "喜欢", "想要", "可以", "最近",
        "今天", "明天", "昨天", "以前", "上次", "还是", "想去", "需要", "这个", "那个", "一下",
        "什么", "怎么", "帮我", "用户", "自己", "一个", "一些", "时候", "知道", "记得", "推荐",
        "the", "to", "in", "this", "and", "of", "is", "my", "me", "it", "for", "you", "that"
    )
    private val continuation = Regex(
        """^(那|那我|所以|嗯|好)?(然后呢?|后来呢?|接下来呢?|怎么办|该怎么办|怎么准备|还有呢?|继续(说说|说|聊)?|再说说|具体点|详细说说|这件事呢?|呢|怎么样了?|怎么做|要注意什么|结果呢|what next|go on)[呀呢吗吧啊？?。！!，, ]*$""",
        RegexOption.IGNORE_CASE
    )
    private val ignore = Regex("""^(你好|您好|早安|早上好|晚安|嗨|在吗|在不在|谢谢|好的?|嗯+|哈哈+|hi|hello|ok)[呀啊吗呢！!？?。 ]*$""", RegexOption.IGNORE_CASE)
    private val past = Regex("上次|之前|以前|曾经|过去|还记得|当时|回顾")
    private val whitespace = Regex("""[\s，。！？、,.!?]+""")

    // Only bridge explicit requests to a small set of saved preferences.
    private val preferenceTopics = listOf(
        Regex("吃什么|点菜|晚餐|午餐|早餐|餐厅|外卖|菜谱") to Regex("口味|忌口|素食|吃素|吃辣|清淡|过敏|不吃|香菜"),
        Regex("放首|听歌|听什么歌|音乐|歌单") to Regex("音乐|歌曲|听歌|民谣|摇滚|古典乐|爵士|纯音乐"),
        Regex("去哪玩|去哪儿玩|旅行|旅游|景点|行程|去哪逛") to Regex("旅行|景点|旅游|人多|人少|安静|徒步|爬山")
    )

    private fun terms(text: String) = KnowledgeEngine.tokenize(text.take(600))
        .filterTo(mutableSetOf()) { it.length >= 2 && it !in fillers }

    private fun normalized(text: String) = text.lowercase().replace(whitespace, "")

    fun recall(
        query: String,
        history: List<MessageEntity>,
        candidates: List<MemoryEntity>,
        personaId: String,
        now: Long = System.currentTimeMillis()
    ): List<MemoryHit> {
        val clean = QiYiRepository.stripAttachmentBlocks(query).trim()
        if (clean.isEmpty() || ignore.matches(clean) || clean == "请阅读我附带的文件并给出简明总结。") return emptyList()
        val followUp = continuation.matches(clean)
        val topic = if (followUp) {
            // The newest user message is already in Room. Never borrow the assistant's guesses.
            history.asReversed().asSequence().filter { it.role == "user" }.drop(1)
                .map { QiYiRepository.stripAttachmentBlocks(it.content) }
                .take(2).firstOrNull { it.isNotBlank() && !continuation.matches(it) && !ignore.matches(it) }
                ?: return emptyList()
        } else clean
        val tokens = terms(topic)
        val preferences = preferenceTopics.filter { it.first.containsMatchIn(topic) }
        val eligible = candidates.filter { it.personaId == null || it.personaId == personaId }
        val pinned = eligible.filter { it.isPinned }.map { normalized(it.content) }.toSet()
        return eligible.asSequence().filter { !it.isPinned && it.content.isNotBlank() }
            .filter { normalized(it.content) !in pinned }
            .mapNotNull { memory ->
                val days = (now - memory.updatedAt).coerceAtLeast(0) / 86_400_000L
                val transient = memory.category == "plan" || memory.category == "event"
                if (transient && days > 30 && !past.containsMatchIn(topic)) return@mapNotNull null
                val overlap = terms(memory.content).count { it in tokens }
                val relatedPreference = memory.category in setOf("preference", "habit") &&
                    preferences.any { it.second.containsMatchIn(memory.content) }
                if (overlap == 0 && !relatedPreference) return@mapNotNull null
                val relevance = overlap.coerceAtMost(6) * 3.0 + if (relatedPreference) 2.0 else 0.0
                val recency = 1.0 / (1.0 + days / 14.0)
                MemoryHit(memory, relevance + recency + memory.importance.coerceIn(1, 5) * 0.15)
            }
            .sortedWith(compareByDescending<MemoryHit> { it.score }.thenByDescending { it.memory.updatedAt }.thenBy { it.memory.id })
            .distinctBy { normalized(it.memory.content) }
            .take(if (followUp) 1 else 3)
            .toList()
    }
}
