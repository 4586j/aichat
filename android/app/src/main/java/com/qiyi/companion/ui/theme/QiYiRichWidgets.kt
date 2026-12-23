package com.qiyi.companion.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.net.URI
import java.util.Locale

data class QiYiWidgetBadge(val text: String, val tone: String = "neutral")

data class QiYiFormOption(
    val label: String,
    val value: String,
    val description: String = "",
    val checked: Boolean = false
)

data class QiYiFormField(
    val id: String,
    val label: String,
    val type: String, // "radio" | "checkbox" | "textarea"
    val placeholder: String = "",
    val defaultValue: String = "",
    val options: List<QiYiFormOption> = emptyList()
)

data class QiYiFormSpec(
    val title: String = "",
    val description: String = "",
    val submitLabel: String = "继续",
    val fields: List<QiYiFormField>
)

data class QiYiCardHero(val value: String, val label: String = "")
data class QiYiCardMetric(val value: String, val label: String)
data class QiYiCardRow(val label: String, val value: String, val tone: String = "")
data class QiYiCardAction(val label: String, val url: String)

data class QiYiCardSpec(
    val title: String = "",
    val subtitle: String = "",
    val badge: QiYiWidgetBadge? = null,
    val hero: QiYiCardHero? = null,
    val metrics: List<QiYiCardMetric> = emptyList(),
    val rows: List<QiYiCardRow> = emptyList(),
    val note: String = "",
    val actions: List<QiYiCardAction> = emptyList()
)

data class QiYiStatusItem(
    val status: String, // "ok" | "fail" | "warn" | "info"
    val title: String,
    val description: String = "",
    val meta: String = ""
)

data class QiYiStatusSpec(
    val title: String = "",
    val summary: String = "",
    val badge: QiYiWidgetBadge? = null,
    val items: List<QiYiStatusItem>,
    val note: String = ""
)

object QiYiRichWidgetsParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val svgTitleRegex = Regex("""<title\b[^>]*>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE)
    private val bannedTags = listOf("script", "foreignobject", "iframe", "object", "embed", "link", "meta", "style", "audio", "video", "image")
    private val eventAttrRegex = Regex("""\s+on[a-z0-9_-]+\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)""", RegexOption.IGNORE_CASE)
    private val refAttrRegex = Regex("""\s+((?:xlink:)?href|src|data|action|formaction)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)
    private val urlFnRegex = Regex("""url\(\s*(?:"([^"]*)"|'([^']*)'|([^)]*))\s*\)""", RegexOption.IGNORE_CASE)
    private val safeFragRegex = Regex("""^#[a-zA-Z0-9._:-]+$""")

    fun isSafeHttpUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 2048) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.US)
            (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun sanitizeInlineSvg(raw: String): String? {
        val input = raw.trim()
        if (input.isEmpty() || input.length > 200_000) return null
        var s = input
            .replace(Regex("""<\?xml[\s\S]*?\?>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<!DOCTYPE[\s\S]*?>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<!ENTITY[\s\S]*?>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<!--[\s\S]*?-->"""), "")

        val start = Regex("""<svg[\s>]""", RegexOption.IGNORE_CASE).find(s)?.range?.first ?: return null
        val end = s.lowercase(Locale.US).lastIndexOf("</svg>")
        if (end < start) return null
        s = s.substring(start, end + 6).trim()

        for (tag in bannedTags) {
            val paired = Regex("""<\s*$tag\b[\s\S]*?<\s*/\s*$tag\s*>""", RegexOption.IGNORE_CASE)
            val single = Regex("""<\s*$tag\b[^>]*\/?>""", RegexOption.IGNORE_CASE)
            s = paired.replace(s, "")
            s = single.replace(s, "")
        }

        s = eventAttrRegex.replace(s, "")
        s = refAttrRegex.replace(s) { m ->
            val attr = m.groupValues[1]
            val value = m.groupValues[2].ifEmpty { m.groupValues[3] }.ifEmpty { m.groupValues[4] }.trim()
            if (attr.endsWith("href", ignoreCase = true) && safeFragRegex.matches(value)) {
                " $attr=\"$value\""
            } else {
                ""
            }
        }
        s = urlFnRegex.replace(s) { m ->
            val value = m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] }.trim()
            if (safeFragRegex.matches(value)) "url($value)" else "none"
        }

        val rootRegex = Regex("""^<svg\b([^>]*)>""", RegexOption.IGNORE_CASE)
        val rootMatch = rootRegex.find(s)
        if (rootMatch != null) {
            val attrs = rootMatch.groupValues[1]
            if (!Regex("""\bxmlns\s*=""", RegexOption.IGNORE_CASE).containsMatchIn(attrs)) {
                s = s.replaceRange(rootMatch.range, "<svg xmlns=\"http://www.w3.org/2000/svg\"$attrs>")
            }
        }
        return s
    }

    fun extractSvgTitle(safeSvg: String): String {
        val raw = svgTitleRegex.find(safeSvg)?.groupValues?.getOrNull(1)
            ?.replace(Regex("""\s+"""), " ")?.trim().orEmpty()
        return raw.ifEmpty { "示意图" }.take(60)
    }

    fun wrapSvgAsHtmlDocument(safeSvg: String): String {
        val title = extractSvgTitle(safeSvg)
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        return """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8">
              <title>$title</title>
              <style>
                html, body { margin: 0; padding: 10px; background: #fbfbf7; display: flex; align-items: center; justify-content: center; }
                svg { display: block; width: 100%; max-width: 100%; height: auto; }
              </style>
            </head>
            <body>$safeSvg</body>
            </html>
        """.trimIndent()
    }

    private fun parseObject(raw: String): JsonObject? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return try {
            json.parseToJsonElement(trimmed) as? JsonObject
        } catch (_: Exception) {
            null
        }
    }

    private fun JsonObject.str(key: String): String {
        val el = this[key] as? JsonPrimitive ?: return ""
        return el.contentOrNull?.trim().orEmpty()
    }

    private fun JsonElement?.asBadge(): QiYiWidgetBadge? = when (this) {
        is JsonPrimitive -> this.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { QiYiWidgetBadge(it, "neutral") }
        is JsonObject -> {
            val text = this.str("text")
            if (text.isEmpty()) null else QiYiWidgetBadge(text, normalizeTone(this.str("tone")))
        }
        else -> null
    }

    private fun normalizeTone(tone: String): String = when (tone.lowercase(Locale.US)) {
        "success", "ok", "pass", "passed", "free" -> "success"
        "warning", "warn", "caution" -> "warning"
        "danger", "error", "fail", "failed" -> "danger"
        "info" -> "info"
        else -> "neutral"
    }

    private fun normalizeStatus(status: String): String = when (status.lowercase(Locale.US)) {
        "ok", "success", "pass", "passed", "true" -> "ok"
        "fail", "failed", "error", "danger", "false" -> "fail"
        "warn", "warning", "pending", "skip", "skipped" -> "warn"
        else -> "info"
    }

    fun parseForm(raw: String): QiYiFormSpec? {
        val obj = parseObject(raw) ?: return null
        val fieldsArr = obj["fields"] as? JsonArray ?: return null
        val fields = fieldsArr.take(8).mapIndexedNotNull { idx, el ->
            val f = el as? JsonObject ?: return@mapIndexedNotNull null
            val label = f.str("label").ifEmpty { f.str("question") }
            if (label.isEmpty()) return@mapIndexedNotNull null
            val rawType = f.str("type").lowercase(Locale.US)
            val type = when (rawType) {
                "checkbox", "multi" -> "checkbox"
                "textarea", "text" -> "textarea"
                else -> "radio"
            }
            val id = f.str("id").ifEmpty { "field-$idx" }
            if (type == "textarea") {
                return@mapIndexedNotNull QiYiFormField(
                    id = id,
                    label = label,
                    type = type,
                    placeholder = f.str("placeholder").ifEmpty { "请输入内容…" }.take(120),
                    defaultValue = f.str("defaultValue").take(1000)
                )
            }
            val optsArr = f["options"] as? JsonArray ?: return@mapIndexedNotNull null
            val opts = optsArr.take(10).mapNotNull { o ->
                when (o) {
                    is JsonPrimitive -> {
                        val l = o.contentOrNull?.trim().orEmpty()
                        if (l.isEmpty()) null else QiYiFormOption(label = l, value = l)
                    }
                    is JsonObject -> {
                        val l = o.str("label").ifEmpty { o.str("value") }
                        if (l.isEmpty()) null else QiYiFormOption(
                            label = l,
                            value = o.str("value").ifEmpty { l },
                            description = o.str("description"),
                            checked = (o["checked"] as? JsonPrimitive)?.booleanOrNull == true
                        )
                    }
                    else -> null
                }
            }
            if (opts.isEmpty()) return@mapIndexedNotNull null
            val normalizedOpts = if (type == "radio" && opts.none { it.checked }) {
                opts.mapIndexed { oIdx, item -> if (oIdx == 0) item.copy(checked = true) else item }
            } else opts
            QiYiFormField(id = id, label = label, type = type, options = normalizedOpts)
        }
        if (fields.isEmpty()) return null
        return QiYiFormSpec(
            title = obj.str("title"),
            description = obj.str("description"),
            submitLabel = obj.str("submitLabel").ifEmpty { "继续" }.take(40),
            fields = fields
        )
    }

    fun parseCard(raw: String): QiYiCardSpec? {
        val obj = parseObject(raw) ?: return null
        val title = obj.str("title")
        val heroObj = obj["hero"] as? JsonObject
        val hero = heroObj?.str("value")?.takeIf { it.isNotEmpty() }?.let {
            QiYiCardHero(it, heroObj.str("label"))
        }
        val metrics = (obj["metrics"] as? JsonArray)?.take(8)?.mapNotNull { m ->
            val mo = m as? JsonObject ?: return@mapNotNull null
            val v = mo.str("value")
            val l = mo.str("label")
            if (v.isEmpty() && l.isEmpty()) null else QiYiCardMetric(v, l)
        }.orEmpty()
        val rows = (obj["rows"] as? JsonArray)?.take(16)?.mapNotNull { r ->
            val ro = r as? JsonObject ?: return@mapNotNull null
            val l = ro.str("label")
            val v = ro.str("value")
            if (l.isEmpty() && v.isEmpty()) null else QiYiCardRow(l, v, normalizeTone(ro.str("tone")))
        }.orEmpty()
        if (title.isEmpty() && hero == null && metrics.isEmpty() && rows.isEmpty()) return null
        val actions = (obj["actions"] as? JsonArray)?.take(3)?.mapNotNull { a ->
            val ao = a as? JsonObject ?: return@mapNotNull null
            val label = ao.str("label")
            val url = ao.str("url")
            if (label.isNotEmpty() && isSafeHttpUrl(url)) QiYiCardAction(label, url) else null
        }.orEmpty()
        return QiYiCardSpec(
            title = title,
            subtitle = obj.str("subtitle"),
            badge = obj["badge"].asBadge(),
            hero = hero,
            metrics = metrics,
            rows = rows,
            note = obj.str("note"),
            actions = actions
        )
    }

    fun parseStatus(raw: String): QiYiStatusSpec? {
        val obj = parseObject(raw) ?: return null
        val items = (obj["items"] as? JsonArray)?.take(16)?.mapNotNull { el ->
            val it = el as? JsonObject ?: return@mapNotNull null
            val title = it.str("title").ifEmpty { it.str("label") }
            if (title.isEmpty()) return@mapNotNull null
            QiYiStatusItem(
                status = normalizeStatus(it.str("status")),
                title = title,
                description = it.str("description"),
                meta = it.str("meta")
            )
        }.orEmpty()
        if (items.isEmpty()) return null
        return QiYiStatusSpec(
            title = obj.str("title"),
            summary = obj.str("summary"),
            badge = obj["badge"].asBadge(),
            items = items,
            note = obj.str("note")
        )
    }
}

