package com.qiyi.companion.data.knowledge

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import com.qiyi.companion.data.QiYiJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

@Serializable
data class FlashcardItem(
    val id: String,
    val front: String,
    val back: String,
    val sourceDocId: String = "",
    val sourceTitle: String = "",
    val repetitions: Int = 0,
    val intervalDays: Int = 0,
    val easeFactor: Float = 2.5f,
    val nextReviewAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Local SM-2 Spaced Repetition flashcard store for 「书阁」 knowledge documents.
 * Zero Room migrations: persisted in SharedPreferences JSON.
 */
class FlashcardStore(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val prefs by lazy { appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val json = QiYiJson.WithDefaults
    private val loadLock = Any()
    @Volatile
    private var loaded = false

    private val _cards = MutableStateFlow<List<FlashcardItem>>(emptyList())
    val cards: StateFlow<List<FlashcardItem>> = _cards.asStateFlow()

    fun ensureLoaded() {
        if (loaded) return
        synchronized(loadLock) {
            if (!loaded) {
                _cards.value = readInternal()
                loaded = true
            }
        }
    }

    fun listAll(): List<FlashcardItem> {
        ensureLoaded()
        return _cards.value
    }

    fun addCards(newCards: List<FlashcardItem>): Int {
        if (newCards.isEmpty()) return 0
        ensureLoaded()
        val existingFronts = _cards.value.map { it.front.trim().lowercase() }.toMutableSet()
        val toAdd = mutableListOf<FlashcardItem>()
        for (c in newCards) {
            val f = c.front.trim()
            val b = c.back.trim()
            if (f.isEmpty() || b.isEmpty()) continue
            if (existingFronts.add(f.lowercase())) {
                toAdd.add(c.copy(front = f.take(300), back = b.take(1500)))
            }
        }
        if (toAdd.isEmpty()) return 0
        val merged = (toAdd + _cards.value).take(500)
        writeInternal(merged)
        return toAdd.size
    }

    fun recordReview(cardId: String, quality: Int, nowMs: Long = System.currentTimeMillis()): FlashcardItem? {
        ensureLoaded()
        var updatedCard: FlashcardItem? = null
        val next = _cards.value.map { card ->
            if (card.id == cardId) {
                val reviewed = applySm2Review(card, quality, nowMs)
                updatedCard = reviewed
                reviewed
            } else card
        }
        if (updatedCard != null) writeInternal(next)
        return updatedCard
    }

    fun deleteCard(cardId: String) {
        ensureLoaded()
        writeInternal(_cards.value.filterNot { it.id == cardId })
    }

    private fun readInternal(): List<FlashcardItem> {
        val raw = prefs.getString(KEY_CARDS_JSON, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(FlashcardItem.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun writeInternal(list: List<FlashcardItem>) {
        val encoded = json.encodeToString(ListSerializer(FlashcardItem.serializer()), list)
        prefs.edit().putString(KEY_CARDS_JSON, encoded).apply()
        _cards.value = list
    }

    companion object {
        private const val PREFS_NAME = "qiyi_flashcards_v1"
        private const val KEY_CARDS_JSON = "cards_json"
        private const val DAY_MS = 24L * 60L * 60L * 1000L

        /**
         * Standard SuperMemo-2 (SM-2) interval calculation.
         * quality: 1 = 遗忘, 3 = 困难, 4 = 良好, 5 = 轻松
         */
        fun applySm2Review(
            card: FlashcardItem,
            quality: Int,
            nowMs: Long = System.currentTimeMillis()
        ): FlashcardItem {
            val q = quality.coerceIn(0, 5)
            val newEf = max(
                1.3f,
                card.easeFactor + (0.1f - (5 - q) * (0.08f + (5 - q) * 0.02f))
            )
            return if (q < 3) {
                card.copy(
                    repetitions = 0,
                    intervalDays = 1,
                    easeFactor = newEf,
                    nextReviewAt = nowMs + 10L * 60L * 1000L // retry in 10 minutes
                )
            } else {
                val reps = card.repetitions + 1
                val interval = when (reps) {
                    1 -> 1
                    2 -> 6
                    else -> max(1, (card.intervalDays * newEf).roundToInt())
                }
                card.copy(
                    repetitions = reps,
                    intervalDays = interval,
                    easeFactor = newEf,
                    nextReviewAt = nowMs + interval * DAY_MS
                )
            }
        }

        fun parseAiFlashcardsJson(
            rawOutput: String,
            docId: String,
            docTitle: String
        ): List<FlashcardItem> {
            val trimmed = rawOutput.trim()
            val start = trimmed.indexOf('[')
            val end = trimmed.lastIndexOf(']')
            if (start < 0 || end <= start) return emptyList()
            val arr = runCatching {
                QiYiJson.Loose.parseToJsonElement(trimmed.substring(start, end + 1)) as? JsonArray
            }.getOrNull() ?: return emptyList()

            val out = mutableListOf<FlashcardItem>()
            for (el in arr) {
                val obj = el as? JsonObject ?: continue
                val front = (obj["front"] ?: obj["question"] ?: obj["q"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val back = (obj["back"] ?: obj["answer"] ?: obj["a"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (front.length >= 3 && back.length >= 2) {
                    out.add(
                        FlashcardItem(
                            id = "fc_" + UUID.randomUUID().toString().replace("-", "").take(10),
                            front = front.take(300),
                            back = back.take(1500),
                            sourceDocId = docId,
                            sourceTitle = docTitle,
                            nextReviewAt = 0L
                        )
                    )
                }
                if (out.size >= 10) break
            }
            return out
        }

        fun extractOfflineCardsFromChunks(
            docId: String,
            docTitle: String,
            chunkContents: List<String>
        ): List<FlashcardItem> {
            val out = mutableListOf<FlashcardItem>()
            val sectionRegex = Regex("""^\[章节:\s*([^\]]+)\]""")
            for ((idx, raw) in chunkContents.take(8).withIndex()) {
                val text = raw.trim()
                if (text.length < 24) continue
                val match = sectionRegex.find(text)
                val front = if (match != null) {
                    val heading = match.groupValues[1].trim()
                    "《$docTitle》中关于「$heading」的核心要点是什么？"
                } else {
                    val firstLine = text.lineSequence().firstOrNull { it.trim().length >= 6 }?.trim().orEmpty()
                    "请回顾《$docTitle》片段 #${idx + 1}：「${firstLine.take(32)}…」的主要内容？"
                }
                val body = if (match != null) text.removePrefix(match.value).trim() else text
                out.add(
                    FlashcardItem(
                        id = "fc_" + UUID.randomUUID().toString().replace("-", "").take(10),
                        front = front.take(260),
                        back = body.take(800),
                        sourceDocId = docId,
                        sourceTitle = docTitle,
                        nextReviewAt = 0L
                    )
                )
            }
            return out
        }
    }
}
