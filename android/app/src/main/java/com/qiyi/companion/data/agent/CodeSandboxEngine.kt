package com.qiyi.companion.data.agent

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.qiyi.companion.data.tools.DeterministicToolRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.math.BigDecimal

/**
 * Offline isolated JavaScript execution sandbox (`code_sandbox_eval`) with zero extra Maven deps:
 * - On Android runtime: runs inside a short-lived offscreen headless WebView V8 engine with
 *   `allowFileAccess=false`, `domStorageEnabled=false`, HTTP-403 network blocker, CSP `default-src 'none'`,
 *   and strict 4-second timeout + immediate WebView disposal.
 * - On JVM / fallback: provides pure-Kotlin deterministic CSV/JSON/math evaluation.
 */
class CodeSandboxEngine(
    private val appContext: Context? = null
) {
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun eval(rawCode: String, inputJson: String = "{}"): String {
        val code = rawCode.trim()
        require(code.isNotEmpty() && code.length <= 24_000) { "代码不能为空且不超过 24000 字符。" }
        val cleanInput = inputJson.trim().ifEmpty { "{}" }
        // Validate inputJson first
        runCatching { Json.parseToJsonElement(cleanInput) }.getOrElse {
            throw IllegalArgumentException("input_json 不是合法 JSON。")
        }

        if (appContext == null) {
            return evaluatePureKotlinFallback(code, cleanInput)
        }

        return withContext(Dispatchers.Main) {
            var webView: WebView? = null
            try {
                val ready = CompletableDeferred<Unit>()
                val wv = WebView(appContext).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = false
                    settings.databaseEnabled = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse {
                            val u = request?.url
                            return if (u?.host == "sandbox.qiyi.local" && u.path == "/eval.html") {
                                WebResourceResponse(
                                    "text/html", "UTF-8", 200, "OK",
                                    mapOf("Content-Security-Policy" to "default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval';"),
                                    ByteArrayInputStream(SANDBOX_HTML.toByteArray(Charsets.UTF_8))
                                )
                            } else {
                                WebResourceResponse(
                                    "text/plain", "UTF-8", 403, "Forbidden",
                                    emptyMap(), ByteArrayInputStream("Blocked".toByteArray(Charsets.UTF_8))
                                )
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (!ready.isCompleted) ready.complete(Unit)
                        }
                    }
                    loadDataWithBaseURL("https://sandbox.qiyi.local/eval.html", SANDBOX_HTML, "text/html", "UTF-8", null)
                }
                webView = wv
                withTimeoutOrNull(2_000L) { ready.await() }
                    ?: return@withContext evaluatePureKotlinFallback(code, cleanInput)

                val codeLit = JsonPrimitive(code).toString()
                val inputLit = JsonPrimitive(cleanInput).toString()
                val script = "window.__runQiYiSandbox($codeLit, $inputLit);"

                val resultDeferred = CompletableDeferred<String>()
                wv.evaluateJavascript(script) { rawVal ->
                    if (!resultDeferred.isCompleted) resultDeferred.complete(rawVal ?: "null")
                }
                val rawJsonLiteral = withTimeoutOrNull(4_000L) { resultDeferred.await() }
                    ?: return@withContext "沙箱执行超时（> 4 秒），已强制中止。"

                val unwrapped = runCatching {
                    val el = Json.parseToJsonElement(rawJsonLiteral)
                    if (el is JsonPrimitive && el.isString) el.content else el.toString()
                }.getOrDefault(rawJsonLiteral)

                formatSandboxJsonOutput(unwrapped)
            } finally {
                runCatching {
                    webView?.stopLoading()
                    webView?.destroy()
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "code_sandbox_eval"

        private val SANDBOX_HTML = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval';">
            <script>
            window.__runQiYiSandbox = function(codeStr, inputJsonStr) {
              var logs = [];
              var origLog = console.log;
              var origWarn = console.warn;
              console.log = function() { logs.push(Array.prototype.slice.call(arguments).map(function(x){ return typeof x === 'object' ? JSON.stringify(x) : String(x); }).join(' ')); };
              console.warn = console.log;
              try {
                var INPUT = JSON.parse(inputJsonStr || '{}');
                var fn = new Function('INPUT', '"use strict";\n' + codeStr);
                var res = fn(INPUT);
                return JSON.stringify({ ok: true, result: res === undefined ? null : res, logs: logs });
              } catch (e) {
                return JSON.stringify({ ok: false, error: (e && e.message) ? e.message : String(e), logs: logs });
              } finally {
                console.log = origLog;
                console.warn = origWarn;
              }
            };
            </script></head><body></body></html>
        """.trimIndent()

        fun toolDefinition(): JsonObject = buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", TOOL_NAME)
                put("description", "在纯离线安全 JS 沙箱中执行数据转换、CSV/JSON 清洗、复杂分组汇总或算法计算。代码接收参数对象 `INPUT`（来自 input_json），可通过 `return ...` 返回结果或用 `console.log` 输出（4 秒超时，禁止联网和读写文件）。")
                put("parameters", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("code", buildJsonObject { put("type", "string"); put("description", "要执行的 JavaScript 函数体（可用 INPUT 与 return 返回结果）") })
                        put("input_json", buildJsonObject { put("type", "string"); put("description", "可选，传入沙箱的 JSON 字符串，在代码里通过变量 INPUT 读取") })
                    })
                    put("required", buildJsonArray { add(JsonPrimitive("code")) })
                })
            })
        }

        fun formatSandboxJsonOutput(rawJson: String, maxChars: Int = 12_000): String {
            val obj = runCatching { Json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
                ?: return rawJson.take(maxChars)
            val ok = obj["ok"]?.jsonPrimitive?.contentOrNull == "true"
            val logs = (obj["logs"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            return buildString {
                if (ok) {
                    val res = obj["result"]?.toString() ?: "null"
                    append("沙箱执行成功：\n返回值：").append(res)
                } else {
                    append("沙箱执行报错：").append(obj["error"]?.jsonPrimitive?.contentOrNull ?: "未知错误")
                }
                if (logs.isNotEmpty()) {
                    append("\n控制台输出：\n").append(logs.joinToString("\n"))
                }
            }.take(maxChars)
        }

        /**
         * Pure-Kotlin fallback for JVM unit tests / headless environments without WebView.
         * Supports INPUT field lookup, math expressions, array sum/avg/count, and CSV line summaries.
         */
        fun evaluatePureKotlinFallback(code: String, inputJson: String = "{}"): String {
            val inputEl = runCatching { Json.parseToJsonElement(inputJson) }.getOrNull() ?: JsonObject(emptyMap())
            val stripped = code.trim()
                .removePrefix("return ")
                .removeSuffix(";")
                .trim()

            // Direct math fallback
            runCatching {
                val mathVal = DeterministicToolRegistry.safeEvaluateMath(stripped)
                return "沙箱计算结果：${DeterministicToolRegistry.formatNumber(mathVal)}"
            }

            // Simple aggregation over INPUT array (`sum` / `avg` / `count` / `min` / `max`)
            if (inputEl is JsonObject) {
                val arrayKey = Regex("""INPUT\.([a-zA-Z0-9_]+)""").find(code)?.groupValues?.getOrNull(1)
                val targetArr = (if (arrayKey != null) inputEl[arrayKey] else inputEl["items"]) as? JsonArray
                if (targetArr != null) {
                    val nums = targetArr.mapNotNull { it.jsonPrimitive.doubleOrNull }
                    if (nums.isNotEmpty() && (code.contains("reduce") || code.contains("sum") || code.contains("length"))) {
                        return DeterministicToolRegistry.computeStats(nums)
                    }
                    return "沙箱读取到数组共 ${targetArr.size} 项：${targetArr.take(10)}"
                }
                val csvRaw = inputEl["csv"]?.jsonPrimitive?.contentOrNull
                if (!csvRaw.isNullOrBlank()) {
                    val rows = csvRaw.trim().lines().filter { it.isNotBlank() }
                    return "CSV 共 ${rows.size} 行，表头：${rows.firstOrNull().orEmpty()}"
                }
            }
            return "沙箱（Kotlin 兜底模式）收到 INPUT=${inputEl}（共 ${code.length} 字符代码）。"
        }
    }
}
