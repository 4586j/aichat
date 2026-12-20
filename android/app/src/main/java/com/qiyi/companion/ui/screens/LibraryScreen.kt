package com.qiyi.companion.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.db.KnowledgeChunkEntity
import com.qiyi.companion.data.db.KnowledgeDocumentEntity
import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MemoryTripleEntity
import com.qiyi.companion.data.document.DocumentTextExtractor
import com.qiyi.companion.data.document.ScannedPdfNeedsOcrException
import com.qiyi.companion.data.knowledge.StarGraphEngine
import com.qiyi.companion.data.knowledge.StarNodeKind
import com.qiyi.companion.data.media.AvatarImageHelper
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.theme.GardenFormField
import com.qiyi.companion.ui.theme.GardenTagPill
import com.qiyi.companion.ui.theme.GardenWindowButton
import com.qiyi.companion.ui.theme.LocalGardenColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val MemoryCategories = listOf(
    "fact" to "事实",
    "preference" to "偏好",
    "event" to "经历",
    "relationship" to "关系"
)

@Composable
fun LibraryScreen(
    viewModel: QiYiViewModel,
    modifier: Modifier = Modifier
) {
    var subTab by rememberSaveable { mutableIntStateOf(0) }
    val garden = LocalGardenColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            shape = RoundedCornerShape(10.dp),
            color = garden.paperCard,
            border = BorderStroke(1.dp, garden.line)
        ) {
            Column {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text("书阁 · 知识、记忆、星图与日记", style = MaterialTheme.typography.titleMedium, color = garden.ink)
                    Text(
                        text = "支持 TXT/MD/Word/PPT/Excel/PDF 导入、星图可视化与每日流光日记",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.muted
                    )
                }
                TabRow(
                    selectedTabIndex = subTab,
                    containerColor = garden.paperCard
                ) {
                    Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("知识库", maxLines = 1) })
                    Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("记忆库", maxLines = 1) })
                    Tab(selected = subTab == 2, onClick = { subTab = 2 }, text = { Text("星图", maxLines = 1) })
                    Tab(selected = subTab == 3, onClick = { subTab = 3 }, text = { Text("日记", maxLines = 1) })
                }
            }
        }

        when (subTab) {
            0 -> KnowledgeTabContent(viewModel = viewModel)
            1 -> MemoryTabContent(viewModel = viewModel)
            2 -> MemoryGraphTabContent(viewModel = viewModel)
            else -> DiaryEchoTabContent(viewModel = viewModel)
        }
    }
}

