package com.qiyi.companion.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.agent.DocumentExporter
import com.qiyi.companion.data.db.CustomHttpToolEntity
import com.qiyi.companion.data.db.CustomThemeEntity
import com.qiyi.companion.data.db.ExtensionRevisionEntity
import com.qiyi.companion.data.db.MiniAppEntity
import com.qiyi.companion.data.db.SecretMetadataEntity
import com.qiyi.companion.data.extensions.SkillMarkdownCodec
import com.qiyi.companion.data.workshop.CustomThemeCodec
import com.qiyi.companion.data.workshop.CustomThemeTokens
import com.qiyi.companion.data.workshop.ExtensionRevisionManager
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.theme.GardenTagPill
import com.qiyi.companion.ui.theme.GardenWindowButton
import com.qiyi.companion.ui.theme.IosSquircleShape
import com.qiyi.companion.ui.theme.LiquidGlassSegmentedControl
import com.qiyi.companion.ui.theme.LocalGardenColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Top Tab 3 ("工坊"): unified Self-Extension Workshop housing:
 * 0 = 造物 (Mini-Apps)
 * 1 = 工具 (Declarative HTTP Tools + Remote MCP + Keystore Secret Vault)
 * 2 = 技能与主题 (SKILL.md + Full-Visual-Token Custom Themes)
 * 3 = 任务 (Scheduled Tasks)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkshopScreen(
    viewModel: QiYiViewModel,
    onOpenMiniApp: (MiniAppEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val garden = LocalGardenColors.current
    val scope = rememberCoroutineScope()

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val miniApps by viewModel.miniApps.collectAsStateWithLifecycle()
    val httpTools by viewModel.customHttpTools.collectAsStateWithLifecycle()
    val secrets by viewModel.secretMetadata.collectAsStateWithLifecycle()
    val customThemes by viewModel.customThemes.collectAsStateWithLifecycle()
    val skills by viewModel.agentSkills.collectAsStateWithLifecycle()
    val mcpServers by viewModel.mcpServers.collectAsStateWithLifecycle()
    val sshHosts by viewModel.sshHosts.collectAsStateWithLifecycle()

    var subTab by rememberSaveable { mutableIntStateOf(0) }
    var showVaultDialog by remember { mutableStateOf(false) }
    var showExtensionsSheet by remember { mutableStateOf(false) }
    var showSshDialog by remember { mutableStateOf(false) }
    var showLanSyncDialog by remember { mutableStateOf(false) }

    var editingMiniApp by remember { mutableStateOf<MiniAppEntity?>(null) }
    var showMiniAppEditor by remember { mutableStateOf(false) }

    var editingHttpTool by remember { mutableStateOf<CustomHttpToolEntity?>(null) }
    var showHttpToolEditor by remember { mutableStateOf(false) }
    var testingHttpTool by remember { mutableStateOf<CustomHttpToolEntity?>(null) }

    var editingTheme by remember { mutableStateOf<CustomThemeEntity?>(null) }
    var showThemeEditor by remember { mutableStateOf(false) }

    var revisionTarget by remember { mutableStateOf<Pair<String, List<ExtensionRevisionEntity>>?>(null) }
    var pendingExportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var exportedFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var showExportsDialog by remember { mutableStateOf(false) }
    var pendingSaveDocFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(Unit) {
        exportedFiles = viewModel.listExportedDocuments()
    }

    val saveDocFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val file = pendingSaveDocFile
        pendingSaveDocFile = null
        if (uri == null || file == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val res = runCatching {
                val bytes = file.readBytes()
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("无法写入导出文件。")
            }
            withContext(Dispatchers.Main) {
                res.onSuccess { viewModel.notify("已保存到手机：${file.name}") }
                    .onFailure { viewModel.notify(it.message ?: "保存失败。") }
            }
        }
    }

    val exportPackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val bytes = pendingExportBytes
        pendingExportBytes = null
        if (uri == null || bytes == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val res = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("无法写入扩展包文件。")
            }
            withContext(Dispatchers.Main) {
                res.onSuccess { viewModel.notify("已导出 .qiyi-pack.zip 扩展包（不含任何密钥）。") }
                    .onFailure { viewModel.notify(it.message ?: "导出扩展包失败。") }
            }
        }
    }

    val importPackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val res = runCatching { readBoundedBytes(context, uri, 8 * 1024 * 1024) }
            withContext(Dispatchers.Main) {
                res.onSuccess { viewModel.importWorkshopPackBytes(it) }
                    .onFailure { viewModel.notify(it.message ?: "读取扩展包失败。") }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(garden.paper)
    ) {
        // Workshop quick-action header
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            shape = IosSquircleShape(20.dp),
            color = garden.paperCard,
            border = BorderStroke(0.6.dp, garden.lineSoft)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "造物工坊",
                            fontFamily = FontFamily.Serif,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = garden.ink
                        )
                        Text(
                            text = "微应用 ${miniApps.size} · HTTP工具 ${httpTools.size} · 主题 ${customThemes.size} · 技能 ${skills.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { showVaultDialog = true },
                        shape = RoundedCornerShape(999.dp),
                        color = garden.goldSoft,
                        border = BorderStroke(0.7.dp, garden.gold.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(14.dp), tint = garden.gold)
                            Text("凭据库 (${secrets.size})", style = MaterialTheme.typography.labelSmall, color = garden.ink, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WorkshopChipAction(Icons.Default.Terminal, "远驿 SSH (${sshHosts.size})") {
                        showSshDialog = true
                    }
                    WorkshopChipAction(Icons.Default.Sync, "双端同步") {
                        showLanSyncDialog = true
                    }
                    WorkshopChipAction(Icons.Default.FileUpload, "导入扩展包") {
                        importPackLauncher.launch(arrayOf("application/zip", "*/*"))
                    }
                    WorkshopChipAction(Icons.Default.FileDownload, "导出 .qiyi-pack.zip") {
                        viewModel.exportWorkshopPackBytes("qiyi-workshop") { bytes ->
                            pendingExportBytes = bytes
                            exportPackLauncher.launch("qiyi-workshop.qiyi-pack.zip")
                        }
                    }
                    WorkshopChipAction(Icons.Default.FolderOpen, "扫描授权目录") {
                        viewModel.scanAuthorizedDirectoriesForWorkshop(context)
                    }
                    WorkshopChipAction(Icons.Default.Description, "已导出文件 (${exportedFiles.size})") {
                        exportedFiles = viewModel.listExportedDocuments()
                        showExportsDialog = true
                    }
                }

                LiquidGlassSegmentedControl(
                    labels = listOf("造物", "工具", "技能与主题", "任务"),
                    selectedIndex = subTab,
                    onSelect = { subTab = it }
                )
            }
        }

        if (subTab == 3) {
            TasksScreen(viewModel = viewModel, modifier = Modifier.weight(1f))
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (subTab) {
                    0 -> {
                        item(key = "miniapp_create") {
                            GardenWindowButton(
                                text = "+ 新建沙箱小应用 (Mini-App)",
                                primary = true,
                                onClick = {
                                    editingMiniApp = null
                                    showMiniAppEditor = true
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (miniApps.isEmpty()) {
                            item(key = "miniapp_empty") {
                                WorkshopEmptyHint("还没有小应用，可以在聊天里让望舒帮你写一个「每日记账」或「习惯打卡」！")
                            }
                        } else {
                            items(miniApps, key = { it.id }) { app ->
                                MiniAppCard(
                                    app = app,
                                    onRun = { onOpenMiniApp(app) },
                                    onEdit = {
                                        editingMiniApp = app
                                        showMiniAppEditor = true
                                    },
                                    onRevisions = {
                                        scope.launch {
                                            val revs = viewModel.listRevisions(ExtensionRevisionManager.TYPE_MINI_APP, app.id)
                                            revisionTarget = "小应用快照：${app.name}" to revs
                                        }
                                    },
                                    onDelete = { viewModel.deleteMiniApp(app.id) }
                                )
                            }
                        }
                    }

                    1 -> {
                        item(key = "http_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("声明式 HTTP / Webhook 工具", style = MaterialTheme.typography.titleSmall, color = garden.ink)
                                TextButton(onClick = {
                                    editingHttpTool = null
                                    showHttpToolEditor = true
                                }) {
                                    Text("+ 新建工具", color = garden.bamboo, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        if (httpTools.isEmpty()) {
                            item(key = "http_empty") {
                                WorkshopEmptyHint("零代码配置任意 Webhook / REST API（例如飞书通知、Notion 或 HomeAssistant）。密钥通过 {{secret:名称}} 注入，绝不落盘。")
                            }
                        } else {
                            items(httpTools, key = { it.id }) { tool ->
                                CustomHttpToolCard(
                                    tool = tool,
                                    onToggle = { viewModel.setCustomHttpToolEnabled(tool.id, it) },
                                    onTest = { testingHttpTool = tool },
                                    onEdit = {
                                        editingHttpTool = tool
                                        showHttpToolEditor = true
                                    },
                                    onRevisions = {
                                        scope.launch {
                                            val revs = viewModel.listRevisions(ExtensionRevisionManager.TYPE_HTTP_TOOL, tool.id)
                                            revisionTarget = "HTTP 工具快照：${tool.name}" to revs
                                        }
                                    },
                                    onDelete = { viewModel.deleteCustomHttpTool(tool.id) }
                                )
                            }
                        }
                        item(key = "mcp_entry") {
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                shape = IosSquircleShape(18.dp),
                                color = garden.paperCard,
                                border = BorderStroke(0.6.dp, garden.lineSoft)
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("远程 MCP 工具服务 (${mcpServers.size})", style = MaterialTheme.typography.titleSmall, color = garden.ink)
                                        Text("管理 Streamable HTTP / Legacy SSE MCP 服务与工具开关", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                                    }
                                    OutlinedButton(onClick = { showExtensionsSheet = true }) {
                                        Text("管理 MCP")
                                    }
                                }
                            }
                        }
                        item(key = "ssh_ops_entry") {
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                shape = IosSquircleShape(18.dp),
                                color = garden.paperCard,
                                border = BorderStroke(0.6.dp, garden.lineSoft)
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("远驿 SSH 远程运维 (${sshHosts.size})", style = MaterialTheme.typography.titleSmall, color = garden.ink)
                                        Text("Keystore 加密存密 · 手机端终端 · AI 审批协同执行与 SFTP", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                                    }
                                    OutlinedButton(onClick = { showSshDialog = true }) {
                                        Text("打开终端")
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        item(key = "theme_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("自定义视觉主题", style = MaterialTheme.typography.titleSmall, color = garden.ink)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (settings.activeCustomThemeId.isNotBlank()) {
                                        TextButton(onClick = { viewModel.selectCustomTheme("") }) {
                                            Text("恢复默认", color = garden.cinnabar)
                                        }
                                    }
                                    TextButton(onClick = {
                                        editingTheme = null
                                        showThemeEditor = true
                                    }) {
                                        Text("+ 新建主题", color = garden.bamboo, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                        if (customThemes.isEmpty()) {
                            item(key = "theme_empty") {
                                WorkshopEmptyHint("可新建主题自定义底纸/主色/点缀色、气泡圆角、字体及聊天背景图，也可直接对话让 AI 帮你配一套。")
                            }
                        } else {
                            items(customThemes, key = { it.id }) { theme ->
                                CustomThemeCard(
                                    theme = theme,
                                    isActive = settings.activeCustomThemeId == theme.id && !settings.safeModeActive,
                                    onApply = { viewModel.selectCustomTheme(theme.id) },
                                    onEdit = {
                                        editingTheme = theme
                                        showThemeEditor = true
                                    },
                                    onRevisions = {
                                        scope.launch {
                                            val revs = viewModel.listRevisions(ExtensionRevisionManager.TYPE_THEME, theme.id)
                                            revisionTarget = "主题快照：${theme.name}" to revs
                                        }
                                    },
                                    onDelete = { viewModel.deleteCustomTheme(theme.id) }
                                )
                            }
                        }
                        item(key = "skill_entry") {
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                shape = IosSquircleShape(18.dp),
                                color = garden.paperCard,
                                border = BorderStroke(0.6.dp, garden.lineSoft)
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("工作流技能包 SKILL.md (${skills.size})", style = MaterialTheme.typography.titleSmall, color = garden.ink)
                                        Text("支持 /slug 快捷触发、导入 Markdown / .zip 与目录扫描", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                                    }
                                    OutlinedButton(onClick = { showExtensionsSheet = true }) {
                                        Text("管理技能")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMiniAppEditor) {
        MiniAppEditorDialog(
            initial = editingMiniApp,
            onDismiss = { showMiniAppEditor = false },
            onSave = { slug, name, desc, icon, html ->
                showMiniAppEditor = false
                viewModel.saveMiniApp(editingMiniApp?.id, slug, name, desc, icon, html)
            }
        )
    }

    if (showHttpToolEditor) {
        HttpToolEditorDialog(
            initial = editingHttpTool,
            onDismiss = { showHttpToolEditor = false },
            onSave = { name, slug, desc, method, url, headers, body, schema, extMode, extExpr, risk ->
                showHttpToolEditor = false
                viewModel.saveCustomHttpTool(
                    editingHttpTool?.id, name, slug, desc, method, url,
                    headers, body, schema, extMode, extExpr, risk
                )
            }
        )
    }

    testingHttpTool?.let { tool ->
        HttpToolTestDialog(
            tool = tool,
            viewModel = viewModel,
            onDismiss = { testingHttpTool = null }
        )
    }

    if (showThemeEditor) {
        CustomThemeEditorDialog(
            initial = editingTheme,
            context = context,
            onDismiss = { showThemeEditor = false },
            onSave = { slug, name, isDark, tokens, corner, font, bgPath, bgAlpha, activate ->
                showThemeEditor = false
                viewModel.saveCustomTheme(editingTheme?.id, slug, name, isDark, tokens, corner, font, bgPath, bgAlpha, activate)
            }
        )
    }

    if (showVaultDialog) {
        SecretVaultDialog(
            secrets = secrets,
            hasSecret = { viewModel.hasVaultSecretValue(it) },
            onSave = { name, desc, hosts, secretVal ->
                viewModel.saveVaultSecret(name, desc, hosts, secretVal)
            },
            onDelete = { viewModel.deleteVaultSecret(it) },
            onDismiss = { showVaultDialog = false }
        )
    }

    if (showSshDialog) {
        SshOpsDialog(
            viewModel = viewModel,
            onDismiss = { showSshDialog = false }
        )
    }

    if (showLanSyncDialog) {
        LanSyncDialog(
            viewModel = viewModel,
            onDismiss = { showLanSyncDialog = false }
        )
    }

    revisionTarget?.let { (title, revs) ->
        RevisionHistoryDialog(
            title = title,
            revisions = revs,
            onDismiss = { revisionTarget = null },
            onRestore = { revId ->
                revisionTarget = null
                viewModel.restoreRevision(revId)
            }
        )
    }

    if (showExtensionsSheet) {
        val extSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showExtensionsSheet = false },
            sheetState = extSheetState,
            containerColor = garden.paperCard
        ) {
            ExtensionsSheet(viewModel = viewModel)
        }
    }

    if (showExportsDialog) {
        ExportedFilesDialog(
            files = exportedFiles,
            onSaveToPhone = { file ->
                pendingSaveDocFile = file
                saveDocFileLauncher.launch(file.name)
            },
            onShare = { file ->
                val intent = Intent.createChooser(DocumentExporter.buildShareIntent(context, file), "分享 ${file.name}")
                runCatching { context.startActivity(intent) }
                    .onFailure { viewModel.notify("暂无可接收此文件的应用：${it.message}") }
            },
            onDelete = { file ->
                if (viewModel.deleteExportedDocument(file.name)) {
                    viewModel.notify("已删除 ${file.name}")
                    exportedFiles = viewModel.listExportedDocuments()
                }
            },
            onDismiss = { showExportsDialog = false }
        )
    }
}

@Composable
private fun ExportedFilesDialog(
    files: List<File>,
    onSaveToPhone: (File) -> Unit,
    onShare: (File) -> Unit,
    onDelete: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val garden = LocalGardenColors.current
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = garden.paperCard,
        title = {
            Text(
                "已导出文件 (${files.size})",
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                color = garden.ink
            )
        },
        text = {
            if (files.isEmpty()) {
                Text(
                    "暂无由 AI 导出的交付文件。让望舒把文档导出为 Word (.docx) / Markdown / CSV 后会自动收录于此。",
                    style = MaterialTheme.typography.bodySmall,
                    color = garden.muted
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    files.forEach { file ->
                        val sizeText = if (file.length() >= 1024L) {
                            "${"%.1f".format(Locale.US, file.length() / 1024.0)} KB"
                        } else {
                            "${file.length()} B"
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = garden.paper,
                            border = BorderStroke(0.6.dp, garden.lineSoft)
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = garden.ink,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$sizeText · ${dateFmt.format(Date(file.lastModified()))}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = { onSaveToPhone(file) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("另存到手机", style = MaterialTheme.typography.labelSmall)
                                    }
                                    OutlinedButton(
                                        onClick = { onShare(file) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("分享", style = MaterialTheme.typography.labelSmall)
                                    }
                                    IconButton(
                                        onClick = { onDelete(file) },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "删除",
                                            modifier = Modifier.size(17.dp),
                                            tint = garden.cinnabar
                                        )
                                    }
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

@Composable
private fun WorkshopChipAction(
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
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = garden.bamboo)
            Text(label, style = MaterialTheme.typography.labelSmall, color = garden.ink)
        }
    }
}

@Composable
private fun WorkshopEmptyHint(text: String) {
    val garden = LocalGardenColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = IosSquircleShape(16.dp),
        color = garden.paperCard,
        border = BorderStroke(0.6.dp, garden.lineSoft)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = garden.muted,
            modifier = Modifier.padding(14.dp)
        )
    }
}

@Composable
private fun MiniAppCard(
    app: MiniAppEntity,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onRevisions: () -> Unit,
    onDelete: () -> Unit
) {
    val garden = LocalGardenColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = IosSquircleShape(18.dp),
        color = garden.paperCard,
        border = BorderStroke(0.7.dp, garden.lineSoft)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(app.icon.ifBlank { "🪴" }, fontSize = 24.sp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.name, style = MaterialTheme.typography.titleSmall, color = garden.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(app.description.ifBlank { app.slug }, style = MaterialTheme.typography.labelSmall, color = garden.muted, maxLines = 2)
                    }
                }
                GardenTagPill(text = "沙箱隔离", accent = garden.bamboo, background = garden.bambooSoft)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Code, contentDescription = "源码", modifier = Modifier.size(18.dp), tint = garden.ink)
                    }
                    IconButton(onClick = onRevisions, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.History, contentDescription = "版本", modifier = Modifier.size(18.dp), tint = garden.ink)
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(18.dp), tint = garden.cinnabar)
                    }
                }
                Button(onClick = onRun, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("运行小应用")
                }
            }
        }
    }
}

@Composable
private fun CustomHttpToolCard(
    tool: CustomHttpToolEntity,
    onToggle: (Boolean) -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onRevisions: () -> Unit,
    onDelete: () -> Unit
) {
    val garden = LocalGardenColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = IosSquircleShape(18.dp),
        color = garden.paperCard,
        border = BorderStroke(0.7.dp, garden.lineSoft)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GardenTagPill(text = tool.method, accent = garden.bamboo, background = garden.bambooSoft)
                        Text(tool.name, style = MaterialTheme.typography.titleSmall, color = garden.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text("http__${tool.slug} · ${tool.urlTemplate}", style = MaterialTheme.typography.labelSmall, color = garden.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Switch(checked = tool.enabled, onCheckedChange = onToggle)
            }
            Text(tool.description, style = MaterialTheme.typography.bodySmall, color = garden.text, maxLines = 2)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onTest) { Text("测试") }
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onRevisions) { Text("历史") }
                TextButton(onClick = onDelete) { Text("删除", color = garden.cinnabar) }
            }
        }
    }
}

