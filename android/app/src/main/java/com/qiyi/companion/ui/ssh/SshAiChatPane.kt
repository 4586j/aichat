package com.qiyi.companion.ui.ssh

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.agent.ApprovalTicket
import com.qiyi.companion.data.agent.DocumentExporter
import com.qiyi.companion.data.agent.UserQuestionTicket
import com.qiyi.companion.data.chat.MessageVersionSummary
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.ssh.ExtractedSshCommand
import com.qiyi.companion.data.ssh.SshCommandExtractor
import com.qiyi.companion.data.ssh.SshCommandRisk
import com.qiyi.companion.data.ssh.SshHostProfile
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.StreamingState
import com.qiyi.companion.ui.theme.GardenExtraColors
import com.qiyi.companion.ui.theme.GardenMarkdownText
import com.qiyi.companion.ui.theme.LocalGardenColors

private val SshTermBg = Color(0xFF0B111C)
private val SshTermCard = Color(0xFF131D2E)
private val SshTermBorder = Color(0xFF283A57)
private val SshTermText = Color(0xFFE8F0FC)
private val SshTermMuted = Color(0xFF8CA2C4)
private val SshTermGold = Color(0xFFF6CA6E)
private val SshTermJade = Color(0xFF5ED8AC)
private val SshTermCoral = Color(0xFFF28B82)

/** High-contrast dark terminal palette so GardenMarkdownText renders tables/code/callouts crisply. */
private val SshTerminalGardenColors = GardenExtraColors(
    paper = SshTermBg,
    paperDeep = Color(0xFF172338),
    paperCard = SshTermCard,
    paperTint = Color(0xFF162736),
    ink = SshTermText,
    text = Color(0xFFDCE7FA),
    muted = SshTermMuted,
    bamboo = SshTermJade,
    bambooDark = Color(0xFF9DF0D2),
    bambooSoft = Color(0xFF163532),
    cinnabar = SshTermCoral,
    cinnabarDark = Color(0xFFFFB4AC),
    cinnabarSoft = Color(0xFF361D20),
    gold = SshTermGold,
    goldSoft = Color(0xFF332917),
    line = SshTermBorder,
    lineStrong = Color(0xFF3B5378),
    lineSoft = Color(0xFF1E2D45),
    userBubble = Color(0xFF1D3152),
    onUserBubble = SshTermText,
    assistantBubble = SshTermCard,
    onAssistantBubble = SshTermText,
    reasoningBg = Color(0xFF0F1828),
    reasoningBorder = SshTermBorder,
    goldAccent = SshTermGold,
    subtleBorder = SshTermBorder,
    isDark = true
)

/**
 * Full-featured AI conversation pane embedded inside SSH Ops (supports both single-host focus
 * and multi-host fleet mode):
 * - Rich Markdown/table/code rendering via GardenMarkdownText
 * - One-tap copy, fill-to-terminal, and direct run (with risk indicator) for extracted shell commands
 * - Collapsible reasoning & tool execution trace
 * - In-place Approval card (with session trust checkbox) and Ask-User interactive question card
 * - Inline multi-version switcher (`‹ 1 / 2 ›`) & Regenerate
 */