@Composable
private fun WidgetToneBadge(badge: QiYiWidgetBadge) {
    val garden = LocalGardenColors.current
    val (bg, fg) = when (badge.tone) {
        "success" -> garden.bambooSoft to garden.bambooDark
        "warning" -> garden.goldSoft to garden.ink
        "danger" -> garden.cinnabarSoft to garden.cinnabar
        "info" -> garden.paperDeep to garden.ink
        else -> garden.paperDeep to garden.muted
    }
    Surface(shape = RoundedCornerShape(999.dp), color = bg) {
        Text(
            text = badge.text,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun QiYiFormCard(
    spec: QiYiFormSpec,
    onSubmitForm: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val garden = LocalGardenColors.current
    var submitted by remember(spec) { mutableStateOf(false) }
    val radioState = remember(spec) {
        mutableStateMapOf<String, String>().apply {
            spec.fields.filter { it.type == "radio" }.forEach { f ->
                val initial = f.options.firstOrNull { it.checked } ?: f.options.firstOrNull()
                if (initial != null) put(f.id, initial.value)
            }
        }
    }
    val checkboxState = remember(spec) {
        mutableStateMapOf<String, List<String>>().apply {
            spec.fields.filter { it.type == "checkbox" }.forEach { f ->
                put(f.id, f.options.filter { it.checked }.map { it.value })
            }
        }
    }
    val textState = remember(spec) {
        mutableStateMapOf<String, String>().apply {
            spec.fields.filter { it.type == "textarea" }.forEach { f ->
                put(f.id, f.defaultValue)
            }
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = garden.paperCard,
        border = BorderStroke(0.8.dp, garden.lineSoft)
    ) {
        Column {
            if (spec.title.isNotEmpty() || spec.description.isNotEmpty() || submitted) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (spec.title.isNotEmpty()) {
                            Text(spec.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = garden.ink)
                        }
                        if (spec.description.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(spec.description, fontSize = 12.5.sp, color = garden.muted, lineHeight = 18.sp)
                        }
                    }
                    if (submitted) WidgetToneBadge(QiYiWidgetBadge("已提交", "success"))
                }
            }

            spec.fields.forEachIndexed { idx, field ->
                if (idx > 0) HorizontalDivider(color = garden.lineSoft, thickness = 0.7.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(field.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = garden.ink)
                    when (field.type) {
                        "textarea" -> {
                            OutlinedTextField(
                                value = textState[field.id].orEmpty(),
                                onValueChange = { if (!submitted) textState[field.id] = it },
                                enabled = !submitted,
                                placeholder = { Text(field.placeholder, fontSize = 12.5.sp) },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(9.dp)
                            )
                        }
                        "checkbox" -> {
                            val selected = checkboxState[field.id].orEmpty()
                            field.options.forEach { opt ->
                                val isChecked = opt.value in selected
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(9.dp))
                                        .clickable(enabled = !submitted) {
                                            checkboxState[field.id] = if (isChecked) selected - opt.value else selected + opt.value
                                        },
                                    shape = RoundedCornerShape(9.dp),
                                    color = if (isChecked) garden.bambooSoft.copy(alpha = 0.65f) else Color.Transparent,
                                    border = if (isChecked) BorderStroke(0.8.dp, garden.bamboo) else null
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = isChecked,
                                            enabled = !submitted,
                                            onCheckedChange = { checked ->
                                                checkboxState[field.id] = if (checked) selected + opt.value else selected - opt.value
                                            },
                                            colors = CheckboxDefaults.colors(checkedColor = garden.bamboo),
                                            modifier = Modifier.size(30.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(opt.label, fontSize = 13.5.sp, color = garden.ink)
                                            if (opt.description.isNotEmpty()) {
                                                Text(opt.description, fontSize = 11.5.sp, color = garden.muted)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            val selectedVal = radioState[field.id]
                            field.options.forEach { opt ->
                                val isSelected = selectedVal == opt.value
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(9.dp))
                                        .clickable(enabled = !submitted) { radioState[field.id] = opt.value },
                                    shape = RoundedCornerShape(9.dp),
                                    color = if (isSelected) garden.bambooSoft.copy(alpha = 0.65f) else Color.Transparent,
                                    border = if (isSelected) BorderStroke(0.8.dp, garden.bamboo) else null
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RadioButton(
                                            selected = isSelected,
                                            enabled = !submitted,
                                            onClick = { radioState[field.id] = opt.value },
                                            colors = RadioButtonDefaults.colors(selectedColor = garden.bamboo),
                                            modifier = Modifier.size(30.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(opt.label, fontSize = 13.5.sp, color = garden.ink)
                                            if (opt.description.isNotEmpty()) {
                                                Text(opt.description, fontSize = 11.5.sp, color = garden.muted)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Box(modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp)) {
                Button(
                    onClick = {
                        val parts = spec.fields.mapNotNull { f ->
                            when (f.type) {
                                "textarea" -> textState[f.id]?.trim()?.takeIf { it.isNotEmpty() }?.let { "${f.label}：$it" }
                                "checkbox" -> checkboxState[f.id].orEmpty().takeIf { it.isNotEmpty() }?.let { "${f.label}：${it.joinToString("、")}" }
                                else -> radioState[f.id]?.takeIf { it.isNotEmpty() }?.let { "${f.label}：$it" }
                            }
                        }
                        if (parts.isNotEmpty()) {
                            submitted = true
                            onSubmitForm?.invoke(parts.joinToString("；"))
                        }
                    },
                    enabled = !submitted && onSubmitForm != null,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = garden.bamboo),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (submitted) "已发送选择" else spec.submitLabel,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp
                    )
                }
            }
        }
    }
}

@Composable
fun QiYiSummaryCard(
    spec: QiYiCardSpec,
    modifier: Modifier = Modifier
) {
    val garden = LocalGardenColors.current
    val uriHandler = LocalUriHandler.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = garden.paperCard,
        border = BorderStroke(0.8.dp, garden.lineSoft)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (spec.title.isNotEmpty()) {
                        Text(spec.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = garden.ink)
                    }
                    if (spec.subtitle.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(spec.subtitle, fontSize = 12.sp, color = garden.muted)
                    }
                }
                if (spec.badge != null) WidgetToneBadge(spec.badge)
            }

            if (spec.hero != null) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(spec.hero.value, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = garden.ink)
                    if (spec.hero.label.isNotEmpty()) {
                        Text(spec.hero.label, fontSize = 12.sp, color = garden.muted, modifier = Modifier.padding(bottom = 3.dp))
                    }
                }
            }

            if (spec.metrics.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    spec.metrics.chunked(2).forEach { pair ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { m ->
                                Surface(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(10.dp),
                                    color = garden.paperDeep.copy(alpha = 0.6f),
                                    border = BorderStroke(0.6.dp, garden.lineSoft)
                                ) {
                                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                        Text(m.value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = garden.ink)
                                        Text(m.label, fontSize = 11.sp, color = garden.muted)
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            if (spec.rows.isNotEmpty()) {
                HorizontalDivider(color = garden.lineSoft, thickness = 0.7.dp)
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                    spec.rows.forEachIndexed { idx, row ->
                        if (idx > 0) HorizontalDivider(color = garden.lineSoft, thickness = 0.6.dp)
                        val valueColor = when (row.tone) {
                            "success" -> garden.bambooDark
                            "warning" -> garden.ink
                            "danger" -> garden.cinnabar
                            else -> garden.ink
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(row.label, fontSize = 13.sp, color = garden.muted, modifier = Modifier.weight(1f))
                            Text(row.value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = valueColor)
                        }
                    }
                }
            }

            if (spec.note.isNotEmpty()) {
                HorizontalDivider(color = garden.lineSoft, thickness = 0.7.dp)
                Text(
                    text = spec.note,
                    fontSize = 12.sp,
                    color = garden.muted,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }

            if (spec.actions.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    spec.actions.forEachIndexed { idx, action ->
                        if (idx == 0) {
                            Button(
                                onClick = { runCatching { uriHandler.openUri(action.url) } },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = garden.bamboo),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(action.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { runCatching { uriHandler.openUri(action.url) } },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(action.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun QiYiStatusCard(
    spec: QiYiStatusSpec,
    modifier: Modifier = Modifier
) {
    val garden = LocalGardenColors.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = garden.paperCard,
        border = BorderStroke(0.8.dp, garden.lineSoft)
    ) {
        Column {
            if (spec.title.isNotEmpty() || spec.summary.isNotEmpty() || spec.badge != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (spec.title.isNotEmpty()) {
                            Text(spec.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = garden.ink)
                        }
                        if (spec.summary.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(spec.summary, fontSize = 12.sp, color = garden.muted)
                        }
                    }
                    if (spec.badge != null) WidgetToneBadge(spec.badge)
                }
            }

            spec.items.forEachIndexed { idx, item ->
                if (idx > 0) HorizontalDivider(color = garden.lineSoft, thickness = 0.6.dp)
                val (icon, tint) = when (item.status) {
                    "ok" -> Icons.Default.CheckCircle to garden.bamboo
                    "fail" -> Icons.Default.Cancel to garden.cinnabar
                    "warn" -> Icons.Default.Warning to garden.ink
                    else -> Icons.Default.Info to garden.muted
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(top = 2.dp).size(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(item.title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = garden.ink, modifier = Modifier.weight(1f))
                            if (item.meta.isNotEmpty()) {
                                Text(item.meta, fontSize = 11.5.sp, color = garden.muted)
                            }
                        }
                        if (item.description.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(item.description, fontSize = 12.sp, color = garden.muted, lineHeight = 17.sp)
                        }
                    }
                }
            }

            if (spec.note.isNotEmpty()) {
                HorizontalDivider(color = garden.lineSoft, thickness = 0.7.dp)
                Text(
                    text = spec.note,
                    fontSize = 12.sp,
                    color = garden.muted,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
        }
    }
}