@Composable
private fun KnowledgeTabContent(viewModel: QiYiViewModel) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val unlockedVaults by viewModel.unlockedVaults.collectAsStateWithLifecycle()
    val knowledgeVaultScope by viewModel.knowledgeVaultScope.collectAsStateWithLifecycle()
    val documents by viewModel.activeKnowledgeDocuments.collectAsStateWithLifecycle()
    val searchResults by viewModel.knowledgeSearchResults.collectAsStateWithLifecycle()
    val isClippingWeb by viewModel.isClippingWeb.collectAsStateWithLifecycle()
    val tagsVersion by viewModel.knowledgeTagsVersion.collectAsStateWithLifecycle()
    val flashcards by viewModel.flashcards.collectAsStateWithLifecycle()
    val dueFlashcardCount = remember(flashcards) {
        val now = System.currentTimeMillis()
        flashcards.count { it.nextReviewAt <= now }
    }
    var showFlashcardDialog by remember { mutableStateOf(false) }
    val garden = LocalGardenColors.current
    val formatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    val allTags = remember(tagsVersion, documents) { viewModel.allKnowledgeTags() }
    val docTagsMap = remember(tagsVersion, documents) { viewModel.docTagsMap() }
    var selectedTagFilter by rememberSaveable { mutableStateOf("") }
    val filteredDocuments = remember(documents, selectedTagFilter, docTagsMap) {
        if (selectedTagFilter.isBlank()) documents
        else documents.filter { selectedTagFilter in docTagsMap[it.id].orEmpty() }
    }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showPasteDialog by remember { mutableStateOf(false) }
    var showClipDialog by remember { mutableStateOf(false) }
    var pendingOcrPdf by remember { mutableStateOf<Triple<Uri, String, Int>?>(null) }
    var ocrProgressText by remember { mutableStateOf<String?>(null) }
    var previewDoc by remember { mutableStateOf<KnowledgeDocumentEntity?>(null) }
    var previewChunks by remember { mutableStateOf<List<KnowledgeChunkEntity>>(emptyList()) }

    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val (displayName, text) = DocumentTextExtractor.extractTextFromUri(
                    context = context,
                    uri = uri,
                    maxChars = 400_000,
                    fallbackName = "导入文档.txt"
                )
                val title = displayName.substringBeforeLast('.').ifBlank { displayName }
                Triple(title, text, displayName)
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { (title, text, sourceName) ->
                    viewModel.importKnowledgeDocument(title = title, rawContent = text, sourceName = sourceName)
                }.onFailure { err ->
                    if (err is ScannedPdfNeedsOcrException) {
                        pendingOcrPdf = Triple(uri, err.displayName, err.pageCount)
                    } else {
                        viewModel.notify(err.message ?: "导入知识库文件失败。")
                    }
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (unlockedVaults.isNotEmpty()) {
            item(key = "vault_scope_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = knowledgeVaultScope == null,
                        onClick = { viewModel.setKnowledgeVaultScope(null) },
                        label = { Text("公共书阁") }
                    )
                    unlockedVaults.forEach { vault ->
                        FilterChip(
                            selected = knowledgeVaultScope == vault.slotId,
                            onClick = { viewModel.setKnowledgeVaultScope(vault.slotId) },
                            label = { Text("${vault.personaName} · 独立加密库 (${vault.docCount})") }
                        )
                    }
                }
            }
        }

        item(key = "actions") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GardenWindowButton(
                        text = "导入文件",
                        primary = true,
                        onClick = { fileLauncher.launch(DocumentTextExtractor.SUPPORTED_OPEN_DOCUMENT_MIMES) },
                        modifier = Modifier.weight(1f)
                    )
                    GardenWindowButton(
                        text = "网页剪藏",
                        onClick = { showClipDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                    GardenWindowButton(
                        text = "手动笔记",
                        onClick = { showPasteDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (knowledgeVaultScope == null) {
                    GardenWindowButton(
                        text = if (dueFlashcardCount > 0) "✦ 闪卡复习（待复习 $dueFlashcardCount / 共 ${flashcards.size} 张）"
                        else "✦ 闪卡复习 · 从书阁文档自动出题（共 ${flashcards.size} 张）",
                        primary = false,
                        onClick = { showFlashcardDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item(key = "search_box") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = {
                        searchQuery = it
                        if (it.isBlank()) viewModel.searchKnowledge("")
                    },
                    placeholder = { Text("测试本地/混合检索关键词…") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { viewModel.searchKnowledge(searchQuery) }) {
                    Icon(Icons.Default.Search, contentDescription = "检索", modifier = Modifier.size(18.dp))
                }
            }
        }

        if (searchResults.isNotEmpty()) {
            item(key = "search_header") {
                Text(
                    text = "命中片段（${searchResults.size} 条）",
                    style = MaterialTheme.typography.labelMedium,
                    color = garden.bamboo,
                    fontWeight = FontWeight.SemiBold
                )
            }
            items(searchResults, key = { "hit_${it.chunk.id}" }) { hit ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = garden.bambooSoft,
                    border = BorderStroke(0.8.dp, garden.lineStrong)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "《${hit.chunk.documentTitle}》 · 片段 #${hit.chunk.chunkIndex + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = garden.bamboo
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = hit.chunk.content,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (ocrProgressText != null) {
            item(key = "ocr_progress") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = garden.bambooSoft,
                    border = BorderStroke(0.8.dp, garden.bamboo)
                ) {
                    Text(
                        text = ocrProgressText.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = garden.bamboo,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        if (knowledgeVaultScope == null && allTags.isNotEmpty()) {
            item(key = "tag_filter_bar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedTagFilter.isBlank(),
                        onClick = { selectedTagFilter = "" },
                        label = { Text("全部 (${documents.size})") }
                    )
                    allTags.forEach { tag ->
                        FilterChip(
                            selected = selectedTagFilter == tag,
                            onClick = { selectedTagFilter = if (selectedTagFilter == tag) "" else tag },
                            label = { Text("#$tag") }
                        )
                    }
                }
            }
        }

        item(key = "docs_header") {
            Text(
                text = "已藏文档（${filteredDocuments.size} 篇，点击可预览切片与管理标签）",
                style = MaterialTheme.typography.labelMedium,
                color = garden.muted
            )
        }

        if (filteredDocuments.isEmpty()) {
            item(key = "empty_docs") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = garden.paperCard,
                    border = BorderStroke(0.8.dp, garden.line)
                ) {
                    Text(
                        text = if (selectedTagFilter.isNotBlank()) {
                            "标签「#$selectedTagFilter」下暂无文档，可点击任意文档添加此标签。"
                        } else {
                            "书阁尚空。导入本地文档或剪藏网页后，对话提问时会自动检索最相关片段并在回复下方生成可点击 [1] 引用溯源角标。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = garden.muted,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(filteredDocuments, key = { it.id }) { doc: KnowledgeDocumentEntity ->
                val docTags = docTagsMap[doc.id].orEmpty()
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            previewDoc = doc
                            coroutineScope.launch {
                                previewChunks = viewModel.listChunksForDocument(doc.id)
                            }
                        },
                    shape = RoundedCornerShape(12.dp),
                    color = garden.paperCard,
                    border = BorderStroke(0.8.dp, garden.line)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (doc.sourceName.startsWith("http")) Icons.Default.Language else Icons.Default.Description,
                            contentDescription = null,
                            tint = garden.bamboo
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = doc.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = garden.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${doc.chunkCount} 个片段 · ${doc.charCount} 字 · ${formatter.format(Date(doc.createdAt))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted
                            )
                            if (docTags.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    docTags.forEach { tag ->
                                        GardenTagPill(
                                            text = "#$tag",
                                            accent = garden.bamboo,
                                            background = garden.bambooSoft
                                        )
                                    }
                                }
                            }
                        }
                        IconButton(onClick = { viewModel.deleteKnowledgeDocument(doc) }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "删除文档", tint = garden.cinnabar)
                        }
                    }
                }
            }
        }
    }

    previewDoc?.let { doc ->
        var newTagInput by remember(doc.id) { mutableStateOf("") }
        val currentTags = docTagsMap[doc.id].orEmpty()
        AlertDialog(
            onDismissRequest = { previewDoc = null },
            containerColor = garden.paperCard,
            title = {
                Column {
                    Text("《${doc.title}》", style = MaterialTheme.typography.titleSmall, color = garden.ink)
                    Text(
                        text = "共 ${previewChunks.size} 个切片 · ${doc.sourceName.ifBlank { "本地导入" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.muted
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Tag editor row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = newTagInput,
                            onValueChange = { newTagInput = it },
                            placeholder = { Text("添加标签（如 工作/财务）", style = MaterialTheme.typography.labelSmall) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            enabled = newTagInput.isNotBlank(),
                            onClick = {
                                viewModel.addTagToDocument(doc.id, newTagInput)
                                newTagInput = ""
                            }
                        ) { Text("添加", color = garden.bamboo) }
                    }
                    if (currentTags.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            currentTags.forEach { tag ->
                                FilterChip(
                                    selected = true,
                                    onClick = { viewModel.removeTagFromDocument(doc.id, tag) },
                                    label = { Text("#$tag ×") }
                                )
                            }
                        }
                    }
                    if (previewChunks.isEmpty()) {
                        Text("正在加载切片…", style = MaterialTheme.typography.bodySmall, color = garden.muted)
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().height(280.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(previewChunks, key = { it.id }) { chunk ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = garden.paper,
                                    border = BorderStroke(0.6.dp, garden.lineSoft)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = "切片 #${chunk.chunkIndex + 1} · ${chunk.content.length} 字",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.bamboo,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = chunk.content,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = garden.text
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.rechunkKnowledgeDocument(doc.id) {
                            coroutineScope.launch {
                                previewChunks = viewModel.listChunksForDocument(doc.id)
                            }
                        }
                    }
                ) { Text("重新结构切片", color = garden.bamboo) }
            },
            dismissButton = {
                TextButton(onClick = { previewDoc = null }) { Text("关闭") }
            }
        )
    }

    if (showFlashcardDialog) {
        FlashcardReviewDialog(
            viewModel = viewModel,
            onDismiss = { showFlashcardDialog = false }
        )
    }

    pendingOcrPdf?.let { (pdfUri, pdfName, pageCount) ->
        val effectivePages = minOf(pageCount, 12)
        AlertDialog(
            onDismissRequest = { pendingOcrPdf = null },
            containerColor = garden.paperCard,
            title = { Text("检测到扫描版 PDF", style = MaterialTheme.typography.titleSmall, color = garden.ink) },
            text = {
                Text(
                    text = "《$pdfName》共 $pageCount 页，无可选中文字层。是否调用当前视觉模型逐页 OCR 识别文字与表格并入库书阁？（单次最多处理前 $effectivePages 页）",
                    style = MaterialTheme.typography.bodySmall,
                    color = garden.text
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingOcrPdf = null
                        ocrProgressText = "正在渲染扫描版 PDF 页面…"
                        coroutineScope.launch(Dispatchers.IO) {
                            val renderRes = runCatching {
                                DocumentTextExtractor.renderPdfPagesForOcr(context, pdfUri, maxPages = 12)
                            }
                            renderRes.onFailure { err ->
                                withContext(Dispatchers.Main) {
                                    ocrProgressText = null
                                    viewModel.notify(err.message ?: "渲染 PDF 页面失败。")
                                }
                                return@launch
                            }
                            val renderedPages = renderRes.getOrThrow()
                            val ocrRes = viewModel.importScannedPdfWithVisionOcr(
                                displayName = pdfName,
                                pages = renderedPages,
                                onProgress = { cur, total ->
                                    coroutineScope.launch(Dispatchers.Main) {
                                        ocrProgressText = "视觉 OCR 识别中：第 $cur / $total 页…"
                                    }
                                }
                            )
                            withContext(Dispatchers.Main) {
                                ocrProgressText = null
                                ocrRes.onSuccess { doc ->
                                    viewModel.notify("视觉 OCR 导入完成：《${doc.title}》（${doc.chunkCount} 个切片）")
                                }.onFailure { err ->
                                    viewModel.notify(err.message ?: "视觉 OCR 识别失败，请确认当前模型支持图片识别。")
                                }
                            }
                        }
                    }
                ) { Text("开始 OCR 识别") }
            },
            dismissButton = {
                TextButton(onClick = { pendingOcrPdf = null }) { Text("取消") }
            }
        )
    }

    if (showPasteDialog) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            title = { Text("手动录入知识笔记") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GardenFormField(value = title, onValueChange = { title = it }, label = "文档标题")
                    GardenFormField(value = body, onValueChange = { body = it }, label = "正文内容（支持 Markdown）", singleLine = false, minLines = 5, maxLines = 10)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.importKnowledgeDocument(title = title.ifBlank { "随手笔记" }, rawContent = body) {
                            showPasteDialog = false
                        }
                    },
                    enabled = body.isNotBlank()
                ) { Text("保存并分块") }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) { Text("取消") }
            }
        )
    }

    if (showClipDialog) {
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showClipDialog = false },
            title = { Text("网页剪藏入库") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("粘贴文章链接，自动清洗 HTML 正文并分块存入书阁知识库。", style = MaterialTheme.typography.bodySmall, color = garden.muted)
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("网页 URL") },
                        placeholder = { Text("https://example.com/article") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.clipWebPage(url) { showClipDialog = false } },
                    enabled = url.isNotBlank() && !isClippingWeb
                ) { Text(if (isClippingWeb) "抓取中…" else "开始剪藏") }
            },
            dismissButton = {
                TextButton(onClick = { showClipDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun MemoryTabContent(viewModel: QiYiViewModel) {
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val garden = LocalGardenColors.current

    val pinnedMemories = remember(memories) { memories.filter { it.isPinned } }
    val activeMemories = remember(memories) { memories.filter { !it.isPinned } }

    var editingMemory by remember { mutableStateOf<MemoryEntity?>(null) }
    var showMemoryDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "add_memory_btn") {
            GardenWindowButton(
                text = "+ 新增长期记忆",
                primary = true,
                onClick = {
                    editingMemory = null
                    showMemoryDialog = true
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (pinnedMemories.isNotEmpty()) {
            item(key = "pinned_hdr") {
                Text("固定记忆（${pinnedMemories.size} 条 · 每轮对话优先常驻）", style = MaterialTheme.typography.labelMedium, color = garden.gold)
            }
            items(pinnedMemories, key = { it.id }) { mem ->
                MemoryCard(
                    mem = mem,
                    onTogglePin = { viewModel.toggleMemoryPinned(mem) },
                    onEdit = { editingMemory = mem; showMemoryDialog = true },
                    onDelete = { viewModel.deleteMemory(mem) }
                )
            }
        }

        item(key = "active_hdr") {
            Text("活跃记忆（${activeMemories.size} 条 · 按关键词与重要度动态召回）", style = MaterialTheme.typography.labelMedium, color = garden.muted)
        }

        if (activeMemories.isEmpty() && pinnedMemories.isEmpty()) {
            item(key = "empty_memories") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = garden.paperCard,
                    border = BorderStroke(0.8.dp, garden.line)
                ) {
                    Text(
                        text = "尚未记录长期记忆。可手动添加偏好与背景，或在对话回复下方点击「记住」一键收录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = garden.muted,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(activeMemories, key = { it.id }) { mem ->
                MemoryCard(
                    mem = mem,
                    onTogglePin = { viewModel.toggleMemoryPinned(mem) },
                    onEdit = { editingMemory = mem; showMemoryDialog = true },
                    onDelete = { viewModel.deleteMemory(mem) }
                )
            }
        }
    }

    if (showMemoryDialog) {
        MemoryEditorDialog(
            initial = editingMemory,
            onDismiss = { showMemoryDialog = false },
            onSave = { category, content, importance ->
                viewModel.saveMemory(
                    existingId = editingMemory?.id,
                    personaId = editingMemory?.personaId,
                    category = category,
                    content = content,
                    importance = importance,
                    isPinned = editingMemory?.isPinned ?: false
                ) { showMemoryDialog = false }
            }
        )
    }
}

@Composable
private fun MemoryCard(
    mem: MemoryEntity,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val garden = LocalGardenColors.current
    val catLabel = MemoryCategories.firstOrNull { it.first == mem.category }?.second ?: mem.category
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = garden.paperCard,
        border = BorderStroke(if (mem.isPinned) 1.2.dp else 0.8.dp, if (mem.isPinned) garden.gold else garden.line)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    GardenTagPill(text = catLabel, accent = garden.ink, background = garden.goldSoft)
                    if (mem.isPinned) {
                        GardenTagPill(text = "固定", accent = garden.paperCard, background = garden.gold)
                    }
                    Text(
                        text = "★".repeat(mem.importance.coerceIn(1, 5)),
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.gold
                    )
                }
                Row {
                    IconButton(onClick = onTogglePin, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Default.PushPin,
                            contentDescription = "置顶/取消固定",
                            modifier = Modifier.size(16.dp),
                            tint = if (mem.isPinned) garden.gold else garden.muted
                        )
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "编辑", modifier = Modifier.size(16.dp), tint = garden.muted)
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(16.dp), tint = garden.cinnabar)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = garden.lineSoft)
            Spacer(Modifier.height(6.dp))
            Text(text = mem.content, style = MaterialTheme.typography.bodyMedium, color = garden.text)
        }
    }
}

