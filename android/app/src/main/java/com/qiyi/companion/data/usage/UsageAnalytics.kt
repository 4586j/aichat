package com.qiyi.companion.data.usage

import com.qiyi.companion.data.db.UsageRecordEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

enum class UsageTimeRange(val label: String, val days: Int) {
    DAY_1("24小时", 1),
    DAY_7("7天", 7),
    DAY_30("30天", 30),
    DAY_90("90天", 90)
}

enum class UsageMetricMode(val label: String) {
    TOKENS("Token"),
    COST("费用")
}

data class ModelUsageSlice(
    val model: String,
    val totalTokens: Long,
    val promptTokens: Long,
    val cachedPromptTokens: Long,
    val completionTokens: Long,
    val requestCount: Int,
    val sessionCount: Int,
    val sharePercent: Double,
    val cacheHitPercent: Double,
    val estimatedCostUsd: Double
)

data class DailyUsagePoint(
    val dateLabel: String,
    val totalTokens: Long,
    val promptTokens: Long,
    val completionTokens: Long,
    val estimatedCostUsd: Double
)

data class UsageDashboardSnapshot(
    val totalTokens: Long,
    val promptTokens: Long,
    val cachedPromptTokens: Long,
    val completionTokens: Long,
    val reasoningTokens: Long,
    val requestCount: Int,
    val sessionCount: Int,
    val providerCount: Int,
    val estimatedCount: Int,
    val avgDurationSec: Double,
    val cacheHitPercent: Double,
    val outputSharePercent: Double,
    val estimatedCostUsd: Double,
    val estimatedCacheSavingsUsd: Double,
    val modelSlices: List<ModelUsageSlice>,
    val dailySeries: List<DailyUsagePoint>
)

/**
 * Pure-Kotlin deterministic token estimator, cost calculator, and multi-dimensional analytics engine
 * aligned with PC `lib/usage.mjs`.
 */
object UsageAnalytics {

    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd", Locale.US)

    private class ModelAcc(
        val model: String,
        val inPrice: Double,
        val outPrice: Double
    ) {
        var totalTokens = 0L
        var promptTokens = 0L
        var cachedPromptTokens = 0L
        var completionTokens = 0L
        var requestCount = 0
        val sessions = HashSet<String>(64)
    }

