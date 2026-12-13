package com.qiyi.companion.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.qiyi.companion.data.QiYiRepository
import com.qiyi.companion.data.backup.ArchiveWriteStats
import com.qiyi.companion.data.search.HistorySearchFilter
import com.qiyi.companion.data.tasks.TaskRunOutcome
import java.io.File
import java.io.OutputStream
import com.qiyi.companion.data.agent.ApprovalTicket
import com.qiyi.companion.data.agent.UserQuestionAnswer
import com.qiyi.companion.data.agent.UserQuestionTicket
import com.qiyi.companion.data.agent.WebSearchResult
import com.qiyi.companion.data.chat.ChatGenerationManager
import com.qiyi.companion.data.chat.MessageRunMetrics
import com.qiyi.companion.data.chat.MessageVersionSummary
import com.qiyi.companion.data.context.ContextCompactionEngine
import com.qiyi.companion.data.context.ContextUsageSnapshot
import com.qiyi.companion.data.network.AgentPlanState
import com.qiyi.companion.data.db.AgentAuditLogEntity
import com.qiyi.companion.data.db.AgentSkillEntity
import com.qiyi.companion.data.db.AuthorizedDirectoryEntity
import com.qiyi.companion.data.db.ConversationEntity
import com.qiyi.companion.data.db.CustomHttpToolEntity
import com.qiyi.companion.data.db.CustomThemeEntity
import com.qiyi.companion.data.db.ExtensionRevisionEntity
import com.qiyi.companion.data.db.FileSnapshotEntity
import com.qiyi.companion.data.db.KnowledgeDocumentEntity
import com.qiyi.companion.data.db.MailDraftEntity
import com.qiyi.companion.data.db.McpCachedToolEntity
import com.qiyi.companion.data.db.McpServerEntity
import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MemoryTripleEntity
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.MiniAppEntity
import com.qiyi.companion.data.db.MusicTrackEntity
import com.qiyi.companion.data.db.PersonaEntity
import com.qiyi.companion.data.db.ResumableRunEntity
import com.qiyi.companion.data.db.ScheduledTaskEntity
import com.qiyi.companion.data.db.SecretMetadataEntity
import com.qiyi.companion.data.db.UsageRecordEntity
import com.qiyi.companion.data.extensions.ParsedSkill
import com.qiyi.companion.data.workshop.CustomThemeTokens
import com.qiyi.companion.data.workshop.ParsedQiYiPack
import kotlinx.serialization.json.JsonObject
import com.qiyi.companion.data.knowledge.KnowledgeHit
import com.qiyi.companion.data.media.MusicIntentDetector
import com.qiyi.companion.data.media.MusicPlayMode
import com.qiyi.companion.data.media.MusicPlaybackState
import com.qiyi.companion.data.media.MusicPlayerController
import com.qiyi.companion.data.media.MusicSearchSource
import com.qiyi.companion.data.media.StickerCatalog
import com.qiyi.companion.data.network.ModelServiceException
import com.qiyi.companion.data.network.StreamChunk
import com.qiyi.companion.data.prefs.AppSettings
import com.qiyi.companion.data.prefs.GardenThemeMode
import com.qiyi.companion.data.usage.UsageAnalytics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import com.qiyi.companion.data.MessageWindow
import com.qiyi.companion.data.chat.ChatDraft
import com.qiyi.companion.data.chat.ChatDraftStore
import com.qiyi.companion.data.chat.DraftAttachment
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class StreamingState(
    val isStreaming: Boolean = false,
    val conversationId: String? = null,
    val speakerName: String = "",
    val speakerAvatar: String = "",
    val content: String = "",
    val reasoning: String = "",
    val toolTrace: String = "",
    val plan: AgentPlanState = AgentPlanState(),
    val statusHint: String = ""
)

data class QuotaCheckpointState(
    val conversationId: String,
    val pendingPersonaIds: List<String>,
    val latestQuery: String,
    val isGroupChat: Boolean,
    val remainingSeconds: Long,
    val reason: String
)

