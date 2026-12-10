package com.qiyi.companion.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

sealed interface QiYiViewSpec {
    val title: String
    val subtitle: String

    data class TableView(
        override val title: String,
        override val subtitle: String,
        val headers: List<String>,
        val rows: List<List<String>>,
        val highlightColumn: Int = -1
    ) : QiYiViewSpec

    data class CompareOption(
        val name: String,
        val badge: String = "",
        val recommended: Boolean = false,
        val summary: String = "",
        val pros: List<String> = emptyList(),
        val cons: List<String> = emptyList(),
        val verdict: String = ""
    )

    data class CompareView(
        override val title: String,
        override val subtitle: String,
        val items: List<CompareOption>
    ) : QiYiViewSpec

    data class ChartSeries(
        val name: String,
        val values: List<Double>,
        val colorKey: String = ""
    )

    data class ChartView(
        override val title: String,
        override val subtitle: String,
        val chartType: String, // "bar" | "line" | "donut" | "progress"
        val unit: String = "",
        val labels: List<String>,
        val series: List<ChartSeries>
    ) : QiYiViewSpec

    data class MetricItem(
        val label: String,
        val value: String,
        val unit: String = "",
        val delta: String = "",
        val trend: String = "flat", // "up" | "down" | "flat"
        val accent: String = "bamboo"
    )

    data class MetricsView(
        override val title: String,
        override val subtitle: String,
        val items: List<MetricItem>
    ) : QiYiViewSpec

    data class TimelineStep(
        val time: String = "",
        val title: String,
        val detail: String = "",
        val status: String = "pending" // "done" | "active" | "pending"
    )

    data class TimelineView(
        override val title: String,
        override val subtitle: String,
        val steps: List<TimelineStep>
    ) : QiYiViewSpec

    data class StyledCardView(
        override val title: String,
        override val subtitle: String,
        val badge: String = "",
        val accent: String = "bamboo", // "bamboo" | "gold" | "cinnabar" | "ink"
        val font: String = "serif", // "serif" | "sans" | "mono"
        val layout: String = "banner", // "banner" | "quote" | "kv" | "steps"
        val body: String = "",
        val items: List<Pair<String, String>> = emptyList()
    ) : QiYiViewSpec
}

/**
 * Pure-Kotlin fault-tolerant parser for `qiyi-view` declarative JSON visualizations.
 */
object QiYiViewSpecParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(rawJson: String): QiYiViewSpec? {
        val clean = rawJson.trim()
        if (clean.isEmpty()) return null
        val root = runCatching { json.parseToJsonElement(clean).jsonObject }.getOrNull() ?: return null
        val type = root.str("type").lowercase(Locale.US)
        val title = root.str("title")
        val subtitle = root.str("subtitle")
        return when (type) {
            "table" -> parseTable(root, title, subtitle)
            "compare", "comparison" -> parseCompare(root, title, subtitle)
            "chart", "bar", "line", "donut", "pie", "progress" -> parseChart(root, type, title, subtitle)
            "metrics", "kpi" -> parseMetrics(root, title, subtitle)
            "timeline", "steps" -> parseTimeline(root, title, subtitle)
            "card", "styled_card", "quote", "banner" -> parseCard(root, type, title, subtitle)
            else -> null
        }
    }

    private fun parseTable(root: JsonObject, title: String, subtitle: String): QiYiViewSpec.TableView? {
        val headers = root.strList("headers").ifEmpty { root.strList("columns") }
        val rowsArr = root["rows"] as? JsonArray ?: return null
        val rows = rowsArr.mapNotNull { rowEl ->
            val arr = rowEl as? JsonArray ?: return@mapNotNull null
            arr.map { cell -> cellText(cell) }
        }
        if (headers.isEmpty() && rows.isEmpty()) return null
        val highlight = root["highlight_column"]?.jsonPrimitive?.intOrNull
            ?: root["highlightColumn"]?.jsonPrimitive?.intOrNull
            ?: -1
        return QiYiViewSpec.TableView(
            title = title,
            subtitle = subtitle,
            headers = headers,
            rows = rows,
            highlightColumn = highlight
        )
    }

    private fun parseCompare(root: JsonObject, title: String, subtitle: String): QiYiViewSpec.CompareView? {
        val arr = (root["items"] ?: root["options"]) as? JsonArray ?: return null
        val options = arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val name = obj.str("name").ifEmpty { obj.str("title") }
            if (name.isEmpty()) return@mapNotNull null
            QiYiViewSpec.CompareOption(
                name = name,
                badge = obj.str("badge"),
                recommended = obj["recommended"]?.jsonPrimitive?.booleanOrNull == true,
                summary = obj.str("summary"),
                pros = obj.strList("pros"),
                cons = obj.strList("cons"),
                verdict = obj.str("verdict")
            )
        }
        if (options.isEmpty()) return null
        return QiYiViewSpec.CompareView(title = title, subtitle = subtitle, items = options.take(6))
    }

    private fun parseChart(root: JsonObject, rawType: String, title: String, subtitle: String): QiYiViewSpec.ChartView? {
        val explicitChartType = root.str("chart_type").ifEmpty { root.str("chartType") }.lowercase(Locale.US)
        val normalizedType = when (explicitChartType.ifEmpty { rawType }) {
            "line" -> "line"
            "pie", "donut" -> "donut"
            "progress" -> "progress"
            else -> "bar"
        }
        val labels = root.strList("labels").toMutableList()
        val seriesList = mutableListOf<QiYiViewSpec.ChartSeries>()

        val seriesArr = root["series"] as? JsonArray
        if (seriesArr != null) {
            for (el in seriesArr) {
                val obj = el as? JsonObject ?: continue
                val values = (obj["values"] ?: obj["data"])?.let { it as? JsonArray }
                    ?.mapNotNull { v -> v.jsonPrimitive.doubleOrNull }
                    .orEmpty()
                if (values.isNotEmpty()) {
                    seriesList.add(
                        QiYiViewSpec.ChartSeries(
                            name = obj.str("name").ifEmpty { "数值" },
                            values = values,
                            colorKey = obj.str("color")
                        )
                    )
                }
            }
        }

        // Shorthand support: `data: [{"label": "A", "value": 42}, ...]` or `values: [10, 20]`
        if (seriesList.isEmpty()) {
            val dataArr = root["data"] as? JsonArray
            if (dataArr != null) {
                val vals = mutableListOf<Double>()
                for (el in dataArr) {
                    val obj = el as? JsonObject ?: continue
                    val v = obj["value"]?.jsonPrimitive?.doubleOrNull ?: continue
                    val lbl = obj.str("label").ifEmpty { obj.str("name") }
                    if (lbl.isNotEmpty()) labels.add(lbl)
                    vals.add(v)
                }
                if (vals.isNotEmpty()) {
                    seriesList.add(QiYiViewSpec.ChartSeries(name = title.ifEmpty { "数值" }, values = vals))
                }
            } else {
                val vals = (root["values"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.doubleOrNull }.orEmpty()
                if (vals.isNotEmpty()) {
                    seriesList.add(QiYiViewSpec.ChartSeries(name = title.ifEmpty { "数值" }, values = vals))
                }
            }
        }

        if (seriesList.isEmpty()) return null
        val maxLen = seriesList.maxOf { it.values.size }
        while (labels.size < maxLen) labels.add("#${labels.size + 1}")
        return QiYiViewSpec.ChartView(
            title = title,
            subtitle = subtitle,
            chartType = normalizedType,
            unit = root.str("unit"),
            labels = labels.take(maxLen),
            series = seriesList.take(4)
        )
    }

    private fun parseMetrics(root: JsonObject, title: String, subtitle: String): QiYiViewSpec.MetricsView? {
        val arr = (root["items"] ?: root["metrics"]) as? JsonArray ?: return null
        val items = arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val label = obj.str("label").ifEmpty { obj.str("name") }
            val value = cellText(obj["value"])
            if (label.isEmpty() || value.isEmpty()) return@mapNotNull null
            QiYiViewSpec.MetricItem(
                label = label,
                value = value,
                unit = obj.str("unit"),
                delta = obj.str("delta"),
                trend = obj.str("trend").lowercase(Locale.US).ifEmpty { "flat" },
                accent = obj.str("accent").lowercase(Locale.US).ifEmpty { "bamboo" }
            )
        }
        if (items.isEmpty()) return null
        return QiYiViewSpec.MetricsView(title = title, subtitle = subtitle, items = items.take(8))
    }

    private fun parseTimeline(root: JsonObject, title: String, subtitle: String): QiYiViewSpec.TimelineView? {
        val arr = (root["steps"] ?: root["items"]) as? JsonArray ?: return null
        val steps = arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val t = obj.str("title").ifEmpty { obj.str("label") }
            if (t.isEmpty()) return@mapNotNull null
            QiYiViewSpec.TimelineStep(
                time = obj.str("time").ifEmpty { obj.str("date") },
                title = t,
                detail = obj.str("detail").ifEmpty { obj.str("description") },
                status = obj.str("status").lowercase(Locale.US).ifEmpty { "pending" }
            )
        }
        if (steps.isEmpty()) return null
        return QiYiViewSpec.TimelineView(title = title, subtitle = subtitle, steps = steps.take(12))
    }

    private fun parseCard(root: JsonObject, rawType: String, title: String, subtitle: String): QiYiViewSpec.StyledCardView? {
        val body = root.str("body").ifEmpty { root.str("content") }
        val items = (root["items"] as? JsonArray)?.mapNotNull { el ->
            when (el) {
                is JsonObject -> {
                    val k = el.str("label").ifEmpty { el.str("key") }
                    val v = el.str("value").ifEmpty { el.str("text") }
                    if (k.isNotEmpty() || v.isNotEmpty()) k to v else null
                }
                is JsonPrimitive -> "" to el.content
                else -> null
            }
        }.orEmpty()
        if (title.isEmpty() && body.isEmpty() && items.isEmpty()) return null
        val layout = root.str("layout").lowercase(Locale.US).ifEmpty {
            when (rawType) {
                "quote" -> "quote"
                else -> if (items.isNotEmpty() && items.all { it.first.isNotEmpty() }) "kv" else if (items.isNotEmpty()) "steps" else "banner"
            }
        }
        return QiYiViewSpec.StyledCardView(
            title = title,
            subtitle = subtitle,
            badge = root.str("badge"),
            accent = root.str("accent").lowercase(Locale.US).ifEmpty { "bamboo" },
            font = root.str("font").lowercase(Locale.US).ifEmpty { "serif" },
            layout = layout,
            body = body,
            items = items.take(12)
        )
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.strList(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { cellText(it).takeIf { s -> s.isNotEmpty() } }.orEmpty()

    private fun cellText(el: JsonElement?): String = when (el) {
        null -> ""
        is JsonPrimitive -> el.content.trim()
        else -> el.toString().trim()
    }
}

@Composable
fun QiYiRichViewCard(
    spec: QiYiViewSpec,
    onCopyText: ((String, String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var fullscreen by remember { mutableStateOf(false) }

    RichViewSurfaceContent(
        spec = spec,
        onCopyText = onCopyText,
        onExpandFullscreen = { fullscreen = true },
        isFullscreen = false,
        modifier = modifier
    )

    if (fullscreen) {
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val garden = LocalGardenColors.current
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = garden.paper
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = spec.title.ifBlank { "可视化视图" },
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium,
                            color = garden.ink,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        IconButton(onClick = { fullscreen = false }) {
                            Icon(Icons.Default.Close, contentDescription = "关闭全屏", tint = garden.ink)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                    ) {
                        RichViewSurfaceContent(
                            spec = spec,
                            onCopyText = onCopyText,
                            onExpandFullscreen = null,
                            isFullscreen = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RichViewSurfaceContent(
    spec: QiYiViewSpec,
    onCopyText: ((String, String) -> Unit)?,
    onExpandFullscreen: (() -> Unit)?,
    isFullscreen: Boolean,
    modifier: Modifier = Modifier
) {
    val garden = LocalGardenColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = IosSquircleShape(16.dp),
        color = garden.paperCard,
        border = BorderStroke(0.8.dp, garden.lineSoft)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (spec.title.isNotBlank() || onExpandFullscreen != null || (spec is QiYiViewSpec.TableView && onCopyText != null)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (spec.title.isNotBlank()) {
                            Text(
                                text = spec.title,
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = garden.ink
                            )
                        }
                        if (spec.subtitle.isNotBlank()) {
                            Text(
                                text = spec.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (spec is QiYiViewSpec.TableView && onCopyText != null) {
                            RichMiniActionPill(Icons.Default.ContentCopy, "CSV") {
                                onCopyText(
                                    GardenMarkdownParser.formatTableAsCsv(spec.headers, spec.rows),
                                    "已复制表格 CSV"
                                )
                            }
                        }
                        if (onExpandFullscreen != null) {
                            RichMiniActionPill(Icons.Default.OpenInFull, "全屏") {
                                onExpandFullscreen()
                            }
                        }
                    }
                }
            }

            when (spec) {
                is QiYiViewSpec.TableView -> RenderEnhancedTable(spec)
                is QiYiViewSpec.CompareView -> RenderCompareCards(spec)
                is QiYiViewSpec.ChartView -> RenderNativeChart(spec, isFullscreen)
                is QiYiViewSpec.MetricsView -> RenderMetricsGrid(spec)
                is QiYiViewSpec.TimelineView -> RenderTimeline(spec)
                is QiYiViewSpec.StyledCardView -> RenderStyledCard(spec)
            }
        }
    }
}

@Composable
private fun RichMiniActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val garden = LocalGardenColors.current
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = garden.paper,
        border = BorderStroke(0.6.dp, garden.lineSoft)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(12.dp), tint = garden.muted)
            Text(label, style = MaterialTheme.typography.labelSmall, color = garden.muted)
        }
    }
}

@Composable
private fun RenderEnhancedTable(spec: QiYiViewSpec.TableView) {
    val garden = LocalGardenColors.current
    val colCount = maxOf(spec.headers.size, spec.rows.maxOfOrNull { it.size } ?: 0)
    if (colCount == 0) return

    val colWidths = remember(spec.headers, spec.rows) {
        (0 until colCount).map { col ->
            val maxChars = maxOf(
                spec.headers.getOrNull(col)?.length ?: 0,
                spec.rows.maxOfOrNull { it.getOrNull(col)?.length ?: 0 } ?: 0
            )
            when {
                maxChars <= 5 -> 76.dp
                maxChars <= 10 -> 110.dp
                maxChars <= 18 -> 148.dp
                else -> 186.dp
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(garden.paper)
            .horizontalScroll(rememberScrollState())
    ) {
        if (spec.headers.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .background(garden.paperDeep.copy(alpha = 0.85f))
                    .padding(vertical = 8.dp, horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (c in 0 until colCount) {
                    val isHi = c == spec.highlightColumn
                    val label = spec.headers.getOrNull(c).orEmpty()
                    Row(
                        modifier = Modifier
                            .width(colWidths[c])
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        if (isHi) {
                            Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(12.dp), tint = garden.gold)
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isHi) garden.bambooDark else garden.ink
                        )
                    }
                }
            }
            HorizontalDivider(color = garden.lineSoft, thickness = 0.7.dp)
        }

        spec.rows.forEachIndexed { rowIdx, row ->
            val rowBg = if (rowIdx % 2 == 1) garden.paperDeep.copy(alpha = 0.35f) else Color.Transparent
            Row(
                modifier = Modifier
                    .background(rowBg)
                    .padding(vertical = 7.dp, horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (c in 0 until colCount) {
                    val isHi = c == spec.highlightColumn
                    val cell = row.getOrNull(c).orEmpty()
                    Box(
                        modifier = Modifier
                            .width(colWidths[c])
                            .background(if (isHi) garden.bambooSoft.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        val pillColor = statusBadgeColor(cell, garden)
                        if (pillColor != null) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = pillColor.first
                            ) {
                                Text(
                                    text = cell,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = pillColor.second,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        } else {
                            Text(
                                text = cell,
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                                fontWeight = if (c == 0 || isHi) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isHi) garden.ink else garden.text
                            )
                        }
                    }
                }
            }
            if (rowIdx < spec.rows.lastIndex) {
                HorizontalDivider(color = garden.lineSoft.copy(alpha = 0.55f), thickness = 0.5.dp)
            }
        }
    }
}

private fun statusBadgeColor(cell: String, garden: GardenExtraColors): Pair<Color, Color>? {
    val clean = cell.trim()
    if (clean.length > 8) return null
    return when {
        clean in setOf("推荐", "强烈推荐", "优秀", "支持", "已完成", "通过", "高性价比", "低风险") ->
            garden.bambooSoft to garden.bambooDark
        clean in setOf("中等", "一般", "进行中", "可选", "中风险", "待确认", "需权衡") ->
            garden.goldSoft to garden.ink
        clean in setOf("不推荐", "高风险", "不支持", "失败", "警告", "较差") ->
            garden.cinnabarSoft to garden.cinnabar
        else -> null
    }
}

@Composable
private fun RenderCompareCards(spec: QiYiViewSpec.CompareView) {
    val garden = LocalGardenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        spec.items.forEach { opt ->
            Surface(
                modifier = Modifier.width(238.dp),
                shape = RoundedCornerShape(14.dp),
                color = if (opt.recommended) garden.bambooSoft.copy(alpha = 0.5f) else garden.paper,
                border = BorderStroke(
                    if (opt.recommended) 1.2.dp else 0.7.dp,
                    if (opt.recommended) garden.bamboo else garden.lineSoft
                )
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = opt.name,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.5.sp,
                            color = garden.ink,
                            modifier = Modifier.weight(1f)
                        )
                        val badgeText = opt.badge.ifBlank { if (opt.recommended) "⭐ 推荐" else "" }
                        if (badgeText.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (opt.recommended) garden.goldSoft else garden.paperDeep
                            ) {
                                Text(
                                    text = badgeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = garden.ink,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    if (opt.summary.isNotBlank()) {
                        Text(
                            text = opt.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = garden.text
                        )
                    }
                    if (opt.pros.isNotEmpty()) {
                        opt.pros.forEach { pro ->
                            Text(
                                text = "✓ $pro",
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                                color = garden.bambooDark
                            )
                        }
                    }
                    if (opt.cons.isNotEmpty()) {
                        opt.cons.forEach { con ->
                            Text(
                                text = "✕ $con",
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                                color = garden.cinnabar
                            )
                        }
                    }
                    if (opt.verdict.isNotBlank()) {
                        HorizontalDivider(color = garden.lineSoft, thickness = 0.5.dp)
                        Text(
                            text = opt.verdict,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = garden.ink
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderNativeChart(spec: QiYiViewSpec.ChartView, isFullscreen: Boolean) {
    val garden = LocalGardenColors.current
    val palette = listOf(garden.bamboo, garden.gold, garden.cinnabar, garden.ink, garden.bambooDark, garden.muted)

    when (spec.chartType) {
        "progress" -> {
            val s = spec.series.first()
            val maxVal = max(s.values.maxOrNull() ?: 1.0, 1.0)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                spec.labels.forEachIndexed { idx, label ->
                    val v = s.values.getOrElse(idx) { 0.0 }
                    val frac = (v / maxVal).coerceIn(0.0, 1.0).toFloat()
                    val barColor = palette[idx % palette.size]
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(label, style = MaterialTheme.typography.labelMedium, color = garden.ink)
                            Text(
                                "${formatChartNum(v)}${spec.unit}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = garden.ink
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(garden.paperDeep)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(frac)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(barColor)
                            )
                        }
                    }
                }
            }
        }

        "donut" -> {
            val s = spec.series.first()
            val total = s.values.sumOf { max(0.0, it) }.coerceAtLeast(0.0001)
            val chartSize = if (isFullscreen) 170.dp else 132.dp
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier.size(chartSize),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                        var startAngle = -90f
                        val strokeW = size.minDimension * 0.22f
                        s.values.forEachIndexed { idx, rawVal ->
                            val sweep = ((max(0.0, rawVal) / total) * 360.0).toFloat()
                            if (sweep > 0.5f) {
                                drawArc(
                                    color = palette[idx % palette.size],
                                    startAngle = startAngle,
                                    sweepAngle = sweep - 1.5f,
                                    useCenter = false,
                                    style = Stroke(width = strokeW, cap = StrokeCap.Butt)
                                )
                                startAngle += sweep
                            }
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = formatChartNum(total),
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = garden.ink
                        )
                        if (spec.unit.isNotBlank()) {
                            Text(spec.unit, style = MaterialTheme.typography.labelSmall, color = garden.muted)
                        }
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    spec.labels.forEachIndexed { idx, label ->
                        val v = max(0.0, s.values.getOrElse(idx) { 0.0 })
                        val pct = (v / total * 100.0)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(palette[idx % palette.size])
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${formatChartNum(v)}${spec.unit} (${"%.0f".format(Locale.US, pct)}%)",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = garden.muted
                            )
                        }
                    }
                }
            }
        }

        "line" -> {
            val allVals = spec.series.flatMap { it.values }
            val minV = minOf(0.0, allVals.minOrNull() ?: 0.0)
            val maxV = max(allVals.maxOrNull() ?: 1.0, minV + 1.0)
            val range = maxV - minV
            val chartHeight = if (isFullscreen) 220.dp else 160.dp

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (spec.series.size > 1) {
                    ChartLegendRow(spec.series, palette)
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(chartHeight)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    val gridColor = garden.lineSoft
                    for (g in 0..3) {
                        val y = size.height * g / 3f
                        drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    }
                    val count = spec.labels.size.coerceAtLeast(1)
                    spec.series.forEachIndexed { sIdx, series ->
                        val color = palette[sIdx % palette.size]
                        val path = Path()
                        series.values.forEachIndexed { i, v ->
                            val x = if (count == 1) size.width / 2f else size.width * i / (count - 1).toFloat()
                            val y = size.height - ((v - minV) / range).toFloat().coerceIn(0f, 1f) * size.height
                            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        drawPath(
                            path = path,
                            color = color,
                            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                        series.values.forEachIndexed { i, v ->
                            val x = if (count == 1) size.width / 2f else size.width * i / (count - 1).toFloat()
                            val y = size.height - ((v - minV) / range).toFloat().coerceIn(0f, 1f) * size.height
                            drawCircle(color = garden.paperCard, radius = 4.5.dp.toPx(), center = Offset(x, y))
                            drawCircle(color = color, radius = 3.dp.toPx(), center = Offset(x, y))
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    spec.labels.forEach { lbl ->
                        Text(
                            text = lbl.take(8),
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        else -> { // "bar"
            val allVals = spec.series.flatMap { it.values }
            val maxV = max(allVals.maxOfOrNull { abs(it) } ?: 1.0, 0.0001)
            val useHorizontal = spec.labels.size > 6 || spec.labels.any { it.length > 6 }
            if (useHorizontal && spec.series.size == 1) {
                val s = spec.series.first()
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    spec.labels.forEachIndexed { idx, label ->
                        val v = s.values.getOrElse(idx) { 0.0 }
                        val frac = (abs(v) / maxV).toFloat().coerceIn(0.03f, 1f)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(74.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(14.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(garden.paperDeep.copy(alpha = 0.65f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(frac)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(palette[idx % palette.size])
                                )
                            }
                            Text(
                                text = "${formatChartNum(v)}${spec.unit}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = garden.ink,
                                modifier = Modifier.width(52.dp),
                                textAlign = TextAlign.End
                            )
                        }
                    }
                }
            } else {
                val chartHeight = if (isFullscreen) 220.dp else 156.dp
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (spec.series.size > 1) {
                        ChartLegendRow(spec.series, palette)
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(chartHeight)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        val gridColor = garden.lineSoft
                        for (g in 0..3) {
                            val y = size.height * g / 3f
                            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                        }
                        val groupCount = spec.labels.size.coerceAtLeast(1)
                        val seriesCount = spec.series.size.coerceAtLeast(1)
                        val groupWidth = size.width / groupCount
                        val barWidth = (groupWidth * 0.62f / seriesCount).coerceAtMost(28.dp.toPx())
                        val groupUsedWidth = barWidth * seriesCount + (seriesCount - 1) * 3.dp.toPx()

                        for (g in 0 until groupCount) {
                            val startX = g * groupWidth + (groupWidth - groupUsedWidth) / 2f
                            spec.series.forEachIndexed { sIdx, series ->
                                val v = max(0.0, series.values.getOrElse(g) { 0.0 })
                                val barH = ((v / maxV).toFloat().coerceIn(0f, 1f) * size.height).coerceAtLeast(2.dp.toPx())
                                val x = startX + sIdx * (barWidth + 3.dp.toPx())
                                drawRoundRect(
                                    color = if (seriesCount == 1) palette[g % palette.size] else palette[sIdx % palette.size],
                                    topLeft = Offset(x, size.height - barH),
                                    size = Size(barWidth, barH),
                                    cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        spec.labels.forEachIndexed { idx, lbl ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.weight(1f)
                            ) {
                                if (spec.series.size == 1) {
                                    Text(
                                        text = "${formatChartNum(spec.series[0].values.getOrElse(idx) { 0.0 })}${spec.unit}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = garden.ink,
                                        maxLines = 1
                                    )
                                }
                                Text(
                                    text = lbl.take(6),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartLegendRow(series: List<QiYiViewSpec.ChartSeries>, palette: List<Color>) {
    val garden = LocalGardenColors.current
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        series.forEachIndexed { idx, s ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(palette[idx % palette.size])
                )
                Text(s.name, style = MaterialTheme.typography.labelSmall, color = garden.muted)
            }
        }
    }
}

@Composable
private fun RenderMetricsGrid(spec: QiYiViewSpec.MetricsView) {
    val garden = LocalGardenColors.current
    val rows = spec.items.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { item ->
                    val accentColor = resolveAccentColor(item.accent, garden)
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        color = garden.paper,
                        border = BorderStroke(0.6.dp, garden.lineSoft)
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(item.label, style = MaterialTheme.typography.labelSmall, color = garden.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = item.value,
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 20.sp,
                                    color = accentColor
                                )
                                if (item.unit.isNotBlank()) {
                                    Text(
                                        text = item.unit,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = garden.muted,
                                        modifier = Modifier.padding(bottom = 2.dp)
                                    )
                                }
                            }
                            if (item.delta.isNotBlank()) {
                                val deltaColor = when (item.trend) {
                                    "up" -> garden.bambooDark
                                    "down" -> garden.cinnabar
                                    else -> garden.muted
                                }
                                val prefix = when (item.trend) {
                                    "up" -> "▲ "
                                    "down" -> "▼ "
                                    else -> ""
                                }
                                Text(
                                    text = "$prefix${item.delta}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = deltaColor
                                )
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun RenderTimeline(spec: QiYiViewSpec.TimelineView) {
    val garden = LocalGardenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        spec.steps.forEachIndexed { idx, step ->
            val dotColor = when (step.status) {
                "done" -> garden.bamboo
                "active" -> garden.gold
                else -> garden.line
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(22.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                        contentAlignment = Alignment.Center
                    ) {
                        if (step.status == "done") {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(9.dp), tint = Color.White)
                        }
                    }
                    if (idx < spec.steps.lastIndex) {
                        Box(
                            modifier = Modifier
                                .width(1.5.dp)
                                .weight(1f)
                                .background(garden.lineSoft)
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(bottom = if (idx < spec.steps.lastIndex) 10.dp else 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (step.time.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = garden.paperDeep
                            ) {
                                Text(
                                    text = step.time,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                        Text(
                            text = step.title,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = garden.ink
                        )
                    }
                    if (step.detail.isNotBlank()) {
                        Text(
                            text = step.detail,
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                            color = garden.muted
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderStyledCard(spec: QiYiViewSpec.StyledCardView) {
    val garden = LocalGardenColors.current
    val accentColor = resolveAccentColor(spec.accent, garden)
    val accentSoft = resolveAccentSoft(spec.accent, garden)
    val fontFamily = when (spec.font) {
        "sans" -> FontFamily.SansSerif
        "mono" -> FontFamily.Monospace
        else -> FontFamily.Serif
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = accentSoft.copy(alpha = 0.55f),
        border = BorderStroke(0.8.dp, accentColor.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (spec.badge.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = garden.paperCard,
                    border = BorderStroke(0.6.dp, accentColor.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = spec.badge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            if (spec.body.isNotBlank()) {
                Text(
                    text = spec.body,
                    fontFamily = fontFamily,
                    fontSize = if (spec.layout == "quote") 15.5.sp else 14.5.sp,
                    lineHeight = 23.sp,
                    color = garden.ink
                )
            }
            if (spec.items.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    spec.items.forEachIndexed { idx, (k, v) ->
                        if (spec.layout == "kv" && k.isNotBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = k,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = garden.muted,
                                    modifier = Modifier.width(96.dp)
                                )
                                Text(
                                    text = v,
                                    fontFamily = fontFamily,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = garden.ink,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "${idx + 1}.",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = accentColor
                                )
                                Text(
                                    text = if (k.isNotBlank()) "$k：$v" else v,
                                    fontFamily = fontFamily,
                                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                                    color = garden.ink,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun resolveAccentColor(key: String, garden: GardenExtraColors): Color = when (key) {
    "gold" -> garden.gold
    "cinnabar", "red" -> garden.cinnabar
    "ink" -> garden.ink
    else -> garden.bamboo
}

private fun resolveAccentSoft(key: String, garden: GardenExtraColors): Color = when (key) {
    "gold" -> garden.goldSoft
    "cinnabar", "red" -> garden.cinnabarSoft
    "ink" -> garden.paperDeep
    else -> garden.bambooSoft
}

private fun formatChartNum(v: Double): String {
    val asLong = v.toLong()
    return if (abs(v - asLong.toDouble()) < 1e-6) asLong.toString()
    else String.format(Locale.US, "%.1f", v)
}
