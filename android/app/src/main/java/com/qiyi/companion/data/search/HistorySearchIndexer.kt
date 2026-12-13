package com.qiyi.companion.data.search

import java.util.Locale

enum class HistoryTimeRange(val label: String, val durationMs: Long) {
    ALL("全部时间", 0L),
    LAST_7_DAYS("近 7 天", 7L * 24L * 3600L * 1000L),
    LAST_30_DAYS("近 30 天", 30L * 24L * 3600L * 1000L)
}

enum class HistoryRoleFilter(val label: String, val dbRole: String?) {
    ALL("全部发言", null),
    USER("仅我发出", "user"),
    ASSISTANT("仅 AI 回复", "assistant")
}

data class HistorySearchFilter(
    val personaId: String? = null,
    val roleFilter: HistoryRoleFilter = HistoryRoleFilter.ALL,
    val timeRange: HistoryTimeRange = HistoryTimeRange.ALL
)

/**
 * Pure-Kotlin CJK 2-gram + ASCII word tokenizer & query sanitizer for SQLite FTS4
 * (compatible with Android minSdk = 26 where SQLite's built-in trigram tokenizer is unavailable).
 */
object HistorySearchIndexer {
    private const val MAX_INDEX_SOURCE_CHARS = 6_000
    private const val MAX_INDEX_TOKENS = 1_500
    private const val MAX_QUERY_TOKENS = 8
    private val FTS_RESERVED_KEYWORDS = setOf("and", "or", "not", "near")

    private fun isCjk(ch: Char): Boolean {
        val code = ch.code
        return (code in 0x4E00..0x9FFF) ||
            (code in 0x3400..0x4DBF) ||
            (code in 0xF900..0xFAFF)
    }

    private fun isAsciiWordChar(ch: Char): Boolean =
        (ch in 'a'..'z') || (ch in 'A'..'Z') || (ch in '0'..'9') || ch == '_'

    /**
     * Converts raw message text into space-separated FTS4 tokens:
     * - Lowercased ASCII alphanumeric words
     * - Single CJK chars + adjacent CJK 2-grams so both 1-char and multi-char Chinese queries work reliably
     */
    fun buildIndexTokens(cleanText: String): String {
        val source = cleanText.trim().take(MAX_INDEX_SOURCE_CHARS)
        if (source.isEmpty()) return ""
        val tokens = LinkedHashSet<String>()
        val len = source.length
        var i = 0
        while (i < len && tokens.size < MAX_INDEX_TOKENS) {
            val ch = source[i]
            when {
                isAsciiWordChar(ch) -> {
                    val start = i
                    while (i < len && isAsciiWordChar(source[i])) i++
                    val word = source.substring(start, i).lowercase(Locale.US)
                    if (word.isNotEmpty()) tokens.add(word)
                }
                isCjk(ch) -> {
                    val start = i
                    while (i < len && isCjk(source[i])) i++
                    val runLen = i - start
                    for (k in start until i) {
                        if (tokens.size >= MAX_INDEX_TOKENS) break
                        tokens.add(source[k].toString())
                        if (k + 1 < i && tokens.size < MAX_INDEX_TOKENS) {
                            tokens.add(source.substring(k, k + 2))
                        }
                    }
                    if (runLen == 1) {
                        tokens.add(source[start].toString())
                    }
                }
                else -> i++
            }
        }
        return tokens.joinToString(" ")
    }

    /**
     * Builds a safe SQLite FTS4 `MATCH` expression from arbitrary user input.
     * Strips FTS operators and reserved keywords so malformed user punctuation never throws SQLiteException.
     */
    fun buildFtsMatchQuery(rawQuery: String): String? {
        val clean = rawQuery.trim().take(120)
        if (clean.isEmpty()) return null
        val terms = LinkedHashSet<String>()
        val len = clean.length
        var i = 0
        while (i < len && terms.size < MAX_QUERY_TOKENS) {
            val ch = clean[i]
            when {
                isAsciiWordChar(ch) -> {
                    val start = i
                    while (i < len && isAsciiWordChar(clean[i])) i++
                    val word = clean.substring(start, i).lowercase(Locale.US)
                    if (word.isNotEmpty() && word !in FTS_RESERVED_KEYWORDS) {
                        terms.add("$word*")
                    }
                }
                isCjk(ch) -> {
                    val start = i
                    while (i < len && isCjk(clean[i])) i++
                    val runLen = i - start
                    if (runLen == 1) {
                        terms.add(clean[start].toString())
                    } else {
                        for (k in start until (i - 1)) {
                            if (terms.size >= MAX_QUERY_TOKENS) break
                            terms.add(clean.substring(k, k + 2))
                        }
                    }
                }
                else -> i++
            }
        }
        if (terms.isEmpty()) return null
        return terms.joinToString(" ")
    }

    /** Extracts clean display terms used for UI highlighting and snippet centering. */
    fun extractHighlightTerms(rawQuery: String): List<String> {
        val clean = rawQuery.trim()
        if (clean.isEmpty()) return emptyList()
        val parts = clean.split(Regex("""[\s,，。；;]+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return if (parts.isEmpty()) listOf(clean) else parts.take(6)
    }

    /** Builds a compact preview snippet centered around the earliest matched term. */
    fun buildSnippet(cleanText: String, query: String, maxChars: Int = 96): String {
        val compact = cleanText.replace(Regex("""\s+"""), " ").trim()
        if (compact.isEmpty()) return ""
        val lower = compact.lowercase(Locale.US)
        val qLower = query.trim().lowercase(Locale.US)
        val terms = extractHighlightTerms(query).map { it.lowercase(Locale.US) }
        val hitIdx = lower.indexOf(qLower).takeIf { it >= 0 }
            ?: terms.mapNotNull { t -> lower.indexOf(t).takeIf { it >= 0 } }.minOrNull()
            ?: 0
        val lead = (maxChars / 4).coerceAtLeast(16)
        val start = (hitIdx - lead).coerceAtLeast(0)
        val end = (start + maxChars).coerceAtMost(compact.length)
        return buildString {
            if (start > 0) append('…')
            append(compact.substring(start, end))
            if (end < compact.length) append('…')
        }
    }
}