@OptIn(ExperimentalCoroutinesApi::class)
class QiYiViewModel(
    private val repository: QiYiRepository,
    private val musicPlayer: MusicPlayerController,
    private val generationManager: ChatGenerationManager
) : ViewModel() {

    val settings: StateFlow<AppSettings> = repository.settings
    val musicState: StateFlow<MusicPlaybackState> = musicPlayer.state
    val musicPositionMs: StateFlow<Long> = musicPlayer.playbackPositionMs

    val musicTracks: StateFlow<List<MusicTrackEntity>> = repository.musicTracks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val usageRecords: StateFlow<List<UsageRecordEntity>> = repository.usageRecords.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val memoryTriples: StateFlow<List<MemoryTripleEntity>> = repository.memoryTriples.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val scheduledTasks: StateFlow<List<ScheduledTaskEntity>> = repository.scheduledTasks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val mailDrafts: StateFlow<List<MailDraftEntity>> = repository.mailDrafts.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val authorizedDirectories: StateFlow<List<AuthorizedDirectoryEntity>> = repository.authorizedDirectories.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val fileSnapshots: StateFlow<List<FileSnapshotEntity>> = repository.fileSnapshots.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val agentAuditLogs: StateFlow<List<AgentAuditLogEntity>> = repository.agentAuditLogs.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val agentSkills: StateFlow<List<AgentSkillEntity>> = repository.agentSkills.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val mcpServers: StateFlow<List<McpServerEntity>> = repository.mcpServers.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val mcpCachedTools: StateFlow<List<McpCachedToolEntity>> = repository.mcpCachedTools.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val secretMetadata: StateFlow<List<SecretMetadataEntity>> = repository.secretMetadata.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val customHttpTools: StateFlow<List<CustomHttpToolEntity>> = repository.customHttpTools.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val miniApps: StateFlow<List<MiniAppEntity>> = repository.miniApps.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val customThemes: StateFlow<List<CustomThemeEntity>> = repository.customThemes.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val activeCustomTheme: StateFlow<CustomThemeEntity?> = combine(customThemes, settings) { list, cfg ->
        if (cfg.safeModeActive || cfg.activeCustomThemeId.isBlank()) null
        else list.firstOrNull { it.id == cfg.activeCustomThemeId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _syncingMcpServerId = MutableStateFlow<String?>(null)
    val syncingMcpServerId: StateFlow<String?> = _syncingMcpServerId.asStateFlow()

    val pendingApprovals: StateFlow<Map<String, ApprovalTicket>> = generationManager.pendingApprovals
    val pendingQuestions: StateFlow<Map<String, UserQuestionTicket>> = generationManager.pendingQuestions

    fun stopGenerationFor(conversationId: String) {
        generationManager.stopGeneration(conversationId)
    }

    private val _runningTaskId = MutableStateFlow<String?>(null)
    val runningTaskId: StateFlow<String?> = _runningTaskId.asStateFlow()

    private val _isClippingWeb = MutableStateFlow(false)
    val isClippingWeb: StateFlow<Boolean> = _isClippingWeb.asStateFlow()

    private val _onlineMusicResults = MutableStateFlow<List<MusicTrackEntity>>(emptyList())
    val onlineMusicResults: StateFlow<List<MusicTrackEntity>> = _onlineMusicResults.asStateFlow()

    private val _musicSearchSource = MutableStateFlow(MusicSearchSource.ALL)
    val musicSearchSource: StateFlow<MusicSearchSource> = _musicSearchSource.asStateFlow()

    private val _isSearchingMusic = MutableStateFlow(false)
    val isSearchingMusic: StateFlow<Boolean> = _isSearchingMusic.asStateFlow()

    val personas: StateFlow<List<PersonaEntity>> = repository.personas.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val knowledgeDocuments: StateFlow<List<KnowledgeDocumentEntity>> = repository.knowledgeDocuments.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val memories: StateFlow<List<MemoryEntity>> = repository.memories.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val allConversations: StateFlow<List<ConversationEntity>> = repository.allConversations.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _knowledgeSearchResults = MutableStateFlow<List<KnowledgeHit>>(emptyList())
    val knowledgeSearchResults: StateFlow<List<KnowledgeHit>> = _knowledgeSearchResults.asStateFlow()

    private val _activePersonaId = MutableStateFlow<String?>(null)
    val activePersonaId: StateFlow<String?> = _activePersonaId.asStateFlow()

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    val activeConversation: StateFlow<ConversationEntity?> =
        combine(allConversations, _activeConversationId) { list, id ->
            if (id.isNullOrBlank()) null else list.firstOrNull { it.id == id }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val expandedHistory = MutableStateFlow<MessageWindow?>(null)
    private val _highlightedMessageId = MutableStateFlow<Long?>(null)
    val highlightedMessageId: StateFlow<Long?> = _highlightedMessageId.asStateFlow()
    private val pendingJumpTarget = MutableStateFlow<Pair<String, Long>?>(null)
    private var loadingHistory: Job? = null
    val messageWindow = _activeConversationId.flatMapLatest { id ->
        loadingHistory?.cancel()
        val jump = pendingJumpTarget.value?.takeIf { it.first == id }
        if (jump != null) {
            pendingJumpTarget.value = null
            loadingHistory = viewModelScope.launch {
                runCatching { repository.loadWindowAround(jump.first, jump.second) }
                    .onSuccess { win ->
                        if (_activeConversationId.value == jump.first) {
                            expandedHistory.value = win
                        }
                    }
            }
        } else {
            expandedHistory.value = null
        }
        if (id == null) flowOf(MessageWindow())
        else combine(repository.observeWindow(id), expandedHistory) { tail, expanded ->
            expanded?.withTail(tail) ?: tail
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MessageWindow())

    val messageRunMetrics: StateFlow<Map<Long, MessageRunMetrics>> = generationManager.messageRunMetrics

    val messageVersionSummaries: StateFlow<Map<Long, MessageVersionSummary>> =
        _activeConversationId.flatMapLatest { id ->
            if (id.isNullOrBlank()) flowOf(emptyMap())
            else repository.observeMessageVersionSummaries(id)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    fun switchMessageVersion(messageId: Long, delta: Int) {
        viewModelScope.launch {
            runCatching { repository.switchMessageVersion(messageId, delta) }
                .onFailure { notify(it.message ?: "切换回答版本失败。") }
        }
    }

    fun clearHighlightedMessage() {
        _highlightedMessageId.value = null
    }

    fun jumpToLatest() {
        pendingJumpTarget.value = null
        _highlightedMessageId.value = null
        expandedHistory.value = null
    }

    fun jumpToMessage(conversationId: String, messageId: Long) {
        val target = allConversations.value.firstOrNull { it.id == conversationId }
        if (target != null) {
            _activePersonaId.value = target.personaId
            repository.setLastActivePersonaId(target.personaId)
        }
        _highlightedMessageId.value = messageId
        if (_activeConversationId.value == conversationId) {
            loadingHistory?.cancel()
            loadingHistory = viewModelScope.launch {
                runCatching { repository.loadWindowAround(conversationId, messageId) }
                    .onSuccess { win ->
                        if (_activeConversationId.value == conversationId) {
                            expandedHistory.value = win
                        }
                    }
                    .onFailure { notify("定位历史消息失败。") }
            }
        } else {
            pendingJumpTarget.value = conversationId to messageId
            _activeConversationId.value = conversationId
        }
    }

    fun loadEarlier(id: String) {
        val current = messageWindow.value
        if (loadingHistory?.isActive == true || id != activeConversationId.value ||
            current.conversationId != id || !current.hasEarlier) return
        val first = current.messages.firstOrNull() ?: return
        loadingHistory = viewModelScope.launch {
            try {
                val older = repository.earlierMessages(id, first.id)
                if (activeConversationId.value == id) {
                    if (older.isNotEmpty()) {
                        val nextHasEarlier = if (current.anchoredToLatest) null
                        else (older.size >= MessageWindow.PAGE_SIZE)
                        expandedHistory.value = current.copy(
                            messages = older + current.messages,
                            hasEarlierOverride = nextHasEarlier
                        )
                    } else if (!current.anchoredToLatest) {
                        expandedHistory.value = current.copy(hasEarlierOverride = false)
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notify("加载历史消息失败，请点击重试。")
            }
        }
    }

    private val _isCompacting = MutableStateFlow(false)
    val isCompacting: StateFlow<Boolean> = _isCompacting.asStateFlow()

    val contextUsage: StateFlow<ContextUsageSnapshot> = combine(
        combine(activeConversation, _activePersonaId, personas, messageWindow, settings) { conv, pid, roleList, msgList, cfg ->
            val role = roleList.firstOrNull { it.id == (conv?.personaId ?: pid) } ?: roleList.firstOrNull()
            val model = repository.effectiveModelFor(role)
            Triple(Triple(conv, role, msgList), model, cfg.contextWindowOverride)
        },
        usageRecords
    ) { (core, model, windowOverride), records ->
        val (conv, role, msgList) = core
        val lastProviderPrompt = if (conv != null) {
            records.firstOrNull {
                it.conversationId == conv.id &&
                    it.source == "provider" &&
                    it.promptTokens > 0 &&
                    it.createdAt >= conv.compactedAt
            }?.promptTokens ?: 0
        } else {
            0
        }
        ContextCompactionEngine.calculateSnapshot(
            persona = role,
            conversation = conv,
            messages = msgList.messages.takeLast(ContextCompactionEngine.MAX_ACTIVE_HISTORY_MESSAGES),
            totalCount = msgList.counts.total,
            compactedTotal = msgList.counts.compacted,
            effectiveModel = model,
            windowOverride = windowOverride,
            lastProviderPromptTokens = lastProviderPrompt
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ContextUsageSnapshot())

    val streamingByConversation: StateFlow<Map<String, StreamingState>> = generationManager.streamingByConversation

    val streaming: StateFlow<StreamingState> = combine(
        streamingByConversation,
        _activeConversationId
    ) { map, cid ->
        if (cid.isNullOrBlank()) StreamingState() else (map[cid] ?: StreamingState())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StreamingState())

    private val checkpoints = MutableStateFlow<Map<String, QuotaCheckpointState>>(emptyMap())
    val quotaCheckpoint = combine(checkpoints, _activeConversationId) { byId, id -> byId[id] }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val draftStore = ChatDraftStore(repository.chatDraftDao, viewModelScope, ::notify)
    val drafts get() = draftStore.drafts
    val preparingTurns get() = draftStore.busy
    val draftsReady get() = draftStore.ready
    fun flushDrafts() = draftStore.flush()

    fun currentDraftScopeKey() = ChatDraft.key(_activeConversationId.value, _activePersonaId.value)

    fun updateDraftText(text: String, key: String = currentDraftScopeKey()) {
        draftStore.update(key, draftStore[key].copy(text = text))
    }

    private val _availableModels = MutableStateFlow<List<String>>(emptyList())
    val availableModels: StateFlow<List<String>> = _availableModels.asStateFlow()

    private val _isFetchingModels = MutableStateFlow(false)
    val isFetchingModels: StateFlow<Boolean> = _isFetchingModels.asStateFlow()

    private val _isTestingConnection = MutableStateFlow(false)
    val isTestingConnection: StateFlow<Boolean> = _isTestingConnection.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    private val quotaTimers = mutableMapOf<String, Job>()

    init {
        viewModelScope.launch {
            generationManager.notices.collect { msg -> _notices.tryEmit(msg) }
        }
        viewModelScope.launch {
            generationManager.quotaCheckpoints.collect { cp -> scheduleQuotaResume(cp) }
        }
        viewModelScope.launch {
            runCatching { repository.ensureStarterSkillsSeeded() }
            runCatching { repository.ensureStarterMiniAppsSeeded() }
            runCatching { repository.ensureSystemGuideSeeded() }
        }
        viewModelScope.launch {
            val defaultPersona = repository.getActiveOrDefaultPersona()
            if (_activePersonaId.value == null) {
                _activePersonaId.value = defaultPersona.id
                repository.setLastActivePersonaId(defaultPersona.id)
            }
        }
        viewModelScope.launch {
            repository.musicTracks.collect { list ->
                musicPlayer.updatePlaylist(list)
            }
        }
        viewModelScope.launch {
            repository.latestAgentMusicResults.collect { results ->
                if (results.isNotEmpty()) {
                    val favIds = musicTracks.value.filter { it.isFavorite }.map { it.id }.toSet()
                    _onlineMusicResults.value = results.map { t ->
                        if (t.id in favIds) t.copy(isFavorite = true) else t
                    }
                }
            }
        }
        // Restore persisted HTTP 429 resumable checkpoints on cold start
        viewModelScope.launch {
            val savedRuns = runCatching { repository.listResumableRuns() }.getOrDefault(emptyList())
            for (first in savedRuns) {
                val remaining = ((first.resumeAtEpochMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(3L)
                val pendingIds = first.pendingPersonaIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                if (pendingIds.isNotEmpty()) {
                    scheduleQuotaResume(
                        QuotaCheckpointState(
                            conversationId = first.conversationId,
                            pendingPersonaIds = pendingIds,
                            latestQuery = first.latestQuery,
                            isGroupChat = first.isGroupChat,
                            remainingSeconds = remaining,
                            reason = first.reason.ifBlank { "上次限流中断断点已恢复" }
                        ),
                        persistToDb = false
                    )
                }
            }
        }
        // Foreground periodic sweep routed through the unified ScheduledTaskCoordinator
        // (reads authoritative Room tasks directly and shares per-task mutex + backoff with JobScheduler)
        viewModelScope.launch {
            while (true) {
                delay(60_000L)
                if (_runningTaskId.value == null && streamingByConversation.value.isEmpty()) {
                    runCatching { repository.runDueScheduledTasks(source = "foreground") }
                }
            }
        }
    }

    fun selectPersona(personaId: String) {
        val wasInConversation = _activeConversationId.value != null
        val prevGenerating = generationManager.isGenerating(_activeConversationId.value)
        _activePersonaId.value = personaId
        _activeConversationId.value = null
        repository.setLastActivePersonaId(personaId)
        val roleName = personas.value.firstOrNull { it.id == personaId }?.name
        if (wasInConversation && !roleName.isNullOrBlank()) {
            val bgHint = if (prevGenerating) "（原对话仍在后台继续生成）" else ""
            notify("已切换至「$roleName」，开启新对话$bgHint。")
        }
    }

    fun selectConversation(conversationId: String) {
        val target = allConversations.value.firstOrNull { it.id == conversationId }
        if (target != null) {
            _activePersonaId.value = target.personaId
            repository.setLastActivePersonaId(target.personaId)
        }
        _activeConversationId.value = conversationId
    }

    fun startNewConversation() {
        val prevGenerating = generationManager.isGenerating(_activeConversationId.value)
        _activeConversationId.value = null
        if (prevGenerating) {
            notify("已新建对话，原对话仍在后台继续生成。")
        }
    }

    fun createGroupConversation(participantIds: List<String>, title: String) {
        viewModelScope.launch {
            runCatching { repository.createGroupConversation(participantIds, title) }
                .onSuccess { conv ->
                    _activePersonaId.value = conv.personaId
                    _activeConversationId.value = conv.id
                    notify("已创建群聊「${conv.title}」")
                }
                .onFailure { notify(it.message ?: "创建群聊失败。") }
        }
    }

    fun addDraftAttachment(name: String, content: String, key: String = currentDraftScopeKey()) {
        val clean = content.trim()
        if (clean.isEmpty()) return notify("附件内容为空，未添加。")
        val limit = QiYiRepository.ATTACHMENT_CHAR_LIMIT
        addAttachment(key, DraftAttachment(name.trim().ifBlank { "附件.txt" }, clean.take(limit), truncated = clean.length > limit))
    }

    fun addDraftImage(name: String, dataUri: String, localPath: String, key: String = currentDraftScopeKey()) {
        if (!dataUri.startsWith("data:image/") || localPath.isBlank()) return notify("无法保存图片。")
        addAttachment(key, DraftAttachment(name.trim().ifBlank { "图片.jpg" }, localPath = localPath))
    }

    private fun addAttachment(key: String, item: DraftAttachment) {
        val draft = draftStore[key]
        if (draft.attachments.size >= 4) return notify("单次最多添加 4 个附件。")
        draftStore.update(key, draft.copy(attachments = draft.attachments + item))
        if (item.truncated) notify("「${item.name}」仅发送前 ${item.content.length} 字，全文可导入书阁。")
        else notify("已添加附件「${item.name}」")
    }

    fun removeDraftAttachment(index: Int, key: String) {
        if (key in preparingTurns.value) return
        val draft = draftStore[key]
        val removed = draft.attachments.getOrNull(index) ?: return
        draftStore.update(key, draft.copy(attachments = draft.attachments.filterIndexed { i, _ -> i != index }))
        if (removed.isImage) viewModelScope.launch(Dispatchers.IO) {
            runCatching { java.io.File(removed.localPath).delete() }
        }
    }

    fun sendDraft(key: String) {
        if (key == currentDraftScopeKey()) submitTurn(key, draftStore[key], consumeDraft = true)
    }

    // Programmatic requests (e.g. a mini-app repair) must never consume the user's draft.
    fun sendMessage(rawText: String) {
        submitTurn(currentDraftScopeKey(), ChatDraft(rawText), consumeDraft = false)
    }

    private fun submitTurn(key: String, draft: ChatDraft, consumeDraft: Boolean) {
        val text = draft.text.trim()
        val attachments = draft.attachments
        val activeCid = _activeConversationId.value
        val selectedPersona = _activePersonaId.value
        if (text.isEmpty() && attachments.isEmpty()) return
        if (generationManager.isGenerating(activeCid)) return notify("当前对话正在回复中，请先停止生成。")
        if (!draftStore.tryBegin(key)) return notify("正在准备对话，请稍候。")

        viewModelScope.launch {
            var committedId: String? = null
            try {
                val existing = activeCid?.let { requireNotNull(repository.getConversation(it)) { "该对话已不存在。" } }
                val isGroup = existing?.isGroup == true
                val pid = existing?.personaId ?: requireNotNull(selectedPersona) { "请先创建一位角色。" }
                val query = text.ifEmpty { "请阅读我附带的文件并给出简明总结。" }
                val responders = if (existing != null && isGroup) {
                    val members = existing.participantIds.split(",").mapNotNull { repository.getPersona(it.trim()) }
                    require(members.isNotEmpty()) { "群聊成员不存在，请重新创建群聊。" }
                    repository.resolveGroupResponders(query, members)
                } else {
                    listOf(requireNotNull(repository.getPersona(pid)) { "未找到当前角色。" })
                }
                require(responders.isNotEmpty() && responders.all { repository.effectiveModelFor(it).isNotBlank() }) {
                    "请先在「设置」或「人设」中填写模型 ID。"
                }
                val paths = attachments.filter { it.isImage }.map { kotlinx.serialization.json.JsonPrimitive(it.localPath) }
                val pathsJson = if (paths.isEmpty()) "" else kotlinx.serialization.json.JsonArray(paths).toString()
                val images = if (paths.isEmpty()) emptyList() else repository.readDraftImages(pathsJson)
                val content = repository.buildMessageWithAttachments(
                    query, attachments.filterNot { it.isImage }.map { it.name to it.content }
                )
                if (consumeDraft) draftStore.awaitWrite(key)
                val id = repository.commitTurn(pid, activeCid, content, pathsJson, key.takeIf { consumeDraft })
                committedId = id
                if (consumeDraft) draftStore.committed(key, id, draft)
                clearQuotaTimer(id)
                if (activeCid == null) {
                    draftStore.tryBegin(id)
                    if (currentDraftScopeKey() == key) _activeConversationId.value = id
                }
                val musicNote = if (settings.value.musicEnabled && (!settings.value.toolsEnabled || images.isNotEmpty())) {
                    kotlinx.coroutines.withTimeoutOrNull(4500L) { maybeHandleChatMusicIntentSync(query) }.orEmpty()
                } else ""
                runResponderQueue(id, responders.map { it.id }, query, isGroup, images, musicNote)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                notify(error.message ?: if (committedId == null) "发送失败，草稿已保留。" else "消息已保存，生成失败。")
            } finally {
                committedId?.let { draftStore.finish(it) }
                draftStore.finish(key)
            }
        }
    }

    fun retryLastQuestion(message: MessageEntity) = requestReply(message, branch = false)

    fun regenerateAssistantMessage(message: MessageEntity) = requestReply(message, branch = true)

    private fun requestReply(message: MessageEntity, branch: Boolean) {
        val id = message.conversationId
        if (generationManager.isGenerating(id) || !draftStore.tryBegin(id)) {
            return notify("当前对话正在生成回复，请稍候。")
        }
        viewModelScope.launch {
            try {
                val conv = requireNotNull(repository.getConversation(id)) { "原对话不存在。" }
                val question = if (branch) {
                    requireNotNull(repository.questionBefore(message)) { "未找到原问题。" }
                } else {
                    require(message.role == "user" && repository.isLatest(message)) { "对话已更新，请检查最新消息。" }
                    message
                }
                val query = QiYiRepository.stripAttachmentBlocks(question.content)
                val responders = if (!branch && conv.isGroup) {
                    val members = conv.participantIds.split(",").mapNotNull { repository.getPersona(it.trim()) }
                    repository.resolveGroupResponders(query, members)
                } else listOfNotNull(repository.getPersona(message.senderPersonaId ?: conv.personaId))
                require(responders.isNotEmpty() && responders.all { repository.effectiveModelFor(it).isNotBlank() }) {
                    "请先配置角色和模型。"
                }
                val canReplaceInPlace = branch && message.role == "assistant" && repository.isLatest(message)
                if (canReplaceInPlace) {
                    runResponderQueue(
                        convId = conv.id,
                        responderIds = responders.map { it.id },
                        latestQuery = query,
                        isGroupChat = conv.isGroup,
                        replaceMessageId = message.id
                    )
                } else {
                    val target = if (branch) repository.branchConversation(id, question.id) else conv
                    if (branch) {
                        if (_activeConversationId.value == id) _activeConversationId.value = target.id
                        notify("正在新分支重新生成，原对话已保留。")
                    }
                    runResponderQueue(target.id, responders.map { it.id }, query, conv.isGroup)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                notify(error.message ?: "重试失败，原对话已保留。")
            } finally {
                draftStore.finish(id)
            }
        }
    }

    fun editAndResendUserMessage(message: MessageEntity, newContent: String) {
        val convId = message.conversationId
        if (generationManager.isGenerating(convId)) {
            notify("当前对话正在生成回复，请先停止生成。")
            return
        }
        val clean = newContent.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val conv = repository.getConversation(convId) ?: return@launch
            val isLatestMsg = repository.isLatest(message)
            runCatching {
                if (isLatestMsg) {
                    repository.editUserMessageAndTruncateAfter(convId, message, clean)
                    convId
                } else {
                    val branched = repository.editUserMessageInNewBranch(convId, message, clean)
                    if (_activeConversationId.value == convId) {
                        _activeConversationId.value = branched.id
                    }
                    notify("已在新分支重发修改后的消息，原对话已保留。")
                    branched.id
                }
            }.onSuccess { targetConvId ->
                val responderIds = if (conv.isGroup) {
                    val pIds = conv.participantIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    pIds.ifEmpty { listOf(conv.personaId) }
                } else {
                    listOf(conv.personaId)
                }
                runResponderQueue(
                    convId = targetConvId,
                    responderIds = responderIds,
                    latestQuery = QiYiRepository.stripAttachmentBlocks(clean),
                    isGroupChat = conv.isGroup
                )
            }.onFailure {
                notify(it.message ?: "编辑重发失败。")
            }
        }
    }

    fun archiveMessageToKnowledge(message: MessageEntity) {
        val clean = QiYiRepository.stripAttachmentBlocks(message.content).trim()
        if (clean.isEmpty()) {
            notify("该消息没有可归档的正文。")
            return
        }
        viewModelScope.launch {
            val title = "对话收藏：" + clean.replace(Regex("""[#*`>\s]+"""), " ").trim().take(24)
            runCatching {
                repository.importKnowledgeDocument(
                    title = title,
                    rawContent = clean,
                    sourceName = "对话收藏"
                )
            }.onSuccess { doc ->
                notify("已归档至书阁：《${doc.title}》（${doc.chunkCount} 片）")
            }.onFailure {
                notify(it.message ?: "归档至书阁失败。")
            }
        }
    }

    suspend fun searchHistory(
        query: String,
        filter: HistorySearchFilter = HistorySearchFilter()
    ): List<QiYiRepository.HistorySearchHit> =
        runCatching { repository.searchHistory(query, filter) }.getOrDefault(emptyList())

    suspend fun listChunksForDocument(documentId: String) =
        runCatching { repository.listChunksForDocument(documentId) }.getOrDefault(emptyList())

    fun rechunkKnowledgeDocument(documentId: String, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repository.rechunkKnowledgeDocument(documentId) }
                .onSuccess { count ->
                    notify("已按结构感知切片器重新切分（共 $count 片）。")
                    onDone(count)
                }
                .onFailure { notify(it.message ?: "重新切片失败。") }
        }
    }

    suspend fun importScannedPdfWithVisionOcr(
        displayName: String,
        pages: List<Pair<Int, String>>,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): Result<com.qiyi.companion.data.db.KnowledgeDocumentEntity> =
        runCatching { repository.importScannedPdfWithVisionOcr(displayName, pages, onProgress) }

    fun deleteConversation(conversationId: String) {
        if (conversationId in preparingTurns.value) return notify("正在保存消息，请稍候。")
        clearQuotaTimer(conversationId)
        draftStore.forget(conversationId)
        if (generationManager.isGenerating(conversationId)) {
            generationManager.stopGeneration(conversationId)
        }
        viewModelScope.launch {
            runCatching { repository.deleteConversation(conversationId) }
                .onSuccess {
                    if (_activeConversationId.value == conversationId) {
                        _activeConversationId.value = null
                    }
                    notify("已删除该段对话。")
                }
                .onFailure { notify(it.message ?: "删除对话失败。") }
        }
    }

    fun updateChatState(userMood: String, assistantStyle: String, relationshipStage: String) {
        viewModelScope.launch {
            val convId = _activeConversationId.value ?: run {
                val pid = _activePersonaId.value ?: personas.value.firstOrNull()?.id ?: return@launch
                val key = currentDraftScopeKey()
                repository.createConversation(pid).id.also {
                    draftStore.move(key, it)
                    if (currentDraftScopeKey() == key) _activeConversationId.value = it
                }
            }
            runCatching {
                repository.updateConversationState(convId, userMood, assistantStyle, relationshipStage)
            }.onSuccess {
                notify("已更新当前对话状态。")
            }.onFailure {
                notify(it.message ?: "更新对话状态失败。")
            }
        }
    }

    private fun runResponderQueue(
        convId: String,
        responderIds: List<String>,
        latestQuery: String,
        isGroupChat: Boolean,
        latestImageDataUris: List<String> = emptyList(),
        turnMusicNote: String = "",
        replaceMessageId: Long? = null
    ) {
        val started = generationManager.startResponderQueue(
            convId = convId,
            responderIds = responderIds,
            latestQuery = latestQuery,
            isGroupChat = isGroupChat,
            latestImageDataUris = latestImageDataUris,
            turnMusicNote = turnMusicNote,
            replaceMessageId = replaceMessageId
        )
        if (!started) notify("当前对话忙碌，未开始新回复。")
    }

    private fun scheduleQuotaResume(checkpoint: QuotaCheckpointState, persistToDb: Boolean = true) {
        val id = checkpoint.conversationId
        clearQuotaTimer(id)
        checkpoints.value += id to checkpoint
        quotaTimers[id] = viewModelScope.launch {
            if (persistToDb) {
                repository.saveResumableRun(
                    ResumableRunEntity(
                        id = "run_${checkpoint.conversationId}",
                        conversationId = checkpoint.conversationId,
                        pendingPersonaIds = checkpoint.pendingPersonaIds.joinToString(","),
                        latestQuery = checkpoint.latestQuery,
                        isGroupChat = checkpoint.isGroupChat,
                        resumeAtEpochMs = System.currentTimeMillis() + checkpoint.remainingSeconds * 1000L,
                        reason = checkpoint.reason
                    )
                )
            }
            notify("额度受限，将在 ${checkpoint.remainingSeconds} 秒后自动续跑。")
            var left = checkpoint.remainingSeconds
            while (left > 0) {
                delay(1000L)
                left--
                checkpoints.value += id to checkpoint.copy(remainingSeconds = left)
            }
            while (id in preparingTurns.value || generationManager.isGenerating(id)) delay(1000L)
            retryQuotaCheckpointNow(id)
        }
    }

    private fun clearQuotaTimer(id: String) {
        quotaTimers.remove(id)?.cancel()
        checkpoints.value -= id
    }

    fun retryQuotaCheckpointNow(id: String) {
        val current = checkpoints.value[id] ?: return
        if (id in preparingTurns.value || generationManager.isGenerating(id)) return
        clearQuotaTimer(id)
        viewModelScope.launch { repository.deleteResumableRunsForConversation(id) }
        runResponderQueue(id, current.pendingPersonaIds, current.latestQuery, current.isGroupChat)
    }

    fun cancelQuotaCheckpoint(id: String) {
        clearQuotaTimer(id)
        viewModelScope.launch { repository.deleteResumableRunsForConversation(id) }
    }

    fun stopGeneration() {
        generationManager.stopGeneration(_activeConversationId.value)
    }

    fun branchFromMessage(messageId: Long) {
        val convId = _activeConversationId.value ?: return
        if (generationManager.isGenerating(convId)) {
            notify("当前对话正在回复中，请先停止生成再创建分支。")
            return
        }
        viewModelScope.launch {
            runCatching { repository.branchConversation(convId, messageId) }
                .onSuccess { branched ->
                    _activeConversationId.value = branched.id
                    notify("已创建分支对话：${branched.title}")
                }
                .onFailure { notify(it.message ?: "创建分支失败。") }
        }
    }

    fun savePersona(
        existingId: String?,
        name: String,
        description: String,
        tone: String,
        greeting: String,
        systemPrompt: String,
        avatar: String,
        model: String,
        onSaved: (PersonaEntity) -> Unit = {}
    ) {
        viewModelScope.launch {
            runCatching {
                repository.savePersona(
                    existingId = existingId,
                    name = name,
                    description = description,
                    tone = tone,
                    greeting = greeting,
                    systemPrompt = systemPrompt,
                    avatar = avatar,
                    model = model
                )
            }.onSuccess { saved ->
                if (_activePersonaId.value == null) _activePersonaId.value = saved.id
                notify(if (existingId == null) "已创建角色「${saved.name}」" else "已更新角色「${saved.name}」")
                onSaved(saved)
            }.onFailure {
                notify(it.message ?: "保存角色失败。")
            }
        }
    }

    fun deletePersona(persona: PersonaEntity) {
        viewModelScope.launch {
            runCatching { repository.deletePersona(persona.id) }
                .onSuccess {
                    draftStore.forget(ChatDraft.key(null, persona.id))
                    allConversations.value.filter { it.personaId == persona.id }.forEach {
                        draftStore.forget(it.id)
                        clearQuotaTimer(it.id)
                    }
                    if (_activePersonaId.value == persona.id) {
                        val fallback = personas.value.firstOrNull { it.id != persona.id }
                        _activePersonaId.value = fallback?.id
                        _activeConversationId.value = null
                    }
                    notify("已删除角色「${persona.name}」")
                }
                .onFailure { notify(it.message ?: "删除角色失败。") }
        }
    }

    fun exportPersonaCard(personaId: String, onReady: (fileName: String, jsonText: String) -> Unit) {
        viewModelScope.launch {
            runCatching {
                val role = repository.getPersona(personaId) ?: throw IllegalArgumentException("角色不存在。")
                val jsonText = repository.exportPersonaCard(personaId)
                val safeName = role.name.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").ifBlank { "persona" }
                "qiyi-persona-$safeName.json" to jsonText
            }.onSuccess { (fileName, jsonText) ->
                onReady(fileName, jsonText)
            }.onFailure {
                notify(it.message ?: "导出角色卡失败。")
            }
        }
    }

    fun importPersonaCard(rawJson: String) {
        viewModelScope.launch {
            runCatching { repository.importPersonaCard(rawJson) }
                .onSuccess { imported ->
                    _activePersonaId.value = imported.id
                    _activeConversationId.value = null
                    repository.setLastActivePersonaId(imported.id)
                    notify("已导入角色卡「${imported.name}」")
                }
                .onFailure { notify(it.message ?: "导入角色卡失败。") }
        }
    }

    fun fetchModels(baseUrlOverride: String? = null, apiKeyOverride: String? = null) {
        if (_isFetchingModels.value) return
        viewModelScope.launch {
            _isFetchingModels.value = true
            runCatching { repository.fetchAvailableModels(baseUrlOverride, apiKeyOverride) }
                .onSuccess { list ->
                    _availableModels.value = list
                    notify(if (list.isEmpty()) "接口返回空模型列表，请手动输入模型 ID。" else "已获取 ${list.size} 个可用模型。")
                }
                .onFailure { notify(it.message ?: "获取可用模型失败。") }
            _isFetchingModels.value = false
        }
    }

    fun saveModelSettings(
        baseUrl: String,
        defaultModel: String,
        newApiKey: String?,
        clearApiKey: Boolean,
        embeddingModel: String? = null
    ) {
        runCatching {
            repository.saveModelSettings(baseUrl, defaultModel, newApiKey, clearApiKey, embeddingModel)
        }.onSuccess {
            notify("模型连接设置已保存（API Key 仅存于系统 Keystore）。")
        }.onFailure {
            notify(it.message ?: "保存设置失败。")
        }
    }

    fun upsertModelProfile(
        existingId: String?,
        name: String,
        baseUrl: String,
        defaultModel: String,
        embeddingModel: String = "",
        newApiKey: String? = null,
        clearApiKey: Boolean = false,
        activate: Boolean = true
    ) {
        runCatching {
            repository.upsertModelProfile(existingId, name, baseUrl, defaultModel, embeddingModel, newApiKey, clearApiKey, activate)
        }.onSuccess { p ->
            notify("已保存服务商预设「${p.name}」（API Key 仅存于 Keystore）。")
        }.onFailure {
            notify(it.message ?: "保存模型预设失败。")
        }
    }

    fun activateModelProfile(profileId: String) {
        val ok = runCatching { repository.activateModelProfile(profileId) }.getOrDefault(false)
        if (ok) {
            val active = settings.value.modelProfiles.firstOrNull { it.id == profileId }
            notify("已切换至预设「${active?.name ?: profileId}」(${settings.value.defaultModel.ifBlank { "未设模型" }})")
        }
    }

    fun deleteModelProfile(profileId: String) {
        runCatching { repository.deleteModelProfile(profileId) }
            .onSuccess { notify("已删除模型预设。") }
            .onFailure { notify(it.message ?: "删除模型预设失败。") }
    }

    fun quickSwitchModel(modelId: String) {
        val clean = modelId.trim()
        if (clean.isEmpty()) return
        repository.quickSwitchModel(clean)
        notify("已切换当前模型为：$clean")
    }

    suspend fun fetchAvailableModels(baseUrl: String, apiKey: String? = null): Result<List<String>> =
        runCatching { repository.fetchAvailableModels(baseUrl, apiKey) }

    fun recordLastBackupNow() = repository.recordLastBackupNow()

    fun setFontScalePreset(preset: String) = repository.setFontScalePreset(preset)

    fun setHapticFeedbackEnabled(enabled: Boolean) = repository.setHapticFeedbackEnabled(enabled)

    fun setComposerSeasonMode(mode: String) = repository.setComposerSeasonMode(mode)

    fun togglePinConversation(conversationId: String) {
        val pinned = repository.togglePinConversation(conversationId)
        notify(if (pinned) "已置顶该对话。" else "已取消置顶。")
    }

    fun renameConversation(conversationId: String, newTitle: String) {
        viewModelScope.launch {
            runCatching { repository.renameConversation(conversationId, newTitle) }
                .onSuccess { notify("已重命名对话。") }
                .onFailure { notify(it.message ?: "重命名失败。") }
        }
    }

    fun upsertPromptSnippet(title: String, content: String) {
        runCatching { repository.upsertPromptSnippet(title, content) }
            .onSuccess { notify("已添加快捷短语「${it.title}」。") }
            .onFailure { notify(it.message ?: "保存快捷短语失败。") }
    }

    fun deletePromptSnippet(snippetId: String) {
        repository.deletePromptSnippet(snippetId)
        notify("已删除快捷短语。")
    }

    fun saveSttSettings(
        baseUrl: String,
        model: String,
        newApiKey: String?,
        clearApiKey: Boolean
    ) {
        repository.saveSttSettings(baseUrl, model, newApiKey, clearApiKey)
        notify(
            if (model.isNotBlank()) "已保存语音转文字设置（$model），录音将直接走接口识别。"
            else "已清空语音模型，麦克风将回退使用系统语音识别。"
        )
    }

    suspend fun transcribeRecordedAudio(audioFile: java.io.File): Result<String> =
        runCatching { repository.transcribeRecordedAudio(audioFile) }

    private val _knowledgeTagsVersion = MutableStateFlow(0)
    val knowledgeTagsVersion: StateFlow<Int> = _knowledgeTagsVersion.asStateFlow()

    fun allKnowledgeTags(): List<String> = repository.knowledgeTagStore.allTags()

    fun docTagsMap(): Map<String, List<String>> = repository.knowledgeTagStore.allDocTagsMap()

    fun addTagToDocument(docId: String, tag: String) {
        repository.knowledgeTagStore.addTagToDocument(docId, tag)
        _knowledgeTagsVersion.value += 1
    }

    fun removeTagFromDocument(docId: String, tag: String) {
        repository.knowledgeTagStore.removeTagFromDocument(docId, tag)
        _knowledgeTagsVersion.value += 1
    }

    fun scopeTagsForConversation(conversationId: String?): Set<String> =
        if (conversationId.isNullOrBlank()) emptySet()
        else repository.knowledgeTagStore.scopeTagsForConversation(conversationId)

    fun setConversationScopeTags(conversationId: String, tags: Set<String>) {
        repository.knowledgeTagStore.setConversationScopeTags(conversationId, tags)
        _knowledgeTagsVersion.value += 1
        notify(if (tags.isEmpty()) "知识库范围已切回「全书阁」。" else "本对话仅检索标签：${tags.joinToString("、")}")
    }

    suspend fun extractMemoryCandidatesFromConversation(conversationId: String): Result<List<QiYiRepository.MemoryCandidate>> =
        runCatching { repository.extractMemoryCandidatesFromConversation(conversationId) }

    fun saveExtractedMemories(candidates: List<QiYiRepository.MemoryCandidate>) {
        if (candidates.isEmpty()) return
        viewModelScope.launch {
            val pid = _activePersonaId.value
            var saved = 0
            for (c in candidates) {
                runCatching {
                    repository.saveMemory(
                        existingId = null,
                        personaId = pid,
                        category = c.category,
                        content = c.content,
                        importance = c.importance,
                        isPinned = false
                    )
                }.onSuccess { saved++ }
            }
            notify("已写入 $saved 条长期记忆。")
        }
    }

    fun testModelConnection(baseUrl: String, apiKey: String?, model: String) {
        if (_isTestingConnection.value) return
        viewModelScope.launch {
            _isTestingConnection.value = true
            runCatching { repository.testModelConnection(baseUrl, apiKey, model) }
                .onSuccess { reply -> notify("测试成功：$reply") }
                .onFailure { notify(it.message ?: "连接测试失败。") }
            _isTestingConnection.value = false
        }
    }

    fun setThemeMode(mode: GardenThemeMode) {
        repository.setThemeMode(mode)
        notify("已切换至「${mode.label}」主题")
    }

    fun setUserNickname(nickname: String) {
        repository.setUserNickname(nickname)
        notify(if (nickname.isBlank()) "已清除称呼设置。" else "伙伴今后会称呼你为「${nickname.trim()}」。")
    }

    fun completeOnboarding(nickname: String? = null) {
        repository.completeOnboarding(nickname)
    }

    fun setCompanionCareSettings(
        proactiveEnabled: Boolean? = null,
        quietHoursEnabled: Boolean? = null,
        quietStartHour: Int? = null,
        quietEndHour: Int? = null
    ) {
        repository.setCompanionCareSettings(proactiveEnabled, quietHoursEnabled, quietStartHour, quietEndHour)
    }

    fun dismissFollowUpToday() {
        val today = com.qiyi.companion.data.knowledge.CompanionFollowUpPlanner.todayDateKey()
        repository.dismissFollowUpForDate(today)
    }

    fun setUserAvatar(avatar: String) {
        viewModelScope.launch {
            repository.setUserAvatar(avatar)
            notify("已更新我的头像")
        }
    }

    fun importKnowledgeDocument(title: String, rawContent: String, sourceName: String = "", onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repository.importKnowledgeDocument(title, rawContent, sourceName) }
                .onSuccess { doc ->
                    notify("已导入《${doc.title}》（${doc.chunkCount} 个检索片段）")
                    onSaved()
                }
                .onFailure { notify(it.message ?: "导入文档失败。") }
        }
    }

    fun deleteKnowledgeDocument(doc: KnowledgeDocumentEntity) {
        viewModelScope.launch {
            runCatching { repository.deleteKnowledgeDocument(doc.id) }
                .onSuccess {
                    _knowledgeSearchResults.value = _knowledgeSearchResults.value.filterNot { it.chunk.documentId == doc.id }
                    notify("已移除文档《${doc.title}》")
                }
                .onFailure { notify(it.message ?: "删除文档失败。") }
        }
    }

    fun searchKnowledge(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            _knowledgeSearchResults.value = emptyList()
            return
        }
        viewModelScope.launch {
            runCatching { repository.searchKnowledge(clean, topK = 6) }
                .onSuccess { hits -> _knowledgeSearchResults.value = hits }
                .onFailure { notify(it.message ?: "检索知识库失败。") }
        }
    }

    fun saveMemory(
        existingId: String?,
        personaId: String?,
        category: String,
        content: String,
        importance: Int,
        isPinned: Boolean = false,
        onSaved: () -> Unit = {}
    ) {
        viewModelScope.launch {
            runCatching { repository.saveMemory(existingId, personaId, category, content, importance, isPinned) }
                .onSuccess {
                    notify(if (existingId == null) "已写入长期记忆" else "已更新长期记忆")
                    onSaved()
                }
                .onFailure { notify(it.message ?: "保存记忆失败。") }
        }
    }

    fun toggleMemoryPinned(memory: MemoryEntity) {
        viewModelScope.launch {
            runCatching { repository.setMemoryPinned(memory.id, !memory.isPinned) }
                .onSuccess { notify(if (!memory.isPinned) "已置顶为固定记忆" else "已移回活跃记忆") }
                .onFailure { notify(it.message ?: "更新记忆状态失败。") }
        }
    }

    fun clipWebPage(url: String, onDone: () -> Unit = {}) {
        if (_isClippingWeb.value) return
        viewModelScope.launch {
            _isClippingWeb.value = true
            runCatching { repository.clipWebPageToKnowledge(url) }
                .onSuccess { doc ->
                    notify("已剪藏《${doc.title}》（${doc.chunkCount} 个片段）")
                    onDone()
                }
                .onFailure { notify(it.message ?: "网页剪藏失败。") }
            _isClippingWeb.value = false
        }
    }

    fun addMemoryTriple(subject: String, predicate: String, objectValue: String, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repository.addMemoryTriple(subject, predicate, objectValue) }
                .onSuccess {
                    notify("已添加关系三元组")
                    onSaved()
                }
                .onFailure { notify(it.message ?: "添加关系失败。") }
        }
    }

    fun deleteMemoryTriple(triple: MemoryTripleEntity) {
        viewModelScope.launch {
            runCatching { repository.deleteMemoryTriple(triple.id) }
                .onSuccess { notify("已删除关系三元组") }
                .onFailure { notify(it.message ?: "删除失败。") }
        }
    }

    fun deleteMemory(memory: MemoryEntity) {
        viewModelScope.launch {
            runCatching { repository.deleteMemory(memory.id) }
                .onSuccess { notify("已删除该条记忆") }
                .onFailure { notify(it.message ?: "删除记忆失败。") }
        }
    }

    fun rememberFromChat(content: String) {
        val snippet = content.trim().replace(Regex("\\s+"), " ").take(240)
        if (snippet.isEmpty()) return
        saveMemory(
            existingId = null,
            personaId = null,
            category = "event",
            content = snippet,
            importance = 4
        )
    }

    fun effectiveModelFor(persona: PersonaEntity?): String = repository.effectiveModelFor(persona)

    private val _isBackupBusy = MutableStateFlow(false)
    val isBackupBusy: StateFlow<Boolean> = _isBackupBusy.asStateFlow()

    fun exportFullBackup(onReady: (fileName: String, jsonText: String) -> Unit) {
        viewModelScope.launch {
            runCatching { repository.exportFullBackupJson() }
                .onSuccess { jsonText ->
                    onReady("qiyi-android-backup.json", jsonText)
                }
                .onFailure { notify(it.message ?: "生成备份失败。") }
        }
    }

    fun exportBackupToStream(
        fullArchive: Boolean,
        passphrase: String?,
        openOutputStream: () -> OutputStream?
    ) {
        if (_isBackupBusy.value) {
            notify("正在处理备份，请稍候。")
            return
        }
        viewModelScope.launch {
            _isBackupBusy.value = true
            try {
                val msg = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val out = openOutputStream() ?: throw IllegalStateException("无法打开备份目标文件。")
                    out.use { stream ->
                        if (fullArchive) {
                            val stats: ArchiveWriteStats = repository.exportFullBackupArchive(stream, passphrase)
                            val missingHint = if (stats.missingMediaCount > 0) {
                                "（另有 ${stats.missingMediaCount} 个已失效本地文件跳过）"
                            } else {
                                ""
                            }
                            val encLabel = if (!passphrase.isNullOrBlank()) "已加密" else "明文"
                            "完整归档已导出（$encLabel · 含 ${stats.mediaCount} 个媒体文件 · 不含 API Key）$missingHint。"
                        } else {
                            repository.exportLightweightBackupToStream(stream, passphrase)
                            val encLabel = if (!passphrase.isNullOrBlank()) "已加密" else "明文"
                            "轻量快照已导出（$encLabel JSON · 不含 API Key）。"
                        }
                    }
                }
                recordLastBackupNow()
                notify(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(e.message ?: "导出备份失败。")
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    fun importFullBackup(rawJson: String) {
        viewModelScope.launch {
            runCatching { repository.importFullBackupJson(rawJson) }
                .onSuccess { summary -> notify(summary) }
                .onFailure { notify(it.message ?: "导入备份失败。") }
        }
    }

    fun importBackupFile(
        stagedFile: File,
        passphrase: String? = null,
        onResult: (Result<String>) -> Unit = {}
    ) {
        if (_isBackupBusy.value) {
            notify("正在处理备份，请稍候。")
            return
        }
        viewModelScope.launch {
            _isBackupBusy.value = true
            try {
                val res = runCatching { repository.importBackupFile(stagedFile, passphrase) }
                res.onSuccess { summary -> notify(summary) }
                    .onFailure { err -> notify(err.message ?: "导入备份失败。") }
                onResult(res)
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    fun exportActiveConversationMarkdown(onReady: (fileName: String, markdown: String) -> Unit) {
        val convId = _activeConversationId.value
        if (convId.isNullOrBlank()) {
            notify("当前为新对话，发送消息后再导出。")
            return
        }
        viewModelScope.launch {
            runCatching { repository.exportConversationMarkdown(convId) }
                .onSuccess { (fileName, md) -> onReady(fileName, md) }
                .onFailure { notify(it.message ?: "导出对话失败。") }
        }
    }

    private suspend fun maybeHandleChatMusicIntentSync(pureQuery: String): String {
        if (!settings.value.musicEnabled) return ""
        val songQuery = MusicIntentDetector.extractSongQuery(pureQuery) ?: return ""
        val localMatches = MusicIntentDetector.matchLocalTracks(songQuery, repository.listMusicTracks())
        val onlineMatches = if (settings.value.musicBaseUrl.isNotBlank()) {
            runCatching { repository.searchOnlineMusic(songQuery) }.getOrNull().orEmpty()
        } else {
            emptyList()
        }
        val combined = (localMatches + onlineMatches).distinctBy { it.id }
        if (combined.isEmpty()) return ""

        val eval = MusicIntentDetector.evaluateSearchMatch(songQuery, combined)
        val shown = eval.rankedTracks.take(8)
        val favIds = musicTracks.value.filter { it.isFavorite }.map { it.id }.toSet()
        _onlineMusicResults.value = shown.map { t -> if (t.id in favIds) t.copy(isFavorite = true) else t }

        val exact = eval.exactMatch
        if (exact != null) {
            musicPlayer.play(exact, repository.getMusicApiKey())
            runCatching { repository.touchTrackPlayed(exact) }
            val note = "已为你点播《${exact.title}${if (exact.artist.isNotBlank()) " - ${exact.artist}" else ""}》"
            notify(note)
            return note
        }

        val batchId = repository.saveMusicPickBatch(songQuery, shown)
        val listText = shown.mapIndexed { idx, t ->
            val artistPart = if (t.artist.isNotBlank()) " - ${t.artist}" else ""
            "${idx + 1}. 《${t.title}》$artistPart"
        }.joinToString("；")
        notify("找到 ${shown.size} 首候选曲目，请点击选择播放")
        return "未找到与「$songQuery」完全精确匹配的曲目，已取消自动播放；检索到候选：$listText。请将这些候选列给用户选择，并在回复正文末尾单独另起一行附上 `[music_list:$batchId]`。"
    }

    fun resolveMusicPickBatch(batchId: String): List<MusicTrackEntity> =
        repository.resolveMusicPickBatch(batchId)

    fun playCandidateTrack(track: MusicTrackEntity, batch: List<MusicTrackEntity>) {
        if (musicState.value.currentTrack?.id == track.id) {
            togglePlayPause()
            return
        }
        val queue = batch.ifEmpty { listOf(track) }
        val startIdx = queue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        replaceQueueAndPlay(queue, startIndex = startIdx)
        val artistPart = if (track.artist.isNotBlank()) " - ${track.artist}" else ""
        notify("正在播放《${track.title}$artistPart》")
    }

    fun importLocalAudioUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val track = musicPlayer.copyAudioUriIntoAppStorage(uri)
                repository.saveMusicTrack(track)
                track
            }.onSuccess { track ->
                notify("已导入歌曲《${track.title}》")
            }.onFailure {
                notify(it.message ?: "导入音频失败。")
            }
        }
    }

    fun selectMusicSearchSource(source: MusicSearchSource, currentQuery: String = "") {
        _musicSearchSource.value = source
        if (currentQuery.isNotBlank() || source == MusicSearchSource.SERVER) {
            searchMusic(currentQuery, sourceOverride = source)
        }
    }

    fun searchMusic(query: String, sourceOverride: MusicSearchSource? = null) {
        val clean = query.trim()
        val activeSource = sourceOverride ?: _musicSearchSource.value
        if (clean.isEmpty() && activeSource != MusicSearchSource.SERVER) {
            _onlineMusicResults.value = emptyList()
            return
        }
        viewModelScope.launch {
            _isSearchingMusic.value = true
            try {
                val localMatches = if (clean.isNotEmpty()) {
                    MusicIntentDetector.matchLocalTracks(clean, repository.listMusicTracks())
                } else {
                    emptyList()
                }
                if (settings.value.musicBaseUrl.isBlank()) {
                    notify(if (localMatches.isNotEmpty()) "本地曲库找到 ${localMatches.size} 首匹配歌曲。" else "未配置在线音乐服务，可先到「设置」填写音乐服务地址或导入本地音频。")
                    return@launch
                }
                runCatching { repository.searchOnlineMusic(clean, sourceOverride = activeSource.key) }
                    .onSuccess { list ->
                        val favIds = musicTracks.value.filter { it.isFavorite }.map { it.id }.toSet()
                        _onlineMusicResults.value = list.map { t ->
                            if (t.id in favIds) t.copy(isFavorite = true) else t
                        }
                        if (list.isEmpty()) {
                            notify("「${activeSource.label}」未搜到匹配曲目，可直接切换其他音源。")
                        }
                    }
                    .onFailure { notify(it.message ?: "在线搜歌失败。") }
            } finally {
                _isSearchingMusic.value = false
            }
        }
    }

    fun playTrack(track: MusicTrackEntity) {
        musicPlayer.play(track, repository.getMusicApiKey())
        viewModelScope.launch { repository.touchTrackPlayed(track) }
    }

    fun playQueueIndex(index: Int) = musicPlayer.playQueueIndex(index, repository.getMusicApiKey())

    fun replaceQueueAndPlay(tracks: List<MusicTrackEntity>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        musicPlayer.replaceQueueAndPlay(tracks, startIndex, repository.getMusicApiKey())
        notify("已将 ${tracks.size} 首歌曲加入播放队列并开始播放")
    }

    fun enqueueNext(track: MusicTrackEntity) {
        musicPlayer.enqueueNext(track)
        notify("已将《${track.title}》设为下一首播放")
    }

    fun enqueueEnd(track: MusicTrackEntity) {
        musicPlayer.enqueueEnd(track)
        notify("已将《${track.title}》加入播放队列")
    }

    fun removeFromQueue(index: Int) = musicPlayer.removeFromQueue(index)

    fun clearPlayQueue() {
        musicPlayer.clearQueue()
        notify("已清空播放队列")
    }

    fun toggleFavoriteTrack(track: MusicTrackEntity) {
        viewModelScope.launch {
            runCatching { repository.toggleFavoriteTrack(track) }
                .onSuccess { nowFav ->
                    _onlineMusicResults.value = _onlineMusicResults.value.map {
                        if (it.id == track.id) it.copy(isFavorite = nowFav) else it
                    }
                    notify(if (nowFav) "已喜欢《${track.title}》" else "已取消喜欢《${track.title}》")
                }
                .onFailure { notify(it.message ?: "操作收藏失败。") }
        }
    }

    fun togglePlayPause() = musicPlayer.togglePlayPause()
    fun seekMusic(positionMs: Long) = musicPlayer.seekTo(positionMs)
    fun playNextTrack() = musicPlayer.playNext(repository.getMusicApiKey())
    fun playPreviousTrack() = musicPlayer.playPrevious(repository.getMusicApiKey())
    fun cyclePlayMode() {
        val next = musicPlayer.cyclePlayMode()
        notify("播放模式：${next.label}")
    }

    fun deleteTrack(track: MusicTrackEntity) {
        viewModelScope.launch {
            if (musicState.value.currentTrack?.id == track.id) musicPlayer.stop()
            repository.deleteMusicTrack(track)
            notify("已移除曲目《${track.title}》")
        }
    }

    fun setLinkageFlags(
        musicEnabled: Boolean? = null,
        stickerEnabled: Boolean? = null,
        toolsEnabled: Boolean? = null
    ) {
        repository.setLinkageFlags(musicEnabled, stickerEnabled, toolsEnabled)
    }

    fun saveMusicServiceSettings(baseUrl: String, source: String, newApiKey: String?, clearApiKey: Boolean) {
        repository.saveMusicServiceSettings(baseUrl, source, newApiKey, clearApiKey)
        notify("音乐服务配置已保存。")
    }

    fun clearUsageRecords() {
        viewModelScope.launch {
            repository.clearUsageRecords()
            notify("已清空 Token 用量统计。")
        }
    }

    fun setCustomPricing(inputPer1M: Double, outputPer1M: Double) {
        repository.setCustomPricing(inputPer1M, outputPer1M)
        notify(
            if (inputPer1M <= 0.0 && outputPer1M <= 0.0) "已恢复按模型默认单价估算。"
            else "已保存自定义单价（输入 \$${inputPer1M} / 输出 \$${outputPer1M} 每百万 Token）。"
        )
    }

    fun setContextWindowOverride(tokens: Int) {
        repository.setContextWindowOverride(tokens)
        val label = if (tokens <= 0) "按模型自动识别" else UsageAnalytics.formatCompactTokens(tokens.toLong())
        notify("上下文窗口上限已设为：$label")
    }

    fun compactActiveConversation(useAi: Boolean = true, keepRecentCount: Int = 4) {
        val convId = _activeConversationId.value
        if (generationManager.isGenerating(convId)) {
            notify("当前对话正在回复中，请稍候或先停止生成再压缩。")
            return
        }
        if (_isCompacting.value) return
        if (convId.isNullOrBlank()) {
            notify("当前为新对话，暂无需压缩。")
            return
        }
        viewModelScope.launch {
            _isCompacting.value = true
            try {
                val res = repository.compactConversation(
                    conversationId = convId,
                    useAi = useAi,
                    keepRecentCount = keepRecentCount
                )
                val modeTag = if (res.usedAi) "AI 智能压缩" else "本地快速压缩"
                val savedText = UsageAnalytics.formatCompactTokens(res.savedTokensEstimate.toLong())
                notify("${modeTag}完成：已折叠 ${res.foldedCount} 条早期消息，保留最近 ${res.keptCount} 条原文（预计节省 $savedText tokens）。")
            } catch (err: Exception) {
                notify(err.message ?: "会话压缩失败。")
            } finally {
                _isCompacting.value = false
            }
        }
    }

    fun clearActiveConversationCompaction() {
        val convId = _activeConversationId.value ?: return
        viewModelScope.launch {
            runCatching { repository.clearConversationCompaction(convId) }
                .onSuccess { notify("已取消压缩，恢复发送完整近期历史上下文。") }
                .onFailure { notify(it.message ?: "恢复完整上下文失败。") }
        }
    }

    fun saveScheduledTask(
        existingId: String?,
        personaId: String,
        title: String,
        prompt: String,
        intervalMinutes: Int,
        enabled: Boolean,
        onSaved: () -> Unit = {}
    ) {
        viewModelScope.launch {
            runCatching {
                repository.saveScheduledTask(existingId, personaId, title, prompt, intervalMinutes, enabled)
            }.onSuccess {
                notify(if (existingId == null) "已创建定时任务「${it.title}」" else "已更新任务状态")
                onSaved()
            }.onFailure { notify(it.message ?: "保存任务失败。") }
        }
    }

    fun runScheduledTaskNow(task: ScheduledTaskEntity) {
        if (_runningTaskId.value != null) return
        viewModelScope.launch {
            _runningTaskId.value = task.id
            try {
                when (val outcome = repository.runScheduledTaskCoordinated(task.id, force = true, source = "manual")) {
                    is TaskRunOutcome.Succeeded -> notify("定时任务「${task.title}」执行完成。")
                    is TaskRunOutcome.Failed -> notify(outcome.error.message ?: "任务执行失败。")
                    is TaskRunOutcome.Skipped -> notify(
                        if (outcome.reason == "running") "定时任务「${task.title}」正在后台执行中，请稍候。"
                        else "任务暂未执行（${outcome.reason}）。"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(e.message ?: "任务执行失败。")
            } finally {
                _runningTaskId.value = null
            }
        }
    }

    fun deleteScheduledTask(task: ScheduledTaskEntity) {
        viewModelScope.launch {
            runCatching { repository.deleteScheduledTask(task.id) }
                .onSuccess { notify("已删除定时任务「${task.title}」") }
                .onFailure { notify(it.message ?: "删除任务失败。") }
        }
    }

    fun saveMailDraft(
        existingId: String?,
        recipient: String,
        subject: String,
        body: String,
        status: String = "draft"
    ) {
        viewModelScope.launch {
            runCatching { repository.saveMailDraft(existingId, recipient, subject, body, status) }
                .onSuccess { notify(if (status == "sent") "已记录邮件并唤起发送" else "已保存到本地邮件草稿箱") }
                .onFailure { notify(it.message ?: "保存草稿失败。") }
        }
    }

    fun deleteMailDraft(draft: MailDraftEntity) {
        viewModelScope.launch {
            runCatching { repository.deleteMailDraft(draft.id) }
                .onSuccess { notify("已删除邮件草稿") }
                .onFailure { notify(it.message ?: "删除失败。") }
        }
    }

    fun resolveApproval(ticketId: String, approved: Boolean, trustSession: Boolean = false) {
        val ok = generationManager.resolveApproval(ticketId, approved, trustSession)
        if (ok) {
            notify(
                when {
                    !approved -> "已拒绝该项执行。"
                    trustSession -> "已允许执行，本会话内同类迭代将自动应用。"
                    else -> "已允许执行该指令。"
                }
            )
        }
    }

    fun setDeviceAgentSettings(
        enabled: Boolean? = null,
        securityMode: String? = null,
        allowDirectAppLaunch: Boolean? = null,
        floatingOrbEnabled: Boolean? = null
    ) {
        repository.setDeviceAgentSettings(enabled, securityMode, allowDirectAppLaunch, floatingOrbEnabled)
    }

    fun addAuthorizedDirectory(treeUri: Uri, customAlias: String? = null) {
        viewModelScope.launch {
            runCatching { repository.addAuthorizedDirectory(treeUri, customAlias) }
                .onSuccess { dir -> notify("已添加授权文件夹「${dir.alias}」(${dir.displayName})") }
                .onFailure { notify(it.message ?: "添加授权文件夹失败。") }
        }
    }

    fun removeAuthorizedDirectory(id: String) {
        viewModelScope.launch {
            runCatching { repository.removeAuthorizedDirectory(id) }
                .onSuccess { notify("已取消该目录的访问授权。") }
                .onFailure { notify(it.message ?: "移除授权目录失败。") }
        }
    }

    fun restoreFileSnapshot(snapshotId: String) {
        viewModelScope.launch {
            runCatching { repository.restoreFileSnapshot(snapshotId) }
                .onSuccess { msg -> notify(msg) }
                .onFailure { notify(it.message ?: "撤销文件改动失败。") }
        }
    }

    fun clearAgentAuditLogs() {
        viewModelScope.launch {
            runCatching { repository.clearAgentAuditLogs() }
                .onSuccess { notify("已清空手机助理审计日志。") }
                .onFailure { notify(it.message ?: "清空日志失败。") }
        }
    }

    fun listInstalledAppsCount(): Int = repository.listInstalledAppsCount()

    fun saveSkill(
        existingId: String?,
        slug: String,
        name: String,
        description: String,
        instructions: String
    ) {
        viewModelScope.launch {
            runCatching {
                repository.saveSkill(existingId, slug, name, description, instructions)
            }.onSuccess { s ->
                notify("已保存技能「${s.name}」(/ ${s.slug})")
            }.onFailure { notify(it.message ?: "保存技能失败。") }
        }
    }

    fun importParsedSkill(parsed: ParsedSkill) {
        viewModelScope.launch {
            runCatching { repository.importParsedSkill(parsed) }
                .onSuccess { s -> notify("已导入技能「${s.name}」(/ ${s.slug})") }
                .onFailure { notify(it.message ?: "导入技能失败。") }
        }
    }

    fun setSkillEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setSkillEnabled(id, enabled) }
                .onFailure { notify(it.message ?: "切换技能状态失败。") }
        }
    }

    fun deleteSkill(id: String) {
        viewModelScope.launch {
            runCatching { repository.deleteSkill(id) }
                .onSuccess { notify("已删除技能。") }
                .onFailure { notify(it.message ?: "删除技能失败。") }
        }
    }

    fun scanAuthorizedDirectoriesForSkills(appContext: Context) {
        viewModelScope.launch {
            runCatching { repository.scanAuthorizedDirectoriesForSkills(appContext) }
                .onSuccess { count ->
                    notify(if (count > 0) "已从授权目录扫描导入 $count 个 SKILL.md 技能。" else "授权目录内暂未发现 SKILL.md 文件。")
                }
                .onFailure { notify(it.message ?: "扫描技能目录失败。") }
        }
    }

    fun saveMcpServer(
        existingId: String?,
        name: String,
        slug: String,
        endpointUrl: String,
        transportType: String,
        authHeaderName: String,
        authSchemePrefix: String,
        trustPolicy: String,
        newSecret: String?,
        clearSecret: Boolean
    ) {
        viewModelScope.launch {
            runCatching {
                repository.saveMcpServer(
                    existingId, name, slug, endpointUrl, transportType,
                    authHeaderName, authSchemePrefix, trustPolicy, newSecret, clearSecret
                )
            }.onSuccess { srv ->
                notify("已保存 MCP 服务「${srv.name}」，可点击「测试并同步」拉取工具。")
            }.onFailure { notify(it.message ?: "保存 MCP 服务失败。") }
        }
    }

    fun setMcpServerEnabled(serverId: String, enabled: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setMcpServerEnabled(serverId, enabled) }
                .onFailure { notify(it.message ?: "更新 MCP 服务状态失败。") }
        }
    }

    fun setMcpToolEnabled(toolId: String, enabled: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setMcpToolEnabled(toolId, enabled) }
                .onFailure { notify(it.message ?: "更新 MCP 工具开关失败。") }
        }
    }

    fun deleteMcpServer(serverId: String) {
        viewModelScope.launch {
            runCatching { repository.deleteMcpServer(serverId) }
                .onSuccess { notify("已移除 MCP 服务配置及其加密密钥。") }
                .onFailure { notify(it.message ?: "删除 MCP 服务失败。") }
        }
    }

    fun syncMcpServer(serverId: String) {
        if (_syncingMcpServerId.value != null) return
        viewModelScope.launch {
            _syncingMcpServerId.value = serverId
            try {
                val res = repository.syncMcpServer(serverId)
                notify("MCP 同步成功（${res.negotiatedTransport}）：获取 ${res.tools.size} 个工具。")
            } catch (err: Exception) {
                notify(err.message ?: "同步 MCP 工具失败。")
            } finally {
                _syncingMcpServerId.value = null
            }
        }
    }

    fun hasMcpSecret(serverId: String): Boolean = repository.hasMcpSecret(serverId)

    // --- Workshop Actions ---

    fun markAppLaunchHealthy() = repository.markAppLaunchHealthy()

    fun exitSafeMode() {
        repository.exitSafeMode()
        notify("已退出安全模式，自定义扩展与主题已恢复加载。")
    }

    suspend fun listRevisions(assetType: String, assetId: String): List<ExtensionRevisionEntity> =
        repository.listRevisions(assetType, assetId)

    fun restoreRevision(revisionId: String) {
        viewModelScope.launch {
            runCatching { repository.restoreRevision(revisionId) }
                .onSuccess { msg -> notify(msg) }
                .onFailure { notify(it.message ?: "回滚快照失败。") }
        }
    }

    fun saveVaultSecret(name: String, description: String, allowedHostsRaw: String, secretValue: String?) {
        viewModelScope.launch {
            runCatching { repository.saveVaultSecret(name, description, allowedHostsRaw, secretValue) }
                .onSuccess { s -> notify("已安全保存凭据 {{secret:${s.name}}} 到 Keystore") }
                .onFailure { notify(it.message ?: "保存凭据失败。") }
        }
    }

    fun deleteVaultSecret(name: String) {
        viewModelScope.launch {
            runCatching { repository.deleteVaultSecret(name) }
                .onSuccess { notify("已移除凭据「$name」及其密钥。") }
                .onFailure { notify(it.message ?: "删除凭据失败。") }
        }
    }

    fun hasVaultSecretValue(name: String): Boolean = repository.hasVaultSecretValue(name)

    fun saveCustomHttpTool(
        existingId: String?,
        name: String,
        slug: String,
        description: String,
        method: String,
        urlTemplate: String,
        headersJson: String,
        bodyTemplate: String,
        parametersSchemaJson: String,
        responseExtractMode: String,
        responseExtractExpr: String,
        riskMode: String
    ) {
        viewModelScope.launch {
            runCatching {
                repository.saveCustomHttpTool(
                    existingId, name, slug, description, method, urlTemplate,
                    headersJson, bodyTemplate, parametersSchemaJson, responseExtractMode, responseExtractExpr, riskMode
                )
            }.onSuccess { t -> notify("已保存 HTTP 工具 http__${t.slug}") }
                .onFailure { notify(it.message ?: "保存 HTTP 工具失败。") }
        }
    }

    fun setCustomHttpToolEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setCustomHttpToolEnabled(id, enabled) }
                .onFailure { notify(it.message ?: "切换 HTTP 工具状态失败。") }
        }
    }

    fun deleteCustomHttpTool(id: String) {
        viewModelScope.launch {
            runCatching { repository.deleteCustomHttpTool(id) }
                .onSuccess { notify("已删除 HTTP 工具。") }
                .onFailure { notify(it.message ?: "删除 HTTP 工具失败。") }
        }
    }

    suspend fun testCustomHttpTool(tool: CustomHttpToolEntity, sampleArgs: JsonObject): Result<String> =
        runCatching { repository.testCustomHttpTool(tool, sampleArgs) }

    fun saveMiniApp(
        existingId: String?,
        slug: String,
        name: String,
        description: String,
        icon: String,
        htmlContent: String,
        permissions: List<String> = listOf("kv", "ai", "kb")
    ) {
        viewModelScope.launch {
            runCatching {
                repository.saveMiniApp(existingId, slug, name, description, icon, htmlContent, permissions)
            }.onSuccess { app -> notify("已保存小应用「${app.icon} ${app.name}」") }
                .onFailure { notify(it.message ?: "保存小应用失败。") }
        }
    }

    fun deleteMiniApp(id: String) {
        viewModelScope.launch {
            runCatching { repository.deleteMiniApp(id) }
                .onSuccess { notify("已删除小应用及其 KV 数据。") }
                .onFailure { notify(it.message ?: "删除小应用失败。") }
        }
    }

    suspend fun getMiniAppKv(appSlug: String, key: String): String? = repository.getMiniAppKv(appSlug, key)
    suspend fun setMiniAppKv(appSlug: String, key: String, value: String) = repository.setMiniAppKv(appSlug, key, value)
    suspend fun deleteMiniAppKv(appSlug: String, key: String) = repository.deleteMiniAppKv(appSlug, key)
    suspend fun listMiniAppKv(appSlug: String): Map<String, String> = repository.listMiniAppKv(appSlug)
    fun clearMiniAppKv(appSlug: String) {
        viewModelScope.launch {
            runCatching { repository.clearMiniAppKv(appSlug) }
                .onSuccess { notify("已清空小应用本地存储。") }
                .onFailure { notify(it.message ?: "清空失败。") }
        }
    }

    suspend fun quickAskForMiniApp(prompt: String): String = repository.quickAskForMiniApp(prompt)
    suspend fun searchKnowledgeForMiniApp(query: String, topK: Int = 5) = repository.searchKnowledge(query, topK)
    suspend fun invokeToolForMiniApp(toolName: String, args: JsonObject): String =
        repository.invokeToolForMiniApp(toolName, args, generationManager.approvalBroker)

    fun saveCustomTheme(
        existingId: String?,
        slug: String,
        name: String,
        isDark: Boolean,
        tokens: CustomThemeTokens,
        bubbleCornerDp: Int,
        fontStyle: String,
        chatBackgroundPath: String,
        chatBackgroundAlpha: Float,
        activate: Boolean
    ) {
        viewModelScope.launch {
            runCatching {
                repository.saveCustomTheme(
                    existingId, slug, name, isDark, tokens,
                    bubbleCornerDp, fontStyle, chatBackgroundPath, chatBackgroundAlpha, activate
                )
            }.onSuccess { t -> notify("已保存主题「${t.name}」${if (activate) "并启用" else ""}") }
                .onFailure { notify(it.message ?: "保存主题失败。") }
        }
    }

    fun selectCustomTheme(themeId: String) {
        repository.selectCustomTheme(themeId)
        notify(if (themeId.isBlank()) "已切回内置默认园林主题。" else "已切换为自定义主题。")
    }

    fun deleteCustomTheme(id: String) {
        viewModelScope.launch {
            runCatching { repository.deleteCustomTheme(id) }
                .onSuccess { notify("已删除自定义主题。") }
                .onFailure { notify(it.message ?: "删除主题失败。") }
        }
    }

    fun exportWorkshopPackBytes(packName: String, onReady: (ByteArray) -> Unit) {
        viewModelScope.launch {
            runCatching { repository.exportWorkshopPackZip(packName) }
                .onSuccess(onReady)
                .onFailure { notify(it.message ?: "导出扩展包失败。") }
        }
    }

    fun importWorkshopPackBytes(bytes: ByteArray) {
        viewModelScope.launch {
            runCatching { repository.importWorkshopPackZip(bytes) }
                .onSuccess { p: ParsedQiYiPack ->
                    val missing = p.manifest.requiredSecrets.filter { !repository.hasVaultSecretValue(it) }
                    val secNote = if (missing.isNotEmpty()) {
                        "；请到凭据库补充：${missing.joinToString()}"
                    } else ""
                    notify("已导入扩展包：技能 ${p.skills.size}、HTTP 工具 ${p.httpTools.size}、小应用 ${p.miniApps.size}、主题 ${p.themes.size}$secNote")
                }
                .onFailure { notify(it.message ?: "导入扩展包失败。") }
        }
    }

    fun scanAuthorizedDirectoriesForWorkshop(appContext: Context) {
        viewModelScope.launch {
            runCatching { repository.scanAuthorizedDirectoriesForWorkshop(appContext) }
                .onSuccess { msg -> notify(msg) }
                .onFailure { notify(it.message ?: "扫描工坊目录失败。") }
        }
    }

    fun answerUserQuestion(ticketId: String, selectedOptions: List<String>, customText: String, skipped: Boolean = false) {
        val ok = generationManager.answerQuestion(
            ticketId,
            UserQuestionAnswer(selectedOptions = selectedOptions, customText = customText, skipped = skipped)
        )
        if (ok) {
            notify(if (skipped) "已跳过该问题，继续思考…" else "已提交选择，继续执行…")
        }
    }

    fun saveWebSearchSettings(provider: String, endpoint: String, newApiKey: String?, clearApiKey: Boolean) {
        repository.saveWebSearchSettings(provider, endpoint, newApiKey, clearApiKey)
        notify("已保存联网搜索设置。")
    }

    suspend fun testWebSearch(provider: String, endpoint: String, apiKeyInput: String?): Result<List<WebSearchResult>> =
        runCatching { repository.testWebSearch("今日科技要闻", provider, endpoint, apiKeyInput) }

    fun setAgentTuningSettings(
        maxAgentRounds: Int? = null,
        criticEnabled: Boolean? = null,
        backgroundTasksEnabled: Boolean? = null,
        autoCompactContext: Boolean? = null
    ) {
        viewModelScope.launch {
            runCatching {
                repository.setAgentTuningSettings(
                    maxAgentRounds = maxAgentRounds,
                    criticEnabled = criticEnabled,
                    backgroundTasksEnabled = backgroundTasksEnabled,
                    autoCompactContext = autoCompactContext
                )
            }
                .onFailure { notify(it.message ?: "更新 Agent 配置失败。") }
        }
    }

    fun resolveExportedDocument(safeFilename: String) = repository.resolveExportedDocument(safeFilename)

    fun listExportedDocuments(): List<java.io.File> = repository.listExportedDocuments()

    fun deleteExportedDocument(safeFilename: String): Boolean = repository.deleteExportedDocument(safeFilename)

    fun getMessagePlan(messageId: Long): AgentPlanState? = repository.getMessagePlan(messageId)

    // --- SSH Remote Ops (v1.5.0 -> v1.7.0) ---
    val sshHosts: StateFlow<List<com.qiyi.companion.data.ssh.SshHostProfile>> =
        repository.sshHostStore?.hosts ?: MutableStateFlow(emptyList())

    val sshCommandRecords: StateFlow<List<com.qiyi.companion.data.ssh.SshCommandRecord>> =
        repository.sshCommandHistoryStore?.records ?: MutableStateFlow(emptyList())

    fun observeSshOpsMessages(hostId: String): kotlinx.coroutines.flow.Flow<List<MessageEntity>> =
        repository.observeMessages(com.qiyi.companion.data.ssh.SshContextPrompt.hostConvId(hostId))

    fun observeSshConversationMessages(convId: String): kotlinx.coroutines.flow.Flow<List<MessageEntity>> =
        repository.observeMessages(convId)

    fun observeConversationVersionSummaries(convId: String): kotlinx.coroutines.flow.Flow<Map<Long, MessageVersionSummary>> =
        repository.observeMessageVersionSummaries(convId)

    fun sendSshAgentMessage(
        host: com.qiyi.companion.data.ssh.SshHostProfile,
        userText: String,
        metricsSummary: String = "",
        recentManualLogs: String = "",
        onFeedback: ((String) -> Unit)? = null
    ) {
        val clean = userText.trim()
        if (clean.isEmpty()) return
        val emitMsg: (String) -> Unit = { m ->
            onFeedback?.invoke(m)
            notify(m)
        }
        viewModelScope.launch {
            runCatching {
                val persona = repository.getActiveOrDefaultPersona()
                val model = repository.effectiveModelFor(persona)
                require(model.isNotBlank()) { "请先在「设置」中配置默认模型 ID 与 API Key。" }
                val convId = repository.ensureSshOpsConversation(host, persona.id)
                if (generationManager.isGenerating(convId)) {
                    emitMsg("当前主机 AI 正在回复中，请稍候或先停止生成。")
                    return@launch
                }
                val turnNote = com.qiyi.companion.data.ssh.SshContextPrompt.buildSingleHostTurnContext(
                    host = host,
                    metricsSummary = metricsSummary,
                    recentManualLogs = recentManualLogs
                )
                repository.saveUserMessage(convId, clean)
                val started = generationManager.startResponderQueue(
                    convId = convId,
                    responderIds = listOf(persona.id),
                    latestQuery = clean,
                    isGroupChat = false,
                    turnContextNote = turnNote
                )
                if (!started) emitMsg("当前主机 AI 忙碌，未开始新回复。")
            }.onFailure {
                emitMsg(it.message ?: "启动 SSH AI 运维失败。")
            }
        }
    }

    fun sendSshMultiHostAgentMessage(
        hosts: List<com.qiyi.companion.data.ssh.SshHostProfile>,
        userText: String,
        metricsSummaryByHost: Map<String, String> = emptyMap(),
        onFeedback: ((String) -> Unit)? = null
    ) {
        val clean = userText.trim()
        if (clean.isEmpty()) return
        val emitMsg: (String) -> Unit = { m ->
            onFeedback?.invoke(m)
            notify(m)
        }
        viewModelScope.launch {
            runCatching {
                val persona = repository.getActiveOrDefaultPersona()
                val model = repository.effectiveModelFor(persona)
                require(model.isNotBlank()) { "请先在「设置」中配置默认模型 ID 与 API Key。" }
                val convId = repository.ensureSshMultiHostConversation(persona.id)
                if (generationManager.isGenerating(convId)) {
                    emitMsg("跨主机 AI 运维正在回复中，请稍候或先停止生成。")
                    return@launch
                }
                val turnNote = com.qiyi.companion.data.ssh.SshContextPrompt.buildMultiHostTurnContext(
                    hosts = hosts,
                    metricsSummaryByHost = metricsSummaryByHost
                )
                repository.saveUserMessage(convId, clean)
                val started = generationManager.startResponderQueue(
                    convId = convId,
                    responderIds = listOf(persona.id),
                    latestQuery = clean,
                    isGroupChat = false,
                    turnContextNote = turnNote
                )
                if (!started) emitMsg("跨主机 AI 忙碌，未开始新回复。")
            }.onFailure {
                emitMsg(it.message ?: "启动跨主机 AI 运维失败。")
            }
        }
    }

    fun clearSshOpsConversation(convId: String, onFeedback: ((String) -> Unit)? = null) {
        if (generationManager.isGenerating(convId)) {
            generationManager.stopGeneration(convId)
        }
        viewModelScope.launch {
            runCatching { repository.clearConversationMessages(convId) }
                .onSuccess {
                    onFeedback?.invoke("已清空当前 AI 运维对话。")
                    notify("已清空当前 AI 运维对话。")
                }
                .onFailure {
                    val m = it.message ?: "清空对话失败。"
                    onFeedback?.invoke(m)
                    notify(m)
                }
        }
    }

    fun regenerateSshOpsReply(
        convId: String,
        message: MessageEntity,
        turnContextNote: String,
        onFeedback: ((String) -> Unit)? = null
    ) {
        if (generationManager.isGenerating(convId)) {
            onFeedback?.invoke("正在生成回复，请稍候。")
            return
        }
        viewModelScope.launch {
            runCatching {
                val persona = repository.getActiveOrDefaultPersona()
                require(repository.effectiveModelFor(persona).isNotBlank()) { "请先配置模型 ID 与 API Key。" }
                val question = repository.questionBefore(message)
                    ?: throw IllegalStateException("未找到对应提问，无法重新生成。")
                val isLatest = repository.isLatest(message)
                val started = generationManager.startResponderQueue(
                    convId = convId,
                    responderIds = listOf(message.senderPersonaId ?: persona.id),
                    latestQuery = QiYiRepository.stripAttachmentBlocks(question.content),
                    isGroupChat = false,
                    replaceMessageId = if (isLatest) message.id else null,
                    turnContextNote = turnContextNote
                )
                if (!started) onFeedback?.invoke("当前对话忙碌，请稍候重试。")
            }.onFailure {
                val m = it.message ?: "重新生成失败。"
                onFeedback?.invoke(m)
                notify(m)
            }
        }
    }

    fun toggleSshCommandPin(recordId: String) {
        val pinned = repository.sshCommandHistoryStore?.togglePin(recordId) ?: return
        notify(if (pinned) "已收藏并钉选至终端快捷条。" else "已取消快捷收藏。")
    }

    fun deleteSshCommandRecord(recordId: String) {
        repository.sshCommandHistoryStore?.deleteRecord(recordId)
    }

    fun clearSshHistoryForHost(hostId: String) {
        repository.sshCommandHistoryStore?.clearForHost(hostId)
        notify("已清空该主机的非收藏命令记录。")
    }

    fun archiveSshHistoryToLibrary(host: com.qiyi.companion.data.ssh.SshHostProfile) {
        val records = repository.sshCommandHistoryStore?.listForHost(host.id).orEmpty()
        if (records.isEmpty()) {
            notify("该主机暂无可归档的执行记录。")
            return
        }
        viewModelScope.launch {
            runCatching {
                val md = com.qiyi.companion.data.ssh.SshCommandHistoryStore.buildMarkdownArchive(
                    hostAlias = host.alias,
                    hostEndpoint = "${host.username}@${host.host}:${host.port}",
                    records = records.take(60)
                )
                val dateStr = com.qiyi.companion.data.diary.DiaryJournalStore.dateKeyFor()
                repository.importKnowledgeDocument(
                    title = "SSH 运维复盘 · ${host.alias} ($dateStr)",
                    rawContent = md,
                    sourceName = "ssh_ops_archive"
                )
            }.onSuccess { doc ->
                notify("已归档至书阁：《${doc.title}》（${doc.chunkCount} 切片）")
            }.onFailure {
                notify(it.message ?: "归档运维记录失败。")
            }
        }
    }

    fun hasSshSecret(profile: com.qiyi.companion.data.ssh.SshHostProfile): Boolean =
        repository.sshHostStore?.hasSecretConfigured(profile) == true

    fun saveSshHost(
        id: String? = null,
        alias: String,
        host: String,
        port: Int = 22,
        username: String = "root",
        authType: String = "password",
        tags: String = "",
        note: String = "",
        password: String? = null,
        privateKey: String? = null,
        passphrase: String? = null,
        onSaved: () -> Unit = {}
    ) {
        val store = repository.sshHostStore ?: return
        runCatching {
            store.saveHost(
                id = id,
                alias = alias,
                host = host,
                port = port,
                username = username,
                authType = authType,
                tags = tags,
                note = note,
                password = password,
                privateKey = privateKey,
                passphrase = passphrase
            )
        }.onSuccess { saved ->
            notify("已保存 SSH 主机「${saved.alias}」")
            onSaved()
        }.onFailure {
            notify(it.message ?: "保存 SSH 主机失败。")
        }
    }

    fun deleteSshHost(hostId: String) {
        repository.sshHostStore?.deleteHost(hostId)
        notify("已删除 SSH 主机及其本地加密凭据。")
    }

    fun resetSshFingerprint(hostId: String) {
        repository.sshHostStore?.resetTrustedFingerprint(hostId)
        notify("已清除该主机的 TOFU 指纹记录，下次连接将重新校验。")
    }

    suspend fun testSshConnection(profile: com.qiyi.companion.data.ssh.SshHostProfile): com.qiyi.companion.data.ssh.SshConnectionTestResult {
        val engine = repository.sshClientEngine
            ?: return com.qiyi.companion.data.ssh.SshConnectionTestResult(false, "SSH 引擎未初始化。")
        return engine.testConnection(profile)
    }

    suspend fun execSshCommand(profile: com.qiyi.companion.data.ssh.SshHostProfile, command: String): Result<com.qiyi.companion.data.ssh.SshExecResult> {
        val engine = repository.sshClientEngine ?: return Result.failure(IllegalStateException("SSH 引擎未初始化。"))
        val (risk, _) = com.qiyi.companion.data.ssh.SshClientEngine.classifyCommand(command)
        return runCatching { engine.execCommand(profile, command) }.onSuccess { res ->
            repository.sshCommandHistoryStore?.record(
                hostId = profile.id,
                hostAlias = profile.alias,
                command = res.command,
                source = "manual",
                risk = risk,
                exitCode = res.exitCode,
                durationMs = res.durationMs,
                stdout = res.stdout,
                stderr = res.stderr
            )
        }
    }

    suspend fun collectSshHostHealth(profile: com.qiyi.companion.data.ssh.SshHostProfile): Result<com.qiyi.companion.data.ssh.SshExecResult> {
        val engine = repository.sshClientEngine ?: return Result.failure(IllegalStateException("SSH 引擎未初始化。"))
        return runCatching { engine.collectHostHealth(profile) }.onSuccess { res ->
            repository.sshCommandHistoryStore?.record(
                hostId = profile.id,
                hostAlias = profile.alias,
                command = "[一键健康巡检]",
                source = "manual",
                risk = com.qiyi.companion.data.ssh.SshCommandRisk.SAFE,
                exitCode = res.exitCode,
                durationMs = res.durationMs,
                stdout = res.stdout,
                stderr = res.stderr
            )
        }
    }

    suspend fun fetchSshHostMetrics(profile: com.qiyi.companion.data.ssh.SshHostProfile): Result<com.qiyi.companion.data.ssh.SshHostMetrics> {
        val engine = repository.sshClientEngine ?: return Result.failure(IllegalStateException("SSH 引擎未初始化。"))
        return runCatching { engine.fetchHostMetrics(profile) }
    }

    suspend fun readSshRemoteFile(profile: com.qiyi.companion.data.ssh.SshHostProfile, remotePath: String): Result<String> {
        val engine = repository.sshClientEngine ?: return Result.failure(IllegalStateException("SSH 引擎未初始化。"))
        return runCatching { engine.readRemoteFile(profile, remotePath) }
    }

    // --- 流光日记 / 每日回响 (v1.6.0) ---
    val diaryEntries: StateFlow<List<com.qiyi.companion.data.diary.DiaryEntry>> =
        repository.diaryJournalStore?.entries ?: MutableStateFlow(emptyList())

    private val _isGeneratingDiary = MutableStateFlow(false)
    val isGeneratingDiary: StateFlow<Boolean> = _isGeneratingDiary.asStateFlow()

    fun generateDailyEcho(dateKey: String = com.qiyi.companion.data.diary.DiaryJournalStore.dateKeyFor()) {
        if (_isGeneratingDiary.value) return
        _isGeneratingDiary.value = true
        viewModelScope.launch {
            runCatching { repository.generateDailyEcho(dateKey) }
                .onSuccess { entry -> notify("已生成「${entry.title}」") }
                .onFailure { notify(it.message ?: "生成流光日记失败。") }
            _isGeneratingDiary.value = false
        }
    }

    fun saveDiaryEntry(entry: com.qiyi.companion.data.diary.DiaryEntry, onSaved: () -> Unit = {}) {
        repository.diaryJournalStore?.upsert(entry)
        notify("已保存 ${entry.dateKey} 流光日记。")
        onSaved()
    }

    fun deleteDiaryEntry(dateKey: String) {
        repository.diaryJournalStore?.delete(dateKey)
        notify("已删除 $dateKey 日记。")
    }

    // --- 本地文档闪卡复习 (SM-2, v1.6.0) ---
    val flashcards: StateFlow<List<com.qiyi.companion.data.knowledge.FlashcardItem>> =
        repository.flashcardStore?.cards ?: MutableStateFlow(emptyList())

    private val _isGeneratingFlashcards = MutableStateFlow(false)
    val isGeneratingFlashcards: StateFlow<Boolean> = _isGeneratingFlashcards.asStateFlow()

    fun generateFlashcardsFromDocument(docId: String) {
        if (_isGeneratingFlashcards.value) return
        _isGeneratingFlashcards.value = true
        viewModelScope.launch {
            runCatching { repository.generateFlashcardsFromDocument(docId) }
                .onSuccess { count -> notify(if (count > 0) "已从文档生成 $count 张复习闪卡！" else "未产生新的不重复闪卡。") }
                .onFailure { notify(it.message ?: "生成闪卡失败。") }
            _isGeneratingFlashcards.value = false
        }
    }

    fun addManualFlashcard(card: com.qiyi.companion.data.knowledge.FlashcardItem) {
        repository.flashcardStore?.addCards(listOf(card))
        notify("已添加闪卡。")
    }

    fun reviewFlashcard(cardId: String, quality: Int) {
        repository.flashcardStore?.recordReview(cardId, quality)
    }

    fun deleteFlashcard(cardId: String) {
        repository.flashcardStore?.deleteCard(cardId)
        notify("已删除闪卡。")
    }

    // --- 局域网双端同步 (LAN Bridge, v1.6.0) ---
    fun getSavedLanSyncUrl(): String =
        repository.lanSyncEngine?.getSavedPcUrl() ?: "http://192.168.1.100:4317"

    suspend fun probeLanSync(rawUrl: String): com.qiyi.companion.data.sync.LanSyncProbeResult {
        val engine = repository.lanSyncEngine
            ?: return com.qiyi.companion.data.sync.LanSyncProbeResult(false, "同步引擎未初始化。")
        return engine.probePcBridge(rawUrl)
    }

    suspend fun pullFromPcLan(rawUrl: String): Result<com.qiyi.companion.data.sync.LanSyncSummary> {
        val engine = repository.lanSyncEngine ?: return Result.failure(IllegalStateException("同步引擎未初始化。"))
        return runCatching { engine.pullFromPc(rawUrl) }
    }

    suspend fun pushToPcLan(rawUrl: String): Result<com.qiyi.companion.data.sync.LanSyncSummary> {
        val engine = repository.lanSyncEngine ?: return Result.failure(IllegalStateException("同步引擎未初始化。"))
        return runCatching { engine.pushToPc(rawUrl) }
    }

    fun notify(message: String) {
        _notices.tryEmit(message)
    }

    companion object {
        fun factory(
            repository: QiYiRepository,
            musicPlayer: MusicPlayerController,
            generationManager: ChatGenerationManager
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return QiYiViewModel(repository, musicPlayer, generationManager) as T
                }
            }
    }
}
