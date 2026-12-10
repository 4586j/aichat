package com.qiyi.companion.ui.screens

import android.content.Context
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.db.AgentSkillEntity
import com.qiyi.companion.data.db.McpCachedToolEntity
import com.qiyi.companion.data.db.McpServerEntity
import com.qiyi.companion.data.extensions.SkillMarkdownCodec
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.theme.GardenTagPill
import com.qiyi.companion.ui.theme.GardenWindowButton
import com.qiyi.companion.ui.theme.IosSquircleShape
import com.qiyi.companion.ui.theme.LiquidGlassSegmentedControl
import com.qiyi.companion.ui.theme.LocalGardenColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Composable
fun ExtensionsSheet(
    viewModel: QiYiViewModel
) {
    val context = LocalContext.current
    val garden = LocalGardenColors.current
    val coroutineScope = rememberCoroutineScope()

    val skills by viewModel.agentSkills.collectAsStateWithLifecycle()
    val servers by viewModel.mcpServers.collectAsStateWithLifecycle()
    val cachedTools by viewModel.mcpCachedTools.collectAsStateWithLifecycle()
    val syncingServerId by viewModel.syncingMcpServerId.collectAsStateWithLifecycle()

    var subTab by rememberSaveable { mutableIntStateOf(0) }
    var editingSkill by remember { mutableStateOf<AgentSkillEntity?>(null) }
    var showSkillEditor by remember { mutableStateOf(false) }
    var expandedSkillId by remember { mutableStateOf<String?>(null) }

    var editingServer by remember { mutableStateOf<McpServerEntity?>(null) }
    var showServerEditor by remember { mutableStateOf(false) }
    var expandedServerToolsId by remember { mutableStateOf<String?>(null) }
    var showBridgeGuide by remember { mutableStateOf(false) }

    val importSkillLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val (fileName, bytes) = readBoundedSkillBytes(context, uri)
                if (fileName.endsWith(".zip", ignoreCase = true)) {
                    SkillMarkdownCodec.parseSkillZip(bytes, fileName)
                } else {
                    SkillMarkdownCodec.parseSkillMarkdown(String(bytes, Charsets.UTF_8), fileName)
                }
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { parsed ->
                    viewModel.importParsedSkill(parsed)
                }.onFailure {
                    viewModel.notify(it.message ?: "导入技能文件失败。")
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 640.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "技能包 (Skill) 与 MCP 扩展",
                    fontFamily = FontFamily.Serif,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = garden.ink
                )
                Text(
                    text = "兼容 SKILL.md 渐进加载 · 支持远程 MCP Streamable HTTP / SSE",
                    style = MaterialTheme.typography.labelSmall,
                    color = garden.muted
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        LiquidGlassSegmentedControl(
            labels = listOf("技能 Skills (${skills.count { it.enabled }})", "MCP 服务 (${servers.count { it.enabled }})"),
            selectedIndex = subTab,
            onSelect = { subTab = it },
            icons = listOf(Icons.Default.AutoAwesome, Icons.Default.CloudSync),
            modifier = Modifier.fillMaxWidth(),
            height = 38.dp
        )

        Spacer(Modifier.height(10.dp))

        if (subTab == 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GardenWindowButton(
                    text = "导入 SKILL.md/.zip",
                    primary = true,
                    onClick = {
                        importSkillLauncher.launch(arrayOf("text/*", "application/zip", "*/*"))
                    }
                )
                GardenWindowButton(
                    text = "扫描授权目录",
                    onClick = { viewModel.scanAuthorizedDirectoriesForSkills(context) }
                )
                GardenWindowButton(
                    text = "+ 新建技能",
                    onClick = {
                        editingSkill = null
                        showSkillEditor = true
                    }
                )
            }

            Spacer(Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                if (skills.isEmpty()) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = IosSquircleShape(18.dp),
                            color = garden.paper,
                            border = BorderStroke(0.7.dp, garden.lineSoft)
                        ) {
                            Text(
                                text = "暂无技能包。可导入 SKILL.md / .zip、扫描手机授权目录，或点击「+ 新建技能」。对话中输入 /技能名 即可直达调用。",
                                style = MaterialTheme.typography.bodySmall,
                                color = garden.muted,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                } else {
                    items(skills, key = { it.id }) { skill ->
                        val isExpanded = expandedSkillId == skill.id
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(IosSquircleShape(18.dp))
                                .clickable { expandedSkillId = if (isExpanded) null else skill.id },
                            shape = IosSquircleShape(18.dp),
                            color = garden.paper,
                            border = BorderStroke(
                                0.75.dp,
                                if (skill.enabled) garden.bamboo.copy(alpha = 0.35f) else garden.lineSoft
                            )
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = skill.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = garden.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            GardenTagPill(
                                                text = "/${skill.slug}",
                                                accent = garden.bamboo,
                                                background = garden.bambooSoft
                                            )
                                        }
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            text = skill.description,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.muted,
                                            maxLines = if (isExpanded) 5 else 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Switch(
                                        checked = skill.enabled,
                                        onCheckedChange = { viewModel.setSkillEnabled(skill.id, it) }
                                    )
                                }

                                if (isExpanded) {
                                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 8.dp))
                                    Text(
                                        text = skill.instructions.take(900),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = garden.text,
                                        lineHeight = 18.sp
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        TextButton(onClick = {
                                            editingSkill = skill
                                            showSkillEditor = true
                                        }) {
                                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp), tint = garden.bamboo)
                                            Spacer(Modifier.width(4.dp))
                                            Text("编辑", color = garden.bamboo, style = MaterialTheme.typography.labelSmall)
                                        }
                                        TextButton(onClick = { viewModel.deleteSkill(skill.id) }) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp), tint = garden.cinnabar)
                                            Spacer(Modifier.width(4.dp))
                                            Text("删除", color = garden.cinnabar, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GardenWindowButton(
                    text = "+ 添加 MCP 服务",
                    primary = true,
                    onClick = {
                        editingServer = null
                        showServerEditor = true
                    }
                )
                TextButton(onClick = { showBridgeGuide = !showBridgeGuide }) {
                    Text(
                        text = if (showBridgeGuide) "收起云端桥接指南" else "如何接入电脑 stdio MCP？",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.bamboo
                    )
                }
            }

            if (showBridgeGuide) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    shape = IosSquircleShape(16.dp),
                    color = garden.paper,
                    border = BorderStroke(0.7.dp, garden.lineSoft)
                ) {
                    Text(
                        text = "Android 仅直连远程 HTTP/SSE MCP 服务。若要把服务器上的 stdio MCP（如高德/GitHub/文件系统）暴露给手机，可在服务器用 supergateway 套一层再配 Nginx HTTPS 反代：\n" +
                            "npx -y supergateway --stdio \"npx -y @modelcontextprotocol/server-filesystem /data\" --port 10010 --outputTransport streamableHttp\n" +
                            "然后在上方填入 https://你的域名/mcp/fs 及 Bearer 鉴权密钥即可（密钥仅存 Keystore，绝不入库）。",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.text,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            val toolsByServer = remember(cachedTools) { cachedTools.groupBy { it.serverId } }
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                if (servers.isEmpty()) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = IosSquircleShape(18.dp),
                            color = garden.paper,
                            border = BorderStroke(0.7.dp, garden.lineSoft)
                        ) {
                            Text(
                                text = "暂未配置远程 MCP 服务。点击左上角「+ 添加 MCP 服务」，填入服务 URL 与可选 Bearer Token 并点「测试并同步」即可让望舒调用外部工具。",
                                style = MaterialTheme.typography.bodySmall,
                                color = garden.muted,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                } else {
                    items(servers, key = { it.id }) { srv ->
                        val srvTools = toolsByServer[srv.id].orEmpty()
                        val isSyncing = syncingServerId == srv.id
                        val isExpanded = expandedServerToolsId == srv.id
                        val hasSecret = remember(srv.id, srv.lastSyncedAt) { viewModel.hasMcpSecret(srv.id) }
                        val isLanHttp = srv.endpointUrl.startsWith("http://", ignoreCase = true)

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = IosSquircleShape(18.dp),
                            color = garden.paper,
                            border = BorderStroke(
                                0.75.dp,
                                if (srv.enabled) garden.bamboo.copy(alpha = 0.35f) else garden.lineSoft
                            )
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = srv.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = garden.ink
                                            )
                                            GardenTagPill(
                                                text = srv.transportType,
                                                accent = garden.bamboo,
                                                background = garden.bambooSoft
                                            )
                                            if (isLanHttp) {
                                                GardenTagPill(
                                                    text = "明文HTTP",
                                                    accent = garden.cinnabar,
                                                    background = garden.cinnabarSoft
                                                )
                                            }
                                        }
                                        Text(
                                            text = srv.endpointUrl,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val statusText = buildString {
                                            append(if (hasSecret) "密钥已加密 · " else "无密钥 · ")
                                            append(
                                                when (srv.trustPolicy) {
                                                    "confirm_all" -> "每次确认"
                                                    "trust_all" -> "信任免问"
                                                    else -> "只读自动"
                                                }
                                            )
                                            if (srv.lastSyncMessage.isNotBlank()) {
                                                append(" · ").append(srv.lastSyncMessage)
                                            }
                                        }
                                        Text(
                                            text = statusText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (srv.lastSyncStatus == "error") garden.cinnabar else garden.bamboo,
                                            maxLines = 2
                                        )
                                    }
                                    Switch(
                                        checked = srv.enabled,
                                        onCheckedChange = { viewModel.setMcpServerEnabled(srv.id, it) }
                                    )
                                }

                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    GardenWindowButton(
                                        text = if (isSyncing) "同步中…" else "测试并同步",
                                        enabled = !isSyncing,
                                        primary = true,
                                        onClick = { viewModel.syncMcpServer(srv.id) }
                                    )
                                    TextButton(onClick = {
                                        expandedServerToolsId = if (isExpanded) null else srv.id
                                    }) {
                                        Text(
                                            text = if (isExpanded) "收起工具 (${srvTools.size})" else "工具 (${srvTools.count { it.enabled }}/${srvTools.size})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.ink
                                        )
                                    }
                                    Spacer(Modifier.weight(1f))
                                    IconButton(
                                        onClick = {
                                            editingServer = srv
                                            showServerEditor = true
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = "编辑服务", modifier = Modifier.size(16.dp), tint = garden.muted)
                                    }
                                    IconButton(
                                        onClick = { viewModel.deleteMcpServer(srv.id) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除服务", modifier = Modifier.size(16.dp), tint = garden.cinnabar)
                                    }
                                }

                                if (isExpanded && srvTools.isNotEmpty()) {
                                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 6.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        srvTools.forEach { tool: McpCachedToolEntity ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Text(
                                                            text = tool.remoteName,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = garden.ink
                                                        )
                                                        Text(
                                                            text = if (tool.readOnlyHint && !tool.destructiveHint) "只读" else "需审批",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = if (tool.readOnlyHint && !tool.destructiveHint) garden.bamboo else garden.gold
                                                        )
                                                    }
                                                    if (tool.description.isNotBlank()) {
                                                        Text(
                                                            text = tool.description,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = garden.muted,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                                Switch(
                                                    checked = tool.enabled,
                                                    onCheckedChange = { viewModel.setMcpToolEnabled(tool.id, it) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSkillEditor) {
        SkillEditorDialog(
            initial = editingSkill,
            onDismiss = { showSkillEditor = false },
            onSave = { slug, name, desc, inst ->
                viewModel.saveSkill(editingSkill?.id, slug, name, desc, inst)
                showSkillEditor = false
            }
        )
    }

    if (showServerEditor) {
        val prevHasSecret = editingServer?.let { viewModel.hasMcpSecret(it.id) } ?: false
        McpServerEditorDialog(
            initial = editingServer,
            hasExistingSecret = prevHasSecret,
            onDismiss = { showServerEditor = false },
            onSave = { name, slug, url, transport, headerName, schemePrefix, policy, newSecret, clearSecret ->
                viewModel.saveMcpServer(
                    editingServer?.id,
                    name,
                    slug,
                    url,
                    transport,
                    headerName,
                    schemePrefix,
                    policy,
                    newSecret,
                    clearSecret
                )
                showServerEditor = false
            }
        )
    }
}

@Composable
private fun SkillEditorDialog(
    initial: AgentSkillEntity?,
    onDismiss: () -> Unit,
    onSave: (slug: String, name: String, desc: String, instructions: String) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var slug by remember { mutableStateOf(initial?.slug.orEmpty()) }
    var desc by remember { mutableStateOf(initial?.description.orEmpty()) }
    var inst by remember { mutableStateOf(initial?.instructions.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建 Skill 技能" else "编辑 Skill 技能") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("技能名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = slug,
                    onValueChange = { slug = it },
                    label = { Text("触发标识 (/slug，如 weekly-report)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it },
                    label = { Text("一句话触发摘要（进入静态目录）") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = inst,
                    onValueChange = { inst = it },
                    label = { Text("完整技能规范正文（Markdown）") },
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            GardenWindowButton(
                text = "保存技能",
                primary = true,
                onClick = { onSave(slug, name, desc, inst) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun McpServerEditorDialog(
    initial: McpServerEntity?,
    hasExistingSecret: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        slug: String,
        url: String,
        transport: String,
        headerName: String,
        schemePrefix: String,
        policy: String,
        newSecret: String?,
        clearSecret: Boolean
    ) -> Unit
) {
    val garden = LocalGardenColors.current
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var slug by remember { mutableStateOf(initial?.slug.orEmpty()) }
    var url by remember { mutableStateOf(initial?.endpointUrl.orEmpty()) }
    var transport by remember { mutableStateOf(initial?.transportType ?: "auto") }
    var headerName by remember { mutableStateOf(initial?.authHeaderName ?: "Authorization") }
    var schemePrefix by remember { mutableStateOf(initial?.authSchemePrefix ?: "Bearer ") }
    var policy by remember { mutableStateOf(initial?.trustPolicy ?: "auto_readonly") }
    var secretInput by remember { mutableStateOf("") }
    var clearSecret by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加远程 MCP 服务" else "编辑 MCP 服务") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("服务名称（如：高德地图 / 我的云端工具）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = slug,
                    onValueChange = { slug = it },
                    label = { Text("英文短标识（如 amap / blog）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("服务 URL（https:// 或内网 http://）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("传输协议", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("auto" to "自动协商", "streamable_http" to "Streamable HTTP", "sse" to "Legacy SSE").forEach { (k, label) ->
                        val sel = transport == k
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { transport = k },
                            shape = RoundedCornerShape(999.dp),
                            color = if (sel) garden.bamboo else garden.paper,
                            border = BorderStroke(0.7.dp, if (sel) garden.bamboo else garden.lineSoft)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (sel) garden.paperCard else garden.ink,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Text("审批信任策略", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("auto_readonly" to "只读自动", "confirm_all" to "全确认", "trust_all" to "信任自建").forEach { (k, label) ->
                        val sel = policy == k
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { policy = k },
                            shape = RoundedCornerShape(999.dp),
                            color = if (sel) garden.bamboo else garden.paper,
                            border = BorderStroke(0.7.dp, if (sel) garden.bamboo else garden.lineSoft)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (sel) garden.paperCard else garden.ink,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = headerName,
                        onValueChange = { headerName = it },
                        label = { Text("鉴权 Header") },
                        singleLine = true,
                        modifier = Modifier.weight(1.2f)
                    )
                    OutlinedTextField(
                        value = schemePrefix,
                        onValueChange = { schemePrefix = it },
                        label = { Text("前缀") },
                        singleLine = true,
                        modifier = Modifier.weight(0.8f)
                    )
                }

                OutlinedTextField(
                    value = secretInput,
                    onValueChange = {
                        secretInput = it
                        if (it.isNotBlank()) clearSecret = false
                    },
                    label = { Text(if (hasExistingSecret) "更换 Token/Key（留空保持不变）" else "Token / API Key（可选）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (hasExistingSecret) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = clearSecret,
                            onCheckedChange = {
                                clearSecret = it
                                if (it) secretInput = ""
                            }
                        )
                        Text("保存时清除已加密存储的密钥", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                    }
                }
            }
        },
        confirmButton = {
            GardenWindowButton(
                text = "保存服务",
                primary = true,
                onClick = {
                    onSave(
                        name, slug, url, transport, headerName, schemePrefix, policy,
                        secretInput.ifBlank { null }, clearSecret
                    )
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun readBoundedSkillBytes(context: Context, uri: android.net.Uri): Pair<String, ByteArray> {
    var name = "SKILL.md"
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) name = cursor.getString(idx) ?: name
        }
    }
    val out = ByteArrayOutputStream()
    context.contentResolver.openInputStream(uri)?.use { input ->
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            require(out.size() + n <= 4 * 1024 * 1024) { "技能文件不能超过 4MB。" }
            out.write(buf, 0, n)
        }
    } ?: throw IllegalStateException("无法读取所选技能文件。")
    return name to out.toByteArray()
}
