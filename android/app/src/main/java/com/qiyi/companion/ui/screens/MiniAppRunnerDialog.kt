package com.qiyi.companion.ui.screens

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.os.Build
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.qiyi.companion.MainActivity
import com.qiyi.companion.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qiyi.companion.data.db.ExtensionRevisionEntity
import com.qiyi.companion.data.db.MiniAppEntity
import com.qiyi.companion.data.extensions.SkillMarkdownCodec
import com.qiyi.companion.data.workshop.CustomThemeCodec
import com.qiyi.companion.data.workshop.ExtensionRevisionManager
import com.qiyi.companion.data.workshop.MiniAppManager
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.theme.IosSquircleShape
import com.qiyi.companion.ui.theme.LocalGardenColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full-screen sandboxed WebView container for user & AI generated Mini-Apps.
 * Uses pure Android SDK WebView + `shouldInterceptRequest` virtual origin (`miniapp.qiyi.local`)
 * and blocks all external direct network requests (HTTP 403 + `connect-src 'none'`).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MiniAppRunnerDialog(
    miniApp: MiniAppEntity,
    viewModel: QiYiViewModel,
    onDismiss: () -> Unit,
    onRequestAiFix: ((MiniAppEntity, List<String>) -> Unit)? = null
) {
    val context = LocalContext.current
    val garden = LocalGardenColors.current
    val scope = rememberCoroutineScope()
    val themeCss = remember(garden) { CustomThemeCodec.buildMiniAppCssVariables(garden) }
    val sandboxedHtml = remember(miniApp.htmlContent, themeCss, miniApp.slug) {
        MiniAppManager.buildSandboxedHtml(miniApp.htmlContent, themeCss, miniApp.slug)
    }

    var showSourceDialog by remember { mutableStateOf(false) }
    var showRevisionsDialog by remember { mutableStateOf(false) }
    var showErrorsDialog by remember { mutableStateOf(false) }
    var revisions by remember { mutableStateOf<List<ExtensionRevisionEntity>>(emptyList()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val runtimeErrors = remember(miniApp.id, miniApp.updatedAt) { mutableStateListOf<String>() }

    fun recordRuntimeError(raw: String) {
        val clean = raw.trim().take(400)
        if (clean.isEmpty()) return
        if (!runtimeErrors.contains(clean) && runtimeErrors.size < 10) {
            runtimeErrors.add(clean)
        }
    }

    fun pinMiniAppShortcut() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            viewModel.notify("当前系统版本不支持创建桌面快捷方式。")
            return
        }
        val sm = context.getSystemService(ShortcutManager::class.java)
        if (sm == null || !sm.isRequestPinShortcutSupported) {
            viewModel.notify("当前手机桌面未开启「添加快捷方式」权限，请在系统设置中放行。")
            return
        }
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra(MainActivity.EXTRA_LAUNCH_MINIAPP_SLUG, miniApp.slug)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val shortcut = ShortcutInfo.Builder(context, "qiyi_miniapp_${miniApp.slug}")
            .setShortLabel(miniApp.name.take(16))
            .setLongLabel("${miniApp.icon} ${miniApp.name}".take(32))
            .setIcon(android.graphics.drawable.Icon.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(launchIntent)
            .build()
        val ok = runCatching { sm.requestPinShortcut(shortcut, null) }.getOrDefault(false)
        if (ok) {
            viewModel.notify("已请求将「${miniApp.name}」固定到手机桌面。")
        } else {
            viewModel.notify("创建桌面快捷方式失败，请检查桌面权限。")
        }
    }

    val bridgeScope = remember(miniApp.id) { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    DisposableEffect(miniApp.id) {
        onDispose { bridgeScope.cancel() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = garden.paper
        ) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                // Header bar
                Surface(
                    color = garden.paperCard,
                    border = BorderStroke(0.6.dp, garden.lineSoft)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(miniApp.icon.ifBlank { "🪴" }, style = MaterialTheme.typography.titleMedium)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = miniApp.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = garden.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "离线沙箱 · ${miniApp.slug}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted,
                                    maxLines = 1
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { pinMiniAppShortcut() }) {
                                Icon(Icons.AutoMirrored.Filled.AddToHomeScreen, contentDescription = "固定到桌面", tint = garden.bamboo)
                            }
                            IconButton(onClick = { showSourceDialog = true }) {
                                Icon(Icons.Default.Code, contentDescription = "查看或修改源码", tint = garden.ink)
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    revisions = viewModel.listRevisions(ExtensionRevisionManager.TYPE_MINI_APP, miniApp.id)
                                    showRevisionsDialog = true
                                }
                            }) {
                                Icon(Icons.Default.History, contentDescription = "历史版本回滚", tint = garden.ink)
                            }
                            IconButton(onClick = {
                                viewModel.clearMiniAppKv(miniApp.slug)
                                webViewRef?.reload()
                            }) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = "清空本地 KV 数据", tint = garden.cinnabar)
                            }
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Default.Close, contentDescription = "关闭小应用", tint = garden.ink)
                            }
                        }
                    }
                }

                // Sandboxed WebView
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.domStorageEnabled = false
                            settings.databaseEnabled = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.builtInZoomControls = false
                            settings.displayZoomControls = false

                            val bridge = MiniAppJsBridge(
                                miniApp = miniApp,
                                viewModel = viewModel,
                                appContext = context.applicationContext,
                                scope = bridgeScope,
                                onEvaluateJs = { js -> post { evaluateJavascript(js, null) } },
                                onCloseRequested = { post { onDismiss() } },
                                onErrorReported = { msg -> post { recordRuntimeError(msg) } }
                            )
                            addJavascriptInterface(bridge, "QiYiNative")

                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                    if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                        val msg = consoleMessage.message().orEmpty()
                                        val line = consoleMessage.lineNumber()
                                        if (msg.isNotBlank()) {
                                            post {
                                                recordRuntimeError(if (line > 0) "$msg (行 $line)" else msg)
                                            }
                                        }
                                    }
                                    return super.onConsoleMessage(consoleMessage)
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse {
                                    val url = request?.url
                                    val isEntry = url?.host == MiniAppManager.VIRTUAL_HOST &&
                                        (url.path == "/${miniApp.slug}/index.html" || url.path == "/${miniApp.slug}/")
                                    return if (isEntry) {
                                        WebResourceResponse(
                                            "text/html",
                                            "UTF-8",
                                            200,
                                            "OK",
                                            mapOf(
                                                "Content-Security-Policy" to "default-src 'self' 'unsafe-inline' 'unsafe-eval' data: blob:; connect-src 'none'; img-src 'self' data: blob:; font-src 'self' data:;"
                                            ),
                                            ByteArrayInputStream(sandboxedHtml.toByteArray(Charsets.UTF_8))
                                        )
                                    } else {
                                        WebResourceResponse(
                                            "text/plain",
                                            "UTF-8",
                                            403,
                                            "Forbidden",
                                            emptyMap(),
                                            ByteArrayInputStream("Blocked by QiYi Mini-App Sandbox".toByteArray(Charsets.UTF_8))
                                        )
                                    }
                                }
                            }
                            webViewRef = this
                            loadDataWithBaseURL(
                                MiniAppManager.virtualUrlFor(miniApp.slug),
                                sandboxedHtml,
                                "text/html",
                                "UTF-8",
                                null
                            )
                        }
                    },
                    update = { wv ->
                        webViewRef = wv
                    }
                )

                if (runtimeErrors.isNotEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = garden.cinnabar.copy(alpha = 0.12f),
                        border = BorderStroke(0.8.dp, garden.cinnabar.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Build,
                                contentDescription = null,
                                tint = garden.cinnabar,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "捕获 ${runtimeErrors.size} 条脚本报错",
                                style = MaterialTheme.typography.labelMedium,
                                color = garden.cinnabar,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { showErrorsDialog = true }) {
                                Text("查看", color = garden.ink, style = MaterialTheme.typography.labelMedium)
                            }
                            if (onRequestAiFix != null) {
                                Button(
                                    onClick = { onRequestAiFix(miniApp, runtimeErrors.toList()) },
                                    shape = RoundedCornerShape(999.dp)
                                ) {
                                    Text("一键让 AI 修复", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showErrorsDialog) {
        AlertDialog(
            onDismissRequest = { showErrorsDialog = false },
            containerColor = garden.paperCard,
            title = { Text("运行时脚本报错（${runtimeErrors.size}）", color = garden.cinnabar, style = MaterialTheme.typography.titleSmall) },
            text = {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(runtimeErrors) { errLine ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = garden.paper,
                            border = BorderStroke(0.5.dp, garden.lineSoft)
                        ) {
                            Text(
                                text = errLine,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = garden.text,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                if (onRequestAiFix != null) {
                    Button(onClick = {
                        showErrorsDialog = false
                        onRequestAiFix(miniApp, runtimeErrors.toList())
                    }) { Text("一键让 AI 修复") }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    runtimeErrors.clear()
                    showErrorsDialog = false
                }) { Text("清空并关闭") }
            }
        )
    }

    if (showSourceDialog) {
        MiniAppEditorDialog(
            initial = miniApp,
            onDismiss = { showSourceDialog = false },
            onSave = { slug, name, desc, icon, html ->
                showSourceDialog = false
                viewModel.saveMiniApp(miniApp.id, slug, name, desc, icon, html)
                webViewRef?.loadDataWithBaseURL(
                    MiniAppManager.virtualUrlFor(slug),
                    MiniAppManager.buildSandboxedHtml(html, themeCss, slug),
                    "text/html",
                    "UTF-8",
                    null
                )
            }
        )
    }

    if (showRevisionsDialog) {
        RevisionHistoryDialog(
            title = "小应用版本历史：${miniApp.name}",
            revisions = revisions,
            onDismiss = { showRevisionsDialog = false },
            onRestore = { revId ->
                showRevisionsDialog = false
                viewModel.restoreRevision(revId)
                onDismiss()
            }
        )
    }
}

private class MiniAppJsBridge(
    private val miniApp: MiniAppEntity,
    private val viewModel: QiYiViewModel,
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val onEvaluateJs: (String) -> Unit,
    private val onCloseRequested: () -> Unit,
    private val onErrorReported: (String) -> Unit = {}
) {
    private val json = com.qiyi.companion.data.QiYiJson.Loose

    @JavascriptInterface
    fun reportError(message: String) {
        onErrorReported(message)
    }

    @JavascriptInterface
    fun invoke(callbackId: String, action: String, paramsJson: String) {
        scope.launch {
            val perms = SkillMarkdownCodec.decodeStringList(miniApp.permissionsJson).toSet()
            val result = runCatching {
                val params = if (paramsJson.isBlank()) {
                    JsonObject(emptyMap())
                } else {
                    json.parseToJsonElement(paramsJson).jsonObject
                }
                when (action) {
                    "kv.get" -> {
                        val key = params["key"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val v = viewModel.getMiniAppKv(miniApp.slug, key)
                        if (v == null) "null" else JsonPrimitive(v).toString()
                    }
                    "kv.set" -> {
                        val key = params["key"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val vEl = params["value"]
                        val rawVal = if (vEl is JsonPrimitive && vEl.isString) vEl.content else vEl?.toString().orEmpty()
                        viewModel.setMiniAppKv(miniApp.slug, key, rawVal)
                        "true"
                    }
                    "kv.delete" -> {
                        val key = params["key"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        viewModel.deleteMiniAppKv(miniApp.slug, key)
                        "true"
                    }
                    "kv.list" -> {
                        val map = viewModel.listMiniAppKv(miniApp.slug)
                        buildJsonObject {
                            for ((k, v) in map) put(k, v)
                        }.toString()
                    }
                    "ai.ask" -> {
                        require("ai" in perms) { "当前小应用未授权调用 AI。" }
                        val prompt = params["prompt"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val answer = viewModel.quickAskForMiniApp(prompt)
                        JsonPrimitive(answer).toString()
                    }
                    "kb.search" -> {
                        require("kb" in perms) { "当前小应用未授权检索书阁知识库。" }
                        val q = params["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val topK = (params["topK"]?.jsonPrimitive?.intOrNull ?: 5).coerceIn(1, 10)
                        val hits = viewModel.searchKnowledgeForMiniApp(q, topK)
                        JsonArray(hits.map { h ->
                            buildJsonObject {
                                put("title", h.chunk.documentTitle)
                                put("content", h.chunk.content)
                                put("score", h.score)
                            }
                        }).toString()
                    }
                    "tool.invoke" -> {
                        require("tools" in perms) { "当前小应用未授权调用外部工具。" }
                        val toolName = params["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val args = (params["args"] as? JsonObject) ?: JsonObject(emptyMap())
                        val res = viewModel.invokeToolForMiniApp(toolName, args)
                        JsonPrimitive(res).toString()
                    }
                    "ui.toast" -> {
                        val msg = params["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (msg.isNotBlank()) viewModel.notify(msg.take(120))
                        "true"
                    }
                    "ui.copy" -> {
                        val txt = params["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        withContext(Dispatchers.Main) {
                            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("qiyi-miniapp", txt))
                        }
                        viewModel.notify("已复制到剪贴板")
                        "true"
                    }
                    "ui.close" -> {
                        onCloseRequested()
                        "true"
                    }
                    "theme.get" -> {
                        val s = viewModel.settings.value
                        buildJsonObject {
                            put("themeMode", s.themeMode.key)
                            put("customThemeId", s.activeCustomThemeId)
                        }.toString()
                    }
                    else -> throw IllegalArgumentException("不支持的 Bridge 操作：$action")
                }
            }
            val safeId = JsonPrimitive(callbackId).toString()
            result.onSuccess { jsonVal ->
                val quoted = JsonPrimitive(jsonVal).toString()
                onEvaluateJs("window.__qiyiResolve($safeId, true, $quoted);")
            }.onFailure { err ->
                val errPayload = buildJsonObject {
                    put("message", err.message ?: "操作失败")
                }.toString()
                val quoted = JsonPrimitive(errPayload).toString()
                onEvaluateJs("window.__qiyiResolve($safeId, false, $quoted);")
            }
        }
    }
}

@Composable
fun MiniAppEditorDialog(
    initial: MiniAppEntity?,
    onDismiss: () -> Unit,
    onSave: (slug: String, name: String, description: String, icon: String, htmlContent: String) -> Unit
) {
    val garden = LocalGardenColors.current
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var slug by remember { mutableStateOf(initial?.slug.orEmpty()) }
    var icon by remember { mutableStateOf(initial?.icon ?: "🪴") }
    var description by remember { mutableStateOf(initial?.description.orEmpty()) }
    var html by remember {
        mutableStateOf(
            initial?.htmlContent ?: """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <body>
                  <div style="background:var(--paper-card);border:1px solid var(--line);border-radius:16px;padding:16px;">
                    <h2 style="margin-top:0;color:var(--ink);">我的园林小应用</h2>
                    <p style="color:var(--muted);">可调用 window.QiYi.kv 保存数据</p>
                  </div>
                </body>
                </html>
            """.trimIndent()
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = garden.paperCard,
        title = { Text(if (initial == null) "新建 Mini-App" else "编辑小应用源码", color = garden.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = icon,
                        onValueChange = { icon = it.take(4) },
                        label = { Text("图标") },
                        singleLine = true,
                        modifier = Modifier.width(72.dp)
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("名称 *") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = slug,
                    onValueChange = { slug = it },
                    label = { Text("英文标识 slug（留空自动生成）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("简短介绍") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = html,
                    onValueChange = { html = it },
                    label = { Text("单页 HTML / CSS / JS *") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 6,
                    maxLines = 11,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(slug, name, description, icon, html) },
                enabled = name.isNotBlank() && html.isNotBlank()
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
fun RevisionHistoryDialog(
    title: String,
    revisions: List<ExtensionRevisionEntity>,
    onDismiss: () -> Unit,
    onRestore: (revisionId: String) -> Unit
) {
    val garden = LocalGardenColors.current
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = garden.paperCard,
        title = { Text(title, style = MaterialTheme.typography.titleSmall, color = garden.ink) },
        text = {
            if (revisions.isEmpty()) {
                Text("暂无历史改动快照。每次更新或编辑前系统会自动留存一版备份。", style = MaterialTheme.typography.bodySmall, color = garden.muted)
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(revisions, key = { it.id }) { rev ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = IosSquircleShape(14.dp),
                            color = garden.paper,
                            border = BorderStroke(0.6.dp, garden.lineSoft)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = rev.summary.ifBlank { "自动备份" },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = garden.ink
                                    )
                                    Text(
                                        text = fmt.format(Date(rev.createdAt)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = garden.muted
                                    )
                                }
                                TextButton(onClick = { onRestore(rev.id) }) {
                                    Text("还原", color = garden.cinnabar, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}
