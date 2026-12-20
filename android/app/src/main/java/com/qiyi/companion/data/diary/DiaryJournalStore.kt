package com.qiyi.companion.data.diary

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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Serializable
data class DiaryEntry(
    val dateKey: String,
    val title: String,
    val mood: String = "宁静",
    val summary: String,
    val highlights: List<String> = emptyList(),
    val messageCount: Int = 0,
    val memoryCount: Int = 0,
    val docCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class HeatmapDayCell(
    val dateKey: String,
    val dayOfMonth: Int,
    /** 0 = no entry, 1 = light, 2 = medium, 3 = rich */
    val level: Int,
    val mood: String = ""
)

/**
 * Local storage & synthesis helpers for 「流光日记 / 每日回响」.
 * Zero Room migrations required: stores up to 365 daily entries in SharedPreferences JSON.
 */
class DiaryJournalStore(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val prefs by lazy { appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val json = QiYiJson.WithDefaults
    private val loadLock = Any()
    @Volatile
    private var loaded = false

    private val _entries = MutableStateFlow<List<DiaryEntry>>(emptyList())
    val entries: StateFlow<List<DiaryEntry>> = _entries.asStateFlow()

    fun ensureLoaded() {
        if (loaded) return
        synchronized(loadLock) {
            if (!loaded) {
                _entries.value = readInternal()
                loaded = true
            }
        }
    }

    fun listEntries(): List<DiaryEntry> {
        ensureLoaded()
        return _entries.value
    }

    fun getByDate(dateKey: String): DiaryEntry? {
        ensureLoaded()
        return _entries.value.firstOrNull { it.dateKey == dateKey }
    }

    fun upsert(entry: DiaryEntry): DiaryEntry {
        ensureLoaded()
        val now = System.currentTimeMillis()
        val existing = getByDate(entry.dateKey)
        val merged = entry.copy(
            title = entry.title.trim().ifEmpty { "${entry.dateKey} · 栖忆回响" }.take(60),
            mood = entry.mood.trim().ifEmpty { "宁静" }.take(12),
            summary = entry.summary.trim().take(4000),
            highlights = entry.highlights.map { it.trim() }.filter { it.isNotEmpty() }.take(8),
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        val updated = (_entries.value.filterNot { it.dateKey == merged.dateKey } + merged)
            .sortedByDescending { it.dateKey }
            .take(365)
        writeInternal(updated)
        return merged
    }

    fun delete(dateKey: String) {
        ensureLoaded()
        val updated = _entries.value.filterNot { it.dateKey == dateKey }
        writeInternal(updated)
    }

    fun mergeEntries(imported: List<DiaryEntry>): Int {
        if (imported.isEmpty()) return 0
        ensureLoaded()
        val byDate = LinkedHashMap<String, DiaryEntry>()
        _entries.value.forEach { byDate[it.dateKey] = it }
        var applied = 0
        for (entry in imported) {
            val key = entry.dateKey.trim()
            if (key.isEmpty()) continue
            val existing = byDate[key]
            val clean = entry.copy(
                dateKey = key,
                title = entry.title.trim().ifEmpty { "$key · 栖忆回响" }.take(60),
                mood = entry.mood.trim().ifEmpty { "宁静" }.take(12),
                summary = entry.summary.trim().take(4000),
                highlights = entry.highlights.map { it.trim() }.filter { it.isNotEmpty() }.take(8),
                createdAt = if (entry.createdAt > 0L) entry.createdAt else (existing?.createdAt ?: System.currentTimeMillis()),
                updatedAt = if (entry.updatedAt > 0L) entry.updatedAt else System.currentTimeMillis()
            )
            byDate[key] = clean
            applied++
        }
        val merged = byDate.values.sortedByDescending { it.dateKey }.take(365)
        writeInternal(merged)
        return applied
    }

    private fun readInternal(): List<DiaryEntry> {
        val raw = prefs.getString(KEY_ENTRIES_JSON, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(DiaryEntry.serializer()), raw)
        }.getOrDefault(emptyList()).sortedByDescending { it.dateKey }
    }

    private fun writeInternal(list: List<DiaryEntry>) {
        val encoded = json.encodeToString(ListSerializer(DiaryEntry.serializer()), list)
        prefs.edit().putString(KEY_ENTRIES_JSON, encoded).apply()
        _entries.value = list
    }

    companion object {
        private const val PREFS_NAME = "qiyi_diary_journal_v1"
        private const val KEY_ENTRIES_JSON = "entries_json"

        val MOOD_OPTIONS = listOf("宁静", "欢喜", "充实", "沉思", "豁然", "微倦")

        fun moodEmoji(mood: String): String = when (mood) {
            "欢喜" -> "✨"
            "充实" -> "🔥"
            "沉思" -> "🍵"
            "豁然" -> "🌤️"
            "微倦" -> "🌙"
            else -> "🌿"
        }

        fun dateKeyFor(epochMs: Long = System.currentTimeMillis()): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            return fmt.format(Date(epochMs))
        }

        fun dayBoundsEpochMs(dateKey: String): Pair<Long, Long> {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val parsed = runCatching { fmt.parse(dateKey) }.getOrNull() ?: Date()
            val cal = Calendar.getInstance().apply {
                time = parsed
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val start = cal.timeInMillis
            cal.add(Calendar.DAY_OF_MONTH, 1)
            return start to cal.timeInMillis
        }

        fun buildHeatmapDays(
            entries: List<DiaryEntry>,
            days: Int = 35,
            endEpochMs: Long = System.currentTimeMillis()
        ): List<HeatmapDayCell> {
            val byDate = entries.associateBy { it.dateKey }
            val cal = Calendar.getInstance().apply {
                timeInMillis = endEpochMs
                set(Calendar.HOUR_OF_DAY, 12)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                add(Calendar.DAY_OF_MONTH, -(days - 1))
            }
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val result = ArrayList<HeatmapDayCell>(days)
            for (i in 0 until days) {
                val key = fmt.format(cal.time)
                val entry = byDate[key]
                val score = if (entry == null) 0 else {
                    val activity = entry.messageCount + entry.memoryCount * 3 + entry.docCount * 4 + entry.highlights.size * 2
                    when {
                        activity >= 14 || entry.summary.length >= 180 -> 3
                        activity >= 5 || entry.summary.length >= 60 -> 2
                        else -> 1
                    }
                }
                result.add(
                    HeatmapDayCell(
                        dateKey = key,
                        dayOfMonth = cal.get(Calendar.DAY_OF_MONTH),
                        level = score,
                        mood = entry?.mood.orEmpty()
                    )
                )
                cal.add(Calendar.DAY_OF_MONTH, 1)
            }
            return result
        }

        fun parseAiDiaryJson(
            rawOutput: String,
            dateKey: String,
            messageCount: Int,
            memoryCount: Int,
            docCount: Int
        ): DiaryEntry {
            val trimmed = rawOutput.trim()
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            if (start >= 0 && end > start) {
                val jsonSlice = trimmed.substring(start, end + 1)
                val obj = runCatching {
                    QiYiJson.Loose.parseToJsonElement(jsonSlice) as? JsonObject
                }.getOrNull()
                if (obj != null) {
                    val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        .ifBlank { "$dateKey · 栖忆回响" }
                    val moodRaw = obj["mood"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val mood = if (moodRaw in MOOD_OPTIONS) moodRaw else "宁静"
                    val summary = obj["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        .ifBlank { trimmed.take(1200) }
                    val highlights = (obj["highlights"] as? JsonArray)
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
                        .orEmpty()
                        .take(6)
                    return DiaryEntry(
                        dateKey = dateKey,
                        title = title,
                        mood = mood,
                        summary = summary,
                        highlights = highlights,
                        messageCount = messageCount,
                        memoryCount = memoryCount,
                        docCount = docCount
                    )
                }
            }
            return DiaryEntry(
                dateKey = dateKey,
                title = "$dateKey · 栖忆回响",
                mood = "宁静",
                summary = trimmed.ifBlank { "今日静水流深，未留多言。" }.take(2000),
                highlights = emptyList(),
                messageCount = messageCount,
                memoryCount = memoryCount,
                docCount = docCount
            )
        }

        fun buildOfflineFallbackEntry(
            dateKey: String,
            userMessageSnippets: List<String>,
            memorySnippets: List<String>,
            docTitles: List<String>
        ): DiaryEntry {
            val highlights = mutableListOf<String>()
            docTitles.take(3).forEach { highlights.add("书阁新藏：《$it》") }
            memorySnippets.take(3).forEach { highlights.add("沉淀记忆：${it.take(40)}") }
            if (highlights.isEmpty()) {
                userMessageSnippets.take(3).forEach { highlights.add("谈及：${it.take(36)}") }
            }
            val total = userMessageSnippets.size + memorySnippets.size + docTitles.size
            val mood = when {
                docTitles.isNotEmpty() || memorySnippets.size >= 2 -> "充实"
                userMessageSnippets.size >= 6 -> "沉思"
                total == 0 -> "宁静"
                else -> "欢喜"
            }
            val summary = if (total == 0) {
                "今日未见对话与新藏，庭院静谧，适合小憩片刻或随手记下一笔心情。"
            } else {
                buildString {
                    append("今日共留下 ${userMessageSnippets.size} 条对话足迹")
                    if (memorySnippets.isNotEmpty()) append("，沉淀了 ${memorySnippets.size} 条长期记忆")
                    if (docTitles.isNotEmpty()) append("，书阁新收录 ${docTitles.size} 篇文档")
                    append("。")
                    userMessageSnippets.firstOrNull()?.let {
                        append("其间聊起「${it.take(48)}」等话题，点滴皆成来日回响。")
                    }
                }
            }
            return DiaryEntry(
                dateKey = dateKey,
                title = "$dateKey · 流光小记",
                mood = mood,
                summary = summary,
                highlights = highlights,
                messageCount = userMessageSnippets.size,
                memoryCount = memorySnippets.size,
                docCount = docTitles.size
            )
        }
    }
}