@Composable
private fun CustomThemeCard(
    theme: CustomThemeEntity,
    isActive: Boolean,
    onApply: () -> Unit,
    onEdit: () -> Unit,
    onRevisions: () -> Unit,
    onDelete: () -> Unit
) {
    val garden = LocalGardenColors.current
    val tokens = remember(theme.tokensJson, theme.isDark) {
        CustomThemeCodec.decodeTokens(theme.tokensJson, theme.isDark)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = IosSquircleShape(18.dp),
        color = garden.paperCard,
        border = BorderStroke(if (isActive) 1.3.dp else 0.7.dp, if (isActive) garden.bamboo else garden.lineSoft)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(theme.name, style = MaterialTheme.typography.titleSmall, color = garden.ink)
                        if (isActive) GardenTagPill("使用中", garden.bamboo, garden.bambooSoft)
                    }
                    Text(
                        text = "${if (theme.isDark) "暗色" else "日间"} · 圆角 ${theme.bubbleCornerDp}dp · 字体 ${theme.fontStyle}",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.muted
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(tokens.paper, tokens.bamboo, tokens.gold, tokens.cinnabar).forEach { hex ->
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(CustomThemeCodec.parseHexColor(hex, garden.bamboo))
                                .border(0.6.dp, garden.line, CircleShape)
                        )
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (!isActive) {
                    TextButton(onClick = onApply) { Text("应用主题", color = garden.bamboo, fontWeight = FontWeight.SemiBold) }
                }
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onRevisions) { Text("历史") }
                TextButton(onClick = onDelete) { Text("删除", color = garden.cinnabar) }
            }
        }
    }
}