@Composable
fun SshAiChatPane(
    convId: String,
    activeHost: SshHostProfile?,
    hosts: List<SshHostProfile>,
    viewModel: QiYiViewModel,
    streaming: StreamingState?,
    pendingApproval: ApprovalTicket?,
    pendingQuestion: UserQuestionTicket?,
    turnContextNote: String,
    onSendPrompt: (String) -> Unit,
    onFillCommandToTerminal: ((String) -> Unit)?,
    onRunCommandInTerminal: ((String) -> Unit)?,
    onNotifyLocal: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val personas by viewModel.personas.collectAsStateWithLifecycle()
    val activePersonaId by viewModel.activePersonaId.collectAsStateWithLifecycle()
    val activePersona = remember(personas, activePersonaId) {
        personas.firstOrNull { it.id == activePersonaId } ?: personas.firstOrNull()
    }
    val effectiveModel = remember(activePersona, settings.defaultModel) {
        viewModel.effectiveModelFor(activePersona)
    }

    val messages by remember(convId) { viewModel.observeSshConversationMessages(convId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val versionSummaries by remember(convId) { viewModel.observeConversationVersionSummaries(convId) }
        .collectAsStateWithLifecycle(initialValue = emptyMap())

    var promptInput by remember(convId) { mutableStateOf("") }
    val listState = rememberLazyListState()
    val isBusy = streaming?.isStreaming == true

    fun copyToClipboard(text: String, notice: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("SSH AI", text))
        onNotifyLocal(notice)
    }

    LaunchedEffect(messages.size, streaming?.content?.length, pendingApproval?.ticketId, pendingQuestion?.ticketId) {
        val total = listState.layoutInfo.totalItemsCount
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    val quickPrompts = remember(activeHost?.id, hosts.size) {
        if (activeHost != null) {
            listOf(
                "全面巡检 CPU、内存、磁盘占用与关键服务状态" to "全面巡检",
                "检查最近系统或服务报错日志，定位最可能的问题" to "查报错日志",
                "列出运行中的 Docker 容器及资源占用，检查异常退出" to "查 Docker",
                "排查根目录下占用空间最大的前 10 个目录" to "查磁盘大户",
                "查看当前监听端口与活跃连接，检查异常暴露" to "查端口"
            )
        } else {
            listOf(
                "列出我所有已配置的主机，并逐台做一次简明健康巡检对比" to "全量巡检对比",
                "对比我所有服务器的磁盘和内存占用，指出最需要关注的一台" to "对比资源占用",
                "帮我检查所有服务器的运行时间与系统负载情况" to "查全部负载"
            )
        }
    }

    CompositionLocalProvider(LocalGardenColors provides SshTerminalGardenColors) {
        Column(modifier = modifier) {
            // Readiness warnings (missing model or disabled tools)
            if (effectiveModel.isBlank()) {
                Surface(
                    shape = RoundedCornerShape(0.dp),
                    color = Color(0xFF361D20),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "⚠ 尚未配置模型：请先返回主界面「设置」填写 Base URL、API Key 与默认模型 ID 后再对话。",
                        fontSize = 11.5.sp,
                        color = SshTermCoral,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
                HorizontalDivider(color = SshTermBorder, thickness = 0.6.dp)
            } else if (!settings.toolsEnabled) {
                Surface(
                    shape = RoundedCornerShape(0.dp),
                    color = Color(0xFF332917),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "⚠ 智能工具调用已关闭，AI 暂时无法直接执行 SSH 排查。",
                            fontSize = 11.sp,
                            color = SshTermGold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                viewModel.setLinkageFlags(toolsEnabled = true)
                                onNotifyLocal("已开启智能工具调用，AI 现在可以直接排查服务器。")
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("立即开启", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = SshTermJade)
                        }
                    }
                }
                HorizontalDivider(color = SshTermBorder, thickness = 0.6.dp)
            }

            // Quick AI Ops prompt chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SshTermCard)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                quickPrompts.forEach { (prompt, label) ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF1A2840),
                        border = BorderStroke(0.6.dp, SshTermJade.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(enabled = !isBusy) { onSendPrompt(prompt) }
                    ) {
                        Text(
                            text = "✦ $label",
                            fontSize = 11.sp,
                            color = SshTermJade,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            HorizontalDivider(color = SshTermBorder, thickness = 0.6.dp)

            // Conversation list + live streaming + approval & ask-user cards
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                contentPadding = PaddingValues(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (messages.isEmpty() && !isBusy) {
                    item(key = "ssh_ai_welcome") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = SshTermCard,
                            border = BorderStroke(0.7.dp, SshTermBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (activeHost != null) {
                                        "✦ AI 运维副驾已锁定「${activeHost.alias}」"
                                    } else {
                                        "✦ 跨主机 AI 运维对话（已接入 ${hosts.size} 台服务器）"
                                    },
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SshTermGold
                                )
                                Text(
                                    text = if (activeHost != null) {
                                        "直接用自然语言提问或布置排查任务。当前主机的实时 CPU/内存/磁盘遥测与近期手动终端记录会自动同步给 AI；只读排查自动执行，修改/高危命令会在此原地弹窗由你审批，回复中的命令也可一键填回或直接运行。"
                                    } else {
                                        "你可以直接在这里讨论运维方案，或让 AI 同时巡检、对比多台服务器状态。任何写操作与高危命令均会弹出审批卡片。"
                                    },
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    color = SshTermMuted
                                )
                            }
                        }
                    }
                }

                items(messages, key = { it.id }) { msg: MessageEntity ->
                    SshAiMessageCard(
                        message = msg,
                        versionSummary = versionSummaries[msg.id],
                        canRegenerate = !isBusy && msg.role == "assistant",
                        onSwitchVersion = { delta -> viewModel.switchMessageVersion(msg.id, delta) },
                        onCopyText = { text, notice -> copyToClipboard(text, notice) },
                        onSubmitForm = if (!isBusy) onSendPrompt else null,
                        onRegenerate = {
                            viewModel.regenerateSshOpsReply(
                                convId = convId,
                                message = msg,
                                turnContextNote = turnContextNote,
                                onFeedback = onNotifyLocal
                            )
                        },
                        onFillCommand = onFillCommandToTerminal,
                        onRunCommand = onRunCommandInTerminal
                    )
                }

                if (streaming?.isStreaming == true) {
                    item(key = "ssh_ai_streaming") {
                        SshAiStreamingCard(
                            streaming = streaming,
                            onCopyCode = { code -> copyToClipboard(code, "已复制代码块。") }
                        )
                    }
                }

                // In-place Ask-User interactive question card (prevents hanging when agent invokes ask_user)
                if (pendingQuestion != null) {
                    item(key = "ssh_ai_question_${pendingQuestion.ticketId}") {
                        SshUserQuestionCard(
                            ticket = pendingQuestion,
                            onSubmit = { chosen, custom ->
                                viewModel.answerUserQuestion(
                                    ticketId = pendingQuestion.ticketId,
                                    selectedOptions = chosen,
                                    customText = custom,
                                    skipped = false
                                )
                                onNotifyLocal("已提交选择，继续执行…")
                            },
                            onSkip = {
                                viewModel.answerUserQuestion(
                                    ticketId = pendingQuestion.ticketId,
                                    selectedOptions = emptyList(),
                                    customText = "",
                                    skipped = true
                                )
                                onNotifyLocal("已跳过该问题，继续思考…")
                            }
                        )
                    }
                }

                // In-place Approval Ticket Card (with optional session trust checkbox)
                if (pendingApproval != null) {
                    item(key = "ssh_ai_approval_${pendingApproval.ticketId}") {
                        SshApprovalCard(
                            ticket = pendingApproval,
                            onApprove = { trustSession ->
                                viewModel.resolveApproval(
                                    ticketId = pendingApproval.ticketId,
                                    approved = true,
                                    trustSession = trustSession
                                )
                            },
                            onReject = {
                                viewModel.resolveApproval(
                                    ticketId = pendingApproval.ticketId,
                                    approved = false
                                )
                            }
                        )
                    }
                }
            }

            // Bottom AI Ops input bar
            HorizontalDivider(color = SshTermBorder, thickness = 0.7.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SshTermCard)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = promptInput,
                    onValueChange = { promptInput = it },
                    placeholder = {
                        Text(
                            text = if (activeHost != null) "直接与 AI 交流，或下达排查任务…" else "聊聊运维方案，或让 AI 巡检多台主机…",
                            fontSize = 12.5.sp,
                            color = SshTermMuted
                        )
                    },
                    maxLines = 4,
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = SshTermText),
                    modifier = Modifier.weight(1f)
                )
                if (isBusy) {
                    IconButton(
                        onClick = { viewModel.stopGenerationFor(convId) },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = "停止生成", tint = SshTermCoral)
                    }
                } else {
                    IconButton(
                        enabled = promptInput.isNotBlank(),
                        onClick = {
                            val txt = promptInput.trim()
                            promptInput = ""
                            onSendPrompt(txt)
                        },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送", tint = SshTermGold)
                    }
                }
            }
        }
    }
}

