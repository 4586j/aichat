package com.qiyi.companion.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.qiyi.companion.data.QiYiRepository
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.db.ConversationEntity
import com.qiyi.companion.data.db.PersonaEntity
import com.qiyi.companion.data.search.HistoryRoleFilter
import com.qiyi.companion.data.search.HistorySearchFilter
import com.qiyi.companion.data.search.HistoryTimeRange
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.theme.GardenSealAvatar
import com.qiyi.companion.ui.theme.IosSquircleShape
import com.qiyi.companion.ui.theme.LocalGardenColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Left slide-out IDE-style collapsible folder history drawer:
 * - Groups single chats under each Persona folder (expandable/collapsible, + new chat, delete)
 * - Groups multi-persona group chats under a dedicated 「雅集群聊」 folder (+ new group, delete)
 */
@Composable
fun HistoryDrawerContent(
    viewModel: QiYiViewModel,
    onSelectConversationDone: () -> Unit,
    onCreateGroupChat: () -> Unit,
    onCloseDrawer: () -> Unit,
    onOpenSshHost: (String?) -> Unit = {}
) {
    val personas by viewModel.personas.collectAsStateWithLifecycle()
    val allConversations by viewModel.allConversations.collectAsStateWithLifecycle()
    val sshHosts by viewModel.sshHosts.collectAsStateWithLifecycle()
    val activeConversationId by viewModel.activeConversationId.collectAsStateWithLifecycle()
    val streamingByConv by viewModel.streamingByConversation.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val pinnedIds = settings.pinnedConversationIds
    val garden = LocalGardenColors.current

    var renamingConv by remember { mutableStateOf<ConversationEntity?>(null) }
    var renameInput by remember { mutableStateOf("") }

    // Folder expanded state map (key = personaId or "__group__"), defaults to expanded = true
    val expandedFolders = remember { mutableStateMapOf<String, Boolean>() }
    val formatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    var searchQuery by remember { mutableStateOf("") }
    var searchRoleFilter by remember { mutableStateOf(HistoryRoleFilter.ALL) }
    var searchTimeRange by remember { mutableStateOf(HistoryTimeRange.ALL) }
    var searchPersonaId by remember { mutableStateOf<String?>(null) }
    var showPersonaFilterMenu by remember { mutableStateOf(false) }
    var searchHits by remember { mutableStateOf<List<QiYiRepository.HistorySearchHit>>(emptyList()) }

    LaunchedEffect(searchQuery, searchRoleFilter, searchTimeRange, searchPersonaId) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            searchHits = emptyList()
        } else {
            kotlinx.coroutines.delay(180L)
            searchHits = viewModel.searchHistory(
                query = q,
                filter = HistorySearchFilter(
                    personaId = searchPersonaId,
                    roleFilter = searchRoleFilter,
                    timeRange = searchTimeRange
                )
            )
        }
    }

    var historyModeFilter by remember(settings.chatMode) { mutableStateOf(settings.chatMode) }
    val isChatModeFilter = historyModeFilter == QiYiRepository.MODE_CHAT
    val visiblePersonas = remember(personas, historyModeFilter) {
        if (isChatModeFilter) personas else personas.filterNot { viewModel.isVaultPersona(it.id) }
    }
    val singleChatsByPersona = remember(allConversations, pinnedIds, historyModeFilter) {
        allConversations.filter { conv ->
            !conv.isGroup && !conv.id.startsWith("ssh_ops_") && if (isChatModeFilter) {
                conv.mode == QiYiRepository.MODE_CHAT || viewModel.isVaultPersona(conv.personaId)
            } else {
                conv.mode != QiYiRepository.MODE_CHAT && !viewModel.isVaultPersona(conv.personaId)
            }
        }
            .sortedWith(compareByDescending<ConversationEntity> { it.id in pinnedIds }.thenByDescending { it.updatedAt })
            .groupBy { it.personaId }
    }
    val modeConversationCount = remember(singleChatsByPersona) {
        singleChatsByPersona.values.sumOf { it.size }
    }
    val groupChats = remember(allConversations, pinnedIds) {
        allConversations.filter { it.isGroup }
            .sortedWith(compareByDescending<ConversationEntity> { it.id in pinnedIds }.thenByDescending { it.updatedAt })
    }
    val sortedSshHosts = remember(sshHosts) {
        sshHosts.sortedWith(compareByDescending<com.qiyi.companion.data.ssh.SshHostProfile> { it.lastConnectedAt }.thenByDescending { it.createdAt })
    }

    val allFolderKeys = remember(personas) { personas.map { it.id } + GROUP_FOLDER_KEY + SSH_FOLDER_KEY }
    val anyExpanded = allFolderKeys.any { expandedFolders[it] ?: true }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(garden.paperCard)
            .statusBarsPadding()
    ) {
        // Drawer Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(garden.paper)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "栖忆 · 历史目录",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = garden.ink
                )
                Text(
                    text = "${if (isChatModeFilter) "陪伴模式" else "Agent 模式"} · 共 $modeConversationCount 段单聊",
                    style = MaterialTheme.typography.labelSmall,
                    color = garden.muted
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        val target = !anyExpanded
                        allFolderKeys.forEach { key -> expandedFolders[key] = target }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = if (anyExpanded) Icons.Default.UnfoldLess else Icons.Default.UnfoldMore,
                        contentDescription = if (anyExpanded) "全部折叠" else "全部展开",
                        tint = garden.bamboo,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onCloseDrawer, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "关闭目录",
                        tint = garden.muted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(garden.cinnabar)
        )

        // Mode Filter Strip inside History Drawer (陪伴 | Agent)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = isChatModeFilter,
                onClick = { historyModeFilter = QiYiRepository.MODE_CHAT },
                label = { Text("陪伴聊天", style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = !isChatModeFilter,
                onClick = { historyModeFilter = QiYiRepository.MODE_AGENT },
                label = { Text("Agent 任务", style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.weight(1f)
            )
        }

        // Global History Search Bar
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("全局搜索历史对话与消息…", style = MaterialTheme.typography.bodySmall) },
            leadingIcon = {
                Icon(Icons.Default.Search, contentDescription = null, tint = garden.muted, modifier = Modifier.size(18.dp))
            },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "清空搜索", tint = garden.muted, modifier = Modifier.size(16.dp))
                    }
                }
            } else null,
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        )

        if (searchQuery.isNotBlank()) {
            val selectedRoleName = searchPersonaId?.let { pid -> personas.firstOrNull { it.id == pid }?.name } ?: "全部角色"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = searchRoleFilter != HistoryRoleFilter.ALL,
                    onClick = {
                        searchRoleFilter = when (searchRoleFilter) {
                            HistoryRoleFilter.ALL -> HistoryRoleFilter.USER
                            HistoryRoleFilter.USER -> HistoryRoleFilter.ASSISTANT
                            HistoryRoleFilter.ASSISTANT -> HistoryRoleFilter.ALL
                        }
                    },
                    label = { Text(searchRoleFilter.label, style = MaterialTheme.typography.labelSmall) }
                )
                FilterChip(
                    selected = searchTimeRange != HistoryTimeRange.ALL,
                    onClick = {
                        searchTimeRange = when (searchTimeRange) {
                            HistoryTimeRange.ALL -> HistoryTimeRange.LAST_7_DAYS
                            HistoryTimeRange.LAST_7_DAYS -> HistoryTimeRange.LAST_30_DAYS
                            HistoryTimeRange.LAST_30_DAYS -> HistoryTimeRange.ALL
                        }
                    },
                    label = { Text(searchTimeRange.label, style = MaterialTheme.typography.labelSmall) }
                )
                Box {
                    FilterChip(
                        selected = searchPersonaId != null,
                        onClick = { showPersonaFilterMenu = true },
                        label = { Text(selectedRoleName, style = MaterialTheme.typography.labelSmall) }
                    )
                    DropdownMenu(
                        expanded = showPersonaFilterMenu,
                        onDismissRequest = { showPersonaFilterMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("全部角色") },
                            onClick = {
                                searchPersonaId = null
                                showPersonaFilterMenu = false
                            }
                        )
                        personas.forEach { role ->
                            DropdownMenuItem(
                                text = { Text(role.name) },
                                onClick = {
                                    searchPersonaId = role.id
                                    showPersonaFilterMenu = false
                                }
                            )
                        }
                    }
                }
            }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (searchHits.isEmpty()) {
                    item {
                        Text(
                            text = "未找到与「${searchQuery.trim()}」匹配的历史消息。",
                            style = MaterialTheme.typography.bodySmall,
                            color = garden.muted,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    items(searchHits, key = { "hit_${it.conversationId}_${it.messageId ?: "title"}" }) { hit ->
                        val isSelected = hit.conversationId == activeConversationId
                        val titleDisplay = if (hit.isGroup) "[群聊] ${hit.conversationTitle}" else hit.conversationTitle
                        val highlightBg = garden.bambooSoft
                        val highlightFg = garden.bambooDark
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    val msgId = hit.messageId
                                    if (msgId != null) {
                                        viewModel.jumpToMessage(hit.conversationId, msgId)
                                    } else {
                                        viewModel.selectConversation(hit.conversationId)
                                    }
                                    searchQuery = ""
                                    onSelectConversationDone()
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) garden.bambooSoft else garden.paper,
                            border = BorderStroke(0.7.dp, if (isSelected) garden.bamboo else garden.lineSoft)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = buildHighlightedSearchText(titleDisplay, hit.matchTerms, highlightBg, highlightFg),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isSelected) garden.bamboo else garden.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (hit.role == "user" || hit.role == "assistant") {
                                        Text(
                                            text = if (hit.role == "user") "我" else "AI",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.bamboo,
                                            modifier = Modifier.padding(horizontal = 5.dp)
                                        )
                                    }
                                    Text(
                                        text = formatter.format(Date(hit.matchedAt)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = garden.muted
                                    )
                                }
                                Text(
                                    text = buildHighlightedSearchText(hit.snippet, hit.matchTerms, highlightBg, highlightFg),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Collapsible Folder Tree
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
            // 1. Persona Folders
            items(visiblePersonas, key = { "folder_${historyModeFilter}_${it.id}" }) { role: PersonaEntity ->
                val convs = singleChatsByPersona[role.id].orEmpty()
                val expanded = expandedFolders[role.id] ?: true

                FolderSectionCard(
                    title = role.name,
                    subtitle = role.model.ifBlank { "默认模型" },
                    count = convs.size,
                    expanded = expanded,
                    leading = {
                        GardenSealAvatar(
                            label = role.avatar.ifBlank { role.name.take(1).ifBlank { "🌿" } },
                            size = 24.dp
                        )
                    },
                    onToggleExpand = { expandedFolders[role.id] = !expanded },
                    onCreateNew = {
                        viewModel.switchChatMode(historyModeFilter)
                        viewModel.selectPersona(role.id)
                        viewModel.startNewConversation()
                        onSelectConversationDone()
                    }
                ) {
                    if (convs.isEmpty()) {
                        Text(
                            text = "暂无对话，点击右侧 + 开启新会话",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted,
                            modifier = Modifier.padding(start = 26.dp, top = 4.dp, bottom = 6.dp)
                        )
                    } else {
                        convs.forEach { conv ->
                            ConversationTreeRow(
                                conv = conv,
                                selected = conv.id == activeConversationId,
                                isPinned = conv.id in pinnedIds,
                                isGenerating = streamingByConv[conv.id]?.isStreaming == true,
                                formattedTime = formatter.format(Date(conv.updatedAt)),
                                onClick = {
                                    viewModel.selectConversation(conv.id)
                                    onSelectConversationDone()
                                },
                                onTogglePin = { viewModel.togglePinConversation(conv.id) },
                                onRename = {
                                    renamingConv = conv
                                    renameInput = conv.title
                                },
                                onDelete = { viewModel.deleteConversation(conv.id) }
                            )
                        }
                    }
                }
            }

            // 3. SSH Remote Ops Folder (远驿 SSH)
            item(key = "folder_ssh") {
                val expanded = expandedFolders[SSH_FOLDER_KEY] ?: true
                FolderSectionCard(
                    title = "远驿 SSH",
                    subtitle = "服务器终端与 AI 运维",
                    count = sortedSshHosts.size,
                    expanded = expanded,
                    leading = {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(garden.goldSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Terminal,
                                contentDescription = null,
                                tint = garden.gold,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    },
                    onToggleExpand = { expandedFolders[SSH_FOLDER_KEY] = !expanded },
                    onCreateNew = {
                        onCloseDrawer()
                        onOpenSshHost(null)
                    }
                ) {
                    if (sortedSshHosts.isEmpty()) {
                        Text(
                            text = "暂无 SSH 主机，点击右侧 + 快速添加服务器",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted,
                            modifier = Modifier.padding(start = 26.dp, top = 4.dp, bottom = 6.dp)
                        )
                    } else {
                        sortedSshHosts.forEach { host ->
                            val sshConvId = "ssh_ops_${host.id}"
                            val isStreaming = streamingByConv[sshConvId]?.isStreaming == true
                            val timeStr = if (host.lastConnectedAt > 0L) formatter.format(Date(host.lastConnectedAt)) else "未连接"
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = garden.paper,
                                border = BorderStroke(0.6.dp, garden.lineSoft),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 18.dp, top = 4.dp)
                                    .clickable {
                                        onCloseDrawer()
                                        onOpenSshHost(host.id)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(if (isStreaming) garden.gold else if (host.lastConnectedAt > 0L) garden.bamboo else garden.muted)
                                            )
                                            Text(
                                                text = host.alias,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = garden.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = "${host.username}@${host.host}:${host.port} · $timeStr",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = garden.muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = "打开 SSH",
                                        tint = garden.muted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Group Chats Folder (雅集群聊)
            item(key = "folder_group") {
                val expanded = expandedFolders[GROUP_FOLDER_KEY] ?: true
                FolderSectionCard(
                    title = "雅集群聊",
                    subtitle = "多角色协同对谈",
                    count = groupChats.size,
                    expanded = expanded,
                    leading = {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(garden.bambooSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Groups,
                                contentDescription = null,
                                tint = garden.bamboo,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    },
                    onToggleExpand = { expandedFolders[GROUP_FOLDER_KEY] = !expanded },
                    onCreateNew = {
                        onCloseDrawer()
                        onCreateGroupChat()
                    }
                ) {
                    if (groupChats.isEmpty()) {
                        Text(
                            text = "暂无群聊，点击右侧 + 发起雅集群聊",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted,
                            modifier = Modifier.padding(start = 26.dp, top = 4.dp, bottom = 6.dp)
                        )
                    } else {
                        groupChats.forEach { conv ->
                            ConversationTreeRow(
                                conv = conv,
                                selected = conv.id == activeConversationId,
                                isPinned = conv.id in pinnedIds,
                                isGenerating = streamingByConv[conv.id]?.isStreaming == true,
                                formattedTime = formatter.format(Date(conv.updatedAt)),
                                onClick = {
                                    viewModel.selectConversation(conv.id)
                                    onSelectConversationDone()
                                },
                                onTogglePin = { viewModel.togglePinConversation(conv.id) },
                                onRename = {
                                    renamingConv = conv
                                    renameInput = conv.title
                                },
                                onDelete = { viewModel.deleteConversation(conv.id) }
                            )
                        }
                    }
                }
            }
            }
        }
    }

    renamingConv?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingConv = null },
            containerColor = garden.paperCard,
            title = { Text("重命名会话", style = MaterialTheme.typography.titleSmall, color = garden.ink) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    label = { Text("会话标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameInput.isNotBlank(),
                    onClick = {
                        viewModel.renameConversation(target.id, renameInput)
                        renamingConv = null
                    }
                ) { Text("保存", color = garden.bamboo) }
            },
            dismissButton = {
                TextButton(onClick = { renamingConv = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun FolderSectionCard(
    title: String,
    subtitle: String,
    count: Int,
    expanded: Boolean,
    leading: @Composable () -> Unit,
    onToggleExpand: () -> Unit,
    onCreateNew: () -> Unit,
    content: @Composable () -> Unit
) {
    val garden = LocalGardenColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = IosSquircleShape(20.dp),
        color = garden.paper,
        border = BorderStroke(0.7.dp, garden.lineSoft)
    ) {
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = if (expanded) "折叠目录" else "展开目录",
                    tint = garden.muted,
                    modifier = Modifier.size(18.dp)
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.FolderOpen else Icons.Default.Folder,
                    contentDescription = null,
                    tint = garden.gold,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                leading()
                Spacer(Modifier.width(7.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = title,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.5.sp,
                            color = garden.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "($count)",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = garden.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onCreateNew),
                    shape = CircleShape,
                    color = garden.paperCard,
                    border = BorderStroke(0.7.dp, garden.line.copy(alpha = 0.8f))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "新建会话",
                            tint = garden.bamboo,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(
                        color = garden.lineSoft,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                    content()
                }
            }
        }
    }
}

@Composable
private fun ConversationTreeRow(
    conv: ConversationEntity,
    selected: Boolean,
    isPinned: Boolean = false,
    isGenerating: Boolean = false,
    formattedTime: String,
    onClick: () -> Unit,
    onTogglePin: () -> Unit = {},
    onRename: () -> Unit = {},
    onDelete: () -> Unit
) {
    val garden = LocalGardenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)
            .height(IntrinsicSize.Min)
    ) {
        // Editor-style vertical tree guide line
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(if (selected || isGenerating) garden.bamboo else garden.lineSoft)
        )
        Spacer(Modifier.width(8.dp))
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected) garden.bambooSoft else Color.Transparent)
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (isPinned) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = "已置顶",
                            tint = garden.bamboo,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    Text(
                        text = conv.title,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (selected || isPinned) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) garden.bamboo else garden.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isGenerating) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = garden.bambooSoft
                        ) {
                            Text(
                                text = "生成中",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = garden.bamboo,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = buildString {
                        append(formattedTime)
                        if (conv.parentConversationId != null) append(" · 分支")
                    },
                    fontSize = 10.sp,
                    color = garden.muted
                )
            }
            IconButton(
                onClick = onTogglePin,
                modifier = Modifier.size(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PushPin,
                    contentDescription = if (isPinned) "取消置顶" else "置顶会话",
                    tint = if (isPinned) garden.bamboo else garden.muted.copy(alpha = 0.7f),
                    modifier = Modifier.size(13.dp)
                )
            }
            IconButton(
                onClick = onRename,
                modifier = Modifier.size(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "重命名",
                    tint = garden.muted.copy(alpha = 0.85f),
                    modifier = Modifier.size(13.dp)
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "删除会话",
                    tint = garden.cinnabar.copy(alpha = 0.85f),
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

private fun buildHighlightedSearchText(
    text: String,
    terms: List<String>,
    highlightBg: Color,
    highlightFg: Color
): AnnotatedString {
    val cleanTerms = terms.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (text.isEmpty() || cleanTerms.isEmpty()) return AnnotatedString(text)
    val lower = text.lowercase(Locale.US)
    val lowerTerms = cleanTerms.map { it.lowercase(Locale.US) }
    val flags = BooleanArray(text.length)
    for (term in lowerTerms) {
        var pos = 0
        while (pos < lower.length) {
            val found = lower.indexOf(term, pos)
            if (found < 0) break
            val end = (found + term.length).coerceAtMost(text.length)
            for (k in found until end) flags[k] = true
            pos = found + term.length
        }
    }
    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val marked = flags[i]
            val start = i
            while (i < text.length && flags[i] == marked) i++
            if (marked) {
                withStyle(
                    SpanStyle(
                        background = highlightBg,
                        color = highlightFg,
                        fontWeight = FontWeight.SemiBold
                    )
                ) {
                    append(text.substring(start, i))
                }
            } else {
                append(text.substring(start, i))
            }
        }
    }
}

private const val GROUP_FOLDER_KEY = "__group_chats__"
private const val SSH_FOLDER_KEY = "__ssh_hosts__"