@Composable
private fun SecretVaultDialog(
    secrets: List<SecretMetadataEntity>,
    hasSecret: (String) -> Boolean,
    onSave: (name: String, description: String, hostsRaw: String, secretVal: String?) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val garden = LocalGardenColors.current
    var name by remember { mutableStateOf("") }
    var hosts by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var secretInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = garden.paperCard,
        title = { Text("独立凭据库 (Keystore)", color = garden.ink) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "HTTP 工具通过 {{secret:名称}} 引用。密钥仅加密存于手机 Keystore，并强制限制只能发送至下方填写的域名/内网 IP。",
                    style = MaterialTheme.typography.labelSmall,
                    color = garden.muted
                )
                secrets.forEach { s ->
                    val hostsLabel = SkillMarkdownCodec.decodeStringList(s.allowedHostsJson).joinToString(", ")
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = IosSquircleShape(12.dp),
                        color = garden.paper,
                        border = BorderStroke(0.6.dp, garden.lineSoft)
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("{{secret:${s.name}}} ${if (hasSecret(s.name)) "✓已加密" else "⚠空"}", style = MaterialTheme.typography.labelMedium, color = garden.ink)
                                Text("允许域名：$hostsLabel", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                            }
                            IconButton(onClick = { onDelete(s.name) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "删除凭据", tint = garden.cinnabar, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                HorizontalDivider(color = garden.lineSoft)
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("凭据名（如 feishu_bot）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = hosts, onValueChange = { hosts = it }, label = { Text("允许域名/IP（逗号分隔，如 open.feishu.cn, 192.168.1.10）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = secretInput, onValueChange = { secretInput = it }, label = { Text("密钥值 / Token") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("用途备注（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(name, desc, hosts, secretInput)
                    name = ""; hosts = ""; desc = ""; secretInput = ""
                },
                enabled = name.isNotBlank() && hosts.isNotBlank()
            ) { Text("存入凭据库") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@Composable
private fun HttpToolEditorDialog(
    initial: CustomHttpToolEntity?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String, String, String, String, String, String, String) -> Unit
) {
    val garden = LocalGardenColors.current
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var slug by remember { mutableStateOf(initial?.slug.orEmpty()) }
    var desc by remember { mutableStateOf(initial?.description.orEmpty()) }
    var method by remember { mutableStateOf(initial?.method ?: "GET") }
    var url by remember { mutableStateOf(initial?.urlTemplate.orEmpty()) }
    var headers by remember { mutableStateOf(initial?.headersJson ?: """{"Content-Type":"application/json"}""") }
    var body by remember { mutableStateOf(initial?.bodyTemplate.orEmpty()) }
    var schema by remember { mutableStateOf(initial?.parametersSchemaJson ?: """{"type":"object","properties":{"query":{"type":"string"}}}""") }
    var extMode by remember { mutableStateOf(initial?.responseExtractMode ?: "raw") }
    var extExpr by remember { mutableStateOf(initial?.responseExtractExpr.orEmpty()) }
    var riskMode by remember { mutableStateOf(initial?.riskMode ?: "confirm") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = garden.paperCard,
        title = { Text(if (initial == null) "新建声明式 HTTP 工具" else "编辑 HTTP 工具", color = garden.ink) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称 *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = slug, onValueChange = { slug = it }, label = { Text("slug（暴露为 http__slug）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("GET", "POST", "PUT", "PATCH", "DELETE").forEach { m ->
                        FilterChip(selected = method == m, onClick = { method = m }, label = { Text(m) })
                    }
                }
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL 模板（支持 {{arg.x}} / {{secret:k}}）*") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = headers, onValueChange = { headers = it }, label = { Text("Headers JSON") }, modifier = Modifier.fillMaxWidth())
                if (method != "GET") {
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Body 模板") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
                OutlinedTextField(value = schema, onValueChange = { schema = it }, label = { Text("参数 JSON Schema") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("raw" to "原文", "json_path" to "JSONPath", "regex" to "正则").forEach { (k, label) ->
                        FilterChip(selected = extMode == k, onClick = { extMode = k }, label = { Text(label) })
                    }
                }
                if (extMode != "raw") {
                    OutlinedTextField(value = extExpr, onValueChange = { extExpr = it }, label = { Text("提取表达式（如 $.data.url）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = riskMode == "confirm", onClick = { riskMode = "confirm" }, label = { Text("每次审批确认") })
                    FilterChip(selected = riskMode == "auto", onClick = { riskMode = "auto" }, label = { Text("GET自动放行") })
                }
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("功能说明（给 AI 看）") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, slug, desc, method, url, headers, body, schema, extMode, extExpr, riskMode) },
                enabled = name.isNotBlank() && url.isNotBlank()
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun HttpToolTestDialog(
    tool: CustomHttpToolEntity,
    viewModel: QiYiViewModel,
    onDismiss: () -> Unit
) {
    val garden = LocalGardenColors.current
    val scope = rememberCoroutineScope()
    var argsInput by remember { mutableStateOf("{}") }
    var running by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = garden.paperCard,
        title = { Text("测试：${tool.name}", color = garden.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = argsInput, onValueChange = { argsInput = it }, label = { Text("测试参数 JSON") }, modifier = Modifier.fillMaxWidth())
                if (output.isNotBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = IosSquircleShape(12.dp),
                        color = garden.paperDeep
                    ) {
                        Text(output.take(1500), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.padding(10.dp))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !running,
                onClick = {
                    running = true
                    scope.launch {
                        val parsed = runCatching { Json.parseToJsonElement(argsInput).jsonObject }.getOrDefault(JsonObject(emptyMap()))
                        val res = viewModel.testCustomHttpTool(tool, parsed)
                        output = res.getOrElse { "调用失败：${it.message}" }
                        running = false
                    }
                }
            ) { Text(if (running) "请求中…" else "发起测试") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@Composable
private fun CustomThemeEditorDialog(
    initial: CustomThemeEntity?,
    context: Context,
    onDismiss: () -> Unit,
    onSave: (String, String, Boolean, CustomThemeTokens, Int, String, String, Float, Boolean) -> Unit
) {
    val garden = LocalGardenColors.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial?.name ?: "烟雨青瓷") }
    var slug by remember { mutableStateOf(initial?.slug.orEmpty()) }
    var isDark by remember { mutableStateOf(initial?.isDark ?: false) }
    val initTokens = remember(initial) { CustomThemeCodec.decodeTokens(initial?.tokensJson.orEmpty(), initial?.isDark ?: false) }
    var paper by remember { mutableStateOf(initTokens.paper) }
    var paperCard by remember { mutableStateOf(initTokens.paperCard) }
    var ink by remember { mutableStateOf(initTokens.ink) }
    var text by remember { mutableStateOf(initTokens.text) }
    var bamboo by remember { mutableStateOf(initTokens.bamboo) }
    var gold by remember { mutableStateOf(initTokens.gold) }
    var corner by remember { mutableIntStateOf(initial?.bubbleCornerDp ?: 18) }
    var fontStyle by remember { mutableStateOf(initial?.fontStyle ?: "serif") }
    var bgPath by remember { mutableStateOf(initial?.chatBackgroundPath.orEmpty()) }
    var bgAlpha by remember { mutableFloatStateOf(initial?.chatBackgroundAlpha ?: 0.16f) }

    val pickBgLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val savedPath = runCatching {
                val dir = File(context.filesDir, "theme_backgrounds").apply { mkdirs() }
                val outFile = File(dir, "bg_${UUID.randomUUID()}.jpg")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    outFile.outputStream().use { out -> input.copyTo(out) }
                }
                outFile.absolutePath
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (savedPath != null) bgPath = savedPath
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = garden.paperCard,
        title = { Text(if (initial == null) "新建视觉主题" else "编辑视觉主题", color = garden.ink) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("主题名称 *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("深色护眼模式", style = MaterialTheme.typography.bodySmall, color = garden.ink)
                    Switch(checked = isDark, onCheckedChange = {
                        isDark = it
                        val preset = if (it) CustomThemeCodec.defaultDarkTokens else CustomThemeCodec.defaultLightTokens
                        paper = preset.paper; paperCard = preset.paperCard; ink = preset.ink; text = preset.text; bamboo = preset.bamboo; gold = preset.gold
                    })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = paper, onValueChange = { paper = it }, label = { Text("底纸色") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = paperCard, onValueChange = { paperCard = it }, label = { Text("卡片色") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = ink, onValueChange = { ink = it }, label = { Text("墨色") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = bamboo, onValueChange = { bamboo = it }, label = { Text("主强调色") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("正文色") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = gold, onValueChange = { gold = it }, label = { Text("泥金色") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Text("气泡圆角：${corner}dp", style = MaterialTheme.typography.labelSmall, color = garden.ink)
                Slider(value = corner.toFloat(), onValueChange = { corner = it.toInt() }, valueRange = 6f..28f)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("serif" to "宋体古风", "sans" to "现代无衬线", "mono" to "等宽书稿").forEach { (k, label) ->
                        FilterChip(selected = fontStyle == k, onClick = { fontStyle = k }, label = { Text(label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { pickBgLauncher.launch("image/*") }) {
                        Text(if (bgPath.isBlank()) "选聊天背景图" else "更换背景图")
                    }
                    if (bgPath.isNotBlank()) {
                        TextButton(onClick = { bgPath = "" }) { Text("清除", color = garden.cinnabar) }
                    }
                }
                if (bgPath.isNotBlank()) {
                    Text("背景图透明度：${(bgAlpha * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = garden.ink)
                    Slider(value = bgAlpha, onValueChange = { bgAlpha = it }, valueRange = 0.04f..0.60f)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val base = if (isDark) CustomThemeCodec.defaultDarkTokens else CustomThemeCodec.defaultLightTokens
                    val merged = base.copy(
                        paper = CustomThemeCodec.sanitizeHexOrDefault(paper, base.paper),
                        paperCard = CustomThemeCodec.sanitizeHexOrDefault(paperCard, base.paperCard),
                        ink = CustomThemeCodec.sanitizeHexOrDefault(ink, base.ink),
                        text = CustomThemeCodec.sanitizeHexOrDefault(text, base.text),
                        bamboo = CustomThemeCodec.sanitizeHexOrDefault(bamboo, base.bamboo),
                        gold = CustomThemeCodec.sanitizeHexOrDefault(gold, base.gold)
                    )
                    onSave(slug, name, isDark, merged, corner, fontStyle, bgPath, bgAlpha, true)
                },
                enabled = name.isNotBlank()
            ) { Text("保存并应用") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun readBoundedBytes(context: Context, uri: Uri, maxBytes: Int): ByteArray {
    var name = "pack"
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) name = c.getString(0) ?: name
    }
    val out = ByteArrayOutputStream()
    context.contentResolver.openInputStream(uri)?.use { input ->
        val buf = ByteArray(4096)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            require(out.size() + n <= maxBytes) { "$name 体积超出限制。" }
            out.write(buf, 0, n)
        }
    } ?: throw IllegalStateException("无法读取所选文件。")
    return out.toByteArray()
}
