package com.qiyi.companion.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.qiyi.companion.data.QiYiRepository
import com.qiyi.companion.data.media.CloudTtsProtocol
import com.qiyi.companion.data.media.GardenCardImageExporter
import com.qiyi.companion.data.media.VoiceAssistantEngine
import com.qiyi.companion.data.chat.ChatDraft
import com.qiyi.companion.data.chat.MessageRunMetrics
import com.qiyi.companion.data.chat.MessageVersionSummary
import com.qiyi.companion.ui.chat.AssistantMessageActionStrip
import com.qiyi.companion.ui.chat.rememberAsyncBitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LibraryBooks
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.automirrored.filled.ShortText
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.agent.ApprovalTicket
import com.qiyi.companion.data.context.ContextPressureLevel
import com.qiyi.companion.data.document.ChatAttachmentResult
import com.qiyi.companion.data.document.DocumentTextExtractor
import com.qiyi.companion.data.db.ConversationEntity
import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.MusicTrackEntity
import com.qiyi.companion.data.db.PersonaEntity
import com.qiyi.companion.data.agent.DocumentExporter
import com.qiyi.companion.data.agent.UserQuestionTicket
import com.qiyi.companion.data.knowledge.CitationItem
import com.qiyi.companion.data.knowledge.CompanionFollowUpCard
import com.qiyi.companion.data.knowledge.CompanionFollowUpPlanner
import com.qiyi.companion.data.knowledge.KnowledgeEngine
import com.qiyi.companion.ui.onboarding.OnboardingWizardDialog
import com.qiyi.companion.data.media.AvatarImageHelper
import com.qiyi.companion.data.media.musicSourceLabel
import com.qiyi.companion.data.media.StickerCard
import com.qiyi.companion.data.media.StickerCatalog
import com.qiyi.companion.data.media.VaultStickerCard
import com.qiyi.companion.data.vault.VaultSticker
import com.qiyi.companion.data.network.AgentPlanState
import com.qiyi.companion.data.usage.UsageAnalytics
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.QuotaCheckpointState
import com.qiyi.companion.ui.StreamingState
import com.qiyi.companion.ui.theme.CinnabarPillButton
import com.qiyi.companion.ui.theme.GardenMarkdownText
import com.qiyi.companion.ui.theme.GardenSealAvatar
import com.qiyi.companion.ui.theme.GardenTagPill
import com.qiyi.companion.ui.theme.GardenWindowButton
import com.qiyi.companion.ui.theme.IosSquircleShape
import com.qiyi.companion.ui.theme.ComposerSeason
import com.qiyi.companion.ui.theme.LiquidGlassSurface
import com.qiyi.companion.ui.theme.LocalGardenColors
import com.qiyi.companion.ui.theme.SeasonalComposerCornerOverlay
import com.qiyi.companion.ui.theme.SeasonalComposerTopStrip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: QiYiViewModel,
    onWriteAsMail: (subject: String, body: String) -> Unit = { _, _ -> },
    onOpenGroupDialog: () -> Unit = {},
    onOpenMiniApp: (slug: String) -> Unit = {},
    voiceTriggerToken: Int = 0,
    modifier: Modifier = Modifier
) {
    val personas by viewModel.personas.collectAsStateWithLifecycle()
    val activePersonaId by viewModel.activePersonaId.collectAsStateWithLifecycle()
    val activeConversationId by viewModel.activeConversationId.collectAsStateWithLifecycle()
    val activeConversation by viewModel.activeConversation.collectAsStateWithLifecycle()
    val window by viewModel.messageWindow.collectAsStateWithLifecycle()
    val windowReady = activeConversationId == window.conversationId
    val messages = if (windowReady) window.messages else emptyList()
    val hasEarlier = windowReady && window.hasEarlier
    val hasNewer = windowReady && window.hasNewer
    val highlightedMessageId by viewModel.highlightedMessageId.collectAsStateWithLifecycle()
    val messageVersionSummaries by viewModel.messageVersionSummaries.collectAsStateWithLifecycle()
    val messageRunMetrics by viewModel.messageRunMetrics.collectAsStateWithLifecycle()
    val isStreamingActive by remember(viewModel, activeConversationId) {
        viewModel.streaming
            .map { it.isStreaming && it.conversationId == activeConversationId }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val quotaCheckpoint by viewModel.quotaCheckpoint.collectAsStateWithLifecycle()
    val drafts by viewModel.drafts.collectAsStateWithLifecycle()
    val draftsReady by viewModel.draftsReady.collectAsStateWithLifecycle()
    val preparingTurns by viewModel.preparingTurns.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isCompanionMode = viewModel.isCompanionModeActive(activeConversation, activePersonaId)
    val draftKey = ChatDraft.key(
        activeConversationId,
        activePersonaId,
        if (viewModel.isVaultPersona(activePersonaId)) QiYiRepository.MODE_CHAT else settings.chatMode
    )
    val draft = drafts[draftKey]?.text.orEmpty()
    val draftAttachments = drafts[draftKey]?.attachments.orEmpty()
    val canEdit = draftsReady && activePersonaId != null && draftKey !in preparingTurns
    val contextUsage by viewModel.contextUsage.collectAsStateWithLifecycle()
    val isCompacting by viewModel.isCompacting.collectAsStateWithLifecycle()
    val pendingApprovals by viewModel.pendingApprovals.collectAsStateWithLifecycle()
    val pendingQuestions by viewModel.pendingQuestions.collectAsStateWithLifecycle()
    val agentSkills by viewModel.agentSkills.collectAsStateWithLifecycle()
    val mcpServers by viewModel.mcpServers.collectAsStateWithLifecycle()
    val miniApps by viewModel.miniApps.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val musicState by viewModel.musicState.collectAsStateWithLifecycle()
    val btwCard by viewModel.btwCardState.collectAsStateWithLifecycle()
    val activeApprovals = remember(pendingApprovals, activeConversationId) {
        pendingApprovals.values
            .filter { activeConversationId == null || it.conversationId == activeConversationId }
            .sortedBy { it.createdAt }
    }
    val activeQuestions = remember(pendingQuestions, activeConversationId) {
        pendingQuestions.values
            .filter { activeConversationId == null || it.conversationId == activeConversationId }
            .sortedBy { it.createdAt }
    }

    val personaMap = remember(personas) { personas.associateBy { it.id } }
    val activePersona = personas.firstOrNull { it.id == activePersonaId } ?: personas.firstOrNull()
    val effectiveModel = viewModel.effectiveModelFor(activePersona)
    val isGroup = activeConversation?.isGroup == true
    val activeGroupCount = remember(activeConversation, personaMap) {
        activeConversation?.participantIds
            ?.split(",")
            ?.map { it.trim() }
            ?.count { it.isNotEmpty() && it in personaMap }
            ?: 0
    }

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    var pickerKey by rememberSaveable { mutableStateOf(draftKey) }
    var voiceKey by rememberSaveable { mutableStateOf(draftKey) }
    var composerCollapsed by rememberSaveable { mutableStateOf(false) }
    var showChatStateDrawer by rememberSaveable { mutableStateOf(false) }
    var showChatStateDialog by remember { mutableStateOf(false) }
    var showLinkageDialog by remember { mutableStateOf(false) }
    var showExtensionsSheet by remember { mutableStateOf(false) }
    var showContextSheet by remember { mutableStateOf(false) }
    var showModelSwitchSheet by remember { mutableStateOf(false) }
    var showQuickSetupWizard by remember { mutableStateOf(false) }
    var personaMenuExpanded by remember { mutableStateOf(false) }
    var lightboxImagePath by remember { mutableStateOf<String?>(null) }
    var recalled by remember(draftKey) { mutableStateOf<Pair<String?, List<String>>?>(null) }
    var editingRecalledMemory by remember { mutableStateOf<MemoryEntity?>(null) }
    var editingRecalledText by remember { mutableStateOf("") }
    var pendingLongDocument by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var pendingSaveExportFile by remember { mutableStateOf<java.io.File?>(null) }
    var editingUserMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var draftBeforeVoice by remember { mutableStateOf("") }

    val voiceEngine = remember(context) { VoiceAssistantEngine(context) }
    DisposableEffect(voiceEngine) {
        onDispose { voiceEngine.release() }
    }
    val isVoiceListening by voiceEngine.isListening.collectAsStateWithLifecycle()
    val isRecordingAudio by voiceEngine.isRecordingAudio.collectAsStateWithLifecycle()
    var isTranscribingAudio by remember { mutableStateOf(false) }
    val speakingMessageId by voiceEngine.speakingMessageId.collectAsStateWithLifecycle()
    val ttsPlayingKey by viewModel.ttsPlayingKey.collectAsStateWithLifecycle()
    val ttsLoadingKey by viewModel.ttsLoadingKey.collectAsStateWithLifecycle()

    var autoPlayInitialized by remember(activeConversationId) { mutableStateOf(false) }
    var lastAutoPlayedMessageId by remember(activeConversationId) { mutableStateOf<Long?>(null) }
    LaunchedEffect(activeConversationId, messages.lastOrNull()?.id, isStreamingActive, settings.ttsAutoPlay, settings.hasTtsApiKey) {
        val lastMsg = messages.lastOrNull()
        if (!autoPlayInitialized) {
            lastAutoPlayedMessageId = lastMsg?.id
            autoPlayInitialized = true
            return@LaunchedEffect
        }
        if (isStreamingActive || lastMsg == null) return@LaunchedEffect
        if (lastMsg.role == "assistant" && lastMsg.id != lastAutoPlayedMessageId) {
            lastAutoPlayedMessageId = lastMsg.id
            if (settings.ttsAutoPlay && settings.hasTtsApiKey && CloudTtsProtocol.sanitizeTextForSpeech(lastMsg.content).isNotEmpty()) {
                val segs = if (lastMsg.content.contains("|||")) {
                    lastMsg.content.split(Regex("""\s*\|\|\|\s*""")).map { it.trim() }.filter { it.isNotEmpty() }
                } else {
                    listOf(lastMsg.content)
                }
                val firstVoiceIdx = segs.indexOfFirst { CloudTtsProtocol.sanitizeTextForSpeech(it).isNotEmpty() }
                val autoKey = if (settings.ttsVoiceMode == "voice_only" && firstVoiceIdx >= 0) "msg:${lastMsg.id}:$firstVoiceIdx" else "msg:${lastMsg.id}"
                val autoText = if (settings.ttsVoiceMode == "voice_only" && firstVoiceIdx >= 0) segs[firstVoiceIdx] else lastMsg.content
                viewModel.playCloudTts(
                    key = autoKey,
                    rawText = autoText,
                    personaId = lastMsg.senderPersonaId ?: activePersona?.id
                )
            }
        }
    }

    val speechActivityLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotEmpty()) {
                val base = draftBeforeVoice.trimEnd()
                val merged = if (base.isEmpty()) spoken else "$base $spoken"
                viewModel.updateDraftText(merged, voiceKey)
            }
        }
    }

    fun launchSystemSpeechDialogFallback() {
        val intent = VoiceAssistantEngine.buildSpeechActivityIntent(context)
        if (intent.resolveActivity(context.packageManager) != null) {
            runCatching { speechActivityLauncher.launch(intent) }
                .onFailure {
                    viewModel.notify("当前手机未启用系统语音服务，可在「设置 → 语音转文字」配置免费 SenseVoice/Whisper，或用键盘语音键。")
                }
        } else {
            viewModel.notify("当前手机未启用系统语音服务，可在「设置 → 语音转文字」配置免费 SenseVoice/Whisper，或用键盘语音键。")
        }
    }

    fun stopRecordingAndTranscribe() {
        val audioFile = voiceEngine.stopAudioRecording()
        if (audioFile == null) {
            viewModel.notify("录音时间太短，请再试一次。")
            return
        }
        isTranscribingAudio = true
        viewModel.notify("正在将录音转为文字…")
        coroutineScope.launch {
            viewModel.transcribeRecordedAudio(audioFile)
                .onSuccess { text ->
                    if (text.isNotBlank()) {
                        val base = draftBeforeVoice.trimEnd()
                        val merged = if (base.isEmpty()) text else "$base $text"
                        viewModel.updateDraftText(merged, voiceKey)
                    } else {
                        viewModel.notify("未识别到有效语音内容。")
                    }
                }
                .onFailure { err ->
                    viewModel.notify(err.message ?: "语音转文字失败。")
                }
            isTranscribingAudio = false
        }
    }

    fun beginVoiceInput() {
        if (isTranscribingAudio) return
        voiceKey = draftKey
        draftBeforeVoice = draft
        if (settings.sttModel.isNotBlank()) {
            val started = voiceEngine.startAudioRecording { err -> viewModel.notify(err) }
            if (started) {
                viewModel.notify("录音中…说完后再次点击红色停止按钮即可转文字")
            }
            return
        }
        voiceEngine.startListening(
            onPartial = { partial ->
                val base = draftBeforeVoice.trimEnd()
                val merged = if (base.isEmpty()) partial else "$base $partial"
                viewModel.updateDraftText(merged, voiceKey)
            },
            onFinal = { finalText ->
                val base = draftBeforeVoice.trimEnd()
                val merged = if (base.isEmpty()) finalText else "$base $finalText"
                viewModel.updateDraftText(merged, voiceKey)
            },
            onError = { errMsg ->
                viewModel.notify(errMsg)
            },
            onFallbackToActivity = {
                launchSystemSpeechDialogFallback()
            }
        )
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            beginVoiceInput()
        } else {
            viewModel.notify("未授予麦克风权限，无法使用语音输入。")
        }
    }

    val haptic = LocalHapticFeedback.current
    fun tickHaptic() {
        if (settings.hapticFeedbackEnabled) {
            runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
        }
    }

    var showSnippetsSheet by remember { mutableStateOf(false) }
    var extractingMemories by remember { mutableStateOf(false) }
    var extractedMemoryCandidates by remember { mutableStateOf<List<QiYiRepository.MemoryCandidate>?>(null) }
    val knowledgeTagsVersion by viewModel.knowledgeTagsVersion.collectAsStateWithLifecycle()
    val allKbTags = remember(knowledgeTagsVersion) { viewModel.allKnowledgeTags() }
    val activeScopeTags = remember(knowledgeTagsVersion, activeConversationId) {
        viewModel.scopeTagsForConversation(activeConversationId)
    }

    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    val cameraCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val photoFile = pendingCameraFile
        pendingCameraFile = null
        if (!success || photoFile == null || !photoFile.exists()) {
            photoFile?.delete()
            return@rememberLauncherForActivityResult
        }
        val target = pickerKey
        coroutineScope.launch(Dispatchers.IO) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photoFile)
            val res = runCatching { AvatarImageHelper.encodeChatImageFromUri(context, uri, maxDim = 1280) }
            photoFile.delete()
            withContext(Dispatchers.Main) {
                res.onSuccess { (imgName, dataUri, localPath) ->
                    viewModel.addDraftImage(imgName, dataUri, localPath, target)
                    viewModel.notify("拍照成功，已添加为图片附件。")
                }.onFailure {
                    viewModel.notify(it.message ?: "处理拍照图片失败。")
                }
            }
        }
    }

    fun launchCameraCapture() {
        runCatching {
            val dir = File(context.cacheDir, "camera_captures").apply { mkdirs() }
            val tempFile = File(dir, "cam_${System.currentTimeMillis()}.jpg")
            pickerKey = draftKey
            pendingCameraFile = tempFile
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", tempFile)
            cameraCaptureLauncher.launch(uri)
        }.onFailure {
            pendingCameraFile?.delete()
            pendingCameraFile = null
            viewModel.notify("无法调用系统相机：${it.message ?: "未知错误"}")
        }
    }

    LaunchedEffect(voiceTriggerToken) {
        if (voiceTriggerToken > 0 && !isVoiceListening) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                beginVoiceInput()
            } else {
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val saveExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val file = pendingSaveExportFile
        pendingSaveExportFile = null
        if (uri == null || file == null) return@rememberLauncherForActivityResult
        coroutineScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val bytes = file.readBytes()
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("无法写入目标文件。")
            }
            withContext(Dispatchers.Main) {
                res.onSuccess { viewModel.notify("已保存到手机：${file.name}") }
                    .onFailure { viewModel.notify(it.message ?: "保存导出文件失败。") }
            }
        }
    }

    val attachFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = pickerKey
        coroutineScope.launch(Dispatchers.IO) {
            val result = runCatching {
                DocumentTextExtractor.extractForChatAttachment(context, uri, maxChars = 120_000)
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { res ->
                    when (res) {
                        is ChatAttachmentResult.TextDocument -> {
                            val clean = res.content.trim()
                            if (clean.length > QiYiRepository.ATTACHMENT_CHAR_LIMIT) {
                                pendingLongDocument = Triple(target, res.displayName, clean)
                            } else {
                                viewModel.addDraftAttachment(res.displayName, clean, target)
                            }
                        }
                        is ChatAttachmentResult.ScannedPdfImages -> {
                            res.renderedPages.forEach { (name, dataUri, localPath) ->
                                viewModel.addDraftImage(name, dataUri, localPath, target)
                            }
                            viewModel.notify("检测到扫描版 PDF（共 ${res.totalPages} 页），已自动将前 ${res.renderedPages.size} 页转为高清图片附件。")
                        }
                    }
                }.onFailure {
                    viewModel.notify(it.message ?: "读取附件失败。")
                }
            }
        }
    }

    val attachImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = pickerKey
        coroutineScope.launch(Dispatchers.IO) {
            val result = runCatching {
                AvatarImageHelper.encodeChatImageFromUri(context, uri, maxDim = 1280)
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { (name, dataUri, localPath) ->
                    viewModel.addDraftImage(name, dataUri, localPath, target)
                }.onFailure {
                    viewModel.notify(it.message ?: "读取图片失败。")
                }
            }
        }
    }

    val listState = androidx.compose.runtime.key(draftKey) { rememberLazyListState() }
    var followLatest by remember(draftKey) { mutableStateOf(true) }
    val dragging by listState.interactionSource.collectIsDraggedAsState()
    val showScrollToBottom by remember(listState, hasNewer) {
        derivedStateOf { (!followLatest && listState.canScrollForward) || hasNewer }
    }
    LaunchedEffect(listState, dragging, hasNewer, highlightedMessageId) {
        if (dragging) followLatest = false
        else snapshotFlow { listState.canScrollForward }.collect { more ->
            if (!more && !hasNewer && highlightedMessageId == null) followLatest = true
        }
    }
    // Jump directly to a searched historical message when loaded in the active window
    LaunchedEffect(highlightedMessageId, windowReady, messages) {
        val targetId = highlightedMessageId ?: return@LaunchedEffect
        if (!windowReady) return@LaunchedEffect
        val idx = messages.indexOfFirst { it.id == targetId }
        if (idx >= 0) {
            followLatest = false
            val headerOffset = if (hasEarlier) 1 else 0
            listState.scrollToItem(idx + headerOffset)
            kotlinx.coroutines.delay(2_600L)
            if (viewModel.highlightedMessageId.value == targetId) {
                viewModel.clearHighlightedMessage()
            }
        }
    }
    // Listen to actual layout changes, including replies taller than one viewport.
    LaunchedEffect(listState, followLatest, windowReady) {
        if (!followLatest || !windowReady) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            Triple(info.totalItemsCount, info.visibleItemsInfo.lastOrNull()?.size, info.viewportEndOffset)
        }.collect { (count, _, _) ->
            if (count == 0 || !followLatest || listState.isScrollInProgress) return@collect
            if (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index != count - 1) {
                listState.scrollToItem(count - 1)
            }
            val info = listState.layoutInfo
            val end = info.visibleItemsInfo.lastOrNull() ?: return@collect
            val below = end.offset + end.size + info.afterContentPadding - info.viewportEndOffset
            if (below > 0) listState.scrollBy(below.toFloat())
        }
    }
    LaunchedEffect(listState, hasEarlier, followLatest) {
        val id = activeConversationId ?: return@LaunchedEffect
        if (!hasEarlier || followLatest) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex <= 2 }.collect { nearTop ->
            if (nearTop) viewModel.loadEarlier(id)
        }
    }

    val garden = LocalGardenColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(garden.paper)
            .imePadding()
    ) {
        // 1. Compact Floating iOS-Squircle Persona Picker + 陪伴/Agent Mode Switch + Utility Strip
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 8.dp),
            shape = IosSquircleShape(22.dp),
            color = garden.paperCard,
            shadowElevation = 0.8.dp,
            border = BorderStroke(0.7.dp, garden.lineSoft)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    LiquidGlassSurface(
                        shape = RoundedCornerShape(999.dp),
                        elevation = if (personaMenuExpanded) 3.dp else 1.5.dp,
                        onClick = { personaMenuExpanded = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 6.dp, end = 11.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GardenSealAvatar(
                                label = if (isGroup) "群" else activePersona?.avatar.orEmpty().ifBlank { activePersona?.name?.take(1) ?: "望" },
                                size = 30.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = if (isGroup) "群聊（${activeGroupCount}人）" else activePersona?.name ?: "望舒",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = garden.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.width(2.dp))
                                    Icon(
                                        imageVector = if (personaMenuExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                        contentDescription = "切换角色",
                                        tint = if (personaMenuExpanded) garden.bamboo else garden.muted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = if (isGroup) "支持 @角色名 点名发言" else if (effectiveModel.isNotBlank()) effectiveModel else "未配置模型",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isGroup || effectiveModel.isNotBlank()) garden.muted else garden.cinnabar,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    DropdownMenu(
                        expanded = personaMenuExpanded,
                        onDismissRequest = { personaMenuExpanded = false },
                        shape = RoundedCornerShape(18.dp),
                        containerColor = garden.paperCard,
                        tonalElevation = 0.dp,
                        shadowElevation = 6.dp,
                        border = BorderStroke(0.9.dp, garden.gold.copy(alpha = 0.65f)),
                        modifier = Modifier.widthIn(min = 216.dp, max = 276.dp)
                    ) {
                        Text(
                            text = "切换对话角色",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                        HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(bottom = 4.dp))
                        personas.forEach { role ->
                            val isSelected = !isGroup && role.id == activePersona?.id
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) garden.bambooSoft else Color.Transparent)
                                    .clickable {
                                        personaMenuExpanded = false
                                        viewModel.selectPersona(role.id)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Min),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (isSelected) {
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .fillMaxHeight()
                                                .background(garden.bamboo)
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        GardenSealAvatar(
                                            label = role.avatar.ifBlank { role.name.take(1).ifBlank { "🌿" } },
                                            size = 28.dp
                                        )
                                        Spacer(Modifier.width(9.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = role.name,
                                                fontFamily = FontFamily.Serif,
                                                fontSize = 14.sp,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                color = if (isSelected) garden.bamboo else garden.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = role.model.ifBlank { role.tone.ifBlank { "跟随全局默认模型" } },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = garden.muted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = "当前角色",
                                                tint = garden.bamboo,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.width(8.dp))
                // Two-segment Mode Switch: 陪伴 | Agent
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = garden.paperDeep.copy(alpha = 0.72f),
                    border = BorderStroke(0.7.dp, garden.lineSoft)
                ) {
                    Row(
                        modifier = Modifier.padding(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val chatActive = !isGroup && isCompanionMode
                        val agentActive = !isGroup && !isCompanionMode
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    tickHaptic()
                                    viewModel.switchChatMode(QiYiRepository.MODE_CHAT)
                                },
                            shape = RoundedCornerShape(999.dp),
                            color = if (chatActive) garden.bamboo else Color.Transparent
                        ) {
                            Text(
                                text = "陪伴",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (chatActive) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (chatActive) garden.paperCard else garden.muted,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                            )
                        }
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    tickHaptic()
                                    viewModel.switchChatMode(QiYiRepository.MODE_AGENT)
                                },
                            shape = RoundedCornerShape(999.dp),
                            color = if (agentActive) garden.bamboo else Color.Transparent
                        ) {
                            Text(
                                text = "Agent",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (agentActive) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (agentActive) garden.paperCard else garden.muted,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                GardenWindowButton(
                    text = if (settings.ttsVoiceMode == "voice_only") "纯语音" else "语音",
                    primary = settings.ttsVoiceMode == "voice_only",
                    onClick = { viewModel.toggleVoiceMode() }
                )
                GardenWindowButton(
                    text = "模型",
                    primary = showModelSwitchSheet,
                    onClick = { showModelSwitchSheet = true }
                )
                GardenWindowButton(
                    text = "状态",
                    primary = showChatStateDrawer,
                    onClick = { showChatStateDrawer = !showChatStateDrawer }
                )
                GardenWindowButton(
                    text = "群聊",
                    onClick = onOpenGroupDialog
                )
            }
            }
        }

        // 2.5 Unified Collapsible 「当前状态」 Drawer (Mood/Relation + Context Usage/Compaction + Reply Linkage)
        AnimatedVisibility(visible = showChatStateDrawer) {
            val ctxColor = when (contextUsage.pressureLevel) {
                ContextPressureLevel.NORMAL -> garden.bamboo
                ContextPressureLevel.ELEVATED -> garden.gold
                ContextPressureLevel.CRITICAL -> garden.cinnabar
            }
            val ctxUsedText = UsageAnalytics.formatCompactTokens(contextUsage.estimatedTotalTokens.toLong())
            val ctxLimitText = UsageAnalytics.formatCompactTokens(contextUsage.windowLimitTokens.toLong())
            val ctxPctText = String.format(Locale.US, "%.0f%%", contextUsage.usagePercent)
            val activeFeatures = buildList {
                if (settings.musicEnabled) add("音乐")
                if (settings.stickerEnabled) add("表情")
                if (isCompanionMode) {
                    if (settings.companionHelperEnabled) add("陪伴小助手")
                } else if (settings.toolsEnabled) {
                    add("工具")
                }
            }.ifEmpty { listOf("纯对话") }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, top = 6.dp),
                shape = IosSquircleShape(22.dp),
                color = garden.paperCard,
                shadowElevation = 0.8.dp,
                border = BorderStroke(0.7.dp, garden.lineSoft)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Section A: Mood, Style & Relationship Stage
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showChatStateDialog = true }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                GardenTagPill(text = "你", accent = garden.paperCard, background = garden.bamboo)
                                Text(
                                    text = activeConversation?.userMood?.ifBlank { null } ?: "暂不判断 · 点击设置当前状态",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                GardenTagPill(text = "角色", accent = garden.paperCard, background = garden.gold)
                                Text(
                                    text = activeConversation?.assistantStyle?.ifBlank { null } ?: "跟随人设 · 正常",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        GardenTagPill(
                            text = activeConversation?.relationshipStage?.ifBlank { null } ?: "初识",
                            accent = garden.gold,
                            background = garden.goldSoft
                        )
                    }

                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(horizontal = 10.dp))

                    // Section B: Live Context Window Usage + Compaction
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showContextSheet = true }
                                .padding(vertical = 2.dp, horizontal = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(ctxColor)
                                )
                                Text(
                                    text = "上下文 $ctxUsedText / $ctxLimitText ($ctxPctText)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.ink,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (contextUsage.hasCompaction) {
                                    Text(
                                        text = "已压缩",
                                        fontSize = 10.sp,
                                        color = garden.gold,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.94f)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(garden.paperDeep)
                            ) {
                                val fillRatio = contextUsage.usageRatio.coerceAtLeast(
                                    if (contextUsage.estimatedTotalTokens > 0) 0.03f else 0f
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(fillRatio)
                                        .fillMaxHeight()
                                        .background(ctxColor)
                                )
                            }
                        }

                        Spacer(Modifier.width(8.dp))

                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { showContextSheet = true },
                            shape = RoundedCornerShape(999.dp),
                            color = when {
                                isCompacting -> garden.bambooSoft
                                contextUsage.pressureLevel == ContextPressureLevel.CRITICAL -> garden.cinnabarSoft
                                contextUsage.pressureLevel == ContextPressureLevel.ELEVATED -> garden.goldSoft
                                else -> garden.paper
                            },
                            border = BorderStroke(
                                0.8.dp,
                                when {
                                    isCompacting -> garden.bamboo
                                    contextUsage.pressureLevel == ContextPressureLevel.CRITICAL -> garden.cinnabar
                                    contextUsage.pressureLevel == ContextPressureLevel.ELEVATED -> garden.gold
                                    else -> garden.line.copy(alpha = 0.8f)
                                }
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Compress,
                                    contentDescription = "会话压缩",
                                    tint = ctxColor,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = if (isCompacting) "压缩中" else "会话压缩",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = ctxColor,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(horizontal = 10.dp))

                    // Section C: Reply Linkage (+ Companion Helper toggle in Companion Mode)
                    if (isCompanionMode) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.setCompanionHelperEnabled(!settings.companionHelperEnabled) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "陪伴小助手（听歌 · 算账 · 后台查资料）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.ink,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (viewModel.isVaultPersona(activePersona?.id)) {
                                        "密室仅开纯本地离线轻工具，严禁联网"
                                    } else {
                                        "顺手办生活小事，遇查询自动派只读子代理"
                                    },
                                    fontSize = 10.sp,
                                    color = garden.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (settings.companionHelperEnabled) garden.bambooSoft else garden.paperDeep,
                                border = BorderStroke(
                                    0.7.dp,
                                    if (settings.companionHelperEnabled) garden.bamboo.copy(alpha = 0.5f) else garden.lineSoft
                                )
                            ) {
                                Text(
                                    text = if (settings.companionHelperEnabled) "已开启" else "已关闭",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (settings.companionHelperEnabled) garden.bamboo else garden.muted,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(horizontal = 10.dp))
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showLinkageDialog = true }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "回复联动：${activeFeatures.joinToString(" · ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "联动设置",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = garden.bamboo
                        )
                    }

                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(horizontal = 10.dp))

                    // Section D: Scoped Knowledge Base Tags + Auto Memory Extraction
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (activeScopeTags.isEmpty()) "书阁范围：全书阁" else "书阁限定：${activeScopeTags.joinToString("、")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (activeScopeTags.isEmpty()) garden.muted else garden.bamboo,
                                fontWeight = if (activeScopeTags.isEmpty()) FontWeight.Normal else FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (extractingMemories) "提炼中…" else "提炼本对话记忆",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = if (extractingMemories) garden.muted else garden.bamboo,
                                modifier = Modifier.clickable(enabled = !extractingMemories && activeConversationId != null) {
                                    val cid = activeConversationId ?: return@clickable
                                    extractingMemories = true
                                    coroutineScope.launch {
                                        viewModel.extractMemoryCandidatesFromConversation(cid)
                                            .onSuccess { list ->
                                                if (list.isEmpty()) {
                                                    viewModel.notify("本对话暂无新的可沉淀长期记忆。")
                                                } else {
                                                    extractedMemoryCandidates = list
                                                }
                                            }
                                            .onFailure { viewModel.notify(it.message ?: "提炼记忆失败。") }
                                        extractingMemories = false
                                    }
                                }
                            )
                        }
                        if (allKbTags.isNotEmpty() && activeConversationId != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                val cid = activeConversationId!!
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { viewModel.setConversationScopeTags(cid, emptySet()) },
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (activeScopeTags.isEmpty()) garden.bamboo else garden.paper,
                                    border = BorderStroke(0.6.dp, if (activeScopeTags.isEmpty()) garden.bamboo else garden.lineSoft)
                                ) {
                                    Text(
                                        text = "全书阁",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (activeScopeTags.isEmpty()) garden.paperCard else garden.ink,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                allKbTags.forEach { tag ->
                                    val selected = tag in activeScopeTags
                                    Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable {
                                                val next = if (selected) activeScopeTags - tag else activeScopeTags + tag
                                                viewModel.setConversationScopeTags(cid, next)
                                            },
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (selected) garden.bamboo else garden.paper,
                                        border = BorderStroke(0.6.dp, if (selected) garden.bamboo else garden.lineSoft)
                                    ) {
                                        Text(
                                            text = "#$tag",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) garden.paperCard else garden.ink,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. HTTP 429 Quota Checkpoint & Auto-Resume Banner
        quotaCheckpoint?.takeIf { it.conversationId == activeConversationId }?.let { cp ->
            QuotaCheckpointBanner(
                checkpoint = cp,
                onRetryNow = { viewModel.retryQuotaCheckpointNow(cp.conversationId) },
                onCancel = { viewModel.cancelQuotaCheckpoint(cp.conversationId) }
            )
        }

        // 4. Open, Borderless Xuan-paper Message Canvas + Floating "↓ 回到最新回复" Pill
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            val chatBgBitmap = rememberAsyncBitmap(
                path = if (settings.safeModeActive) null else garden.chatBackgroundPath,
                maxDimPx = 1080
            )
            if (chatBgBitmap != null) {
                Image(
                    bitmap = chatBgBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = garden.chatBackgroundAlpha.coerceIn(0.02f, 0.75f),
                    modifier = Modifier.fillMaxSize()
                )
            }
            val sharedMiniAppLookup = remember(miniApps) { miniApps.associateBy { it.slug.lowercase() } }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                if (hasEarlier) {
                    item(key = "earlier") {
                        TextButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                followLatest = false
                                activeConversationId?.let(viewModel::loadEarlier)
                            }
                        ) { Text("查看更早的消息", color = garden.bamboo) }
                    }
                }
                if (windowReady && messages.isEmpty() && !isStreamingActive) {
                    item(key = "welcome") {
                        val followUpCard = remember(
                            memories,
                            activePersonaId,
                            settings.userNickname,
                            settings.proactiveCompanionEnabled,
                            settings.quietHoursEnabled,
                            settings.quietStartHour,
                            settings.quietEndHour,
                            settings.dismissedFollowUpDate
                        ) {
                            CompanionFollowUpPlanner.planFollowUp(
                                memories = memories,
                                personaId = activePersonaId,
                                userNickname = settings.userNickname,
                                enabled = settings.proactiveCompanionEnabled,
                                quietHoursEnabled = settings.quietHoursEnabled,
                                quietStartHour = settings.quietStartHour,
                                quietEndHour = settings.quietEndHour,
                                dismissedDateKey = settings.dismissedFollowUpDate
                            )
                        }
                        WelcomeCard(
                            persona = activePersona,
                            effectiveModel = effectiveModel,
                            isGroup = isGroup,
                            isCompanionVault = isCompanionMode,
                            followUpCard = if (isGroup) null else followUpCard,
                            onDismissFollowUp = { viewModel.dismissFollowUpToday() },
                            onOpenQuickSetup = { showQuickSetupWizard = true },
                            onSelectPrompt = { promptText -> viewModel.updateDraftText(promptText) }
                        )
                    }
                }

                items(
                    items = messages,
                    key = { it.id },
                    contentType = { msg ->
                        when {
                            msg.role == "user" -> "user"
                            settings.ttsVoiceMode == "voice_only" && msg.role == "assistant" -> "assistant_voice"
                            else -> "assistant"
                        }
                    }
                ) { msg ->
                    val senderRole = msg.senderPersonaId?.let { personaMap[it] } ?: activePersona
                    val isHighlighted = highlightedMessageId == msg.id
                    val boxModifier = if (isHighlighted) {
                        val highlightBg by animateColorAsState(
                            targetValue = garden.bambooSoft.copy(alpha = 0.55f),
                            label = "searchJumpHighlightBg"
                        )
                        val highlightBorder by animateColorAsState(
                            targetValue = garden.bamboo.copy(alpha = 0.7f),
                            label = "searchJumpHighlightBorder"
                        )
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(highlightBg)
                            .border(1.dp, highlightBorder, RoundedCornerShape(16.dp))
                            .padding(6.dp)
                    } else {
                        Modifier.fillMaxWidth()
                    }
                    Box(modifier = boxModifier) {
                    MessageBubble(
                        message = msg,
                        speakerName = msg.senderName?.ifBlank { null } ?: senderRole?.name ?: "望舒",
                        speakerAvatar = senderRole?.avatar.orEmpty().ifBlank { senderRole?.name?.take(1) ?: "望" },
                        userAvatar = settings.userAvatar.ifBlank { "我" },
                        onBranch = { viewModel.branchFromMessage(msg.id) },
                        onRemember = { viewModel.rememberFromChat(msg.content) },
                        onShowMemories = { ids -> recalled = (msg.senderPersonaId ?: activeConversation?.personaId) to ids },
                        onCopy = {
                            val cleanCopy = DocumentExporter.stripActionTagsForDisplay(msg.content)
                                .ifBlank { msg.content }
                                .replace(Regex("""\s*\|\|\|\s*"""), "\n")
                            clipboard.setText(AnnotatedString(cleanCopy))
                            viewModel.notify("已复制到剪贴板")
                        },
                        onRegenerate = { viewModel.regenerateAssistantMessage(msg) },
                        versionSummary = messageVersionSummaries[msg.id],
                        runMetrics = messageRunMetrics[msg.id],
                        onSwitchVersion = { delta -> viewModel.switchMessageVersion(msg.id, delta) },
                        onRetry = if (msg.role == "user" && msg.id == messages.lastOrNull()?.id &&
                            !isStreamingActive && draftKey !in preparingTurns && quotaCheckpoint == null
                        ) ({ viewModel.retryLastQuestion(msg) }) else null,
                        onWriteMail = {
                            val title = activeConversation?.title?.ifBlank { "栖忆对谈摘录" } ?: "栖忆对谈摘录"
                            onWriteAsMail(title, msg.content)
                        },
                        onPreviewImage = { path -> lightboxImagePath = path },
                        miniAppLookup = sharedMiniAppLookup,
                        onOpenMiniApp = onOpenMiniApp,
                        onCopyRichText = { text, notice ->
                            clipboard.setText(AnnotatedString(text))
                            viewModel.notify(notice)
                        },
                        onSaveHtmlAsMiniApp = { title, html ->
                            viewModel.saveMiniApp(
                                existingId = null,
                                slug = "",
                                name = title,
                                description = "由对话自定义视觉卡片收藏",
                                icon = "🎨",
                                htmlContent = html
                            )
                        },
                        onSubmitForm = { composed ->
                            if (!isStreamingActive && draftKey !in preparingTurns) {
                                viewModel.updateDraftText(composed, draftKey)
                                viewModel.sendDraft(draftKey)
                            }
                        },
                        currentPlayingTrackId = musicState.currentTrack?.id,
                        isMusicPlaying = musicState.isPlaying,
                        resolveMusicBatch = { batchId -> viewModel.resolveMusicPickBatch(batchId) },
                        resolveVaultSticker = { id -> viewModel.findVaultSticker(id) },
                        onPlayMusicCandidate = { track, batch -> viewModel.playCandidateTrack(track, batch) },
                        resolveMessagePlan = { msgId -> viewModel.getMessagePlan(msgId) },
                        onSaveExport = { safeFilename ->
                            val file = viewModel.resolveExportedDocument(safeFilename)
                            if (file != null) {
                                pendingSaveExportFile = file
                                saveExportLauncher.launch(file.name)
                            } else {
                                viewModel.notify("未找到导出文件：$safeFilename")
                            }
                        },
                        onShareExport = { safeFilename ->
                            val file = viewModel.resolveExportedDocument(safeFilename)
                            if (file != null) {
                                val intent = Intent.createChooser(DocumentExporter.buildShareIntent(context, file), "分享 $safeFilename")
                                runCatching { context.startActivity(intent) }
                                    .onFailure { viewModel.notify("暂无可接收此文件的应用：${it.message}") }
                            } else {
                                viewModel.notify("未找到导出文件：$safeFilename")
                            }
                        },
                        isSpeaking = speakingMessageId == msg.id || ttsPlayingKey == "msg:${msg.id}" || ttsLoadingKey == "msg:${msg.id}",
                        onToggleSpeak = {
                            if (settings.hasTtsApiKey) {
                                voiceEngine.stopSpeaking()
                                viewModel.playCloudTts(
                                    key = "msg:${msg.id}",
                                    rawText = msg.content,
                                    personaId = msg.senderPersonaId ?: senderRole?.id ?: activePersona?.id
                                )
                            } else {
                                voiceEngine.toggleSpeak(msg.id, msg.content) { err -> viewModel.notify(err) }
                            }
                        },
                        voiceMode = settings.ttsVoiceMode,
                        ttsPlayingKey = ttsPlayingKey,
                        ttsLoadingKey = ttsLoadingKey,
                        hideReasoning = isCompanionMode || viewModel.isVaultPersona(msg.senderPersonaId ?: senderRole?.id ?: activePersona?.id),
                        onPlayCloudTtsSegment = { segKey, segText ->
                            voiceEngine.stopSpeaking()
                            viewModel.playCloudTts(
                                key = segKey,
                                rawText = segText,
                                personaId = msg.senderPersonaId ?: senderRole?.id ?: activePersona?.id
                            )
                        },
                        onArchiveToKnowledge = { viewModel.archiveMessageToKnowledge(msg) },
                        onEditResend = { editingUserMessage = msg },
                        onShareCardImage = {
                            val speaker = msg.senderName?.ifBlank { null } ?: senderRole?.name ?: "望舒"
                            val isDark = garden.paper.luminance() < 0.35f
                            coroutineScope.launch(Dispatchers.IO) {
                                val res = runCatching {
                                    GardenCardImageExporter.renderLongImageToCache(
                                        context = context,
                                        speakerName = speaker,
                                        rawContent = msg.content,
                                        isDarkTheme = isDark
                                    )
                                }
                                withContext(Dispatchers.Main) {
                                    res.onSuccess { imgFile ->
                                        val shareIntent = Intent.createChooser(
                                            GardenCardImageExporter.buildShareImageIntent(context, imgFile),
                                            "分享栖忆宣纸长图"
                                        )
                                        runCatching { context.startActivity(shareIntent) }
                                            .onFailure { viewModel.notify("暂无可接收图片的应用：${it.message}") }
                                    }.onFailure { err ->
                                        viewModel.notify("生成长图失败：${err.message ?: "未知错误"}")
                                    }
                                }
                            }
                        }
                    )
                    }
                    if (contextUsage.hasCompaction && activeConversation?.compactedUpToMessageId == msg.id) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showContextSheet = true }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            HorizontalDivider(
                                modifier = Modifier.weight(1f),
                                color = garden.gold.copy(alpha = 0.55f)
                            )
                            Surface(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                shape = RoundedCornerShape(999.dp),
                                color = garden.goldSoft,
                                border = BorderStroke(0.8.dp, garden.gold.copy(alpha = 0.65f))
                            ) {
                                Text(
                                    text = "以上 ${contextUsage.compactedMessageCount} 条已压缩入摘要 · 查看",
                                    fontSize = 11.sp,
                                    color = garden.ink,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                )
                            }
                            HorizontalDivider(
                                modifier = Modifier.weight(1f),
                                color = garden.gold.copy(alpha = 0.55f)
                            )
                        }
                    }
                }

                if (isStreamingActive) {
                    item(key = "streaming") {
                        LiveStreamingBubbleSlot(
                            viewModel = viewModel,
                            activeConversationId = activeConversationId,
                            hideReasoning = isCompanionMode || viewModel.isVaultPersona(activePersona?.id),
                            onStop = { viewModel.stopGeneration() }
                        )
                    }
                }

                if (activeApprovals.isNotEmpty()) {
                    items(activeApprovals, key = { "approval_${it.ticketId}" }) { ticket ->
                        ApprovalTicketCard(
                            ticket = ticket,
                            onApprove = { trustSession ->
                                tickHaptic()
                                viewModel.resolveApproval(ticket.ticketId, approved = true, trustSession = trustSession)
                            },
                            onReject = {
                                tickHaptic()
                                viewModel.resolveApproval(ticket.ticketId, approved = false)
                            }
                        )
                    }
                }

                if (activeQuestions.isNotEmpty()) {
                    items(activeQuestions, key = { "question_${it.ticketId}" }) { qTicket ->
                        UserQuestionCard(
                            ticket = qTicket,
                            onSubmit = { selected, custom ->
                                viewModel.answerUserQuestion(qTicket.ticketId, selected, custom, skipped = false)
                            },
                            onSkip = {
                                viewModel.answerUserQuestion(qTicket.ticketId, emptyList(), "", skipped = true)
                            }
                        )
                    }
                }
            }

            // Floating "↓ 回到最新回复" Pill (aligned with composer-6-mobile-pinned.png)
            androidx.compose.animation.AnimatedVisibility(
                visible = showScrollToBottom,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            if (hasNewer) {
                                viewModel.jumpToLatest()
                            }
                            followLatest = true
                        },
                    shape = RoundedCornerShape(999.dp),
                    color = garden.paperCard,
                    shadowElevation = 4.dp,
                    border = BorderStroke(1.dp, garden.line)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowDownward,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = garden.ink
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "回到最新回复",
                            style = MaterialTheme.typography.labelMedium,
                            color = garden.ink
                        )
                    }
                }
            }
        }

        // 5. Soft Collapsible Bottom Composer
        // Gemini-style Floating Unified Composer (zero outside bar clutter, full-width typing + integrated bottom toolbar)
        var composerFocused by remember { mutableStateOf(false) }
        val canSend = canEdit && (draft.isNotBlank() || draftAttachments.isNotEmpty())
        val anyLinkageEnabled = settings.toolsEnabled || settings.musicEnabled || settings.stickerEnabled
        val composerBorderColor by animateColorAsState(
            targetValue = if (composerFocused) garden.bamboo.copy(alpha = 0.58f) else garden.lineSoft,
            label = "composerBorderColor"
        )
        val sendBgColor by animateColorAsState(
            targetValue = when {
                isStreamingActive -> garden.cinnabar
                canSend -> garden.bamboo
                else -> garden.paperDeep
            },
            label = "sendBgColor"
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(garden.paper)
                .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp)
        ) {
            // /btw Ephemeral Side-Question Card (never persisted to chat history)
            if (btwCard != null && !composerCollapsed) {
                val card = btwCard!!
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = garden.paperCard,
                    border = BorderStroke(1.dp, garden.bamboo.copy(alpha = 0.5f)),
                    shadowElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = garden.bambooSoft
                            ) {
                                Text(
                                    text = "/btw 无痕旁白",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.bambooDark,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                            Text(
                                text = card.question,
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "关闭无痕旁白",
                                tint = garden.muted,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { viewModel.dismissBtwCard() }
                            )
                        }
                        when {
                            card.loading -> Text(
                                text = "正在无痕快答（不会写入聊天记录）…",
                                style = MaterialTheme.typography.bodySmall,
                                color = garden.muted
                            )
                            card.error.isNotBlank() -> Text(
                                text = card.error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            else -> Text(
                                text = card.answer,
                                style = MaterialTheme.typography.bodySmall,
                                color = garden.ink,
                                modifier = Modifier
                                    .heightIn(max = 160.dp)
                                    .verticalScroll(rememberScrollState())
                            )
                        }
                    }
                }
            }

            // Built-in Slash Commands + /slug Skill Quick Completion & Dynamic Usage Hint Bar
            val isVaultNow = viewModel.isVaultPersona(activePersonaId)
            val availableBuiltInCmds = remember(
                isVaultNow,
                isCompanionMode,
                settings.companionHelperEnabled,
                settings.musicEnabled,
                settings.webSearchProvider,
                activeConversationId
            ) {
                com.qiyi.companion.data.agent.SubAgentRunner.availableSlashCommands(
                    isVault = isVaultNow,
                    isCompanion = isCompanionMode,
                    companionHelperEnabled = settings.companionHelperEnabled,
                    musicEnabled = settings.musicEnabled,
                    webSearchEnabled = settings.webSearchProvider != "disabled",
                    hasConversation = activeConversationId != null
                )
            }
            val enabledSkills = remember(agentSkills) { agentSkills.filter { it.enabled } }
            val trimmedDraft = draft.trimStart()
            val slashSpaceIdx = remember(trimmedDraft) { trimmedDraft.indexOfFirst { it == ' ' || it == '\n' } }
            val isSlashPicking = trimmedDraft.startsWith("/") && slashSpaceIdx == -1
            val activeSlashDef = remember(trimmedDraft, slashSpaceIdx, availableBuiltInCmds) {
                if (trimmedDraft.startsWith("/") && slashSpaceIdx > 0) {
                    val tok = trimmedDraft.substring(0, slashSpaceIdx).lowercase()
                    availableBuiltInCmds.firstOrNull { it.cmd.lowercase() == tok || it.alias.lowercase() == tok }
                } else null
            }
            val matchingBuiltInCmds = remember(trimmedDraft, isSlashPicking, availableBuiltInCmds) {
                if (!isSlashPicking) emptyList()
                else {
                    val q = trimmedDraft.removePrefix("/").lowercase()
                    availableBuiltInCmds.filter {
                        q.isEmpty() ||
                            it.cmd.removePrefix("/").contains(q, ignoreCase = true) ||
                            it.alias.removePrefix("/").contains(q, ignoreCase = true) ||
                            it.desc.contains(q, ignoreCase = true)
                    }
                }
            }
            val matchingSlashSkills = remember(trimmedDraft, isSlashPicking, enabledSkills) {
                if (!isSlashPicking) emptyList()
                else {
                    val q = trimmedDraft.removePrefix("/").lowercase()
                    enabledSkills.filter {
                        q.isEmpty() || it.slug.contains(q, ignoreCase = true) || it.name.contains(q, ignoreCase = true)
                    }.take(6)
                }
            }
            if ((matchingBuiltInCmds.isNotEmpty() || matchingSlashSkills.isNotEmpty()) && !composerCollapsed) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = garden.paperCard,
                    border = BorderStroke(0.8.dp, garden.lineSoft),
                    shadowElevation = 3.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        var lastGroup = ""
                        matchingBuiltInCmds.forEach { def ->
                            if (def.group != lastGroup) {
                                lastGroup = def.group
                                Text(
                                    text = def.group,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 2.dp)
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        val filled = if (def.noArgRequired) def.cmd else "${def.cmd} "
                                        viewModel.updateDraftText(filled)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "${def.cmd} · ${def.alias}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = garden.bambooDark,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                Text(
                                    text = def.desc,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        if (matchingSlashSkills.isNotEmpty()) {
                            Text(
                                text = "工坊技能",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 2.dp)
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                matchingSlashSkills.forEach { skill ->
                                    Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable { viewModel.updateDraftText("/${skill.slug} ") },
                                        shape = RoundedCornerShape(999.dp),
                                        color = garden.bambooSoft,
                                        border = BorderStroke(0.7.dp, garden.bamboo.copy(alpha = 0.35f))
                                    ) {
                                        Text(
                                            text = "/${skill.slug} · ${skill.name}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.bambooDark,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (activeSlashDef != null && !composerCollapsed) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = garden.paperCard,
                    border = BorderStroke(0.7.dp, garden.bamboo.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = garden.bambooSoft
                        ) {
                            Text(
                                text = activeSlashDef.cmd,
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.bambooDark,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
                            )
                        }
                        Text(
                            text = activeSlashDef.hint,
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            if (composerCollapsed) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { composerCollapsed = false },
                    shape = RoundedCornerShape(999.dp),
                    color = garden.paperCard,
                    shadowElevation = 2.dp,
                    border = BorderStroke(0.75.dp, garden.lineSoft)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = garden.bamboo
                            )
                            Text(
                                text = "问问${activePersona?.name ?: "望舒"}…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = garden.muted
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.ExpandLess,
                            contentDescription = "展开输入框",
                            modifier = Modifier.size(18.dp),
                            tint = garden.muted
                        )
                    }
                }
            } else {
                val activeSeason = remember(settings.composerSeasonMode) {
                    ComposerSeason.resolve(settings.composerSeasonMode)
                }
                val isDarkTheme = garden.paper.luminance() < 0.35f
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (activeSeason != null) {
                        SeasonalComposerTopStrip(
                            season = activeSeason,
                            isDark = isDarkTheme,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(26.dp)
                        )
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = IosSquircleShape(28.dp),
                        color = garden.paperCard,
                        shadowElevation = if (composerFocused) 5.dp else 2.5.dp,
                        border = BorderStroke(if (composerFocused) 1.1.dp else 0.75.dp, composerBorderColor)
                    ) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            if (activeSeason != null) {
                                SeasonalComposerCornerOverlay(
                                    season = activeSeason,
                                    isDark = isDarkTheme,
                                    modifier = Modifier.matchParentSize()
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 10.dp)
                            ) {
                        if (draftAttachments.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(bottom = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                draftAttachments.forEachIndexed { idx, att ->
                                    if (att.isImage && att.localPath.isNotBlank()) {
                                        val thumbBitmap = rememberAsyncBitmap(path = att.localPath, maxDimPx = 256)
                                        Box(
                                            modifier = Modifier
                                                .size(64.dp)
                                                .clip(IosSquircleShape(14.dp))
                                                .border(0.8.dp, garden.lineStrong, IosSquircleShape(14.dp))
                                                .clickable { lightboxImagePath = att.localPath }
                                        ) {
                                            if (thumbBitmap != null) {
                                                Image(
                                                    bitmap = thumbBitmap,
                                                    contentDescription = att.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(garden.paperDeep),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(Icons.Default.Image, contentDescription = null, tint = garden.muted)
                                                }
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(4.dp)
                                                    .size(18.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.65f))
                                                    .clickable { viewModel.removeDraftAttachment(idx, draftKey) },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "移除图片",
                                                    modifier = Modifier.size(12.dp),
                                                    tint = Color.White
                                                )
                                            }
                                        }
                                    } else {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = garden.bambooSoft,
                                            border = BorderStroke(0.6.dp, garden.lineSoft)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.AttachFile,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(13.dp),
                                                    tint = garden.bamboo
                                                )
                                                Text(
                                                    text = if (att.truncated) "仅前 ${att.content.length} 字 · ${att.name}" else att.name,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = garden.ink,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.widthIn(max = 150.dp)
                                                )
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "移除附件",
                                                    modifier = Modifier
                                                        .size(14.dp)
                                                        .clickable { viewModel.removeDraftAttachment(idx, draftKey) },
                                                    tint = garden.muted
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Full-width unobstructed typing zone; subtle hint disappears immediately when typing
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .padding(end = 4.dp)
                        ) {
                            if (draft.isEmpty()) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = when {
                                            isGroup -> "在群聊中发言，可用 @角色名 点名回复…"
                                            isCompanionMode -> "和${activePersona?.name ?: "望舒"}说点什么…"
                                            else -> "向${activePersona?.name ?: "望舒"}下达任务，支持工具、联网与书阁检索…"
                                        },
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontSize = 15.5.sp,
                                            lineHeight = 23.sp
                                        ),
                                        color = garden.muted
                                    )
                                    Text(
                                        text = if (isCompanionMode) {
                                            "陪伴模式 · 对话保存在本地，无任务工具干扰"
                                        } else {
                                            "Agent 模式 · 支持多步工具调用与审批"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = garden.muted.copy(alpha = 0.66f)
                                    )
                                }
                            }
                            BasicTextField(
                                value = draft,
                                readOnly = !canEdit,
                                onValueChange = { viewModel.updateDraftText(it, draftKey) },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 15.5.sp,
                                    color = garden.text,
                                    lineHeight = 23.sp
                                ),
                                cursorBrush = SolidColor(garden.bamboo),
                                minLines = 2,
                                maxLines = 6,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { composerFocused = it.isFocused }
                            )
                        }

                        Spacer(Modifier.height(8.dp))

                        // Integrated Gemini-style bottom action toolbar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState())
                                    .padding(end = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Surface(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = canEdit) { pickerKey = draftKey; attachImageLauncher.launch("image/*") },
                                    shape = CircleShape,
                                    color = garden.paperDeep.copy(alpha = 0.65f)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Image,
                                            contentDescription = "添加图片",
                                            modifier = Modifier.size(17.dp),
                                            tint = garden.ink
                                        )
                                    }
                                }
                                Surface(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            tickHaptic()
                                            launchCameraCapture()
                                        },
                                    shape = CircleShape,
                                    color = garden.paperDeep.copy(alpha = 0.65f)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.PhotoCamera,
                                            contentDescription = "拍照提问",
                                            modifier = Modifier.size(17.dp),
                                            tint = garden.ink
                                        )
                                    }
                                }
                                Surface(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = canEdit) { pickerKey = draftKey; attachFileLauncher.launch(DocumentTextExtractor.SUPPORTED_OPEN_DOCUMENT_MIMES) },
                                    shape = CircleShape,
                                    color = garden.paperDeep.copy(alpha = 0.65f)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.AttachFile,
                                            contentDescription = "添加文件",
                                            modifier = Modifier.size(17.dp),
                                            tint = garden.ink
                                        )
                                    }
                                }
                                Surface(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = canEdit) {
                                            tickHaptic()
                                            val next = if (draft.trim() == "/") "" else "/"
                                            viewModel.updateDraftText(next)
                                        },
                                    shape = CircleShape,
                                    color = if (draft.trimStart().startsWith("/")) garden.bambooSoft else garden.paperDeep.copy(alpha = 0.65f)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "/",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (draft.trimStart().startsWith("/")) garden.bambooDark else garden.ink
                                        )
                                    }
                                }
                                Surface(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = !isTranscribingAudio) {
                                            tickHaptic()
                                            if (isRecordingAudio) {
                                                stopRecordingAndTranscribe()
                                            } else if (isVoiceListening) {
                                                voiceEngine.stopListening()
                                            } else {
                                                val granted = ContextCompat.checkSelfPermission(
                                                    context,
                                                    Manifest.permission.RECORD_AUDIO
                                                ) == PackageManager.PERMISSION_GRANTED
                                                if (granted) {
                                                    beginVoiceInput()
                                                } else {
                                                    audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                }
                                            }
                                        },
                                    shape = CircleShape,
                                    color = if (isVoiceListening || isRecordingAudio) garden.cinnabar else garden.paperDeep.copy(alpha = 0.65f)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (isVoiceListening || isRecordingAudio) Icons.Default.Stop else Icons.Default.Mic,
                                            contentDescription = if (isVoiceListening || isRecordingAudio) "停止语音输入" else "语音输入",
                                            modifier = Modifier.size(17.dp),
                                            tint = if (isVoiceListening || isRecordingAudio) garden.paperCard else garden.ink
                                        )
                                    }
                                }
                                Surface(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable { showSnippetsSheet = true },
                                    shape = CircleShape,
                                    color = garden.paperDeep.copy(alpha = 0.65f)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ShortText,
                                            contentDescription = "快捷短语",
                                            modifier = Modifier.size(17.dp),
                                            tint = garden.ink
                                        )
                                    }
                                }
                                if (!isCompanionMode) {
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { showLinkageDialog = true },
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (anyLinkageEnabled) garden.bambooSoft else garden.paperDeep.copy(alpha = 0.6f),
                                    border = BorderStroke(
                                        0.6.dp,
                                        if (anyLinkageEnabled) garden.bamboo.copy(alpha = 0.28f) else garden.lineSoft
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = if (anyLinkageEnabled) garden.bamboo else garden.muted
                                        )
                                        Text(
                                            text = "工具",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (anyLinkageEnabled) garden.ink else garden.muted,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable { composerCollapsed = true },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowDown,
                                        contentDescription = "收起输入框",
                                        modifier = Modifier.size(20.dp),
                                        tint = garden.muted
                                    )
                                }

                                // Gemini-style circular Send / Stop button
                                Surface(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = isStreamingActive || canSend) {
                                            tickHaptic()
                                            if (isStreamingActive) {
                                                viewModel.stopGeneration()
                                            } else {
                                                viewModel.sendDraft(draftKey)
                                            }
                                        },
                                    shape = CircleShape,
                                    color = sendBgColor,
                                    shadowElevation = if (isStreamingActive || canSend) 2.dp else 0.dp
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (isStreamingActive) {
                                            Icon(
                                                imageVector = Icons.Default.Stop,
                                                contentDescription = "停止生成",
                                                modifier = Modifier.size(20.dp),
                                                tint = Color(0xFFFFF8F6)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.ArrowUpward,
                                                contentDescription = "发送",
                                                modifier = Modifier.size(20.dp),
                                                tint = if (canSend) Color(0xFFF3F8F5) else garden.muted.copy(alpha = 0.52f)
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
    }

    if (showModelSwitchSheet) {
        val modelSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var customModelInput by remember(settings.defaultModel) { mutableStateOf(settings.defaultModel) }
        var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }
        var fetchingModels by remember { mutableStateOf(false) }

        ModalBottomSheet(
            onDismissRequest = { showModelSwitchSheet = false },
            sheetState = modelSheetState,
            containerColor = garden.paperCard
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "快速切换服务商与模型",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = garden.ink
                )
                if (settings.modelProfiles.isNotEmpty()) {
                    Text(
                        text = "已保存的服务商预设",
                        style = MaterialTheme.typography.labelMedium,
                        color = garden.muted
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        settings.modelProfiles.forEach { profile ->
                            val isActive = profile.id == settings.activeProfileId ||
                                (settings.activeProfileId.isBlank() && profile.baseUrl == settings.baseUrl && profile.defaultModel == settings.defaultModel)
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        viewModel.activateModelProfile(profile.id)
                                        showModelSwitchSheet = false
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = if (isActive) garden.bambooSoft else garden.paper,
                                border = BorderStroke(0.8.dp, if (isActive) garden.bamboo else garden.lineSoft)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = profile.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isActive) garden.bamboo else garden.ink
                                        )
                                        Text(
                                            text = "${profile.defaultModel.ifBlank { "未设模型" }} · ${profile.baseUrl}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (isActive) {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = garden.bamboo, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = garden.lineSoft)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customModelInput,
                        onValueChange = { customModelInput = it },
                        label = { Text("临时切换当前模型 ID") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    GardenWindowButton(
                        text = "应用",
                        primary = true,
                        onClick = {
                            if (customModelInput.isNotBlank()) {
                                viewModel.quickSwitchModel(customModelInput)
                                showModelSwitchSheet = false
                            }
                        }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (fetchedModels.isNotEmpty()) "点击下方模型即刻切换（共 ${fetchedModels.size} 个）" else "可从当前接口在线拉取可用模型列表",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.muted
                    )
                    TextButton(
                        enabled = !fetchingModels,
                        onClick = {
                            fetchingModels = true
                            coroutineScope.launch {
                                viewModel.fetchAvailableModels(settings.baseUrl)
                                    .onSuccess { fetchedModels = it }
                                    .onFailure { viewModel.notify(it.message ?: "拉取模型失败。") }
                                fetchingModels = false
                            }
                        }
                    ) {
                        Text(if (fetchingModels) "拉取中…" else "拉取模型", color = garden.bamboo)
                    }
                }
                if (fetchedModels.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        fetchedModels.take(30).forEach { mId ->
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        viewModel.quickSwitchModel(mId)
                                        showModelSwitchSheet = false
                                    },
                                shape = RoundedCornerShape(999.dp),
                                color = if (mId == settings.defaultModel) garden.bamboo else garden.paper,
                                border = BorderStroke(0.7.dp, if (mId == settings.defaultModel) garden.bamboo else garden.lineSoft)
                            ) {
                                Text(
                                    text = mId,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (mId == settings.defaultModel) garden.paperCard else garden.ink,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    if (showSnippetsSheet) {
        val snipSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var newSnipTitle by remember { mutableStateOf("") }
        var newSnipContent by remember { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { showSnippetsSheet = false },
            sheetState = snipSheetState,
            containerColor = garden.paperCard
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "常用提示词快捷短语",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = garden.ink
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    settings.promptSnippets.forEach { snip ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    val merged = if (draft.isBlank()) snip.content else "${draft.trimEnd()}\n${snip.content}"
                                    viewModel.updateDraftText(merged, draftKey)
                                    showSnippetsSheet = false
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = garden.paper,
                            border = BorderStroke(0.7.dp, garden.lineSoft)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(snip.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = garden.ink)
                                    Text(snip.content, style = MaterialTheme.typography.labelSmall, color = garden.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { viewModel.deletePromptSnippet(snip.id) }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "删除短语", tint = garden.cinnabar, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = garden.lineSoft)
                OutlinedTextField(
                    value = newSnipTitle,
                    onValueChange = { newSnipTitle = it },
                    label = { Text("新增短语标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newSnipContent,
                        onValueChange = { newSnipContent = it },
                        label = { Text("提示词内容") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    GardenWindowButton(
                        text = "添加",
                        primary = true,
                        onClick = {
                            if (newSnipContent.isNotBlank()) {
                                viewModel.upsertPromptSnippet(newSnipTitle, newSnipContent)
                                newSnipTitle = ""
                                newSnipContent = ""
                            }
                        }
                    )
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    extractedMemoryCandidates?.let { candidates ->
        val selectedFlags = remember(candidates) { mutableStateListOf<Boolean>().apply { repeat(candidates.size) { add(true) } } }
        AlertDialog(
            onDismissRequest = { extractedMemoryCandidates = null },
            containerColor = garden.paperCard,
            title = { Text("提炼到 ${candidates.size} 条候选长期记忆", style = MaterialTheme.typography.titleSmall, color = garden.ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("勾选你希望写入本地长期记忆库的条目：", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                    candidates.forEachIndexed { idx, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selectedFlags[idx] = !selectedFlags[idx] }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = selectedFlags.getOrElse(idx) { true },
                                onCheckedChange = { selectedFlags[idx] = it }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.content, style = MaterialTheme.typography.bodySmall, color = garden.ink)
                                Text("分类：${item.category} · 重要度 ${item.importance}", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val chosen = candidates.filterIndexed { idx, _ -> selectedFlags.getOrElse(idx) { false } }
                        extractedMemoryCandidates = null
                        viewModel.saveExtractedMemories(chosen)
                    }
                ) { Text("写入记忆库") }
            },
            dismissButton = {
                TextButton(onClick = { extractedMemoryCandidates = null }) { Text("取消") }
            }
        )
    }

    editingUserMessage?.let { targetMsg ->
        var editedText by remember(targetMsg.id) { mutableStateOf(QiYiRepository.stripAttachmentBlocks(targetMsg.content)) }
        AlertDialog(
            onDismissRequest = { editingUserMessage = null },
            containerColor = garden.paperCard,
            title = { Text("编辑并重新发送", style = MaterialTheme.typography.titleSmall, color = garden.ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "若该消息后已有回复，将自动创建新分支重发，原对话与旧回复完整保留。",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.muted
                    )
                    OutlinedTextField(
                        value = editedText,
                        onValueChange = { editedText = it },
                        minLines = 3,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = editedText.isNotBlank(),
                    onClick = {
                        editingUserMessage = null
                        viewModel.editAndResendUserMessage(targetMsg, editedText)
                    }
                ) { Text("重发") }
            },
            dismissButton = {
                TextButton(onClick = { editingUserMessage = null }) { Text("取消") }
            }
        )
    }

    if (showContextSheet) {
        val contextSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showContextSheet = false },
            sheetState = contextSheetState,
            containerColor = garden.paperCard
        ) {
            ContextCompactionSheet(
                snapshot = contextUsage,
                windowOverride = settings.contextWindowOverride,
                autoCompactEnabled = settings.autoCompactContext,
                isCompacting = isCompacting,
                onToggleAutoCompact = { enabled ->
                    viewModel.setAgentTuningSettings(autoCompactContext = enabled)
                },
                onCompactWithAi = { keepRecent ->
                    viewModel.compactActiveConversation(useAi = true, keepRecentCount = keepRecent)
                },
                onCompactLocally = { keepRecent ->
                    viewModel.compactActiveConversation(useAi = false, keepRecentCount = keepRecent)
                },
                onClearCompaction = {
                    viewModel.clearActiveConversationCompaction()
                },
                onSelectWindowLimit = { limit ->
                    viewModel.setContextWindowOverride(limit)
                }
            )
        }
    }

    if (showChatStateDialog) {
        ChatStateEditorDialog(
            initialMood = activeConversation?.userMood.orEmpty(),
            initialStyle = activeConversation?.assistantStyle.orEmpty(),
            initialStage = activeConversation?.relationshipStage.orEmpty().ifBlank { "初识" },
            onDismiss = { showChatStateDialog = false },
            onSave = { mood, style, stage ->
                showChatStateDialog = false
                viewModel.updateChatState(mood, style, stage)
            }
        )
    }

    if (showLinkageDialog) {
        AlertDialog(
            onDismissRequest = { showLinkageDialog = false },
            title = { Text("回复联动设置") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.setLinkageFlags(musicEnabled = !settings.musicEnabled) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = settings.musicEnabled,
                            onCheckedChange = { viewModel.setLinkageFlags(musicEnabled = it) }
                        )
                        Column {
                            Text("音乐点播联动", style = MaterialTheme.typography.bodyMedium)
                            Text("说「放一首…」自动搜索本地/在线曲库播放", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.setLinkageFlags(stickerEnabled = !settings.stickerEnabled) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = settings.stickerEnabled,
                            onCheckedChange = { viewModel.setLinkageFlags(stickerEnabled = it) }
                        )
                        Column {
                            Text("表情包联动", style = MaterialTheme.typography.bodyMedium)
                            Text("根据回复语气自动附带「小叶」原创表情包", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.setLinkageFlags(toolsEnabled = !settings.toolsEnabled) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = settings.toolsEnabled,
                            onCheckedChange = { viewModel.setLinkageFlags(toolsEnabled = it) }
                        )
                        Column {
                            Text("智能工具调用 (ReAct)", style = MaterialTheme.typography.bodyMedium)
                            Text("允许自动调用计算器、日期、统计与知识深搜", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.setDeviceAgentSettings(enabled = !settings.deviceAgentEnabled) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = settings.deviceAgentEnabled,
                            onCheckedChange = { viewModel.setDeviceAgentSettings(enabled = it) }
                        )
                        Column {
                            Text("手机助理权限沙箱", style = MaterialTheme.typography.bodyMedium)
                            Text("授权目录文件读写、打开软件、日程闹钟与草稿起草（敏感动作强审批）", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                        }
                    }
                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                showLinkageDialog = false
                                showExtensionsSheet = true
                            }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("技能包 (Skill) 与 MCP 扩展", style = MaterialTheme.typography.bodyMedium, color = garden.bamboo, fontWeight = FontWeight.SemiBold)
                            Text(
                                "已启用 ${agentSkills.count { it.enabled }} 项技能 · ${mcpServers.count { it.enabled }} 个远程 MCP",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted
                            )
                        }
                        Text("管理 ›", style = MaterialTheme.typography.labelMedium, color = garden.bamboo)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showLinkageDialog = false }) { Text("完成") }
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
    recalled?.let { (speaker, ids) ->
        val memories by viewModel.memories.collectAsStateWithLifecycle()
        val matches = memories.filter { it.id in ids && (it.personaId == null || it.personaId == speaker) }
        val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }
        AlertDialog(
            onDismissRequest = { recalled = null },
            containerColor = garden.paperCard,
            title = { Text("本轮联想的记忆", color = garden.ink) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "以下记忆曾提供给模型作参考，可在此直接修正或忘记：",
                        style = MaterialTheme.typography.bodySmall,
                        color = garden.muted
                    )
                    if (matches.isEmpty()) {
                        Text(
                            "本轮联想的记忆均已删除或不可用。",
                            style = MaterialTheme.typography.bodySmall,
                            color = garden.muted
                        )
                    } else {
                        matches.forEach { mem ->
                            val categoryLabel = when (mem.category) {
                                "fact" -> "事实"
                                "preference" -> "偏好"
                                "habit" -> "习惯"
                                "plan" -> "计划"
                                "event" -> "经历"
                                "relationship" -> "关系"
                                else -> mem.category.ifBlank { "记忆" }
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = garden.paper,
                                border = BorderStroke(0.6.dp, garden.lineSoft),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = buildString {
                                                append(categoryLabel)
                                                if (mem.personaId == null) append(" · 全局")
                                                append(" · ")
                                                append(dateFmt.format(Date(mem.updatedAt)))
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.muted
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                            TextButton(
                                                onClick = {
                                                    editingRecalledMemory = mem
                                                    editingRecalledText = mem.content
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                            ) {
                                                Text("修改", style = MaterialTheme.typography.labelSmall, color = garden.bamboo)
                                            }
                                            TextButton(
                                                onClick = { viewModel.deleteMemory(mem) },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                            ) {
                                                Text("忘记", style = MaterialTheme.typography.labelSmall, color = garden.cinnabar)
                                            }
                                        }
                                    }
                                    Text(
                                        text = mem.content,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = garden.ink
                                    )
                                }
                            }
                        }
                        if (matches.size < ids.size) {
                            Text(
                                "另有 ${ids.size - matches.size} 条记忆已删除或不可用。",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { recalled = null }) { Text("关闭") } }
        )
    }

    editingRecalledMemory?.let { mem ->
        AlertDialog(
            onDismissRequest = { editingRecalledMemory = null },
            containerColor = garden.paperCard,
            title = { Text("修改记忆", color = garden.ink) },
            text = {
                OutlinedTextField(
                    value = editingRecalledText,
                    onValueChange = { editingRecalledText = it },
                    label = { Text("记忆内容") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = editingRecalledText.trim().isNotEmpty(),
                    onClick = {
                        viewModel.saveMemory(
                            existingId = mem.id,
                            personaId = mem.personaId,
                            category = mem.category,
                            content = editingRecalledText.trim(),
                            importance = mem.importance,
                            isPinned = mem.isPinned
                        ) {
                            editingRecalledMemory = null
                        }
                    }
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingRecalledMemory = null }) { Text("取消") }
            }
        )
    }

    pendingLongDocument?.let { (targetKey, docName, fullContent) ->
        AlertDialog(
            onDismissRequest = { pendingLongDocument = null },
            containerColor = garden.paperCard,
            title = { Text("文档超出直发上限", color = garden.ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "「$docName」已提取 ${fullContent.length} 字，超过单次对话直发上限（${QiYiRepository.ATTACHMENT_CHAR_LIMIT} 字）。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = garden.ink
                    )
                    Text(
                        text = "推荐导入书阁保留全文，自动切片索引供多轮精准检索；若仅需临时速览，也可以仅发送前 ${QiYiRepository.ATTACHMENT_CHAR_LIMIT} 字。",
                        style = MaterialTheme.typography.bodySmall,
                        color = garden.muted
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val title = docName.substringBeforeLast('.').trim().ifBlank { docName }
                        viewModel.importKnowledgeDocument(
                            title = title,
                            rawContent = fullContent,
                            sourceName = docName
                        )
                        pendingLongDocument = null
                    }
                ) {
                    Text("导入书阁（保留全文）")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        viewModel.addDraftAttachment(docName, fullContent, targetKey)
                        pendingLongDocument = null
                    }
                ) {
                    Text("仅发前 ${QiYiRepository.ATTACHMENT_CHAR_LIMIT} 字")
                }
            }
        )
    }

    if (showQuickSetupWizard && personas.isNotEmpty()) {
        OnboardingWizardDialog(
            viewModel = viewModel,
            personas = personas,
            onFinish = { showQuickSetupWizard = false }
        )
    }

    lightboxImagePath?.let { path ->
        ImageLightboxDialog(
            imagePath = path,
            onDismiss = { lightboxImagePath = null }
        )
    }
}

@Composable
private fun ApprovalTicketCard(
    ticket: ApprovalTicket,
    onApprove: (trustSession: Boolean) -> Unit,
    onReject: () -> Unit
) {
    val garden = LocalGardenColors.current
    var diffExpanded by remember(ticket.ticketId) { mutableStateOf(true) }
    var trustSession by remember(ticket.ticketId) { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = IosSquircleShape(20.dp),
        color = garden.paperCard,
        shadowElevation = 2.dp,
        border = BorderStroke(1.dp, garden.gold.copy(alpha = 0.72f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = garden.goldSoft
                ) {
                    Text(
                        text = "安全审批",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.cinnabarDark,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
                Text(
                    text = ticket.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = garden.ink,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (ticket.summary.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = ticket.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = garden.muted
                )
            }

            if (ticket.diffPreview.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { diffExpanded = !diffExpanded }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (diffExpanded) "收起改动预览" else "查看改动预览",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.bamboo,
                        fontWeight = FontWeight.Medium
                    )
                    Icon(
                        imageVector = if (diffExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = garden.bamboo
                    )
                }
                if (diffExpanded) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        shape = IosSquircleShape(14.dp),
                        color = garden.paperDeep.copy(alpha = 0.7f),
                        border = BorderStroke(0.6.dp, garden.lineSoft)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            ticket.diffPreview.split("\n").forEach { line ->
                                val lineColor = when {
                                    line.startsWith("+") -> garden.bamboo
                                    line.startsWith("-") -> garden.cinnabar
                                    line.startsWith("@@") -> garden.gold
                                    else -> garden.text
                                }
                                Text(
                                    text = line,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    color = lineColor
                                )
                            }
                        }
                    }
                }
            }

            if (ticket.allowSessionTrust) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { trustSession = !trustSession },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = trustSession, onCheckedChange = { trustSession = it })
                    Text(
                        text = "允许，且本会话内对此项连续迭代自动应用",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.ink
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GardenWindowButton(
                    text = "拒绝执行",
                    primary = false,
                    onClick = onReject,
                    modifier = Modifier.weight(1f)
                )
                GardenWindowButton(
                    text = "允许执行",
                    primary = true,
                    onClick = { onApprove(trustSession) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun QuotaCheckpointBanner(
    checkpoint: QuotaCheckpointState,
    onRetryNow: () -> Unit,
    onCancel: () -> Unit
) {
    val garden = LocalGardenColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
        shape = RoundedCornerShape(8.dp),
        color = garden.goldSoft,
        border = BorderStroke(1.dp, garden.gold)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "额度受限 · 断点已存档",
                    style = MaterialTheme.typography.labelMedium,
                    color = garden.cinnabarDark,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "将在 ${checkpoint.remainingSeconds} 秒后自动续跑（剩余 ${checkpoint.pendingPersonaIds.size} 位角色）",
                    style = MaterialTheme.typography.labelSmall,
                    color = garden.text
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onRetryNow, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Text("立即重试", style = MaterialTheme.typography.labelSmall, color = garden.bamboo)
                }
                TextButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                    Text("取消", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                }
            }
        }
    }
}

@Composable
private fun WelcomeCard(
    persona: PersonaEntity?,
    effectiveModel: String,
    isGroup: Boolean,
    isCompanionVault: Boolean = false,
    followUpCard: CompanionFollowUpCard? = null,
    onDismissFollowUp: () -> Unit = {},
    onOpenQuickSetup: () -> Unit = {},
    onSelectPrompt: (String) -> Unit = {}
) {
    val garden = LocalGardenColors.current
    val starterPrompts = remember(isGroup, isCompanionVault) {
        when {
            isCompanionVault -> emptyList()
            isGroup -> listOf("大家来聊聊今天的灵感", "帮我从不同角度分析一件事", "一起头脑风暴个方案")
            else -> listOf("帮我理清一个复杂方案", "联网查最新资讯并总结", "帮我检索书阁里的笔记", "写一个实用的小应用")
        }
    }
    val greetingBubbles = remember(persona?.greeting, isCompanionVault) {
        val raw = persona?.greeting.orEmpty().trim()
        if (isCompanionVault) {
            val parts = raw.split(Regex("""\s*\|\|\|\s*""")).map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.isNotEmpty()) parts else listOf("今天想聊点什么呀？")
        } else {
            emptyList()
        }
    }

    // Open Gemini-style Editorial Greeting (no heavy outer rectangular box!)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 34.dp, bottom = 12.dp, start = 4.dp, end = 4.dp),
        horizontalAlignment = Alignment.Start
    ) {
        GardenSealAvatar(
            label = if (isGroup) "群" else persona?.avatar.orEmpty().ifBlank { persona?.name?.take(1) ?: "望" },
            size = 46.dp
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = when {
                isGroup -> "多角色雅集群聊"
                isCompanionVault -> persona?.name ?: "私密空间"
                else -> "${persona?.name ?: "望舒"} · Agent 助理"
            },
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            fontSize = 25.sp,
            lineHeight = 32.sp,
            color = garden.ink
        )
        Spacer(Modifier.height(10.dp))
        if (greetingBubbles.isNotEmpty()) {
            Column(
                verticalArrangement = Arrangement.spacedBy(7.dp),
                horizontalAlignment = Alignment.Start
            ) {
                greetingBubbles.forEach { bubbleText ->
                    Surface(
                        modifier = Modifier.widthIn(max = 280.dp),
                        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomEnd = 14.dp, bottomStart = 4.dp),
                        color = garden.paperCard,
                        border = BorderStroke(0.7.dp, garden.lineSoft)
                    ) {
                        Text(
                            text = bubbleText,
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp),
                            color = garden.text,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
                        )
                    }
                }
            }
        } else {
            Text(
                text = if (isGroup) {
                    "每位角色都将使用各自的人设与专属模型回应，可用 @角色名 点名发言。"
                } else {
                    persona?.greeting.orEmpty().ifBlank { "今天想聊点什么？可以随口聊聊近况，也可以一起把一件事理清楚。" }
                },
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 15.sp,
                    lineHeight = 23.sp
                ),
                color = garden.muted
            )
        }

        if (starterPrompts.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
        } else {
            Spacer(Modifier.height(12.dp))
        }

        // Gemini-style quick starter prompt chips (hidden for private companion vault personas)
        if (starterPrompts.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            starterPrompts.chunked(2).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowItems.forEach { prompt ->
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { onSelectPrompt(prompt) },
                            shape = RoundedCornerShape(999.dp),
                            color = garden.paperCard,
                            shadowElevation = 0.5.dp,
                            border = BorderStroke(0.7.dp, garden.lineSoft)
                        ) {
                            Text(
                                text = prompt,
                                style = MaterialTheme.typography.labelMedium,
                                color = garden.text,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
        }

        if (followUpCard != null) {
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = IosSquircleShape(16.dp),
                color = garden.bambooSoft.copy(alpha = 0.55f),
                border = BorderStroke(0.7.dp, garden.bamboo.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = followUpCard.badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.bambooDark,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = followUpCard.greeting,
                        style = MaterialTheme.typography.bodySmall,
                        color = garden.ink
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onDismissFollowUp,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Text("今日忽略", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                        }
                        TextButton(
                            onClick = { onSelectPrompt(followUpCard.draftPrompt) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                        ) {
                            Text("聊聊这件事", style = MaterialTheme.typography.labelSmall, color = garden.bambooDark, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        if (!isGroup && effectiveModel.isBlank()) {
            Spacer(Modifier.height(16.dp))
            Surface(
                shape = IosSquircleShape(14.dp),
                color = garden.cinnabarSoft.copy(alpha = 0.7f),
                border = BorderStroke(0.6.dp, garden.cinnabar.copy(alpha = 0.35f)),
                modifier = Modifier
                    .clip(IosSquircleShape(14.dp))
                    .clickable { onOpenQuickSetup() }
            ) {
                Text(
                    text = "尚未配置模型 · 点击快速完成 3 步连接，或前往「设置」填写 Base URL 与 API Key。",
                    style = MaterialTheme.typography.labelSmall,
                    color = garden.cinnabar,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun MessageBubble(
    message: MessageEntity,
    speakerName: String,
    speakerAvatar: String,
    userAvatar: String,
    onBranch: () -> Unit,
    onRemember: () -> Unit,
    onShowMemories: (List<String>) -> Unit,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    versionSummary: MessageVersionSummary? = null,
    runMetrics: MessageRunMetrics? = null,
    onSwitchVersion: (Int) -> Unit = {},
    onRetry: (() -> Unit)?,
    onWriteMail: () -> Unit,
    onPreviewImage: (String) -> Unit,
    miniAppLookup: Map<String, com.qiyi.companion.data.db.MiniAppEntity> = emptyMap(),
    onOpenMiniApp: (String) -> Unit = {},
    onCopyRichText: (String, String) -> Unit = { _, _ -> },
    onSaveHtmlAsMiniApp: (String, String) -> Unit = { _, _ -> },
    onSubmitForm: ((String) -> Unit)? = null,
    currentPlayingTrackId: String? = null,
    isMusicPlaying: Boolean = false,
    resolveMusicBatch: (String) -> List<MusicTrackEntity> = { emptyList() },
    resolveVaultSticker: (String) -> VaultSticker? = { null },
    onPlayMusicCandidate: (MusicTrackEntity, List<MusicTrackEntity>) -> Unit = { _, _ -> },
    resolveMessagePlan: (Long) -> AgentPlanState? = { null },
    onSaveExport: (String) -> Unit = {},
    onShareExport: (String) -> Unit = {},
    isSpeaking: Boolean = false,
    onToggleSpeak: () -> Unit = {},
    voiceMode: String = "normal",
    ttsPlayingKey: String? = null,
    ttsLoadingKey: String? = null,
    hideReasoning: Boolean = false,
    onPlayCloudTtsSegment: (String, String) -> Unit = { _, _ -> },
    onArchiveToKnowledge: () -> Unit = {},
    onEditResend: () -> Unit = {},
    onShareCardImage: () -> Unit = {}
) {
    val isUser = message.role == "user"
    val garden = LocalGardenColors.current
    val isDark = garden.paper.luminance() < 0.35f
    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    var reasoningExpanded by remember(message.id) { mutableStateOf(false) }

    if (isUser) {
        // Gemini-style clean right-aligned soft tinted pill (respects theme bubbleCornerDp)
        val userBubbleShape = remember(garden.bubbleCornerDp) {
            val r = garden.bubbleCornerDp.dp
            RoundedCornerShape(topStart = r, topEnd = r, bottomStart = r, bottomEnd = 6.dp)
        }
        val attachedImagePaths = remember(message.imagePathsJson) {
            if (message.imagePathsJson.isBlank()) emptyList()
            else runCatching {
                Json.decodeFromString(ListSerializer(String.serializer()), message.imagePathsJson)
            }.getOrDefault(emptyList())
        }
        val pillBg = if (isDark) garden.paperCard else garden.bambooSoft
        val pillBorder = if (isDark) garden.lineSoft else garden.bamboo.copy(alpha = 0.16f)

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (attachedImagePaths.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    attachedImagePaths.forEach { imgPath ->
                        val bmp = rememberAsyncBitmap(path = imgPath, maxDimPx = 560)
                        val imgShape = remember { IosSquircleShape(16.dp) }
                        val thumbSize = if (attachedImagePaths.size == 1) 176.dp else 108.dp
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = "已发送图片预览",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(thumbSize)
                                    .clip(imgShape)
                                    .border(0.7.dp, garden.lineSoft, imgShape)
                                    .clickable { onPreviewImage(imgPath) }
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(thumbSize)
                                    .clip(imgShape)
                                    .background(garden.paperDeep)
                                    .border(0.7.dp, garden.lineSoft, imgShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Image,
                                    contentDescription = null,
                                    tint = garden.muted,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
            if (message.content.isNotBlank()) {
                Surface(
                    modifier = Modifier.widthIn(max = 304.dp),
                    shape = userBubbleShape,
                    color = pillBg,
                    border = BorderStroke(0.7.dp, pillBorder)
                ) {
                    SelectionContainer(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
                    ) {
                        GardenMarkdownText(
                            markdown = message.content,
                            textColor = garden.ink,
                            isOnDarkBubble = false
                        )
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onRetry != null) {
                    TextButton(onClick = onRetry) { Text("重试回复", color = garden.bamboo) }
                }
                IconButton(onClick = onEditResend, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "编辑并重发", modifier = Modifier.size(15.dp), tint = garden.muted)
                }
                IconButton(onClick = onBranch, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.AutoMirrored.Filled.CallSplit, contentDescription = "从此分支", modifier = Modifier.size(15.dp), tint = garden.muted)
                }
                IconButton(onClick = onCopy, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "复制", modifier = Modifier.size(14.dp), tint = garden.muted)
                }
            }
        }
    } else {
        // Gemini-style Editorial Full-Width Unboxed Assistant Response
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 8.dp)
            ) {
                GardenSealAvatar(label = speakerAvatar, size = 24.dp)
                Text(
                    text = speakerName,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    color = garden.ink
                )
                Text(
                    text = timeFormatter.format(Date(message.createdAt)),
                    fontSize = 11.sp,
                    color = garden.muted.copy(alpha = 0.72f)
                )
            }

            val savedPlan = remember(message.id) { resolveMessagePlan(message.id) }
            if (savedPlan != null && savedPlan.steps.isNotEmpty()) {
                AgentPlanCard(
                    plan = savedPlan,
                    collapsible = true,
                    initiallyExpanded = false
                )
                Spacer(Modifier.height(8.dp))
            }

            if (message.toolTrace.isNotBlank()) {
                var toolExpanded by remember(message.id) { mutableStateOf(false) }
                val stepCount = remember(message.toolTrace) {
                    message.toolTrace.lines().count { it.isNotBlank() }
                }
                val hasSubAgent = remember(message.toolTrace) {
                    message.toolTrace.contains("ask_agent_helper")
                }
                ReasoningBlock(
                    reasoning = message.toolTrace,
                    expanded = toolExpanded,
                    onToggle = { toolExpanded = !toolExpanded },
                    title = if (hideReasoning) {
                        if (hasSubAgent) "后台小助理已核查 · 点开查看" else "顺手协助了 ${stepCount} 项 · 点开核对"
                    } else {
                        "工具调用过程 · ${stepCount} 步"
                    },
                    icon = if (hideReasoning) Icons.Default.AutoAwesome else Icons.Default.Build,
                    accentColor = if (hideReasoning) garden.bamboo else garden.gold
                )
                Spacer(Modifier.height(8.dp))
            }

            if (!hideReasoning && message.reasoning.isNotBlank()) {
                ReasoningBlock(
                    reasoning = message.reasoning,
                    expanded = reasoningExpanded,
                    onToggle = { reasoningExpanded = !reasoningExpanded },
                    title = "显示思考过程",
                    icon = Icons.Default.AutoAwesome
                )
                Spacer(Modifier.height(8.dp))
            }

            // Full-width unboxed typography straight on the warm Xuan-paper canvas (or stacked WeChat bubbles when using `|||`)
            val displayMarkdown = remember(message.content) {
                DocumentExporter.stripActionTagsForDisplay(message.content).ifBlank { message.content }
            }
            val companionBubbles = remember(displayMarkdown) {
                if (displayMarkdown.contains("|||")) {
                    displayMarkdown.split(Regex("""\s*\|\|\|\s*""")).map { it.trim() }.filter { it.isNotEmpty() }
                } else {
                    emptyList()
                }
            }
            val voiceSegments = remember(displayMarkdown, companionBubbles) {
                if (companionBubbles.isNotEmpty()) companionBubbles else listOf(displayMarkdown)
            }
            val useWechatVoiceBars = voiceMode == "voice_only" &&
                CloudTtsProtocol.sanitizeTextForSpeech(displayMarkdown).isNotEmpty()

            if (useWechatVoiceBars) {
                val clipboard = LocalClipboardManager.current
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.Start
                ) {
                    voiceSegments.forEachIndexed { idx, segText ->
                        val segKey = "msg:${message.id}:$idx"
                        if (CloudTtsProtocol.sanitizeTextForSpeech(segText).isEmpty()) {
                            GardenMarkdownText(
                                markdown = segText,
                                textColor = garden.text,
                                isOnDarkBubble = false,
                                onCopyCode = { code -> clipboard.setText(AnnotatedString(code)) },
                                onCopyText = onCopyRichText,
                                onSaveHtmlAsMiniApp = onSaveHtmlAsMiniApp,
                                onSubmitForm = onSubmitForm
                            )
                        } else {
                            WechatVoiceBarItem(
                                segKey = segKey,
                                text = segText,
                                isDark = isDark,
                                isPlaying = ttsPlayingKey == segKey,
                                isLoading = ttsLoadingKey == segKey,
                                onTogglePlay = { onPlayCloudTtsSegment(segKey, segText) },
                                onCopyCode = { code -> clipboard.setText(AnnotatedString(code)) },
                                onCopyRichText = onCopyRichText,
                                onSaveHtmlAsMiniApp = onSaveHtmlAsMiniApp,
                                onSubmitForm = onSubmitForm
                            )
                        }
                    }
                }
            } else {
                SelectionContainer(modifier = Modifier.fillMaxWidth()) {
                    val clipboard = LocalClipboardManager.current
                    if (companionBubbles.size > 1) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalAlignment = Alignment.Start
                        ) {
                            companionBubbles.forEach { part ->
                                Surface(
                                    modifier = Modifier.widthIn(max = 312.dp),
                                    shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomEnd = 14.dp, bottomStart = 4.dp),
                                    color = garden.paperCard,
                                    border = BorderStroke(0.7.dp, garden.lineSoft)
                                ) {
                                    Box(modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                                        GardenMarkdownText(
                                            markdown = part,
                                            textColor = garden.text,
                                            isOnDarkBubble = false,
                                            onCopyCode = { code -> clipboard.setText(AnnotatedString(code)) },
                                            onCopyText = onCopyRichText,
                                            onSaveHtmlAsMiniApp = onSaveHtmlAsMiniApp,
                                            onSubmitForm = onSubmitForm
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        GardenMarkdownText(
                            markdown = companionBubbles.firstOrNull() ?: displayMarkdown,
                            textColor = garden.text,
                            isOnDarkBubble = false,
                            onCopyCode = { code ->
                                clipboard.setText(AnnotatedString(code))
                            },
                            onCopyText = onCopyRichText,
                            onSaveHtmlAsMiniApp = onSaveHtmlAsMiniApp,
                            onSubmitForm = onSubmitForm
                        )
                    }
                }
            }

            if (message.stickerId.isNotBlank()) {
                val vaultSticker = resolveVaultSticker(message.stickerId)
                if (vaultSticker != null) {
                    Spacer(Modifier.height(8.dp))
                    VaultStickerCard(sticker = vaultSticker, size = 104.dp)
                } else {
                    val sticker = StickerCatalog.findById(message.stickerId)
                    if (sticker != null) {
                        Spacer(Modifier.height(8.dp))
                        StickerCard(sticker = sticker, size = 76.dp)
                    }
                }
            }

            val citations = remember(message.citationsJson) { KnowledgeEngine.decodeCitations(message.citationsJson) }
            if (citations.isNotEmpty()) {
                var selectedCitation by remember { mutableStateOf<CitationItem?>(null) }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    citations.forEach { cite ->
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    if (cite.memoryIds.isEmpty()) selectedCitation = cite
                                    else onShowMemories(cite.memoryIds)
                                },
                            shape = RoundedCornerShape(999.dp),
                            color = garden.paperCard,
                            border = BorderStroke(0.7.dp, garden.gold.copy(alpha = 0.55f))
                        ) {
                            Text(
                                text = if (cite.memoryIds.isEmpty()) "[${cite.index}] 《${cite.documentTitle.take(14)}》"
                                    else "本轮联想 · ${cite.memoryIds.size} 条记忆",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.ink,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                selectedCitation?.let { cite ->
                    AlertDialog(
                        onDismissRequest = { selectedCitation = null },
                        title = { Text("引用溯源 [${cite.index}] · 《${cite.documentTitle}》") },
                        text = { Text(cite.snippet, style = MaterialTheme.typography.bodySmall) },
                        confirmButton = {
                            TextButton(onClick = { selectedCitation = null }) { Text("关闭") }
                        }
                    )
                }
            }

            val miniAppSlugs = remember(message.content) {
                DocumentExporter.extractMiniAppSlugs(message.content)
            }
            if (miniAppSlugs.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    miniAppSlugs.forEach { slug ->
                        val app = miniAppLookup[slug]
                        val label = if (app != null) "${app.icon.ifBlank { "🪴" }} 打开小应用：${app.name}" else "🪴 打开小应用：$slug"
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { onOpenMiniApp(slug) },
                            shape = RoundedCornerShape(999.dp),
                            color = garden.bambooSoft,
                            border = BorderStroke(0.8.dp, garden.bamboo.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = garden.bambooDark,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            val exportFiles = remember(message.content) {
                DocumentExporter.extractExportFilenames(message.content)
            }
            if (exportFiles.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    exportFiles.forEach { fname ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = garden.goldSoft,
                            border = BorderStroke(0.8.dp, garden.gold.copy(alpha = 0.5f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "📄 $fname",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = garden.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { onSaveExport(fname) },
                                    shape = RoundedCornerShape(999.dp),
                                    color = garden.paperCard,
                                    border = BorderStroke(0.7.dp, garden.gold.copy(alpha = 0.6f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp), tint = garden.ink)
                                        Text("另存", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = garden.ink)
                                    }
                                }
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { onShareExport(fname) },
                                    shape = RoundedCornerShape(999.dp),
                                    color = garden.paperCard,
                                    border = BorderStroke(0.7.dp, garden.lineSoft)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(13.dp), tint = garden.muted)
                                        Text("分享", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val musicBatchIds = remember(message.content) {
                DocumentExporter.extractMusicListBatchIds(message.content)
            }
            if (musicBatchIds.isNotEmpty()) {
                musicBatchIds.forEach { batchId ->
                    val tracks = remember(batchId) { resolveMusicBatch(batchId) }
                    if (tracks.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = garden.paperCard,
                            border = BorderStroke(0.8.dp, garden.lineSoft)
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MusicNote,
                                        contentDescription = null,
                                        tint = garden.bamboo,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "候选曲目 · 点击即播",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = garden.ink,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "共 ${tracks.size} 首",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = garden.muted
                                    )
                                }
                                tracks.forEachIndexed { idx, track ->
                                    val isCurrent = track.id == currentPlayingTrackId
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { onPlayMusicCandidate(track, tracks) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isCurrent) garden.bambooSoft else garden.paper,
                                        border = BorderStroke(
                                            0.6.dp,
                                            if (isCurrent) garden.bamboo.copy(alpha = 0.45f) else garden.lineSoft
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = if (isCurrent) garden.bamboo else garden.paperDeep,
                                                modifier = Modifier.size(20.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(
                                                        text = "${idx + 1}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = if (isCurrent) Color.White else garden.muted
                                                    )
                                                }
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = track.title,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = garden.ink,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${track.artist.ifBlank { "未知歌手" }} · ${musicSourceLabel(track.source)}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = garden.muted,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = garden.paperCard,
                                                border = BorderStroke(
                                                    0.6.dp,
                                                    if (isCurrent) garden.bamboo.copy(alpha = 0.45f) else garden.lineSoft
                                                )
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (isCurrent && isMusicPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                        contentDescription = null,
                                                        tint = if (isCurrent) garden.bambooDark else garden.ink,
                                                        modifier = Modifier.size(13.dp)
                                                    )
                                                    Text(
                                                        text = if (isCurrent && isMusicPlaying) "播放中" else "播放",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (isCurrent) garden.bambooDark else garden.ink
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

            Spacer(Modifier.height(6.dp))

            AssistantMessageActionStrip(
                isSpeaking = isSpeaking,
                versionSummary = versionSummary,
                runMetrics = runMetrics,
                onSwitchVersion = onSwitchVersion,
                onCopy = onCopy,
                onToggleSpeak = onToggleSpeak,
                onRegenerate = onRegenerate,
                onBranch = onBranch,
                onRemember = onRemember,
                onArchiveToKnowledge = onArchiveToKnowledge,
                onShareCardImage = onShareCardImage,
                onWriteMail = onWriteMail
            )
        }
    }
}

@Composable
private fun LiveStreamingBubbleSlot(
    viewModel: QiYiViewModel,
    activeConversationId: String?,
    hideReasoning: Boolean = false,
    onStop: () -> Unit
) {
    val currentStream by viewModel.streaming.collectAsStateWithLifecycle()
    val streaming = if (currentStream.conversationId == activeConversationId) currentStream else StreamingState()
    if (streaming.isStreaming) {
        StreamingBubble(streaming = streaming, hideReasoning = hideReasoning, onStop = onStop)
    }
}

@Composable
private fun StreamingBubble(
    streaming: StreamingState,
    hideReasoning: Boolean = false,
    onStop: () -> Unit
) {
    val garden = LocalGardenColors.current
    var reasoningExpanded by remember { mutableStateOf(true) }
    var toolExpanded by remember { mutableStateOf(true) }

    // Same full-width unboxed Gemini layout so settling causes zero layout jump!
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 8.dp)
        ) {
            GardenSealAvatar(label = streaming.speakerAvatar.ifBlank { "望" }, size = 24.dp)
            Text(
                text = streaming.speakerName.ifBlank { "正在回应" },
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
                color = garden.ink
            )
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = garden.bambooSoft
            ) {
                Text(
                    text = if (hideReasoning) {
                        if (streaming.statusHint.startsWith("正在帮你")) streaming.statusHint else "对方正在输入…"
                    } else {
                        streaming.statusHint.ifBlank { if (streaming.content.isBlank()) "思考中…" else "回应中…" }
                    },
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = garden.bamboo,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }

        if (!hideReasoning && streaming.plan.steps.isNotEmpty()) {
            AgentPlanCard(
                plan = streaming.plan,
                collapsible = true,
                initiallyExpanded = true
            )
            Spacer(Modifier.height(8.dp))
        }

        if (!hideReasoning && streaming.toolTrace.isNotBlank()) {
            val stepCount = streaming.toolTrace.lines().count { it.isNotBlank() }
            ReasoningBlock(
                reasoning = streaming.toolTrace,
                expanded = toolExpanded,
                onToggle = { toolExpanded = !toolExpanded },
                title = "工具调用过程 · ${stepCount} 步",
                icon = Icons.Default.Build,
                accentColor = garden.gold
            )
            Spacer(Modifier.height(8.dp))
        }

        if (!hideReasoning && streaming.reasoning.isNotBlank()) {
            ReasoningBlock(
                reasoning = streaming.reasoning,
                expanded = reasoningExpanded,
                onToggle = { reasoningExpanded = !reasoningExpanded },
                title = "思考过程 · 推理中",
                icon = Icons.Default.AutoAwesome
            )
            Spacer(Modifier.height(8.dp))
        }

        if (streaming.content.isNotBlank()) {
            val streamParts = remember(streaming.content) {
                if (streaming.content.contains("|||")) {
                    streaming.content.split(Regex("""\s*\|\|\|\s*""")).map { it.trim() }.filter { it.isNotEmpty() }
                } else {
                    emptyList()
                }
            }
            if (streamParts.size > 1) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.Start
                ) {
                    streamParts.forEach { part ->
                        Surface(
                            modifier = Modifier.widthIn(max = 312.dp),
                            shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomEnd = 14.dp, bottomStart = 4.dp),
                            color = garden.paperCard,
                            border = BorderStroke(0.7.dp, garden.lineSoft)
                        ) {
                            Box(modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                                GardenMarkdownText(
                                    markdown = part,
                                    textColor = garden.text,
                                    isOnDarkBubble = false,
                                    isStreaming = true
                                )
                            }
                        }
                    }
                }
            } else {
                GardenMarkdownText(
                    markdown = streamParts.firstOrNull() ?: streaming.content,
                    textColor = garden.text,
                    isOnDarkBubble = false,
                    isStreaming = true
                )
            }
        } else {
            Text(
                text = if (hideReasoning) "对方正在输入…" else streaming.statusHint.ifBlank { "正在组织回复…" },
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 24.sp),
                color = garden.muted
            )
        }

        Spacer(Modifier.height(6.dp))
        TextButton(
            onClick = onStop,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            modifier = Modifier.height(28.dp)
        ) {
            Text("停止生成", style = MaterialTheme.typography.labelSmall, color = garden.cinnabar)
        }
    }
}

@Composable
private fun ReasoningBlock(
    reasoning: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    title: String = "显示思考过程",
    icon: ImageVector = Icons.Default.AutoAwesome,
    accentColor: Color? = null
) {
    val garden = LocalGardenColors.current
    val resolvedAccent = accentColor ?: garden.bamboo
    val railColor = if (accentColor != null) resolvedAccent.copy(alpha = 0.45f) else garden.line
    Column(modifier = Modifier.fillMaxWidth()) {
        // Gemini-style minimal "Show thinking ▾" soft pill
        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable(onClick = onToggle),
            shape = RoundedCornerShape(999.dp),
            color = garden.paperDeep.copy(alpha = 0.65f)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = resolvedAccent,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = garden.ink
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = garden.muted,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
        AnimatedVisibility(visible = expanded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, start = 6.dp)
                    .drawBehind {
                        drawLine(
                            color = railColor,
                            start = Offset(1.dp.toPx(), 0f),
                            end = Offset(1.dp.toPx(), size.height),
                            strokeWidth = 2.dp.toPx()
                        )
                    }
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 12.dp, bottom = 2.dp)
            ) {
                Text(
                    text = reasoning,
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                    color = garden.muted
                )
            }
        }
    }
}

@Composable
fun CreateGroupChatDialog(
    personas: List<PersonaEntity>,
    onDismiss: () -> Unit,
    onCreate: (participantIds: List<String>, title: String) -> Unit
) {
    val selectedIds = remember { mutableStateListOf<String>() }
    var title by remember { mutableStateOf("雅集群聊") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("发起多角色群聊") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("群聊名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "选择至少 2 位角色（各角色独立使用其专属模型）：",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (personas.size < 2) {
                    Text(
                        text = "当前只有 ${personas.size} 位角色，请先前往「人设」再新建一位角色。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    personas.forEach { role ->
                        val checked = role.id in selectedIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (checked) selectedIds.remove(role.id) else selectedIds.add(role.id)
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    if (it) selectedIds.add(role.id) else selectedIds.remove(role.id)
                                }
                            )
                            GardenSealAvatar(
                                label = role.avatar.ifBlank { role.name.take(1).ifBlank { "🌿" } },
                                size = 24.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = role.name,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (role.model.isNotBlank()) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "(${role.model})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(selectedIds.toList(), title) },
                enabled = selectedIds.size >= 2
            ) {
                Text("创建群聊")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun ChatStateEditorDialog(
    initialMood: String,
    initialStyle: String,
    initialStage: String,
    onDismiss: () -> Unit,
    onSave: (mood: String, style: String, stage: String) -> Unit
) {
    var mood by remember { mutableStateOf(initialMood) }
    var style by remember { mutableStateOf(initialStyle) }
    var stage by remember { mutableStateOf(initialStage) }

    val moodPresets = listOf("放松", "专注工作", "有些疲惫", "心情不错")
    val stylePresets = listOf("跟随人设", "更温柔陪伴", "简洁直接", "深入拆解")
    val stagePresets = listOf("初识", "熟稔", "知己")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("当前对话状态") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("你的当前状态", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    moodPresets.forEach { preset ->
                        FilterChip(selected = mood == preset, onClick = { mood = preset }, label = { Text(preset) })
                    }
                }
                OutlinedTextField(
                    value = mood,
                    onValueChange = { mood = it },
                    placeholder = { Text("或手动输入当前心情 / 精力") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("角色回复风格", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    stylePresets.forEach { preset ->
                        FilterChip(selected = style == preset, onClick = { style = preset }, label = { Text(preset) })
                    }
                }
                Text("默契关系阶段", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    stagePresets.forEach { preset ->
                        FilterChip(selected = stage == preset, onClick = { stage = preset }, label = { Text(preset) })
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(mood, style, stage) }) {
                Text("应用状态")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun ImageLightboxDialog(
    imagePath: String,
    onDismiss: () -> Unit
) {
    val fullBitmap = rememberAsyncBitmap(path = imagePath, maxDimPx = 2048)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.88f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            if (fullBitmap != null) {
                Image(
                    bitmap = fullBitmap,
                    contentDescription = "图片大图预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                )
            } else {
                Text("图片文件不存在或已移除", color = Color.White)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(24.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Close, contentDescription = "关闭预览", tint = Color.White)
            }
        }
    }
}

@Composable
private fun AgentPlanCard(
    plan: AgentPlanState,
    collapsible: Boolean = false,
    initiallyExpanded: Boolean = true
) {
    val garden = LocalGardenColors.current
    var expanded by remember(plan.goal, initiallyExpanded) { mutableStateOf(initiallyExpanded) }
    val total = plan.steps.size.coerceAtLeast(1)
    val doneCount = plan.steps.count { it.status == "done" }
    val allDone = doneCount == plan.steps.size && plan.steps.isNotEmpty()
    val progress = (doneCount.toFloat() / total.toFloat()).coerceIn(0f, 1f)

    if (collapsible && !expanded) {
        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable { expanded = true },
            shape = RoundedCornerShape(999.dp),
            color = if (allDone) garden.bambooSoft else garden.paperDeep.copy(alpha = 0.7f),
            border = BorderStroke(0.7.dp, if (allDone) garden.bamboo.copy(alpha = 0.45f) else garden.lineSoft)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (allDone) {
                    Surface(
                        shape = CircleShape,
                        color = garden.bamboo,
                        modifier = Modifier.size(15.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(10.dp))
                        }
                    }
                }
                Text(
                    text = "任务清单 · 已完成 $doneCount/${plan.steps.size}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (allDone) garden.bambooDark else garden.ink
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = "展开任务清单",
                    tint = garden.muted,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
        return
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = IosSquircleShape(16.dp),
        color = garden.paperCard,
        border = BorderStroke(0.75.dp, if (allDone) garden.bamboo.copy(alpha = 0.45f) else garden.lineSoft)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .let { m -> if (collapsible) m.clickable { expanded = false } else m },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GardenTagPill(
                    if (allDone) "✓ 已完成" else "任务清单",
                    if (allDone) garden.bambooDark else garden.bamboo,
                    garden.bambooSoft
                )
                Text(
                    text = plan.goal.ifBlank { "任务拆解" },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = garden.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "$doneCount/${plan.steps.size}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (allDone) garden.bambooDark else garden.muted
                )
                if (collapsible) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowUp,
                        contentDescription = "收起任务清单",
                        tint = garden.muted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(garden.paperDeep)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(garden.bamboo)
                )
            }
            plan.steps.forEach { step ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (step.status) {
                        "done" -> {
                            Surface(
                                shape = CircleShape,
                                color = garden.bamboo,
                                modifier = Modifier.size(17.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "已完成",
                                        tint = Color.White,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }
                            }
                        }
                        "in_progress" -> {
                            Surface(
                                shape = CircleShape,
                                color = garden.goldSoft,
                                border = BorderStroke(1.dp, garden.gold),
                                modifier = Modifier.size(17.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("⏳", fontSize = 9.sp)
                                }
                            }
                        }
                        "failed" -> {
                            Surface(
                                shape = CircleShape,
                                color = garden.cinnabarSoft,
                                border = BorderStroke(1.dp, garden.cinnabar),
                                modifier = Modifier.size(17.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("✕", fontSize = 9.sp, color = garden.cinnabar, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        else -> {
                            Surface(
                                shape = CircleShape,
                                color = Color.Transparent,
                                border = BorderStroke(1.dp, garden.line),
                                modifier = Modifier.size(17.dp)
                            ) {}
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${step.index}. ${step.title}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (step.status == "in_progress") FontWeight.SemiBold else FontWeight.Normal,
                            color = when (step.status) {
                                "done" -> garden.ink.copy(alpha = 0.78f)
                                "in_progress" -> garden.ink
                                "failed" -> garden.cinnabar
                                else -> garden.muted
                            }
                        )
                        if (step.note.isNotBlank()) {
                            Text(
                                text = step.note,
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UserQuestionCard(
    ticket: UserQuestionTicket,
    onSubmit: (selected: List<String>, customText: String) -> Unit,
    onSkip: () -> Unit
) {
    val garden = LocalGardenColors.current
    val selected = remember(ticket.ticketId) { mutableStateListOf<String>() }
    var customInput by remember(ticket.ticketId) { mutableStateOf("") }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = IosSquircleShape(20.dp),
        color = garden.paperCard,
        shadowElevation = 2.dp,
        border = BorderStroke(1.dp, garden.bamboo.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GardenTagPill("确认一下", garden.bamboo, garden.bambooSoft)
                Text(ticket.question, style = MaterialTheme.typography.titleSmall, color = garden.ink, modifier = Modifier.weight(1f))
            }
            if (ticket.options.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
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
                            label = { Text(opt) }
                        )
                    }
                }
            }
            if (ticket.allowCustomInput) {
                OutlinedTextField(
                    value = customInput,
                    onValueChange = { customInput = it },
                    placeholder = { Text("或补充说明你的想法…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GardenWindowButton(text = "跳过", primary = false, onClick = onSkip, modifier = Modifier.weight(1f))
                GardenWindowButton(
                    text = "提交选择",
                    primary = true,
                    enabled = selected.isNotEmpty() || customInput.isNotBlank(),
                    onClick = { onSubmit(selected.toList(), customInput.trim()) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun WechatVoiceBarItem(
    segKey: String,
    text: String,
    isDark: Boolean,
    isPlaying: Boolean,
    isLoading: Boolean,
    onTogglePlay: () -> Unit,
    onCopyCode: (String) -> Unit,
    onCopyRichText: (String, String) -> Unit,
    onSaveHtmlAsMiniApp: (String, String) -> Unit,
    onSubmitForm: ((String) -> Unit)? = null
) {
    val garden = LocalGardenColors.current
    var showTranscript by remember(segKey) { mutableStateOf(false) }
    val seconds = remember(text) { CloudTtsProtocol.estimateVoiceSeconds(text) }
    val barWidthDp = remember(seconds) {
        (104f + seconds.coerceAtMost(30) * 5.2f).coerceAtMost(248f).dp
    }
    val bubbleBg = if (isDark) Color(0xFF2F6B3E) else Color(0xFF95EC69)
    val bubbleBorder = if (isDark) Color(0x5595EC69) else Color(0x382D7620)
    val bubbleInk = if (isDark) Color(0xFFEAF7EA) else Color(0xFF172713)

    val wavePhase = if (isPlaying) {
        val transition = rememberInfiniteTransition(label = "wechat_voice_wave")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 3f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1050),
                repeatMode = RepeatMode.Restart
            ),
            label = "wave_step"
        ).value
    } else {
        3f
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Surface(
            modifier = Modifier
                .width(barWidthDp)
                .widthIn(min = 100.dp, max = 256.dp)
                .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp, bottomEnd = 12.dp, bottomStart = 4.dp))
                .clickable(onClick = onTogglePlay),
            shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp, bottomEnd = 12.dp, bottomStart = 4.dp),
            color = bubbleBg,
            border = BorderStroke(if (isPlaying) 1.4.dp else 0.8.dp, if (isPlaying) garden.bamboo else bubbleBorder),
            shadowElevation = if (isPlaying) 2.dp else 0.5.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Canvas(modifier = Modifier.size(18.dp)) {
                    val centerY = size.height / 2f
                    val dotX = size.width * 0.22f
                    drawCircle(
                        color = bubbleInk,
                        radius = size.minDimension * 0.085f,
                        center = Offset(dotX, centerY)
                    )
                    val arc1Alpha = if (!isPlaying || wavePhase >= 0.8f) 1f else 0.22f
                    val arc2Alpha = if (!isPlaying || wavePhase >= 1.8f) 1f else 0.22f
                    val r1 = size.minDimension * 0.28f
                    drawArc(
                        color = bubbleInk.copy(alpha = arc1Alpha),
                        startAngle = -42f,
                        sweepAngle = 84f,
                        useCenter = false,
                        topLeft = Offset(dotX - r1, centerY - r1),
                        size = Size(r1 * 2f, r1 * 2f),
                        style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
                    )
                    val r2 = size.minDimension * 0.47f
                    drawArc(
                        color = bubbleInk.copy(alpha = arc2Alpha),
                        startAngle = -42f,
                        sweepAngle = 84f,
                        useCenter = false,
                        topLeft = Offset(dotX - r2, centerY - r2),
                        size = Size(r2 * 2f, r2 * 2f),
                        style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
                Text(
                    text = if (isLoading) "合成中…" else "${seconds}″",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = bubbleInk
                )
            }
        }

        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable { showTranscript = !showTranscript },
            shape = RoundedCornerShape(999.dp),
            color = garden.paperCard,
            border = BorderStroke(0.7.dp, garden.lineSoft)
        ) {
            Text(
                text = if (showTranscript) "收起文字" else "转文字",
                style = MaterialTheme.typography.labelSmall,
                color = garden.muted,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
            )
        }

        AnimatedVisibility(visible = showTranscript) {
            Surface(
                modifier = Modifier.widthIn(max = 316.dp),
                shape = RoundedCornerShape(10.dp),
                color = garden.paperCard,
                border = BorderStroke(0.7.dp, garden.lineSoft)
            ) {
                Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    SelectionContainer {
                        GardenMarkdownText(
                            markdown = text,
                            textColor = garden.text,
                            isOnDarkBubble = false,
                            onCopyCode = onCopyCode,
                            onCopyText = onCopyRichText,
                            onSaveHtmlAsMiniApp = onSaveHtmlAsMiniApp,
                            onSubmitForm = onSubmitForm
                        )
                    }
                }
            }
        }
    }
}

