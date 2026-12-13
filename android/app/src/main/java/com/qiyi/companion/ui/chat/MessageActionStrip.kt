package com.qiyi.companion.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiyi.companion.data.chat.MessageRunMetrics
import com.qiyi.companion.data.chat.MessageVersionSummary
import com.qiyi.companion.ui.theme.LocalGardenColors
import java.util.Locale

/**
 * Decluttered action footer for assistant replies:
 * - In-place version switcher (`‹ 2 / 3 ›`) when multiple regenerated versions exist
 * - 4 primary actions: Copy, Read Aloud, Regenerate, More (`···`)
 * - Collapsible generation telemetry chip (model, TTFT, tok/s, cache hit %, tools, citations)
 */
@Composable
fun AssistantMessageActionStrip(
    isSpeaking: Boolean,
    versionSummary: MessageVersionSummary?,
    runMetrics: MessageRunMetrics?,
    onSwitchVersion: (delta: Int) -> Unit,
    onCopy: () -> Unit,
    onToggleSpeak: () -> Unit,
    onRegenerate: () -> Unit,
    onBranch: () -> Unit,
    onRemember: () -> Unit,
    onArchiveToKnowledge: () -> Unit,
    onShareCardImage: () -> Unit,
    onWriteMail: () -> Unit
) {
    val garden = LocalGardenColors.current
    var moreExpanded by remember { mutableStateOf(false) }
    var metricsExpanded by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // Optional in-place version switcher: ‹ 2 / 3 ›
            if (versionSummary != null && versionSummary.totalCount >= 2) {
                val canPrev = versionSummary.activeOrdinal > 1
                val canNext = versionSummary.activeOrdinal < versionSummary.totalCount
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = garden.paperCard,
                    border = BorderStroke(0.6.dp, garden.lineSoft)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp)
                    ) {
                        IconButton(
                            onClick = { onSwitchVersion(-1) },
                            enabled = canPrev,
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ChevronLeft,
                                contentDescription = "上一版本",
                                modifier = Modifier.size(15.dp),
                                tint = if (canPrev) garden.ink else garden.muted.copy(alpha = 0.35f)
                            )
                        }
                        Text(
                            text = "${versionSummary.activeOrdinal} / ${versionSummary.totalCount}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = garden.ink,
                            modifier = Modifier.padding(horizontal = 3.dp)
                        )
                        IconButton(
                            onClick = { onSwitchVersion(+1) },
                            enabled = canNext,
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = "下一版本",
                                modifier = Modifier.size(15.dp),
                                tint = if (canNext) garden.ink else garden.muted.copy(alpha = 0.35f)
                            )
                        }
                    }
                }
            }

            IconButton(onClick = onCopy, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.ContentCopy, contentDescription = "复制", modifier = Modifier.size(16.dp), tint = garden.muted)
            }
            IconButton(onClick = onToggleSpeak, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = if (isSpeaking) Icons.Default.StopCircle else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (isSpeaking) "停止朗读" else "语音朗读",
                    modifier = Modifier.size(17.dp),
                    tint = if (isSpeaking) garden.cinnabar else garden.muted
                )
            }
            IconButton(onClick = onRegenerate, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Refresh, contentDescription = "重新生成", modifier = Modifier.size(17.dp), tint = garden.muted)
            }

            Box {
                IconButton(onClick = { moreExpanded = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.MoreHoriz, contentDescription = "更多操作", modifier = Modifier.size(18.dp), tint = garden.muted)
                }
                DropdownMenu(
                    expanded = moreExpanded,
                    onDismissRequest = { moreExpanded = false }
                ) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.CallSplit, contentDescription = null, modifier = Modifier.size(17.dp)) },
                        text = { Text("从此分支对话") },
                        onClick = {
                            moreExpanded = false
                            onBranch()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(17.dp)) },
                        text = { Text("记入长期记忆") },
                        onClick = {
                            moreExpanded = false
                            onRemember()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.LibraryBooks, contentDescription = null, modifier = Modifier.size(17.dp)) },
                        text = { Text("归档入书阁") },
                        onClick = {
                            moreExpanded = false
                            onArchiveToKnowledge()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(17.dp)) },
                        text = { Text("生成宣纸长图分享") },
                        onClick = {
                            moreExpanded = false
                            onShareCardImage()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.MailOutline, contentDescription = null, modifier = Modifier.size(17.dp)) },
                        text = { Text("写成邮件草稿") },
                        onClick = {
                            moreExpanded = false
                            onWriteMail()
                        }
                    )
                }
            }

            if (runMetrics != null) {
                Spacer(Modifier.weight(1f))
                val durationSec = String.format(Locale.US, "%.1fs", runMetrics.durationMs / 1000.0)
                val speed = if (runMetrics.tokensPerSec >= 1.0) {
                    String.format(Locale.US, "%.0f tok/s", runMetrics.tokensPerSec)
                } else {
                    "${runMetrics.completionTokens} tok"
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (metricsExpanded) garden.bambooSoft else garden.paperCard,
                    border = BorderStroke(0.6.dp, garden.lineSoft),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { metricsExpanded = !metricsExpanded }
                ) {
                    Text(
                        text = "$durationSec · $speed",
                        fontSize = 10.5.sp,
                        color = if (metricsExpanded) garden.bambooDark else garden.muted,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }

        AnimatedVisibility(visible = metricsExpanded && runMetrics != null) {
            runMetrics?.let { m ->
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = garden.paperCard,
                    border = BorderStroke(0.6.dp, garden.lineSoft),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        val ttftSec = String.format(Locale.US, "%.2fs", m.firstTokenMs / 1000.0)
                        val totalSec = String.format(Locale.US, "%.2fs", m.durationMs / 1000.0)
                        val speedStr = String.format(Locale.US, "%.1f tokens/s", m.tokensPerSec)
                        Text(
                            text = "模型：${m.model.ifBlank { "默认模型" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.ink
                        )
                        Text(
                            text = "首字耗时 $ttftSec · 总耗时 $totalSec · 速度 $speedStr",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted
                        )
                        Text(
                            text = "缓存命中 ${m.cacheHitPercent}%（${m.cachedPromptTokens}/${m.promptTokens}）· 工具 ${m.toolCallCount} 步 · 书阁引用 ${m.citationCount} 篇",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted
                        )
                    }
                }
            }
        }
    }
}
