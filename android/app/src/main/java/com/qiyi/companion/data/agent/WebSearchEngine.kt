package com.qiyi.companion.data.agent

import com.qiyi.companion.data.knowledge.WebClipper
import com.qiyi.companion.data.network.awaitResponse
import com.qiyi.companion.data.prefs.SecurePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import com.qiyi.companion.data.network.QiYiHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String,
    val publishedDate: String = "",
    val source: String = ""
)

/**
 * Built-in Web Search (`web_search`) & Web Fetch (`web_fetch`) engine for Android Agent.
 * Zero extra dependencies: pure OkHttp + kotlinx.serialization.
 * Supports zero-key Bing RSS + DuckDuckGo Lite fallback alongside Tavily, Brave, Bocha & SearXNG.
 */
class WebSearchEngine(
    private val prefs: SecurePreferences? = null,
    private val webClipper: WebClipper = WebClipper(),
    private val httpClient: OkHttpClient = QiYiHttp.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    suspend fun search(
        query: String,
        maxResults: Int = 5,
        timeRange: String = "",
        providerOverride: String? = null,
        endpointOverride: String? = null,
        apiKeyOverride: String? = null
    ): List<WebSearchResult> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        require(cleanQuery.isNotEmpty()) { "搜索关键词不能为空。" }
        val limit = maxResults.coerceIn(1, 10)
        val cfg = prefs?.settings?.value
        val provider = (providerOverride ?: cfg?.webSearchProvider ?: "auto").trim().lowercase(Locale.US)
        if (provider == "disabled") {
            throw IllegalStateException("联网搜索当前已关闭，如需使用请前往「设置 -> 03 推理与工具」开启。")
        }
        val apiKey = apiKeyOverride ?: prefs?.getWebSearchApiKey().orEmpty()
        val endpoint = (endpointOverride ?: cfg?.webSearchEndpoint.orEmpty()).trim().trimEnd('/')

        when (provider) {
            "tavily" -> searchTavily(cleanQuery, limit, timeRange, apiKey)
            "brave" -> searchBrave(cleanQuery, limit, timeRange, apiKey)
            "bocha" -> searchBocha(cleanQuery, limit, timeRange, apiKey)
            "searxng" -> searchSearxng(cleanQuery, limit, endpoint, timeRange)
            else -> {
                if (endpoint.isNotBlank()) {
                    runCatching { searchSearxng(cleanQuery, limit, endpoint, timeRange) }
                        .getOrElse { searchZeroKeyFallback(cleanQuery, limit) }
                } else {
                    searchZeroKeyFallback(cleanQuery, limit)
                }
            }
        }
    }

    suspend fun searchAndFormatForAgent(
        query: String,
        maxResults: Int = 5,
        timeRange: String = ""
    ): String {
        val results = search(query, maxResults, timeRange)
        val cleanRange = timeRange.trim().lowercase(Locale.US)
        val usedZeroKey = results.isNotEmpty() && results.all { it.source == "bing" || it.source == "duckduckgo" }
        val note = if (usedZeroKey && cleanRange.isNotEmpty() && cleanRange != "all") {
            "（提示：当前免配搜索引擎不支持按 time_range=$cleanRange 过滤时间，请自行核对各条结果的发布日期）"
        } else {
            ""
        }
        return formatSearchResultsForAgent(query, results, note)
    }

    suspend fun fetchWebPageForAgent(url: String, maxChars: Int = 12_000): String {
        val clipped = webClipper.clipUrl(url, blockPrivateHosts = true)
        val host = runCatching { URI(clipped.url).host.orEmpty() }.getOrDefault("web")
        val merged = buildString {
            append("网页标题：").append(clipped.title).append('\n')
            append(clipped.content)
        }
        return MobileInstructionInspector.wrapUntrustedDeviceData(
            source = "web_fetch:$host",
            rawContent = merged,
            maxChars = maxChars.coerceIn(1_000, 24_000)
        )
    }

    private suspend fun searchZeroKeyFallback(query: String, limit: Int): List<WebSearchResult> {
        val bing = try {
            searchBingRss(query, limit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
        if (bing.isNotEmpty()) return bing
        val ddg = try {
            searchDuckDuckGoLite(query, limit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
        if (ddg.isNotEmpty()) return ddg
        throw IllegalStateException("免配默认搜索引擎暂未返回结果（网络受限或触发验证），可在设置中改配 Tavily / Brave / 博查 / 自建 SearXNG 接口。")
    }

    private suspend fun searchBingRss(query: String, limit: Int): List<WebSearchResult> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val body = executeGet("https://www.bing.com/search?q=$enc&format=rss")
        return parseBingRss(body, limit)
    }

    private suspend fun searchDuckDuckGoLite(query: String, limit: Int): List<WebSearchResult> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val body = executeGet("https://html.duckduckgo.com/html/?q=$enc")
        return parseDuckDuckGoHtml(body, limit)
    }

    private suspend fun searchTavily(query: String, limit: Int, timeRange: String, apiKey: String): List<WebSearchResult> {
        require(apiKey.isNotBlank()) { "已选择 Tavily 搜索引擎，请先在「设置」填写 Tavily API Key。" }
        val payload = buildJsonObject {
            put("api_key", apiKey.trim())
            put("query", query)
            put("max_results", limit)
            put("search_depth", "basic")
            if (timeRange in setOf("day", "week", "month", "year")) put("topic", "general")
        }.toString()
        val body = executePostJson("https://api.tavily.com/search", payload, emptyMap())
        return parseTavilyResponse(body, limit)
    }

    private suspend fun searchBrave(query: String, limit: Int, timeRange: String, apiKey: String): List<WebSearchResult> {
        require(apiKey.isNotBlank()) { "已选择 Brave 搜索引擎，请先在「设置」填写 Brave API Key。" }
        val enc = URLEncoder.encode(query, "UTF-8")
        val freshness = when (timeRange.lowercase(Locale.US)) {
            "day" -> "&freshness=pd"
            "week" -> "&freshness=pw"
            "month" -> "&freshness=pm"
            "year" -> "&freshness=py"
            else -> ""
        }
        val body = executeGet(
            "https://api.search.brave.com/res/v1/web/search?q=$enc&count=$limit$freshness",
            mapOf("X-Subscription-Token" to apiKey.trim(), "Accept" to "application/json")
        )
        return parseBraveResponse(body, limit)
    }

    private suspend fun searchBocha(query: String, limit: Int, timeRange: String, apiKey: String): List<WebSearchResult> {
        require(apiKey.isNotBlank()) { "已选择博查 Bocha 搜索引擎，请先在「设置」填写 API Key。" }
        val freshness = when (timeRange.lowercase(Locale.US)) {
            "day" -> "oneDay"
            "week" -> "oneWeek"
            "month" -> "oneMonth"
            "year" -> "oneYear"
            else -> "noLimit"
        }
        val payload = buildJsonObject {
            put("query", query)
            put("freshness", freshness)
            put("summary", true)
            put("count", limit)
        }.toString()
        val body = executePostJson(
            "https://api.bochaai.com/v1/web-search",
            payload,
            mapOf("Authorization" to "Bearer ${apiKey.trim()}")
        )
        return parseBochaResponse(body, limit)
    }

    private suspend fun searchSearxng(
        query: String,
        limit: Int,
        endpoint: String,
        timeRange: String = ""
    ): List<WebSearchResult> {
        val base = endpoint.trim().trimEnd('/')
        require(base.startsWith("https://", true) || base.startsWith("http://", true)) {
            "SearXNG 地址请以 https:// 或 http:// 开头。"
        }
        val enc = URLEncoder.encode(query, "UTF-8")
        val tr = timeRange.trim().lowercase(Locale.US).takeIf { it in setOf("day", "week", "month", "year") }
        val rangeSuffix = if (tr != null) "&time_range=$tr" else ""
        val body = executeGet("$base/search?q=$enc&format=json$rangeSuffix", mapOf("Accept" to "application/json"))
        return parseSearxngResponse(body, limit)
    }

    private suspend fun executeGet(url: String, headers: Map<String, String> = emptyMap()): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 QiYiSearch/1.0")
            .get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        val call = httpClient.newCall(builder.build())
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { runCatching { call.cancel() } }
        return try {
            call.awaitResponse().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("搜索请求失败（HTTP ${resp.code}）：${raw.take(200)}")
                raw
            }
        } catch (err: IOException) {
            if (call.isCanceled()) throw CancellationException("搜索已取消", err)
            throw err
        } finally {
            cancelHandle.dispose()
        }
    }

    private suspend fun executePostJson(url: String, bodyJson: String, headers: Map<String, String>): String {
        val builder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .post(bodyJson.toRequestBody(JSON_MEDIA))
        headers.forEach { (k, v) -> builder.header(k, v) }
        val call = httpClient.newCall(builder.build())
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { runCatching { call.cancel() } }
        return try {
            call.awaitResponse().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("搜索接口返回 HTTP ${resp.code}：${raw.take(240)}")
                raw
            }
        } catch (err: IOException) {
            if (call.isCanceled()) throw CancellationException("搜索已取消", err)
            throw err
        } finally {
            cancelHandle.dispose()
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val json = com.qiyi.companion.data.QiYiJson.Loose

        private val ITEM_REGEX = Regex("""<item\b[^>]*>([\s\S]*?)</item>""", RegexOption.IGNORE_CASE)
        private val DDG_LINK_REGEX = Regex(
            """<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>""",
            RegexOption.IGNORE_CASE
        )
        private val DDG_SNIPPET_REGEX = Regex(
            """class="[^"]*result__snippet[^"]*"[^>]*>([\s\S]*?)</(?:a|div|span)>""",
            RegexOption.IGNORE_CASE
        )

        fun toolDefinitions(): JsonArray = buildJsonArray {
            add(buildJsonObject {
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", "web_search")
                    put("description", "实时联网搜索全网资讯、新闻、文档与事实信息，返回标题、摘要与原始 URL。建议配合 web_fetch 精读重点页面。")
                    put("parameters", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            put("query", buildJsonObject { put("type", "string"); put("description", "精准检索词，中英文皆可") })
                            put("max_results", buildJsonObject { put("type", "integer"); put("description", "返回条数 1~10，默认 5") })
                            put("time_range", buildJsonObject {
                                put("type", "string")
                                put("enum", buildJsonArray {
                                    add(JsonPrimitive("all")); add(JsonPrimitive("day"))
                                    add(JsonPrimitive("week")); add(JsonPrimitive("month")); add(JsonPrimitive("year"))
                                })
                                put("description", "时效筛选，默认 all")
                            })
                        })
                        put("required", buildJsonArray { add(JsonPrimitive("query")) })
                    })
                })
            })
            add(buildJsonObject {
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", "web_fetch")
                    put("description", "抓取并提取指定 http:// 或 https:// 网页的正文内容（只读），常用于精读搜索结果或用户贴出的链接。")
                    put("parameters", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            put("url", buildJsonObject { put("type", "string"); put("description", "完整网页 URL") })
                            put("max_chars", buildJsonObject { put("type", "integer"); put("description", "最多返回字符数，默认 12000") })
                        })
                        put("required", buildJsonArray { add(JsonPrimitive("url")) })
                    })
                })
            })
        }

        fun formatSearchResultsForAgent(
            query: String,
            results: List<WebSearchResult>,
            note: String = ""
        ): String {
            if (results.isEmpty()) {
                return "未检索到与「$query」相关的网页结果。"
            }
            val body = buildString {
                append("联网搜索「").append(query).append("」共返回 ").append(results.size).append(" 条结果")
                if (note.isNotBlank()) append(" ").append(note)
                append("：\n\n")
                results.forEachIndexed { idx, item ->
                    append("[").append(idx + 1).append("] ").append(item.title).append('\n')
                    append("链接：").append(item.url).append('\n')
                    if (item.publishedDate.isNotBlank()) append("时间：").append(item.publishedDate).append('\n')
                    if (item.snippet.isNotBlank()) append("摘要：").append(item.snippet).append('\n')
                    append('\n')
                }
            }
            return MobileInstructionInspector.wrapUntrustedDeviceData("web_search", body, maxChars = 14_000)
        }

        fun parseTavilyResponse(rawJson: String, limit: Int = 5): List<WebSearchResult> {
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
            val arr = root["results"] as? JsonArray ?: return emptyList()
            return arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (url.isEmpty() || title.isEmpty()) return@mapNotNull null
                WebSearchResult(
                    title = title,
                    url = url,
                    snippet = obj["content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().take(500),
                    publishedDate = obj["published_date"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
                    source = "tavily"
                )
            }.take(limit)
        }

        fun parseBraveResponse(rawJson: String, limit: Int = 5): List<WebSearchResult> {
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
            val arr = root["web"]?.jsonObject?.get("results") as? JsonArray ?: return emptyList()
            return arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (url.isEmpty() || title.isEmpty()) return@mapNotNull null
                WebSearchResult(
                    title = cleanHtml(title),
                    url = url,
                    snippet = cleanHtml(obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()).take(500),
                    publishedDate = obj["age"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
                    source = "brave"
                )
            }.take(limit)
        }

        fun parseBochaResponse(rawJson: String, limit: Int = 5): List<WebSearchResult> {
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
            val arr = root["data"]?.jsonObject?.get("webPages")?.jsonObject?.get("value") as? JsonArray
                ?: return emptyList()
            return arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val title = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (url.isEmpty() || title.isEmpty()) return@mapNotNull null
                val snippet = obj["summary"]?.jsonPrimitive?.contentOrNull
                    ?: obj["snippet"]?.jsonPrimitive?.contentOrNull
                    ?: ""
                WebSearchResult(
                    title = title,
                    url = url,
                    snippet = snippet.trim().take(500),
                    publishedDate = obj["dateLastCrawled"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
                    source = "bocha"
                )
            }.take(limit)
        }

        fun parseSearxngResponse(rawJson: String, limit: Int = 5): List<WebSearchResult> {
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
            val arr = root["results"] as? JsonArray ?: return emptyList()
            return arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (url.isEmpty() || title.isEmpty()) return@mapNotNull null
                WebSearchResult(
                    title = cleanHtml(title),
                    url = url,
                    snippet = cleanHtml(obj["content"]?.jsonPrimitive?.contentOrNull.orEmpty()).take(500),
                    publishedDate = obj["publishedDate"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
                    source = "searxng"
                )
            }.take(limit)
        }

        fun parseBingRss(xml: String, limit: Int = 5): List<WebSearchResult> {
            return ITEM_REGEX.findAll(xml).mapNotNull { m ->
                val block = m.groupValues[1]
                val title = extractTag(block, "title")
                val link = extractTag(block, "link")
                val desc = extractTag(block, "description")
                val pub = extractTag(block, "pubDate")
                if (title.isBlank() || link.isBlank() || !link.startsWith("http", true)) null
                else WebSearchResult(
                    title = cleanHtml(title),
                    url = link.trim(),
                    snippet = cleanHtml(desc).take(500),
                    publishedDate = pub.trim(),
                    source = "bing"
                )
            }.take(limit).toList()
        }

        fun parseDuckDuckGoHtml(html: String, limit: Int = 5): List<WebSearchResult> {
            val links = DDG_LINK_REGEX.findAll(html).toList()
            val out = mutableListOf<WebSearchResult>()
            for (i in links.indices) {
                val m = links[i]
                val nextStart = links.getOrNull(i + 1)?.range?.first ?: minOf(html.length, m.range.last + 2000)
                val slice = html.substring(m.range.last + 1, nextStart)
                val snippetRaw = DDG_SNIPPET_REGEX.find(slice)?.groupValues?.getOrNull(1).orEmpty()
                val url = extractDdgTargetUrl(cleanHtml(m.groupValues[1]))
                val title = cleanHtml(m.groupValues[2])
                val snippet = cleanHtml(snippetRaw)
                if (title.isNotBlank() && url.startsWith("http", true)) {
                    out.add(WebSearchResult(title = title, url = url, snippet = snippet.take(500), source = "duckduckgo"))
                    if (out.size >= limit) break
                }
            }
            return out
        }

        private fun extractDdgTargetUrl(rawHref: String): String {
            val full = if (rawHref.startsWith("//")) "https:$rawHref" else rawHref
            val uddgMatch = Regex("""[?&]uddg=([^&]+)""").find(full)
            return if (uddgMatch != null) {
                runCatching { java.net.URLDecoder.decode(uddgMatch.groupValues[1], "UTF-8") }.getOrDefault(full)
            } else {
                full
            }
        }

        private fun extractTag(block: String, tag: String): String {
            val m = Regex("""<$tag\b[^>]*>([\s\S]*?)</$tag>""", RegexOption.IGNORE_CASE).find(block) ?: return ""
            return m.groupValues[1].trim()
                .removePrefix("<![CDATA[")
                .removeSuffix("]]>")
                .trim()
        }

        private fun cleanHtml(raw: String): String = raw
            .replace(Regex("""<[^>]+>"""), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
