package com.qiyi.companion.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.knowledge.FlashcardItem
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.theme.GardenTagPill
import com.qiyi.companion.ui.theme.GardenWindowButton
import com.qiyi.companion.ui.theme.LocalGardenColors
import java.util.UUID

@Composable
fun FlashcardReviewDialog(
    viewModel: QiYiViewModel,
    onDismiss: () -> Unit
) {
    val garden = LocalGardenColors.current
    val allCards by viewModel.flashcards.collectAsStateWithLifecycle()
    val documents by viewModel.knowledgeDocuments.collectAsStateWithLifecycle()
    val isGenerating by viewModel.isGeneratingFlashcards.collectAsStateWithLifecycle()

    var mode by remember { mutableIntStateOf(0) } // 0 = 沉浸复习, 1 = 卡组管理与出题
    var showAnswer by remember { mutableStateOf(false) }
    var showManualAdd by remember { mutableStateOf(false) }
    var showDocPicker by remember { mutableStateOf(false) }

    val now = System.currentTimeMillis()
    val dueCards = remember(allCards) { allCards.filter { it.nextReviewAt <= now }.sortedBy { it.nextReviewAt } }
    val currentCard = dueCards.firstOrNull()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 18.dp),
            shape = RoundedCornerShape(20.dp),
            color = garden.paper,
            border = BorderStroke(1.dp, garden.line)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.School, contentDescription = null, tint = garden.bamboo, modifier = Modifier.size(20.dp))
                        Column {
                            Text(
                                text = "书阁 · 闪卡复习 (SM-2)",
                                fontFamily = FontFamily.Serif,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = garden.ink
                            )
                            Text(
                                text = "待复习 ${dueCards.size} 张 · 共 ${allCards.size} 张卡片",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "关闭", tint = garden.muted)
                    }
                }

                // Mode pills + quick generate
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = mode == 0,
                            onClick = { mode = 0 },
                            label = { Text("沉浸复习 (${dueCards.size})", style = MaterialTheme.typography.labelSmall) }
                        )
                        FilterChip(
                            selected = mode == 1,
                            onClick = { mode = 1 },
                            label = { Text("卡组管理 (${allCards.size})", style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                    OutlinedButton(
                        enabled = !isGenerating && documents.isNotEmpty(),
                        onClick = { showDocPicker = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        if (isGenerating) {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.6.dp)
                        } else {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text("从书阁出题", style = MaterialTheme.typography.labelSmall)
                    }
                }
                HorizontalDivider(color = garden.line, thickness = 0.7.dp)

                if (mode == 0) {
                    // REVIEW MODE
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (currentCard == null) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = garden.paperCard,
                                border = BorderStroke(0.8.dp, garden.line)
                            ) {
                                Column(
                                    modifier = Modifier.padding(22.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = if (allCards.isEmpty()) "尚未生成复习闪卡" else "今日复习已全部清零 🌿",
                                        fontFamily = FontFamily.Serif,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = garden.ink
                                    )
                                    Text(
                                        text = if (allCards.isEmpty()) "点击右上角「从书阁出题」，即可把本地文档切片自动转化为间隔重复问答卡片。"
                                        else "所有 ${allCards.size} 张卡片均已按 SM-2 记忆曲线排期，到期后会自动提醒回顾。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = garden.muted
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (documents.isNotEmpty()) {
                                            GardenWindowButton(
                                                text = "✦ 从书阁文档出题",
                                                primary = true,
                                                enabled = !isGenerating,
                                                onClick = { showDocPicker = true }
                                            )
                                        }
                                        OutlinedButton(onClick = { showManualAdd = true }) {
                                            Text("+ 手动建卡", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        } else {
                            val totalDone = (allCards.size - dueCards.size).coerceAtLeast(0)
                            LinearProgressIndicator(
                                progress = {
                                    if (allCards.isEmpty()) 0f else (totalDone.toFloat() / allCards.size.toFloat()).coerceIn(0f, 1f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp),
                                color = garden.bamboo,
                                trackColor = garden.line
                            )

                            // Flip Card
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .clickable { showAnswer = !showAnswer },
                                shape = RoundedCornerShape(18.dp),
                                color = garden.paperCard,
                                border = BorderStroke(1.dp, if (showAnswer) garden.bamboo else garden.line)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(18.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        GardenTagPill(
                                            text = currentCard.sourceTitle.ifBlank { "自建闪卡" },
                                            accent = garden.bamboo,
                                            background = garden.bambooSoft
                                        )
                                        Text(
                                            text = "已复习 ${currentCard.repetitions} 次 · 间隔 ${currentCard.intervalDays} 天",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.muted
                                        )
                                    }

                                    Text(
                                        text = "问：",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = garden.bamboo,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = currentCard.front,
                                        fontFamily = FontFamily.Serif,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = garden.ink
                                    )

                                    if (showAnswer) {
                                        HorizontalDivider(color = garden.line, thickness = 0.8.dp)
                                        Text(
                                            text = "答：",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = garden.gold,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = currentCard.back,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = garden.ink
                                        )
                                    } else {
                                        Spacer(Modifier.height(24.dp))
                                        Box(
                                            modifier = Modifier.fillMaxWidth(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "轻触卡片翻转查看答案",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = garden.muted
                                            )
                                        }
                                    }
                                }
                            }

                            if (!showAnswer) {
                                GardenWindowButton(
                                    text = "显示答案",
                                    primary = true,
                                    onClick = { showAnswer = true },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        1 to "重来",
                                        3 to "困难",
                                        4 to "良好",
                                        5 to "轻松"
                                    ).forEach { (q, label) ->
                                        OutlinedButton(
                                            onClick = {
                                                viewModel.reviewFlashcard(currentCard.id, q)
                                                showAnswer = false
                                            },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(label, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // DECK MANAGEMENT MODE
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "fc_add_manual") {
                            GardenWindowButton(
                                text = "+ 手动新建闪卡",
                                primary = true,
                                onClick = { showManualAdd = true },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        items(allCards, key = { it.id }) { card ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = garden.paperCard,
                                border = BorderStroke(0.7.dp, garden.line),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = card.front,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = garden.ink,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = card.back,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = garden.muted,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${card.sourceTitle.ifBlank { "自建" }} · 已复习 ${card.repetitions} 次 · 间隔 ${card.intervalDays} 天",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.bamboo
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.deleteFlashcard(card.id) },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除", tint = garden.cinnabar, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDocPicker) {
        AlertDialog(
            onDismissRequest = { showDocPicker = false },
            title = { Text("选择书阁文档生成闪卡") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    documents.forEach { doc ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = garden.paperCard,
                            border = BorderStroke(0.7.dp, garden.line),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showDocPicker = false
                                    viewModel.generateFlashcardsFromDocument(doc.id)
                                }
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(doc.title, style = MaterialTheme.typography.titleSmall, color = garden.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${doc.chunkCount} 切片 · ${doc.charCount} 字", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDocPicker = false }) { Text("关闭") }
            }
        )
    }

    if (showManualAdd) {
        var front by remember { mutableStateOf("") }
        var back by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showManualAdd = false },
            title = { Text("新建知识闪卡") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = front, onValueChange = { front = it }, label = { Text("正面（问题/概念）") }, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = back, onValueChange = { back = it }, label = { Text("背面（答案/解析）") }, minLines = 2, maxLines = 5, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = front.isNotBlank() && back.isNotBlank(),
                    onClick = {
                        viewModel.addManualFlashcard(
                            FlashcardItem(
                                id = "fc_" + UUID.randomUUID().toString().replace("-", "").take(10),
                                front = front.trim(),
                                back = back.trim(),
                                sourceTitle = "自建闪卡"
                            )
                        )
                        showManualAdd = false
                    }
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showManualAdd = false }) { Text("取消") }
            }
        )
    }
}
