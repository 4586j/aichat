package com.qiyi.companion.data.knowledge

import com.qiyi.companion.data.network.OpenAiClient
import com.qiyi.companion.data.network.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import com.qiyi.companion.data.network.QiYiHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.Reader
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit

data class ClippedWebPage(
    val url: String,
    val title: String,
    val content: String
)

/**
 * Pure-Kotlin offline-friendly Web Clipper matching PC `lib/web-clipper.mjs`.
 * Fetches a web page URL and extracts clean readable Markdown/text paragraphs.
 */
class WebClipper(
    private val httpClient: OkHttpClient = QiYiHttp.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    suspend fun clipUrl(rawUrl: String, blockPrivateHosts: Boolean = false): ClippedWebPage = withContext(Dispatchers.IO) {
        val cleanUrl = validateClipUrl(rawUrl, blockPrivateHosts)
        if (!blockPrivateHosts) {
            return@withContext executeClipRequest(httpClient, cleanUrl)
        }

        val noRedirectClient = if (httpClient.followRedirects || httpClient.followSslRedirects) {
            httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()
        } else {
            httpClient
        }
        var currentUrl = cleanUrl
        for (hop in 0..5) {
            validateClipUrl(currentUrl, blockPrivateHosts = true, resolveDns = true)
            val req = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 QiYiWebClipper/1.0")
                .header("Accept", "text/html, text/plain, application/xhtml+xml")
                .get()
                .build()

            val call = noRedirectClient.newCall(req)
            val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { runCatching { call.cancel() } }
            try {
                call.awaitResponse().use { resp ->
                    if (resp.isRedirect) {
                        val location = resp.header("Location")?.trim().orEmpty()
                        require(location.isNotEmpty() && hop < 5) { "网页重定向异常或次数过多，已安全中止。" }
                        currentUrl = runCatching { URI(currentUrl).resolve(location).toString() }
                            .getOrElse { throw IllegalArgumentException("重定向目标地址无效。") }
                        return@use
                    }
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("抓取网页失败（HTTP ${resp.code}）。")
                    }
                    val rawBody = resp.body?.charStream()?.use { reader ->
                        readBoundedBody(reader, MAX_BODY_CHARS)
                    }.orEmpty()
                    return@withContext extractReadableContent(currentUrl, rawBody)
                }
            } catch (err: IOException) {
                if (call.isCanceled()) throw CancellationException("网页剪藏已取消", err)
                throw err
            } finally {
                cancelHandle.dispose()
            }
        }
        throw IllegalStateException("网页重定向次数过多，已安全中止。")
    }

    private suspend fun executeClipRequest(client: OkHttpClient, cleanUrl: String): ClippedWebPage {
        val req = Request.Builder()
            .url(cleanUrl)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 QiYiWebClipper/1.0")
            .header("Accept", "text/html, text/plain, application/xhtml+xml")
            .get()
            .build()

        val call = client.newCall(req)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { runCatching { call.cancel() } }
        try {
            call.awaitResponse().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("抓取网页失败（HTTP ${resp.code}）。")
                }
                val rawBody = resp.body?.charStream()?.use { reader ->
                    readBoundedBody(reader, MAX_BODY_CHARS)
                }.orEmpty()
                return extractReadableContent(cleanUrl, rawBody)
            }
        } catch (err: IOException) {
            if (call.isCanceled()) throw CancellationException("网页剪藏已取消", err)
            throw err
        } finally {
            cancelHandle.dispose()
        }
    }

    companion object {
        const val MAX_BODY_CHARS = 500_000

        fun validateClipUrl(rawUrl: String, blockPrivateHosts: Boolean, resolveDns: Boolean = false): String {
            val cleanUrl = rawUrl.trim()
            val uri = runCatching { URI(cleanUrl) }.getOrNull()
                ?: throw IllegalArgumentException("网址格式无效，请以 http:// 或 https:// 开头。")
            val scheme = uri.scheme?.lowercase()
            require(scheme == "http" || scheme == "https") { "仅支持 http:// 或 https:// 网页剪藏。" }
            val host = uri.host?.trim().orEmpty()
            require(host.isNotEmpty()) { "网址缺少有效主机名。" }
            if (blockPrivateHosts) {
                require(!OpenAiClient.isPrivateOrLocalHost(host)) {
                    "安全阻断：AI 网页抓取禁止访问本机回环或局域网内网地址（$host）。"
                }
                if (resolveDns) {
                    val resolved = runCatching { InetAddress.getAllByName(host) }.getOrNull()
                    if (resolved != null && resolved.any { addr ->
                            addr.isLoopbackAddress ||
                                addr.isAnyLocalAddress ||
                                addr.isSiteLocalAddress ||
                                addr.isLinkLocalAddress ||
                                addr.isMulticastAddress ||
                                OpenAiClient.isPrivateOrLocalHost(addr.hostAddress.orEmpty())
                        }
                    ) {
                        throw IllegalArgumentException("安全阻断：目标域名「$host」解析指向本机或内网私有地址。")
                    }
                }
            }
            return cleanUrl
        }
        private val TITLE_REGEX = Regex("""<title[^>]*>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE)
        private val STRIP_BLOCKS_REGEX = Regex(
            """<(script|style|noscript|svg|nav|footer|header|aside|iframe)[^>]*>[\s\S]*?</\1>""",
            RegexOption.IGNORE_CASE
        )
        private val BLOCK_BREAK_REGEX = Regex(
            """</?(p|div|br|li|h[1-6]|tr|section|article|blockquote|pre)[^>]*>""",
            RegexOption.IGNORE_CASE
        )
        private val TAG_REGEX = Regex("""<[^>]+>""")

        fun readBoundedBody(reader: Reader, maxChars: Int = MAX_BODY_CHARS): String {
            val sb = StringBuilder()
            val buf = CharArray(8192)
            while (sb.length < maxChars) {
                val n = reader.read(buf, 0, minOf(buf.size, maxChars - sb.length))
                if (n <= 0) break
                sb.append(buf, 0, n)
            }
            return sb.toString()
        }

        fun extractReadableContent(url: String, html: String): ClippedWebPage {
            val rawTitle = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.let { decodeEntities(it).trim() }.orEmpty()
            val title = rawTitle.ifBlank {
                runCatching { URI(url).host.orEmpty() }.getOrDefault("网页剪藏")
            }.take(120)

            val withoutNoise = STRIP_BLOCKS_REGEX.replace(html, "\n")
            val withBreaks = BLOCK_BREAK_REGEX.replace(withoutNoise, "\n")
            val stripped = TAG_REGEX.replace(withBreaks, " ")
            val decoded = decodeEntities(stripped)

            val paragraphs = decoded
                .replace("\r\n", "\n")
                .split("\n")
                .map { it.replace(Regex("[ \\t\\x0B\\f]+"), " ").trim() }
                .filter { it.length >= 2 }
                .distinct()

            val body = buildString {
                append("来源链接：").append(url).append("\n\n")
                append(paragraphs.joinToString("\n\n"))
            }.take(60_000)

            require(paragraphs.isNotEmpty()) { "未能从该网页提取到有效正文。" }
            return ClippedWebPage(url = url, title = title, content = body)
        }

        private fun decodeEntities(text: String): String = text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }
}
