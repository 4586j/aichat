package com.qiyi.companion.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.diary.DiaryEntry
import com.qiyi.companion.data.diary.DiaryJournalStore
import com.qiyi.companion.data.media.GardenCardImageExporter
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.theme.GardenTagPill
import com.qiyi.companion.ui.theme.GardenWindowButton
import com.qiyi.companion.ui.theme.LocalGardenColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DiaryEchoTabContent(viewModel: QiYiViewModel) {
    val entries by viewModel.diaryEntries.collectAsStateWithLifecycle()
    val isGenerating by viewModel.isGeneratingDiary.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val garden = LocalGardenColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val todayKey = remember { DiaryJournalStore.dateKeyFor() }
    val heatmapCells = remember(entries) { DiaryJournalStore.buildHeatmapDays(entries, days = 35) }
    var selectedDateFilter by remember { mutableStateOf<String?>(null) }
    var editingEntry by remember { mutableStateOf<DiaryEntry?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    val displayedEntries = remember(entries, selectedDateFilter) {
        if (selectedDateFilter == null) entries
        else entries.filter { it.dateKey == selectedDateFilter }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Hero Action Card: Generate Today's Echo + Write Manually
        item(key = "diary_hero") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = garden.paperCard,
                border = BorderStroke(0.8.dp, garden.line)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "流光日记 · 每日回响",
                                fontFamily = FontFamily.Serif,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = garden.ink
                            )
                            Text(
                                text = "自动凝练当日对话、新沉淀记忆与书阁新藏，已收录 ${entries.size} 篇",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted
                            )
                        }
                        GardenTagPill(
                            text = todayKey,
                            accent = garden.bamboo,
                            background = garden.bambooSoft
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GardenWindowButton(
                            text = if (isGenerating) "正在凝练今日回响…" else "✦ 生成今日回响",
                            primary = true,
                            enabled = !isGenerating,
                            onClick = { viewModel.generateDailyEcho(todayKey) },
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                editingEntry = entries.firstOrNull { it.dateKey == todayKey }
                                    ?: DiaryEntry(dateKey = todayKey, title = "", mood = "宁静", summary = "")
                                showEditor = true
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("手写一笔", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        // 2. 35-Day Bamboo-Jade Heatmap Card
        item(key = "diary_heatmap") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = garden.paperCard,
                border = BorderStroke(0.8.dp, garden.line)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "近 35 日流光热力图",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = garden.ink
                        )
                        if (selectedDateFilter != null) {
                            Text(
                                text = "筛选：$selectedDateFilter（点此清除）",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.bamboo,
                                modifier = Modifier.clickable { selectedDateFilter = null }
                            )
                        } else {
                            Text(
                                text = "点击任意格筛选当日",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted
                            )
                        }
                    }

                    // 5 rows x 7 columns
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        heatmapCells.chunked(7).forEach { week ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                week.forEach { cell ->
                                    val isSelected = selectedDateFilter == cell.dateKey
                                    val bgColor = when (cell.level) {
                                        3 -> garden.bamboo
                                        2 -> garden.bamboo.copy(alpha = 0.62f)
                                        1 -> garden.bamboo.copy(alpha = 0.30f)
                                        else -> garden.line.copy(alpha = 0.38f)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1.45f)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(bgColor)
                                            .clickable {
                                                selectedDateFilter = if (isSelected) null else cell.dateKey
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = cell.dayOfMonth.toString(),
                                            fontSize = 10.sp,
                                            fontWeight = if (isSelected || cell.dateKey == todayKey) FontWeight.Bold else FontWeight.Normal,
                                            color = if (cell.level >= 2) garden.paperCard else garden.muted
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Diary Timeline Entries
        if (displayedEntries.isEmpty()) {
            item(key = "diary_empty") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = garden.paperCard,
                    border = BorderStroke(0.8.dp, garden.line)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (selectedDateFilter != null) "「$selectedDateFilter」暂无流光日记，可点击下方补记或自动回溯生成。"
                            else "尚无流光日记。点击上方「✦ 生成今日回响」，栖忆将为你凝练今日的对话与思考。",
                            style = MaterialTheme.typography.bodySmall,
                            color = garden.muted
                        )
                        if (selectedDateFilter != null) {
                            val targetDate = selectedDateFilter!!
                            OutlinedButton(onClick = { viewModel.generateDailyEcho(targetDate) }) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("为 $targetDate 生成回响", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        } else {
            items(displayedEntries, key = { it.dateKey }) { entry ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = garden.paperCard,
                    border = BorderStroke(0.8.dp, garden.line)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                GardenTagPill(
                                    text = entry.dateKey,
                                    accent = garden.paperCard,
                                    background = garden.bamboo
                                )
                                GardenTagPill(
                                    text = "${DiaryJournalStore.moodEmoji(entry.mood)} ${entry.mood}",
                                    accent = garden.ink,
                                    background = garden.goldSoft
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            val cardBody = buildString {
                                                append("▌ ${entry.title}\n")
                                                append("${entry.dateKey} · ${DiaryJournalStore.moodEmoji(entry.mood)} ${entry.mood}\n\n")
                                                append(entry.summary)
                                                if (entry.highlights.isNotEmpty()) {
                                                    append("\n\n")
                                                    entry.highlights.forEach { append("• $it\n") }
                                                }
                                            }.trim()
                                            val isDark = garden.paper.red < 0.3f
                                            val img = GardenCardImageExporter.renderLongImageToCache(
                                                context = context,
                                                speakerName = "栖忆 · 流光日记",
                                                rawContent = cardBody,
                                                isDarkTheme = isDark
                                            )
                                            val intent = GardenCardImageExporter.buildShareImageIntent(context, img)
                                            withContext(Dispatchers.Main) {
                                                context.startActivity(Intent.createChooser(intent, "分享流光日记长图"))
                                            }
                                        }
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = "长图分享", tint = garden.bamboo, modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = { viewModel.generateDailyEcho(entry.dateKey) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = "重新生成", tint = garden.muted, modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = {
                                        editingEntry = entry
                                        showEditor = true
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "编辑", tint = garden.muted, modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = { viewModel.deleteDiaryEntry(entry.dateKey) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "删除", tint = garden.cinnabar, modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        Text(
                            text = entry.title,
                            fontFamily = FontFamily.Serif,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = garden.ink
                        )

                        Text(
                            text = entry.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = garden.ink
                        )

                        if (entry.highlights.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = garden.paper,
                                border = BorderStroke(0.6.dp, garden.line),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    entry.highlights.forEach { hl ->
                                        Text(
                                            text = "• $hl",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.ink
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = "对话 ${entry.messageCount} 条 · 记忆 ${entry.memoryCount} 条 · 书阁 ${entry.docCount} 篇",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted
                        )
                    }
                }
            }
        }
    }

    if (showEditor && editingEntry != null) {
        val init = editingEntry!!
        var title by remember(init) { mutableStateOf(init.title) }
        var mood by remember(init) { mutableStateOf(init.mood) }
        var summary by remember(init) { mutableStateOf(init.summary) }
        var highlightsText by remember(init) { mutableStateOf(init.highlights.joinToString("\n")) }

        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text("编辑流光日记（${init.dateKey}）") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("标题") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DiaryJournalStore.MOOD_OPTIONS.forEach { m ->
                            FilterChip(
                                selected = mood == m,
                                onClick = { mood = m },
                                label = { Text("${DiaryJournalStore.moodEmoji(m)} $m", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = summary,
                        onValueChange = { summary = it },
                        label = { Text("今日回响正文") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = highlightsText,
                        onValueChange = { highlightsText = it },
                        label = { Text("亮点摘录（每行一条）") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = summary.isNotBlank(),
                    onClick = {
                        viewModel.saveDiaryEntry(
                            init.copy(
                                title = title,
                                mood = mood,
                                summary = summary,
                                highlights = highlightsText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                            )
                        ) { showEditor = false }
                    }
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showEditor = false }) { Text("取消") }
            }
        )
    }
}