@Composable
private fun SshAiMessageCard(
    message: MessageEntity,
    versionSummary: MessageVersionSummary?,
    canRegenerate: Boolean,
    onSwitchVersion: (Int) -> Unit,
    onCopyText: (String, String) -> Unit,
    onRegenerate: () -> Unit,
    onFillCommand: ((String) -> Unit)?,
    onRunCommand: ((String) -> Unit)?,
    onSubmitForm: ((String) -> Unit)? = null
) {
    val isUser = message.role == "user"
    var reasoningExpanded by remember(message.id) { mutableStateOf(false) }
    var toolTraceExpanded by remember(message.id) { mutableStateOf(false) }
    val cleanDisplay = remember(message.content) {
        DocumentExporter.stripActionTagsForDisplay(message.content).ifBlank { message.content }.trim()
    }
    val extractedCommands = remember(message.id, cleanDisplay, isUser) {
        if (isUser) emptyList() else SshCommandExtractor.extract(cleanDisplay, maxCommands = 6)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isUser) Color(0xFF1D3152) else SshTermCard,
        border = BorderStroke(0.7.dp, if (isUser) SshTermGold.copy(alpha = 0.5f) else SshTermBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isUser) "你" else (message.senderName?.ifBlank { null }?.let { "$it · AI 运维" } ?: "栖忆 · AI 运维"),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isUser) SshTermGold else SshTermJade
                )
                IconButton(
                    onClick = { onCopyText(cleanDisplay, "已复制消息内容。") },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "复制", tint = SshTermMuted, modifier = Modifier.size(13.dp))
                }
            }

            if (!isUser && message.toolTrace.isNotBlank()) {
                val steps = remember(message.toolTrace) { message.toolTrace.lines().count { it.isNotBlank() } }
                SshCollapsibleTraceBox(
                    title = "工具执行轨迹 · $steps 步",
                    body = message.toolTrace,
                    icon = Icons.Default.Build,
                    accent = SshTermGold,
                    expanded = toolTraceExpanded,
                    onToggle = { toolTraceExpanded = !toolTraceExpanded }
                )
            }

            if (!isUser && message.reasoning.isNotBlank()) {
                SshCollapsibleTraceBox(
                    title = "思考过程",
                    body = message.reasoning,
                    icon = Icons.Default.AutoAwesome,
                    accent = SshTermJade,
                    expanded = reasoningExpanded,
                    onToggle = { reasoningExpanded = !reasoningExpanded }
                )
            }

            if (isUser) {
                Text(
                    text = cleanDisplay,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = SshTermText
                )
            } else {
                GardenMarkdownText(
                    markdown = cleanDisplay,
                    textColor = SshTermText,
                    isOnDarkBubble = false,
                    onCopyCode = { code -> onCopyText(code, "已复制代码块。") },
                    onCopyText = onCopyText,
                    onSubmitForm = onSubmitForm,
                    isStreaming = false
                )
            }

            // Extracted runnable shell commands from AI reply
            if (!isUser && extractedCommands.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SshTermBg,
                    border = BorderStroke(0.6.dp, SshTermBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "快捷命令（${extractedCommands.size}）",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SshTermGold
                        )
                        extractedCommands.forEach { item: ExtractedSshCommand ->
                            val riskColor = when (item.risk) {
                                SshCommandRisk.CRITICAL -> SshTermCoral
                                SshCommandRisk.SENSITIVE -> SshTermGold
                                SshCommandRisk.SAFE -> SshTermJade
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(riskColor)
                                )
                                Text(
                                    text = "$ ${item.command}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = SshTermText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (onFillCommand != null) {
                                    TextButton(
                                        onClick = { onFillCommand(item.command) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        modifier = Modifier.height(26.dp)
                                    ) {
                                        Icon(Icons.Default.Terminal, contentDescription = null, tint = SshTermMuted, modifier = Modifier.size(12.dp))
                                        Spacer(Modifier.width(2.dp))
                                        Text("填入", fontSize = 10.5.sp, color = SshTermMuted)
                                    }
                                }
                                if (onRunCommand != null) {
                                    TextButton(
                                        onClick = { onRunCommand(item.command) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        modifier = Modifier.height(26.dp)
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = riskColor, modifier = Modifier.size(13.dp))
                                        Spacer(Modifier.width(2.dp))
                                        Text("执行", fontSize = 10.5.sp, color = riskColor)
                                    }
                                } else {
                                    TextButton(
                                        onClick = { onCopyText(item.command, "已复制命令。") },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        modifier = Modifier.height(26.dp)
                                    ) {
                                        Text("复制", fontSize = 10.5.sp, color = SshTermJade)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Footer: multi-version switcher + regenerate
            if (!isUser) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (versionSummary != null && versionSummary.totalCount >= 2) {
                        val canPrev = versionSummary.activeOrdinal > 1
                        val canNext = versionSummary.activeOrdinal < versionSummary.totalCount
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = SshTermBg,
                            border = BorderStroke(0.6.dp, SshTermBorder)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onSwitchVersion(-1) },
                                    enabled = canPrev,
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        Icons.Default.ChevronLeft,
                                        contentDescription = "上一版本",
                                        tint = if (canPrev) SshTermText else SshTermMuted.copy(alpha = 0.35f),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Text(
                                    text = "${versionSummary.activeOrdinal}/${versionSummary.totalCount}",
                                    fontSize = 10.5.sp,
                                    color = SshTermText,
                                    modifier = Modifier.padding(horizontal = 2.dp)
                                )
                                IconButton(
                                    onClick = { onSwitchVersion(+1) },
                                    enabled = canNext,
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        Icons.Default.ChevronRight,
                                        contentDescription = "下一版本",
                                        tint = if (canNext) SshTermText else SshTermMuted.copy(alpha = 0.35f),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (canRegenerate) {
                        TextButton(
                            onClick = onRegenerate,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier.height(26.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = SshTermMuted, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("重新生成", fontSize = 10.5.sp, color = SshTermMuted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SshAiStreamingCard(
    streaming: StreamingState,
    onCopyCode: (String) -> Unit
) {
    var reasoningExpanded by remember { mutableStateOf(true) }
    var toolExpanded by remember { mutableStateOf(true) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SshTermCard,
        border = BorderStroke(0.8.dp, SshTermJade.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.6.dp, color = SshTermJade)
                Text(
                    text = streaming.toolTrace.lines().lastOrNull { it.isNotBlank() }?.take(64)
                        ?: streaming.statusHint.ifBlank { "AI 正在分析并调用 SSH 工具…" },
                    fontSize = 11.sp,
                    color = SshTermJade,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (streaming.plan.steps.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SshTermBg,
                    border = BorderStroke(0.6.dp, SshTermBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text("执行计划", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = SshTermGold)
                        streaming.plan.steps.forEachIndexed { idx, step ->
                            val mark = when (step.status) {
                                "done" -> "✓"
                                "in_progress" -> "▶"
                                "failed" -> "✗"
                                else -> "○"
                            }
                            Text(
                                text = "$mark ${idx + 1}. ${step.title}",
                                fontSize = 11.sp,
                                color = if (step.status == "done") SshTermJade else SshTermText
                            )
                        }
                    }
                }
            }
            if (streaming.toolTrace.isNotBlank()) {
                val steps = streaming.toolTrace.lines().count { it.isNotBlank() }
                SshCollapsibleTraceBox(
                    title = "工具执行中 · $steps 步",
                    body = streaming.toolTrace,
                    icon = Icons.Default.Build,
                    accent = SshTermGold,
                    expanded = toolExpanded,
                    onToggle = { toolExpanded = !toolExpanded }
                )
            }
            if (streaming.reasoning.isNotBlank()) {
                SshCollapsibleTraceBox(
                    title = "思考过程 · 推理中",
                    body = streaming.reasoning,
                    icon = Icons.Default.AutoAwesome,
                    accent = SshTermJade,
                    expanded = reasoningExpanded,
                    onToggle = { reasoningExpanded = !reasoningExpanded }
                )
            }
            if (streaming.content.isNotBlank()) {
                GardenMarkdownText(
                    markdown = streaming.content,
                    textColor = SshTermText,
                    isOnDarkBubble = false,
                    onCopyCode = onCopyCode,
                    isStreaming = true
                )
            }
        }
    }
}

@Composable
private fun SshCollapsibleTraceBox(
    title: String,
    body: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = SshTermBg,
        border = BorderStroke(0.6.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
                    Text(title, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = accent)
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = SshTermMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
            AnimatedVisibility(visible = expanded) {
                Text(
                    text = body.trim(),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    color = SshTermMuted,
                    modifier = Modifier.padding(start = 9.dp, end = 9.dp, bottom = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun SshApprovalCard(
    ticket: ApprovalTicket,
    onApprove: (trustSession: Boolean) -> Unit,
    onReject: () -> Unit
) {
    var trustSession by remember(ticket.ticketId) { mutableStateOf(false) }
    val isCritical = ticket.title.contains("高危")

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF2A1D1B),
        border = BorderStroke(1.2.dp, if (isCritical) SshTermCoral else SshTermGold),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = ticket.title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = if (isCritical) SshTermCoral else SshTermGold
            )
            Text(
                text = ticket.summary,
                fontSize = 11.5.sp,
                color = SshTermText
            )
            if (ticket.diffPreview.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SshTermBg,
                    border = BorderStroke(0.6.dp, SshTermBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = ticket.diffPreview,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        color = SshTermJade,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
            if (!isCritical) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { trustSession = !trustSession }
                ) {
                    Checkbox(
                        checked = trustSession,
                        onCheckedChange = { trustSession = it },
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "本会话信任同类工具审批（高危命令仍会单独确认）",
                        fontSize = 11.sp,
                        color = SshTermMuted
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onApprove(trustSession && !isCritical) },
                    modifier = Modifier.weight(1f)
                ) { Text("允许执行") }
                OutlinedButton(
                    onClick = onReject,
                    modifier = Modifier.weight(1f)
                ) { Text("拒绝", color = SshTermCoral) }
            }
        }
    }
}

@Composable
private fun SshUserQuestionCard(
    ticket: UserQuestionTicket,
    onSubmit: (selected: List<String>, customText: String) -> Unit,
    onSkip: () -> Unit
) {
    val selected = remember(ticket.ticketId) { mutableStateListOf<String>() }
    var customInput by remember(ticket.ticketId) { mutableStateOf("") }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SshTermCard,
        border = BorderStroke(1.dp, SshTermJade.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "✦ 请确认一下：${ticket.question}",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = SshTermGold
            )
            if (ticket.options.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ticket.options.forEach { opt ->
                        val isSel = opt in selected
                        FilterChip(
                            selected = isSel,
                            onClick = {
                                if (ticket.allowMultiple) {
                                    if (isSel) selected.remove(opt) else selected.add(opt)
                                } else {
                                    selected.clear()
                                    selected.add(opt)
                                }
                            },
                            label = { Text(opt, fontSize = 11.5.sp) }
                        )
                    }
                }
            }
            OutlinedTextField(
                value = customInput,
                onValueChange = { customInput = it },
                placeholder = { Text("补充说明（可选）…", fontSize = 12.sp, color = SshTermMuted) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = SshTermText),
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    enabled = selected.isNotEmpty() || customInput.isNotBlank(),
                    onClick = { onSubmit(selected.toList(), customInput.trim()) },
                    modifier = Modifier.weight(1f)
                ) { Text("确认回复") }
                OutlinedButton(
                    onClick = onSkip,
                    modifier = Modifier.weight(1f)
                ) { Text("跳过", color = SshTermMuted) }
            }
        }
    }
}