@Composable
private fun MemoryGraphTabContent(viewModel: QiYiViewModel) {
    val triples by viewModel.memoryTriples.collectAsStateWithLifecycle()
    val documents by viewModel.knowledgeDocuments.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val tagsVersion by viewModel.knowledgeTagsVersion.collectAsStateWithLifecycle()
    val docTagsMap = remember(tagsVersion, documents) { viewModel.docTagsMap() }
    val garden = LocalGardenColors.current
    val coroutineScope = rememberCoroutineScope()

    var viewMode by rememberSaveable { mutableIntStateOf(0) } // 0 = 星图视图, 1 = 列表管理
    var selectedFilter by remember { mutableStateOf<StarNodeKind?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var prefillSubject by remember { mutableStateOf("我") }
    var chunkPreviewTitle by remember { mutableStateOf<String?>(null) }
    var chunkPreviewItems by remember { mutableStateOf<List<KnowledgeChunkEntity>>(emptyList()) }

    val graphModel by androidx.compose.runtime.produceState(
        initialValue = com.qiyi.companion.data.knowledge.StarGraphModel(emptyList(), emptyList()),
        triples, documents, memories, docTagsMap, selectedFilter
    ) {
        value = withContext(Dispatchers.Default) {
            StarGraphEngine.buildGraph(
                triples = triples,
                documents = documents,
                memories = memories,
                docTagsMap = docTagsMap,
                filterKind = selectedFilter
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Compact view mode switcher bar: 星图视图 vs 列表管理
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(garden.paper)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = viewMode == 0,
                    onClick = { viewMode = 0 },
                    label = { Text("✦ 星图视图", style = MaterialTheme.typography.labelSmall) }
                )
                FilterChip(
                    selected = viewMode == 1,
                    onClick = { viewMode = 1 },
                    label = { Text("列表管理（${triples.size}）", style = MaterialTheme.typography.labelSmall) }
                )
            }
            Text(
                text = "${graphModel.nodes.size} 星 · ${graphModel.edges.size} 轨",
                style = MaterialTheme.typography.labelSmall,
                color = garden.muted
            )
        }
        HorizontalDivider(color = garden.line, thickness = 0.6.dp)

        if (viewMode == 0) {
            StarGraphCanvasPanel(
                model = graphModel,
                triples = triples,
                selectedFilter = selectedFilter,
                onSelectFilter = { selectedFilter = it },
                onAddTripleClick = { subj ->
                    prefillSubject = subj?.takeIf { it.isNotBlank() } ?: "我"
                    showAddDialog = true
                },
                onDeleteTriple = { viewModel.deleteMemoryTriple(it) },
                onOpenDocumentChunks = { docId, title ->
                    chunkPreviewTitle = title
                    chunkPreviewItems = emptyList()
                    coroutineScope.launch {
                        chunkPreviewItems = viewModel.listChunksForDocument(docId)
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "add_triple_btn") {
                    GardenWindowButton(
                        text = "+ 新增关系三元组（主体 — 关系 → 客体）",
                        primary = true,
                        onClick = {
                            prefillSubject = "我"
                            showAddDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (triples.isEmpty()) {
                    item(key = "empty_triples") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = garden.paperCard,
                            border = BorderStroke(0.8.dp, garden.line)
                        ) {
                            Text(
                                text = "关系图谱用于记录结构化事实（如「我 — 职业 → 软件工程师」「我 — 偏爱 → 清茶与夜雨」），对话时自动随长期记忆注入。",
                                style = MaterialTheme.typography.bodySmall,
                                color = garden.muted,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    items(triples, key = { it.id }) { triple: MemoryTripleEntity ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = garden.paperCard,
                            border = BorderStroke(0.8.dp, garden.line)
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
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    GardenTagPill(text = triple.subject, accent = garden.paperCard, background = garden.bamboo)
                                    Text("— ${triple.predicate} →", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                                    GardenTagPill(text = triple.objectValue, accent = garden.ink, background = garden.goldSoft)
                                }
                                IconButton(onClick = { viewModel.deleteMemoryTriple(triple) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "删除", tint = garden.cinnabar, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var subject by remember(prefillSubject) { mutableStateOf(prefillSubject) }
        var predicate by remember { mutableStateOf("") }
        var obj by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("新增关系图谱三元组") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GardenFormField(value = subject, onValueChange = { subject = it }, label = "主体（如：我）")
                    GardenFormField(value = predicate, onValueChange = { predicate = it }, label = "关系（如：擅长 / 居住在 / 喜欢）")
                    GardenFormField(value = obj, onValueChange = { obj = it }, label = "客体（如：Kotlin / 杭州 / 龙井）")
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.addMemoryTriple(subject, predicate, obj) { showAddDialog = false } },
                    enabled = subject.isNotBlank() && predicate.isNotBlank() && obj.isNotBlank()
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("取消") }
            }
        )
    }

    chunkPreviewTitle?.let { docTitle ->
        AlertDialog(
            onDismissRequest = { chunkPreviewTitle = null },
            containerColor = garden.paperCard,
            title = {
                Text(
                    text = docTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = garden.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (chunkPreviewItems.isEmpty()) {
                        Text("正在载入文档切片…", style = MaterialTheme.typography.bodySmall, color = garden.muted)
                    } else {
                        chunkPreviewItems.forEach { chunk ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = garden.paper,
                                border = BorderStroke(0.6.dp, garden.line),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "片段 #${chunk.chunkIndex + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = garden.bamboo
                                    )
                                    Text(
                                        text = chunk.content,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = garden.ink
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { chunkPreviewTitle = null }) { Text("关闭") }
            }
        )
    }
}

@Composable
private fun MemoryEditorDialog(
    initial: MemoryEntity?,
    onDismiss: () -> Unit,
    onSave: (category: String, content: String, importance: Int) -> Unit
) {
    var category by remember(initial) { mutableStateOf(initial?.category ?: "fact") }
    var content by remember(initial) { mutableStateOf(initial?.content.orEmpty()) }
    var importance by remember(initial) { mutableStateOf((initial?.importance ?: 3).toFloat()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新增长期记忆" else "编辑长期记忆") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MemoryCategories.forEach { (key, label) ->
                        FilterChip(
                            selected = category == key,
                            onClick = { category = key },
                            label = { Text(label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("记忆内容 *") },
                    placeholder = { Text("例如：我习惯晚上 11 点后专注写代码，偏爱简洁直接的回答。") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                Column {
                    Text(text = "重要度：${importance.toInt()} / 5", style = MaterialTheme.typography.labelMedium)
                    Slider(value = importance, onValueChange = { importance = it }, valueRange = 1f..5f, steps = 3)
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(category, content, importance.toInt()) }, enabled = content.isNotBlank()) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