    fun estimateTextTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            val code = ch.code
            if (code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF || code in 0x3000..0x303F || code in 0xFF00..0xFFEF) {
                cjk++
            } else {
                other++
            }
        }
        return ceil(cjk * 1.45 + other * 0.28).toInt().coerceAtLeast(1)
    }

    /**
     * Returns default (input$/1M, output$/1M) USD pricing by model name when user hasn't set custom pricing.
     */
    fun resolvePricingPer1M(
        model: String,
        customInputPer1M: Double = 0.0,
        customOutputPer1M: Double = 0.0
    ): Pair<Double, Double> {
        if (customInputPer1M > 0.0 || customOutputPer1M > 0.0) {
            return customInputPer1M.coerceAtLeast(0.0) to customOutputPer1M.coerceAtLeast(0.0)
        }
        val m = model.lowercase(Locale.US)
        return when {
            m.contains("deepseek-reasoner") || m.contains("r1") -> 0.55 to 2.19
            m.contains("deepseek") -> 0.27 to 1.10
            m.contains("gemini-2.5-flash") || m.contains("flash") -> 0.15 to 0.60
            m.contains("gemini-2.5-pro") || m.contains("gemini-pro") -> 1.25 to 10.0
            m.contains("gpt-4o-mini") -> 0.15 to 0.60
            m.contains("gpt-4o") -> 2.50 to 10.0
            m.contains("claude") && m.contains("haiku") -> 0.80 to 4.00
            m.contains("claude") -> 3.00 to 15.0
            m.contains("qwen") -> 0.30 to 0.90
            m.contains("kimi") || m.contains("moonshot") -> 0.60 to 2.40
            else -> 0.50 to 1.50
        }
    }

    fun computeCostAndSavings(
        model: String,
        promptTokens: Long,
        cachedPromptTokens: Long,
        completionTokens: Long,
        customInputPer1M: Double = 0.0,
        customOutputPer1M: Double = 0.0
    ): Pair<Double, Double> {
        val (inPrice, outPrice) = resolvePricingPer1M(model, customInputPer1M, customOutputPer1M)
        val safePrompt = promptTokens.coerceAtLeast(0L)
        val safeComp = completionTokens.coerceAtLeast(0L)
        val cached = cachedPromptTokens.coerceIn(0L, safePrompt)
        val uncached = (safePrompt - cached).coerceAtLeast(0L)
        // Cached prompt tokens typically cost ~10% of normal input tokens
        val cost = (uncached * inPrice + cached * inPrice * 0.1 + safeComp * outPrice) / 1_000_000.0
        val savings = (cached * inPrice * 0.9) / 1_000_000.0
        return cost.coerceAtLeast(0.0) to savings.coerceAtLeast(0.0)
    }

    fun aggregate(
        allRecords: List<UsageRecordEntity>,
        range: UsageTimeRange,
        conversationFilter: String? = null,
        customInputPer1M: Double = 0.0,
        customOutputPer1M: Double = 0.0,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): UsageDashboardSnapshot {
        val cutoffMs = nowMs - range.days * 86_400_000L
        val filterConv = conversationFilter?.takeIf { it.isNotBlank() }

        // Precompute exact zone-aware bucket boundaries once (<=16 Instant conversions instead of O(N))
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val bucketDays = when (range) {
            UsageTimeRange.DAY_1, UsageTimeRange.DAY_7 -> 7
            UsageTimeRange.DAY_30, UsageTimeRange.DAY_90 -> 15
        }
        val dayStep = when (range) {
            UsageTimeRange.DAY_1, UsageTimeRange.DAY_7 -> 1
            UsageTimeRange.DAY_30 -> 2
            UsageTimeRange.DAY_90 -> 6
        }
        val bucketEdgesMs = LongArray(bucketDays + 1)
        val bucketLabels = Array(bucketDays) { "" }
        for (i in 0 until bucketDays) {
            val endDay = today.minusDays(((bucketDays - 1 - i) * dayStep).toLong())
            val startDay = endDay.minusDays((dayStep - 1).toLong())
            bucketEdgesMs[i] = startDay.atStartOfDay(zoneId).toInstant().toEpochMilli()
            bucketLabels[i] = endDay.format(DATE_FMT)
        }
        bucketEdgesMs[bucketDays] = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val firstEdge = bucketEdgesMs[0]
        val lastEdge = bucketEdgesMs[bucketDays]
        val approxBucketMs = dayStep * 86_400_000L

        val bucketTotal = LongArray(bucketDays)
        val bucketPrompt = LongArray(bucketDays)
        val bucketComp = LongArray(bucketDays)
        val bucketCost = DoubleArray(bucketDays)

        val hasCustomPricing = customInputPer1M > 0.0 || customOutputPer1M > 0.0
        val customIn = customInputPer1M.coerceAtLeast(0.0)
        val customOut = customOutputPer1M.coerceAtLeast(0.0)
        val modelAccs = HashMap<String, ModelAcc>(16)
        val allSessions = HashSet<String>(128)

        var totalTok = 0L
        var promptTok = 0L
        var cachedTok = 0L
        var completionTok = 0L
        var reasoningTok = 0L
        var reqCount = 0
        var providerCnt = 0
        var timedCount = 0
        var timedSumMs = 0L

        for (i in allRecords.indices) {
            val rec = allRecords[i]
            val ts = rec.createdAt
            if (ts < cutoffMs) continue
            val convId = rec.conversationId
            if (filterConv != null && convId != filterConv) continue

            reqCount++
            val tTok = rec.totalTokens.toLong()
            val pTok = rec.promptTokens.toLong()
            val cTok = rec.cachedPromptTokens.toLong()
            val compTok = rec.completionTokens.toLong()
            totalTok += tTok
            promptTok += pTok
            cachedTok += cTok
            completionTok += compTok
            reasoningTok += rec.reasoningTokens.toLong()

            val hasConv = convId.isNotEmpty() && (!convId[0].isWhitespace() || convId.isNotBlank())
            if (hasConv) allSessions.add(convId)
            if (rec.source == "provider") providerCnt++
            if (rec.durationMs > 0L) {
                timedCount++
                timedSumMs += rec.durationMs
            }

            val rawModel = rec.model
            var acc = modelAccs[rawModel]
            if (acc == null) {
                val modelKey = rawModel.ifBlank { "默认模型" }
                acc = modelAccs[modelKey]
                if (acc == null) {
                    val (inP, outP) = if (hasCustomPricing) customIn to customOut else resolvePricingPer1M(rawModel, 0.0, 0.0)
                    acc = ModelAcc(modelKey, inP, outP)
                    modelAccs[modelKey] = acc
                }
            }
            acc.totalTokens += tTok
            acc.promptTokens += pTok
            acc.cachedPromptTokens += cTok
            acc.completionTokens += compTok
            acc.requestCount++
            if (hasConv) acc.sessions.add(convId)

            if (ts >= firstEdge && ts < lastEdge) {
                var b = ((ts - firstEdge) / approxBucketMs).toInt().coerceIn(0, bucketDays - 1)
                while (b > 0 && ts < bucketEdgesMs[b]) b--
                while (b + 1 < bucketDays && ts >= bucketEdgesMs[b + 1]) b++
                bucketTotal[b] += tTok
                bucketPrompt[b] += pTok
                bucketComp[b] += compTok
                val safePrompt = if (pTok > 0L) pTok else 0L
                val safeComp = if (compTok > 0L) compTok else 0L
                val cached = when {
                    cTok <= 0L -> 0L
                    cTok >= safePrompt -> safePrompt
                    else -> cTok
                }
                val uncached = safePrompt - cached
                val rowCost = (uncached * acc.inPrice + cached * acc.inPrice * 0.1 + safeComp * acc.outPrice) * 1e-6
                if (rowCost > 0.0) bucketCost[b] += rowCost
            }
        }

        val sessCount = allSessions.size
        val estCnt = reqCount - providerCnt
        val avgSec = if (timedCount == 0) 0.0 else (timedSumMs.toDouble() / timedCount) / 1000.0
        val cacheHitPct = if (promptTok > 0L) (cachedTok.toDouble() / promptTok.toDouble() * 100.0).coerceIn(0.0, 100.0) else 0.0
        val outputSharePct = if (totalTok > 0L) (completionTok.toDouble() / totalTok.toDouble() * 100.0).coerceIn(0.0, 100.0) else 0.0

        var totalCost = 0.0
        var totalSavings = 0.0

        val slices = ArrayList<ModelUsageSlice>(modelAccs.size)
        for (acc in modelAccs.values) {
            val (c, s) = computeCostAndSavings(
                acc.model,
                acc.promptTokens,
                acc.cachedPromptTokens,
                acc.completionTokens,
                customInputPer1M,
                customOutputPer1M
            )
            totalCost += c
            totalSavings += s
            slices.add(
                ModelUsageSlice(
                    model = acc.model,
                    totalTokens = acc.totalTokens,
                    promptTokens = acc.promptTokens,
                    cachedPromptTokens = acc.cachedPromptTokens,
                    completionTokens = acc.completionTokens,
                    requestCount = acc.requestCount,
                    sessionCount = acc.sessions.size,
                    sharePercent = if (totalTok > 0L) acc.totalTokens.toDouble() / totalTok.toDouble() * 100.0 else 0.0,
                    cacheHitPercent = if (acc.promptTokens > 0L) (acc.cachedPromptTokens.toDouble() / acc.promptTokens.toDouble() * 100.0).coerceIn(0.0, 100.0) else 0.0,
                    estimatedCostUsd = c
                )
            )
        }
        slices.sortByDescending { it.totalTokens }

        val dailySeries = List(bucketDays) { i ->
            DailyUsagePoint(
                dateLabel = bucketLabels[i],
                totalTokens = bucketTotal[i],
                promptTokens = bucketPrompt[i],
                completionTokens = bucketComp[i],
                estimatedCostUsd = bucketCost[i]
            )
        }

        return UsageDashboardSnapshot(
            totalTokens = totalTok,
            promptTokens = promptTok,
            cachedPromptTokens = cachedTok,
            completionTokens = completionTok,
            reasoningTokens = reasoningTok,
            requestCount = reqCount,
            sessionCount = sessCount,
            providerCount = providerCnt,
            estimatedCount = estCnt,
            avgDurationSec = avgSec,
            cacheHitPercent = cacheHitPct,
            outputSharePercent = outputSharePct,
            estimatedCostUsd = totalCost,
            estimatedCacheSavingsUsd = totalSavings,
            modelSlices = slices,
            dailySeries = dailySeries
        )
    }

    fun formatCompactTokens(n: Long): String = when {
        n >= 1_000_000L -> String.format(Locale.US, "%.2fM", n / 1_000_000.0)
        n >= 1_000L -> String.format(Locale.US, "%.1fK", n / 1_000.0)
        else -> "$n"
    }

    fun formatUsd(usd: Double): String = when {
        usd <= 0.0 -> "$0.00"
        usd < 0.01 -> String.format(Locale.US, "$%.4f", usd)
        else -> String.format(Locale.US, "$%.2f", usd)
    }
}
