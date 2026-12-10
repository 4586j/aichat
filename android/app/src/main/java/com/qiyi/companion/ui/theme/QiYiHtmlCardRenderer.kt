package com.qiyi.companion.ui.theme

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qiyi.companion.data.workshop.CustomThemeCodec
import java.io.ByteArrayInputStream

/**
 * Offline CSP-sandboxed inline HTML/SVG builder for `qiyi-html` blocks.
 * Blocks all external network/file access while injecting current Garden theme CSS variables.
 */
object QiYiHtmlSandbox {
    private val TITLE_REGEX = Regex("""<title[^>]*>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE)
    private val H1_REGEX = Regex("""<h[12][^>]*>([\s\S]*?)</h[12]>""", RegexOption.IGNORE_CASE)

    fun extractDisplayTitle(rawHtml: String): String {
        val fromTitle = TITLE_REGEX.find(rawHtml)?.groupValues?.getOrNull(1)
        val fromHeading = H1_REGEX.find(rawHtml)?.groupValues?.getOrNull(1)
        val raw = (fromTitle ?: fromHeading).orEmpty()
            .replace(Regex("""<[^>]+>"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return raw.ifEmpty { "自定义视觉卡片" }.take(32)
    }

    fun buildInlineDocument(rawHtml: String, themeCssVariables: String): String {
        val trimmed = rawHtml.trim()
        val baseStyles = """
            <style>
              $themeCssVariables
              * { box-sizing: border-box; }
              html, body {
                margin: 0;
                padding: 12px;
                background: var(--paper-card, #FAF7F0);
                color: var(--text, #22302B);
                font-family: -apple-system, BlinkMacSystemFont, "Noto Sans SC", "PingFang SC", sans-serif;
                font-size: 14px;
                line-height: 1.6;
                overflow-x: auto;
              }
              h1, h2, h3 { color: var(--ink, #17221E); margin: 0 0 8px 0; }
              table { width: 100%; border-collapse: collapse; font-size: 13px; }
              th, td { border: 1px solid var(--line-soft, #DDD4C2); padding: 6px 8px; text-align: left; }
              th { background: var(--paper-deep, #EDE6D8); color: var(--ink, #17221E); }
              svg { max-width: 100%; height: auto; display: block; }
            </style>
        """.trimIndent()
        val heightReporter = """
            <script>
              (function() {
                function report() {
                  try {
                    var h = Math.max(document.body.scrollHeight, document.documentElement.scrollHeight);
                    if (window.QiYiCardHost && h > 0) window.QiYiCardHost.onHeight(Math.ceil(h));
                  } catch (e) {}
                }
                window.addEventListener('load', function() { report(); setTimeout(report, 120); });
                if (typeof ResizeObserver !== 'undefined') {
                  try { new ResizeObserver(report).observe(document.body); } catch (e) {}
                }
              })();
            </script>
        """.trimIndent()
        val cspMeta = """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; font-src data:;" />"""

        return if (trimmed.contains("<html", ignoreCase = true)) {
            val withHead = if (trimmed.contains("</head>", ignoreCase = true)) {
                trimmed.replace(Regex("</head>", RegexOption.IGNORE_CASE), "$cspMeta\n$baseStyles\n</head>")
            } else {
                "$cspMeta\n$baseStyles\n$trimmed"
            }
            if (withHead.contains("</body>", ignoreCase = true)) {
                withHead.replace(Regex("</body>", RegexOption.IGNORE_CASE), "$heightReporter\n</body>")
            } else {
                "$withHead\n$heightReporter"
            }
        } else {
            """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                  <meta charset="utf-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  $cspMeta
                  $baseStyles
                </head>
                <body>
                  $trimmed
                  $heightReporter
                </body>
                </html>
            """.trimIndent()
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun QiYiHtmlInlineCard(
    rawHtml: String,
    onSaveAsMiniApp: ((title: String, html: String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val garden = LocalGardenColors.current
    val title = remember(rawHtml) { QiYiHtmlSandbox.extractDisplayTitle(rawHtml) }
    val themeCss = remember(garden) { CustomThemeCodec.buildMiniAppCssVariables(garden) }
    val docHtml = remember(rawHtml, themeCss) { QiYiHtmlSandbox.buildInlineDocument(rawHtml, themeCss) }
    var contentHeightDp by remember(rawHtml) { mutableIntStateOf(200) }
    var fullscreen by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = IosSquircleShape(16.dp),
        color = garden.paperCard,
        border = BorderStroke(0.8.dp, garden.lineSoft)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(garden.paperDeep.copy(alpha = 0.7f))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp), tint = garden.bamboo)
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = garden.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (onSaveAsMiniApp != null) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onSaveAsMiniApp(title, rawHtml) },
                        shape = RoundedCornerShape(999.dp),
                        color = garden.paperCard,
                        border = BorderStroke(0.6.dp, garden.lineSoft)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(12.dp), tint = garden.bamboo)
                            Text("收藏", style = MaterialTheme.typography.labelSmall, color = garden.ink)
                        }
                    }
                }
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { fullscreen = true },
                    shape = RoundedCornerShape(999.dp),
                    color = garden.paperCard,
                    border = BorderStroke(0.6.dp, garden.lineSoft)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(Icons.Default.OpenInFull, contentDescription = null, modifier = Modifier.size(12.dp), tint = garden.muted)
                        Text("全屏", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                    }
                }
            }

            SandboxedHtmlWebView(
                docHtml = docHtml,
                onReportedHeight = { h -> contentHeightDp = h.coerceIn(120, 360) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(contentHeightDp.dp)
            )
        }
    }

    if (fullscreen) {
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = garden.paper
            ) {
                Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(garden.paperCard)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = title,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium,
                            color = garden.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (onSaveAsMiniApp != null) {
                                IconButton(onClick = { onSaveAsMiniApp(title, rawHtml) }) {
                                    Icon(Icons.Default.BookmarkAdd, contentDescription = "收藏为小应用", tint = garden.bamboo)
                                }
                            }
                            IconButton(onClick = { fullscreen = false }) {
                                Icon(Icons.Default.Close, contentDescription = "关闭", tint = garden.ink)
                            }
                        }
                    }
                    SandboxedHtmlWebView(
                        docHtml = docHtml,
                        onReportedHeight = {},
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SandboxedHtmlWebView(
    docHtml: String,
    onReportedHeight: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.removeJavascriptInterface("QiYiCardHost")
                webViewRef?.destroy()
                webViewRef = null
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.databaseEnabled = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onHeight(px: Int) {
                            post { onReportedHeight(px) }
                        }
                    },
                    "QiYiCardHost"
                )
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse {
                        val u = request?.url
                        return if (u?.host == "card.qiyi.local" && u.path == "/view.html") {
                            WebResourceResponse(
                                "text/html",
                                "UTF-8",
                                200,
                                "OK",
                                mapOf("Content-Security-Policy" to "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; font-src data:;"),
                                ByteArrayInputStream(docHtml.toByteArray(Charsets.UTF_8))
                            )
                        } else {
                            WebResourceResponse(
                                "text/plain",
                                "UTF-8",
                                403,
                                "Forbidden",
                                emptyMap(),
                                ByteArrayInputStream("Blocked by QiYi offline sandbox".toByteArray(Charsets.UTF_8))
                            )
                        }
                    }
                }
                tag = docHtml.hashCode()
                loadDataWithBaseURL("https://card.qiyi.local/view.html", docHtml, "text/html", "UTF-8", null)
                webViewRef = this
            }
        },
        update = { wv ->
            val h = docHtml.hashCode()
            if (wv.tag != h) {
                wv.tag = h
                wv.loadDataWithBaseURL("https://card.qiyi.local/view.html", docHtml, "text/html", "UTF-8", null)
            }
        }
    )
}
