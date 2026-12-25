package com.qiyi.companion.ui

import android.content.Context
import android.content.Intent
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
import com.qiyi.companion.data.media.CloudTtsPlayer
import com.qiyi.companion.data.media.CloudTtsProtocol
import com.qiyi.companion.data.media.MusicIntentDetector
import com.qiyi.companion.data.media.MusicPlayMode
import com.qiyi.companion.data.media.MusicPlaybackState
import com.qiyi.companion.data.media.MusicPlayerController
import com.qiyi.companion.data.media.MusicSearchSource
import com.qiyi.companion.data.media.StickerCatalog
import com.qiyi.companion.data.media.TtsProviderPreset
import com.qiyi.companion.data.network.ModelServiceException
import com.qiyi.companion.data.network.StreamChunk
import com.qiyi.companion.data.prefs.AppSettings
import com.qiyi.companion.data.prefs.GardenThemeMode
import com.qiyi.companion.data.update.AppUpdateManager
import com.qiyi.companion.data.update.AppUpdateState
import com.qiyi.companion.data.usage.UsageAnalytics
import com.qiyi.companion.data.vault.UnlockedVaultSummary
import com.qiyi.companion.data.vault.VaultSticker
import com.qiyi.companion.data.vault.VaultUnlockOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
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

data class BtwCardState(
    val question: String,
    val answer: String = "",
    val loading: Boolean = false,
    val error: String = ""
)

@OptIn(ExperimentalCoroutinesApi::class)
class QiYiViewModel(
    private val repository: QiYiRepository,
    private val musicPlayer: MusicPlayerController,
    private val generationManager: ChatGenerationManager,
    private val updateManager: AppUpdateManager? = null,
    private val cloudTtsPlayer: CloudTtsPlayer = CloudTtsPlayer()
) : ViewModel() {

    val settings: StateFlow<AppSettings> = repository.settings
    val musicState: StateFlow<MusicPlaybackState> = musicPlayer.state
    val musicPositionMs: StateFlow<Long> = musicPlayer.playbackPositionMs
    val ttsPlayingKey: StateFlow<String?> = cloudTtsPlayer.playingKey
    val ttsLoadingKey: StateFlow<String?> = cloudTtsPlayer.loadingKey
    val updateState: StateFlow<AppUpdateState> =
        updateManager?.state ?: MutableStateFlow(AppUpdateState.Idle)
    private val _btwCardState = MutableStateFlow<BtwCardState?>(null)
    val btwCardState: StateFlow<BtwCardState?> = _btwCardState.asStateFlow()

    fun dismissBtwCard() {
        _btwCardState.value = null
    }

    private fun <T> kotlinx.coroutines.flow.Flow<T>.uiState(initial: T): StateFlow<T> =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), initial)

    private fun <T> launchAction(
        fallbackError: String,
        onSuccess: (T) -> Unit = {},
        block: suspend () -> T
    ) {
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess(onSuccess)
                .onFailure { notify(it.message ?: fallbackError) }
        }
    }

    private fun <T> launchBusy(
        flag: MutableStateFlow<Boolean>,
        fallbackError: String,
        busyNotice: String? = null,
        onSuccess: (T) -> Unit = {},
        block: suspend () -> T
    ) {
        if (flag.value) {
            busyNotice?.let(::notify)
            return
        }
        viewModelScope.launch {
            flag.value = true
            try {
                runCatching { block() }
                    .onSuccess(onSuccess)
                    .onFailure {
                        if (it is CancellationException) throw it
                        notify(it.message ?: fallbackError)
                    }
            } finally {
                flag.value = false
            }
        }
    }

    private fun <T> runAction(
        fallbackError: String,
        onSuccess: (T) -> Unit = {},
        block: () -> T
    ) {
        runCatching(block)
            .onSuccess(onSuccess)
            .onFailure { notify(it.message ?: fallbackError) }
    }

    val musicTracks: StateFlow<List<MusicTrackEntity>> = repository.musicTracks.uiState(emptyList())
    val usageRecords: StateFlow<List<UsageRecordEntity>> = repository.usageRecords.uiState(emptyList())
    val memoryTriples: StateFlow<List<MemoryTripleEntity>> = repository.memoryTriples.uiState(emptyList())
    val scheduledTasks: StateFlow<List<ScheduledTaskEntity>> = repository.scheduledTasks.uiState(emptyList())
    val mailDrafts: StateFlow<List<MailDraftEntity>> = repository.mailDrafts.uiState(emptyList())
    val authorizedDirectories: StateFlow<List<AuthorizedDirectoryEntity>> = repository.authorizedDirectories.uiState(emptyList())
    val fileSnapshots: StateFlow<List<FileSnapshotEntity>> = repository.fileSnapshots.uiState(emptyList())
    val agentAuditLogs: StateFlow<List<AgentAuditLogEntity>> = repository.agentAuditLogs.uiState(emptyList())
    val agentSkills: StateFlow<List<AgentSkillEntity>> = repository.agentSkills.uiState(emptyList())
    val mcpServers: StateFlow<List<McpServerEntity>> = repository.mcpServers.uiState(emptyList())
    val mcpCachedTools: StateFlow<List<McpCachedToolEntity>> = repository.mcpCachedTools.uiState(emptyList())
    val secretMetadata: StateFlow<List<SecretMetadataEntity>> = repository.secretMetadata.uiState(emptyList())
    val customHttpTools: StateFlow<List<CustomHttpToolEntity>> = repository.customHttpTools.uiState(emptyList())
    val miniApps: StateFlow<List<MiniAppEntity>> = repository.miniApps.uiState(emptyList())
    val customThemes: StateFlow<List<CustomThemeEntity>> = repository.customThemes.uiState(emptyList())

    val activeCustomTheme: StateFlow<CustomThemeEntity?> = combine(customThemes, settings) { list, cfg ->
        if (cfg.safeModeActive || cfg.activeCustomThemeId.isBlank()) null
        else list.firstOrNull { it.id == cfg.activeCustomThemeId }
    }.uiState(null)

    private val _syncingMcpServerId = MutableStateFlow<String?>(null)
    val syncingMcpServerId: StateFlow<String?> = _syncingMcpServerId.asStateFlow()

    val pendingApprovals: StateFlow<Map<String, ApprovalTicket>> = generationManager.pendingApprovals
    val pendingQuestions: StateFlow<Map<String, UserQuestionTicket>> = generationManager.pendingQuestions

    fun stopGenerationFor(conversationId: String) = generationManager.stopGeneration(conversationId)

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

    val personas: StateFlow<List<PersonaEntity>> = repository.personas.uiState(emptyList())
    val knowledgeDocuments: StateFlow<List<KnowledgeDocumentEntity>> = repository.knowledgeDocuments.uiState(emptyList())
    val unlockedVaults: StateFlow<List<UnlockedVaultSummary>> = repository.unlockedVaults

    private val _knowledgeVaultScope = MutableStateFlow<String?>(null)
    val knowledgeVaultScope: StateFlow<String?> = _knowledgeVaultScope.asStateFlow()

    val activeKnowledgeDocuments: StateFlow<List<KnowledgeDocumentEntity>> =
        _knowledgeVaultScope.flatMapLatest { slotId ->
            if (slotId.isNullOrBlank()) repository.knowledgeDocuments
            else repository.observeVaultDocuments(slotId)
        }.uiState(emptyList())

    val memories: StateFlow<List<MemoryEntity>> = repository.memories.uiState(emptyList())
    val allConversations: StateFlow<List<ConversationEntity>> = repository.allConversations.uiState(emptyList())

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
        }.uiState(emptyMap())

    fun switchMessageVersion(messageId: Long, delta: Int) =
        launchAction("切换回答版本失败。") { repository.switchMessageVersion(messageId, delta) }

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

    private val draftStore = ChatDraftStore(
        dao = repository.chatDraftDao,
        scope = viewModelScope,
        onError = ::notify,
        shouldPersist = { key ->
            !key.startsWith("vault-conv-") &&
                !key.startsWith("new:vault-persona-") &&
                !key.contains(":vault-persona-")
        }
    )
    val drafts get() = draftStore.drafts
    val preparingTurns get() = draftStore.busy
    val draftsReady get() = draftStore.ready
    fun flushDrafts() = draftStore.flush()

    fun effectiveChatModeFor(conv: ConversationEntity? = activeConversation.value, personaId: String? = _activePersonaId.value): String {
        if (conv?.isGroup == true) return QiYiRepository.MODE_CHAT
        if (repository.isVaultPersona(personaId ?: conv?.personaId)) return QiYiRepository.MODE_CHAT
        return conv?.mode ?: settings.value.chatMode
    }

    fun isCompanionModeActive(conv: ConversationEntity? = activeConversation.value, personaId: String? = _activePersonaId.value): Boolean {
        if (conv?.isGroup == true) return false
        return QiYiRepository.isCompanionMode(
            isVault = repository.isVaultPersona(personaId ?: conv?.personaId),
            conversationMode = conv?.mode ?: settings.value.chatMode,
            isGroup = false
        )
    }

    fun currentDraftScopeKey(): String {
        val pid = _activePersonaId.value
        val mode = if (repository.isVaultPersona(pid)) QiYiRepository.MODE_CHAT else settings.value.chatMode
        return ChatDraft.key(_activeConversationId.value, pid, mode)
    }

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

    fun switchChatMode(mode: String) {
        val targetMode = if (mode == QiYiRepository.MODE_AGENT) QiYiRepository.MODE_AGENT else QiYiRepository.MODE_CHAT
        val curPersonaId = _activePersonaId.value
        var targetPersonaId = curPersonaId
        if (targetMode == QiYiRepository.MODE_AGENT && repository.isVaultPersona(curPersonaId)) {
            val publicPersona = personas.value.firstOrNull { !repository.isVaultPersona(it.id) && it.name == "望舒" }
                ?: personas.value.firstOrNull { !repository.isVaultPersona(it.id) }
            if (publicPersona == null) {
                notify("请先创建一个普通角色再使用 Agent 模式。")
                return
            }
            targetPersonaId = publicPersona.id
            _activePersonaId.value = targetPersonaId
            repository.setLastActivePersonaId(targetPersonaId)
            notify("已切至 Agent 模式（密室伴侣仅在陪伴模式中聊天）")
        }
        repository.setChatMode(targetMode)
        val latest = if (targetPersonaId != null) {
            allConversations.value
                .filter { !it.isGroup && it.personaId == targetPersonaId && !it.id.startsWith("ssh_ops_") && it.mode == targetMode }
                .maxByOrNull { it.updatedAt }
        } else null
        _activeConversationId.value = latest?.id
    }

    fun selectPersona(personaId: String) {
        val wasInConversation = _activeConversationId.value != null
        val prevGenerating = generationManager.isGenerating(_activeConversationId.value)
        _activePersonaId.value = personaId
        val targetMode = if (repository.isVaultPersona(personaId)) {
            repository.setChatMode(QiYiRepository.MODE_CHAT)
            QiYiRepository.MODE_CHAT
        } else {
            settings.value.chatMode
        }
        val latest = allConversations.value
            .filter { !it.isGroup && it.personaId == personaId && !it.id.startsWith("ssh_ops_") && it.mode == targetMode }
            .maxByOrNull { it.updatedAt }
        _activeConversationId.value = latest?.id
        repository.setLastActivePersonaId(personaId)
        val roleName = personas.value.firstOrNull { it.id == personaId }?.name
        if (wasInConversation && !roleName.isNullOrBlank()) {
            val bgHint = if (prevGenerating) "（原对话仍在后台继续生成）" else ""
            notify("已切换至「$roleName」$bgHint。")
        }
    }

    fun selectConversation(conversationId: String) {
        val target = allConversations.value.firstOrNull { it.id == conversationId }
        if (target != null) {
            _activePersonaId.value = target.personaId
            repository.setLastActivePersonaId(target.personaId)
            if (!target.isGroup) {
                val syncedMode = if (repository.isVaultPersona(target.personaId)) QiYiRepository.MODE_CHAT else target.mode
                repository.setChatMode(syncedMode)
            }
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

        // Instant / ephemeral client-side slash commands (/btw, /remember, /fork, /compact)
        val parsedSlash = if (attachments.isEmpty()) {
            com.qiyi.companion.data.agent.SubAgentRunner.parseSlashCommand(text)
        } else null
        if (parsedSlash != null && parsedSlash.id in setOf("btw", "remember", "fork", "compact")) {
            when (parsedSlash.id) {
                "btw" -> {
                    if (parsedSlash.arg.isBlank()) {
                        notify("用法：/btw <旁白问题>（阅后即焚，不写入聊天记录）")
                        return
                    }
                    if (consumeDraft) updateDraftText("")
                    _btwCardState.value = BtwCardState(question = parsedSlash.arg, loading = true)
                    viewModelScope.launch {
                        runCatching { repository.askBtw(activeCid, selectedPersona, parsedSlash.arg) }
                            .onSuccess { ans ->
                                _btwCardState.value = BtwCardState(question = parsedSlash.arg, answer = ans, loading = false)
                            }
                            .onFailure { err ->
                                _btwCardState.value = BtwCardState(question = parsedSlash.arg, loading = false, error = err.message ?: "旁白提问失败。")
                            }
                    }
                    return
                }
                "remember" -> {
                    val pid = activeConversation.value?.personaId ?: selectedPersona
                    if (pid == null) {
                        notify("请先选择一位角色。")
                        return
                    }
                    if (repository.isVaultPersona(pid)) {
                        notify("密室模式为本地离线隐私空间，不支持写入主库长期记忆。")
                        return
                    }
                    if (parsedSlash.arg.isBlank()) {
                        notify("用法：/remember <内容>（或 /记住 共享：<通用档案>）")
                        return
                    }
                    val currentMode = activeConversation.value?.mode ?: settings.value.chatMode
                    val parsedMem = com.qiyi.companion.data.knowledge.MemoryLogicEngine.parseRememberScopePrefix(
                        rawArg = parsedSlash.arg,
                        isVault = false,
                        conversationMode = currentMode
                    )
                    val scopeLabel = when (parsedMem.scope) {
                        com.qiyi.companion.data.knowledge.MemoryLogicEngine.SCOPE_SHARED -> "全局共享记忆"
                        com.qiyi.companion.data.knowledge.MemoryLogicEngine.SCOPE_AGENT -> "Agent 工作记忆"
                        else -> "角色专属记忆"
                    }
                    if (consumeDraft) updateDraftText("")
                    launchAction("写入长期记忆失败。", { notify("已写入$scopeLabel：${parsedMem.content.take(28)}") }) {
                        repository.saveMemory(null, pid, "fact", parsedMem.content, 4, false, scope = parsedMem.scope)
                    }
                    return
                }
                "fork" -> {
                    val lastMsgId = messageWindow.value.messages.lastOrNull()?.id
                    if (activeCid == null || lastMsgId == null) {
                        notify("当前还没有可分叉的对话。")
                        return
                    }
                    if (consumeDraft) updateDraftText("")
                    branchFromMessage(lastMsgId)
                    return
                }
                "compact" -> {
                    if (activeCid == null) {
                        notify("当前还没有可压缩的对话。")
                        return
                    }
                    if (consumeDraft) updateDraftText("")
                    compactActiveConversation(useAi = true, keepRecentCount = 4)
                    return
                }
            }
        }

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
                val targetMode = if (repository.isVaultPersona(pid)) QiYiRepository.MODE_CHAT else settings.value.chatMode
                val isCompanionTurn = !isGroup && (existing?.mode ?: targetMode) == QiYiRepository.MODE_CHAT
                val id = repository.commitTurn(pid, activeCid, content, pathsJson, key.takeIf { consumeDraft }, mode = targetMode)
                committedId = id
                if (consumeDraft) draftStore.committed(key, id, draft)
                clearQuotaTimer(id)
                if (activeCid == null) {
                    draftStore.tryBegin(id)
                    if (currentDraftScopeKey() == key) _activeConversationId.value = id
                }
                val musicNote = if (settings.value.musicEnabled && (images.isNotEmpty() || (if (isCompanionTurn) !settings.value.companionHelperEnabled else !settings.value.toolsEnabled))) {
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
            val vaultSlot = repository.slotIdForConversation(message.conversationId)
            runCatching {
                repository.importKnowledgeDocument(
                    title = title,
                    rawContent = clean,
                    sourceName = "对话收藏",
                    vaultSlotId = vaultSlot
                )
            }.onSuccess { doc ->
                val dest = if (vaultSlot != null) "专属加密知识库" else "书阁"
                notify("已归档至$dest：《${doc.title}》（${doc.chunkCount} 片）")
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
        launchAction("创建分支失败。", { branched ->
            _activeConversationId.value = branched.id
            notify("已创建分支对话：${branched.title}")
        }) { repository.branchConversation(convId, messageId) }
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
        voiceId: String = "",
        onSaved: (PersonaEntity) -> Unit = {}
    ) = launchAction("保存角色失败。", { saved ->
        if (_activePersonaId.value == null) _activePersonaId.value = saved.id
        notify(if (existingId == null) "已创建角色「${saved.name}」" else "已更新角色「${saved.name}」")
        onSaved(saved)
    }) { repository.savePersona(existingId, name, description, tone, greeting, systemPrompt, avatar, model, voiceId) }

    fun deletePersona(persona: PersonaEntity) = launchAction("删除角色失败。", {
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
    }) { repository.deletePersona(persona.id) }

    fun exportPersonaCard(personaId: String, onReady: (fileName: String, jsonText: String) -> Unit) =
        launchAction("导出角色卡失败。", { (fileName, jsonText) -> onReady(fileName, jsonText) }) {
            val role = repository.getPersona(personaId) ?: throw IllegalArgumentException("角色不存在。")
            val jsonText = repository.exportPersonaCard(personaId)
            val safeName = role.name.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").ifBlank { "persona" }
            "qiyi-persona-$safeName.json" to jsonText
        }

    fun importPersonaCard(rawJson: String) = launchAction("导入角色卡失败。", { imported ->
        _activePersonaId.value = imported.id
        _activeConversationId.value = null
        repository.setLastActivePersonaId(imported.id)
        notify("已导入角色卡「${imported.name}」")
    }) { repository.importPersonaCard(rawJson) }

    fun fetchModels(baseUrlOverride: String? = null, apiKeyOverride: String? = null) =
        launchBusy(_isFetchingModels, "获取可用模型失败。", onSuccess = { list ->
            _availableModels.value = list
            notify(if (list.isEmpty()) "接口返回空模型列表，请手动输入模型 ID。" else "已获取 ${list.size} 个可用模型。")
        }) { repository.fetchAvailableModels(baseUrlOverride, apiKeyOverride) }

    fun saveModelSettings(
        baseUrl: String,
        defaultModel: String,
        newApiKey: String?,
        clearApiKey: Boolean,
        embeddingModel: String? = null
    ) = runAction("保存设置失败。", { notify("模型连接设置已保存（API Key 仅存于系统 Keystore）。") }) {
        repository.saveModelSettings(baseUrl, defaultModel, newApiKey, clearApiKey, embeddingModel)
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
    ) = runAction("保存模型预设失败。", { p -> notify("已保存服务商预设「${p.name}」（API Key 仅存于 Keystore）。") }) {
        repository.upsertModelProfile(existingId, name, baseUrl, defaultModel, embeddingModel, newApiKey, clearApiKey, activate)
    }

    fun activateModelProfile(profileId: String) {
        val ok = runCatching { repository.activateModelProfile(profileId) }.getOrDefault(false)
        if (ok) {
            val active = settings.value.modelProfiles.firstOrNull { it.id == profileId }
            notify("已切换至预设「${active?.name ?: profileId}」(${settings.value.defaultModel.ifBlank { "未设模型" }})")
        }
    }

    fun deleteModelProfile(profileId: String) =
        runAction("删除模型预设失败。", { notify("已删除模型预设。") }) { repository.deleteModelProfile(profileId) }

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

    fun renameConversation(conversationId: String, newTitle: String) =
        launchAction("重命名失败。", { notify("已重命名对话。") }) { repository.renameConversation(conversationId, newTitle) }

    fun upsertPromptSnippet(title: String, content: String) =
        runAction("保存快捷短语失败。", { notify("已添加快捷短语「${it.title}」。") }) { repository.upsertPromptSnippet(title, content) }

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

    fun toggleVoiceMode() {
        val next = if (settings.value.ttsVoiceMode == "voice_only") "normal" else "voice_only"
        cloudTtsPlayer.stop()
        repository.setTtsVoiceMode(next)
        notify(
            if (next == "voice_only") "已切换为「纯语音模式」（微信绿色语音条，可点按转文字）"
            else "已切换为「普通模式」（文字气泡 + 🔊 点播语音）"
        )
    }

    fun saveTtsSettings(
        provider: String,
        baseUrl: String,
        model: String,
        defaultVoice: String,
        speed: Float,
        voiceMode: String,
        autoPlay: Boolean,
        newApiKey: String?,
        clearApiKey: Boolean,
        silent: Boolean = false
    ) {
        val cleanUrl = runCatching { CloudTtsProtocol.validateUrl(baseUrl) }.getOrElse {
            notify(it.message ?: "TTS 接口地址格式无效。")
            return
        }
        val preset = TtsProviderPreset.fromKey(provider)
        repository.saveTtsSettings(
            provider = preset.key,
            baseUrl = cleanUrl.ifBlank { preset.defaultBaseUrl },
            model = model.trim().ifBlank { preset.defaultModel },
            defaultVoice = defaultVoice,
            speed = speed,
            voiceMode = voiceMode,
            autoPlay = autoPlay,
            newApiKey = newApiKey,
            clearApiKey = clearApiKey
        )
        cloudTtsPlayer.purgeCache()
        if (!silent) {
            notify("已保存云端声音复刻设置（密钥加密存于 Android Keystore，绝不入库）。")
        }
    }

    fun playCloudTts(
        key: String,
        rawText: String,
        personaId: String? = null,
        voiceIdOverride: String? = null
    ) {
        viewModelScope.launch {
            val resolvedVoice = voiceIdOverride?.trim()?.takeIf { it.isNotEmpty() }
                ?: repository.resolvePersonaVoiceId(personaId)
            cloudTtsPlayer.playOrToggle(
                key = key,
                rawText = rawText,
                settings = settings.value,
                apiKey = repository.getTtsApiKey(),
                voiceIdOverride = resolvedVoice,
                onError = { err -> notify(err) }
            )
        }
    }

    fun testCloudTts() {
        playCloudTts(
            key = "tts-settings-test",
            rawText = "你好呀，现在听到的是云端复刻声音的测试播报。",
            personaId = null,
            voiceIdOverride = settings.value.ttsDefaultVoice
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

    fun testModelConnection(baseUrl: String, apiKey: String?, model: String) =
        launchBusy(_isTestingConnection, "连接测试失败。", onSuccess = { reply ->
            notify("测试成功：$reply")
        }) { repository.testModelConnection(baseUrl, apiKey, model) }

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
        val slotId = _knowledgeVaultScope.value
        launchAction("导入文档失败。", { doc ->
            notify("已导入${if (slotId != null) "专属加密库" else "书阁"}《${doc.title}》（${doc.chunkCount} 个检索片段）")
            onSaved()
        }) { repository.importKnowledgeDocument(title, rawContent, sourceName, vaultSlotId = slotId) }
    }

    fun deleteKnowledgeDocument(doc: KnowledgeDocumentEntity) = launchAction("删除文档失败。", {
        _knowledgeSearchResults.value = _knowledgeSearchResults.value.filterNot { it.chunk.documentId == doc.id }
        notify("已移除文档《${doc.title}》")
    }) { repository.deleteKnowledgeDocument(doc.id) }

    fun searchKnowledge(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            _knowledgeSearchResults.value = emptyList()
            return
        }
        val slotId = _knowledgeVaultScope.value
        launchAction("检索知识库失败。", { hits -> _knowledgeSearchResults.value = hits }) {
            repository.searchKnowledge(clean, topK = 6, vaultSlotId = slotId)
        }
    }

    fun saveMemory(
        existingId: String?,
        personaId: String?,
        category: String,
        content: String,
        importance: Int,
        isPinned: Boolean = false,
        scope: String? = null,
        onSaved: () -> Unit = {}
    ) = launchAction("保存记忆失败。", {
        notify(if (existingId == null) "已写入长期记忆" else "已更新长期记忆")
        onSaved()
    }) { repository.saveMemory(existingId, personaId, category, content, importance, isPinned, scope = scope) }

    fun toggleMemoryPinned(memory: MemoryEntity) = launchAction("更新记忆状态失败。", {
        notify(if (!memory.isPinned) "已置顶为固定记忆" else "已移回活跃记忆")
    }) { repository.setMemoryPinned(memory.id, !memory.isPinned) }

    fun clipWebPage(url: String, onDone: () -> Unit = {}) {
        val slotId = _knowledgeVaultScope.value
        launchBusy(_isClippingWeb, "网页剪藏失败。", onSuccess = { doc ->
            notify("已剪藏《${doc.title}》（${doc.chunkCount} 个片段）")
            onDone()
        }) { repository.clipWebPageToKnowledge(url, vaultSlotId = slotId) }
    }

    fun addMemoryTriple(subject: String, predicate: String, objectValue: String, onSaved: () -> Unit = {}) =
        launchAction("添加关系失败。", { notify("已添加关系三元组"); onSaved() }) {
            repository.addMemoryTriple(subject, predicate, objectValue)
        }

    fun deleteMemoryTriple(triple: MemoryTripleEntity) =
        launchAction("删除失败。", { notify("已删除关系三元组") }) { repository.deleteMemoryTriple(triple.id) }

    fun deleteMemory(memory: MemoryEntity) =
        launchAction("删除记忆失败。", { notify("已删除该条记忆") }) { repository.deleteMemory(memory.id) }

    fun rememberFromChat(content: String) {
        val snippet = content.trim().replace(Regex("\\s+"), " ").take(240)
        if (snippet.isEmpty()) return
        val targetPersonaId = _activePersonaId.value?.takeIf { repository.isVaultPersona(it) }
        saveMemory(
            existingId = null,
            personaId = targetPersonaId,
            category = "event",
            content = snippet,
            importance = 4
        )
    }

    fun setKnowledgeVaultScope(slotId: String?) {
        _knowledgeVaultScope.value = slotId?.takeIf { s -> unlockedVaults.value.any { it.slotId == s } }
        _knowledgeSearchResults.value = emptyList()
    }

    fun hasStagedVaults(): Boolean = repository.hiddenVaultManager?.hasStagedFiles() == true

    fun hasAnyVaultFiles(): Boolean = repository.hiddenVaultManager?.hasAnyVaultFiles() == true

    fun isVaultPersona(personaId: String?): Boolean = repository.isVaultPersona(personaId)

    fun findVaultSticker(stickerId: String?): VaultSticker? = repository.findVaultSticker(stickerId)

    private suspend fun <T> withVaultManager(
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default,
        block: (com.qiyi.companion.data.vault.HiddenVaultManager) -> T
    ): Result<T> = withContext(dispatcher) {
        runCatching {
            val mgr = repository.hiddenVaultManager ?: throw IllegalStateException("加密密室服务不可用。")
            block(mgr)
        }
    }

    suspend fun importVaultFileBytes(bytes: ByteArray): Result<String> =
        withVaultManager(Dispatchers.IO) { it.importVaultFile(bytes) }

    suspend fun unlockVault(vaultId: String, password: String): Result<VaultUnlockOutcome> =
        withVaultManager { it.unlock(vaultId, password) }

    suspend fun sealStagedVault(
        vaultId: String,
        password: String,
        confirmPassword: String
    ): Result<VaultUnlockOutcome.Unlocked> =
        withVaultManager { it.sealStaged(vaultId, password, confirmPassword) }

    suspend fun changeVaultPassword(
        vaultId: String,
        currentPassword: String,
        newPassword: String,
        confirmPassword: String
    ): Result<Unit> =
        withVaultManager { it.changePassword(vaultId, currentPassword, newPassword, confirmPassword) }

    fun lockVault(slotId: String? = null) {
        cloudTtsPlayer.purgeCache()
        com.qiyi.companion.ui.chat.ChatBitmapCache.evictPrefix("vault-stk:")
        val mgr = repository.hiddenVaultManager ?: return
        val targets = if (slotId.isNullOrBlank()) {
            unlockedVaults.value
        } else {
            unlockedVaults.value.filter { it.slotId == slotId }
        }
        val lockedPersonaIds = targets.map { it.personaId }.toSet()
        val lockedConvIds = allConversations.value
            .filter { it.personaId in lockedPersonaIds }
            .map { it.id }
            .toSet()

        lockedConvIds.forEach { cid ->
            clearQuotaTimer(cid)
            if (generationManager.isGenerating(cid)) {
                generationManager.stopGeneration(cid)
            }
        }
        draftStore.forgetMatching { key ->
            key in lockedConvIds || lockedPersonaIds.any { pid -> key == "new:$pid" || key.endsWith(":$pid") }
        }

        mgr.lock(slotId)

        if (_activeConversationId.value in lockedConvIds) {
            _activeConversationId.value = null
        }
        if (_activePersonaId.value in lockedPersonaIds) {
            val fallback = personas.value.firstOrNull { !repository.isVaultPersona(it.id) }
            _activePersonaId.value = fallback?.id
            _activeConversationId.value = null
        }
        if (slotId.isNullOrBlank() || _knowledgeVaultScope.value == slotId) {
            _knowledgeVaultScope.value = null
            _knowledgeSearchResults.value = emptyList()
        }
        notify(if (slotId.isNullOrBlank()) "已锁定全部隐藏空间并清除内存密钥。" else "已锁定该隐藏空间并清除内存密钥。")
    }

    fun exportUnlockedVault(slotId: String, onReady: (fileName: String, bytes: ByteArray) -> Unit) {
        val bytes = repository.hiddenVaultManager?.exportEncryptedBytes(slotId)
        if (bytes == null) {
            notify("未找到可导出的加密密室文件。")
            return
        }
        onReady("$slotId.vault.enc", bytes)
    }

    fun effectiveModelFor(persona: PersonaEntity?): String = repository.effectiveModelFor(persona)

    private val _isBackupBusy = MutableStateFlow(false)
    val isBackupBusy: StateFlow<Boolean> = _isBackupBusy.asStateFlow()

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
        launchAction("导出对话失败。", { (fileName, md) -> onReady(fileName, md) }) {
            repository.exportConversationMarkdown(convId)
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

    fun importLocalAudioUri(uri: Uri) = launchAction("导入音频失败。", { track ->
        notify("已导入歌曲《${track.title}》")
    }) {
        musicPlayer.copyAudioUriIntoAppStorage(uri).also { repository.saveMusicTrack(it) }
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

    fun toggleFavoriteTrack(track: MusicTrackEntity) = launchAction("操作收藏失败。", { nowFav ->
        _onlineMusicResults.value = _onlineMusicResults.value.map {
            if (it.id == track.id) it.copy(isFavorite = nowFav) else it
        }
        notify(if (nowFav) "已喜欢《${track.title}》" else "已取消喜欢《${track.title}》")
    }) { repository.toggleFavoriteTrack(track) }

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

    fun setAgentSystemPrompt(prompt: String) {
        repository.setAgentSystemPrompt(prompt)
        notify(if (prompt.trim().isEmpty()) "已恢复内置 Agent 干活提示词" else "已保存 Agent 专属提示词")
    }

    fun setCompanionHelperEnabled(enabled: Boolean) {
        repository.setCompanionHelperEnabled(enabled)
        notify(
            if (enabled) "已开启陪伴小助手（支持听歌/时间/算账及按需后台只读子代理）"
            else "已关闭陪伴小助手（恢复 0 工具纯聊）"
        )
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
        if (convId.isNullOrBlank()) {
            notify("当前为新对话，暂无需压缩。")
            return
        }
        launchBusy(_isCompacting, "会话压缩失败。", onSuccess = { res ->
            val modeTag = if (res.usedAi) "AI 智能压缩" else "本地快速压缩"
            val savedText = UsageAnalytics.formatCompactTokens(res.savedTokensEstimate.toLong())
            notify("${modeTag}完成：已折叠 ${res.foldedCount} 条早期消息，保留最近 ${res.keptCount} 条原文（预计节省 $savedText tokens）。")
        }) { repository.compactConversation(convId, useAi = useAi, keepRecentCount = keepRecentCount) }
    }

    fun clearActiveConversationCompaction() {
        val convId = _activeConversationId.value ?: return
        launchAction("恢复完整上下文失败。", { notify("已取消压缩，恢复发送完整近期历史上下文。") }) {
            repository.clearConversationCompaction(convId)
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
    ) = launchAction("保存任务失败。", {
        notify(if (existingId == null) "已创建定时任务「${it.title}」" else "已更新任务状态")
        onSaved()
    }) { repository.saveScheduledTask(existingId, personaId, title, prompt, intervalMinutes, enabled) }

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

    fun deleteScheduledTask(task: ScheduledTaskEntity) =
        launchAction("删除任务失败。", { notify("已删除定时任务「${task.title}」") }) { repository.deleteScheduledTask(task.id) }

    fun saveMailDraft(
        existingId: String?,
        recipient: String,
        subject: String,
        body: String,
        status: String = "draft"
    ) = launchAction("保存草稿失败。", { notify(if (status == "sent") "已记录邮件并唤起发送" else "已保存到本地邮件草稿箱") }) {
        repository.saveMailDraft(existingId, recipient, subject, body, status)
    }

    fun deleteMailDraft(draft: MailDraftEntity) =
        launchAction("删除失败。", { notify("已删除邮件草稿") }) { repository.deleteMailDraft(draft.id) }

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

    fun addAuthorizedDirectory(treeUri: Uri, customAlias: String? = null) =
        launchAction("添加授权文件夹失败。", { dir -> notify("已添加授权文件夹「${dir.alias}」(${dir.displayName})") }) {
            repository.addAuthorizedDirectory(treeUri, customAlias)
        }

    fun removeAuthorizedDirectory(id: String) =
        launchAction("移除授权目录失败。", { notify("已取消该目录的访问授权。") }) { repository.removeAuthorizedDirectory(id) }

    fun restoreFileSnapshot(snapshotId: String) =
        launchAction("撤销文件改动失败。", { msg -> notify(msg) }) { repository.restoreFileSnapshot(snapshotId) }

    fun clearAgentAuditLogs() =
        launchAction("清空日志失败。", { notify("已清空手机助理审计日志。") }) { repository.clearAgentAuditLogs() }

    fun listInstalledAppsCount(): Int = repository.listInstalledAppsCount()

    fun saveSkill(existingId: String?, slug: String, name: String, description: String, instructions: String) =
        launchAction("保存技能失败。", { s -> notify("已保存技能「${s.name}」(/ ${s.slug})") }) {
            repository.saveSkill(existingId, slug, name, description, instructions)
        }

    fun importParsedSkill(parsed: ParsedSkill) =
        launchAction("导入技能失败。", { s -> notify("已导入技能「${s.name}」(/ ${s.slug})") }) { repository.importParsedSkill(parsed) }

    fun setSkillEnabled(id: String, enabled: Boolean) =
        launchAction("切换技能状态失败。") { repository.setSkillEnabled(id, enabled) }

    fun deleteSkill(id: String) =
        launchAction("删除技能失败。", { notify("已删除技能。") }) { repository.deleteSkill(id) }

    fun scanAuthorizedDirectoriesForSkills(appContext: Context) = launchAction("扫描技能目录失败。", { count ->
        notify(if (count > 0) "已从授权目录扫描导入 $count 个 SKILL.md 技能。" else "授权目录内暂未发现 SKILL.md 文件。")
    }) { repository.scanAuthorizedDirectoriesForSkills(appContext) }

    fun saveMcpServer(
        existingId: String?, name: String, slug: String, endpointUrl: String, transportType: String,
        authHeaderName: String, authSchemePrefix: String, trustPolicy: String, newSecret: String?, clearSecret: Boolean
    ) = launchAction("保存 MCP 服务失败。", { srv -> notify("已保存 MCP 服务「${srv.name}」，可点击「测试并同步」拉取工具。") }) {
        repository.saveMcpServer(existingId, name, slug, endpointUrl, transportType, authHeaderName, authSchemePrefix, trustPolicy, newSecret, clearSecret)
    }

    fun setMcpServerEnabled(serverId: String, enabled: Boolean) =
        launchAction("更新 MCP 服务状态失败。") { repository.setMcpServerEnabled(serverId, enabled) }

    fun setMcpToolEnabled(toolId: String, enabled: Boolean) =
        launchAction("更新 MCP 工具开关失败。") { repository.setMcpToolEnabled(toolId, enabled) }

    fun deleteMcpServer(serverId: String) =
        launchAction("删除 MCP 服务失败。", { notify("已移除 MCP 服务配置及其加密密钥。") }) { repository.deleteMcpServer(serverId) }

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

    fun restoreRevision(revisionId: String) =
        launchAction("回滚快照失败。", { msg -> notify(msg) }) { repository.restoreRevision(revisionId) }

    fun saveVaultSecret(name: String, description: String, allowedHostsRaw: String, secretValue: String?) =
        launchAction("保存凭据失败。", { s -> notify("已安全保存凭据 {{secret:${s.name}}} 到 Keystore") }) {
            repository.saveVaultSecret(name, description, allowedHostsRaw, secretValue)
        }

    fun deleteVaultSecret(name: String) =
        launchAction("删除凭据失败。", { notify("已移除凭据「$name」及其密钥。") }) { repository.deleteVaultSecret(name) }

    fun hasVaultSecretValue(name: String): Boolean = repository.hasVaultSecretValue(name)

    fun saveCustomHttpTool(
        existingId: String?, name: String, slug: String, description: String, method: String,
        urlTemplate: String, headersJson: String, bodyTemplate: String, parametersSchemaJson: String,
        responseExtractMode: String, responseExtractExpr: String, riskMode: String
    ) = launchAction("保存 HTTP 工具失败。", { t -> notify("已保存 HTTP 工具 http__${t.slug}") }) {
        repository.saveCustomHttpTool(existingId, name, slug, description, method, urlTemplate, headersJson, bodyTemplate, parametersSchemaJson, responseExtractMode, responseExtractExpr, riskMode)
    }

    fun setCustomHttpToolEnabled(id: String, enabled: Boolean) =
        launchAction("切换 HTTP 工具状态失败。") { repository.setCustomHttpToolEnabled(id, enabled) }

    fun deleteCustomHttpTool(id: String) =
        launchAction("删除 HTTP 工具失败。", { notify("已删除 HTTP 工具。") }) { repository.deleteCustomHttpTool(id) }

    suspend fun testCustomHttpTool(tool: CustomHttpToolEntity, sampleArgs: JsonObject): Result<String> =
        runCatching { repository.testCustomHttpTool(tool, sampleArgs) }

    fun saveMiniApp(
        existingId: String?, slug: String, name: String, description: String,
        icon: String, htmlContent: String, permissions: List<String> = listOf("kv", "ai", "kb")
    ) = launchAction("保存小应用失败。", { app -> notify("已保存小应用「${app.icon} ${app.name}」") }) {
        repository.saveMiniApp(existingId, slug, name, description, icon, htmlContent, permissions)
    }

    fun deleteMiniApp(id: String) =
        launchAction("删除小应用失败。", { notify("已删除小应用及其 KV 数据。") }) { repository.deleteMiniApp(id) }

    suspend fun getMiniAppKv(appSlug: String, key: String): String? = repository.getMiniAppKv(appSlug, key)
    suspend fun setMiniAppKv(appSlug: String, key: String, value: String) = repository.setMiniAppKv(appSlug, key, value)
    suspend fun deleteMiniAppKv(appSlug: String, key: String) = repository.deleteMiniAppKv(appSlug, key)
    suspend fun listMiniAppKv(appSlug: String): Map<String, String> = repository.listMiniAppKv(appSlug)
    fun clearMiniAppKv(appSlug: String) =
        launchAction("清空失败。", { notify("已清空小应用本地存储。") }) { repository.clearMiniAppKv(appSlug) }

    suspend fun quickAskForMiniApp(prompt: String): String = repository.quickAskForMiniApp(prompt)
    suspend fun searchKnowledgeForMiniApp(query: String, topK: Int = 5) = repository.searchKnowledge(query, topK)
    suspend fun invokeToolForMiniApp(toolName: String, args: JsonObject): String =
        repository.invokeToolForMiniApp(toolName, args, generationManager.approvalBroker)

    fun saveCustomTheme(
        existingId: String?, slug: String, name: String, isDark: Boolean, tokens: CustomThemeTokens,
        bubbleCornerDp: Int, fontStyle: String, chatBackgroundPath: String, chatBackgroundAlpha: Float, activate: Boolean
    ) = launchAction("保存主题失败。", { t -> notify("已保存主题「${t.name}」${if (activate) "并启用" else ""}") }) {
        repository.saveCustomTheme(existingId, slug, name, isDark, tokens, bubbleCornerDp, fontStyle, chatBackgroundPath, chatBackgroundAlpha, activate)
    }

    fun selectCustomTheme(themeId: String) {
        repository.selectCustomTheme(themeId)
        notify(if (themeId.isBlank()) "已切回内置默认园林主题。" else "已切换为自定义主题。")
    }

    fun deleteCustomTheme(id: String) =
        launchAction("删除主题失败。", { notify("已删除自定义主题。") }) { repository.deleteCustomTheme(id) }

    fun exportWorkshopPackBytes(packName: String, onReady: (ByteArray) -> Unit) =
        launchAction("导出扩展包失败。", onReady) { repository.exportWorkshopPackZip(packName) }

    fun importWorkshopPackBytes(bytes: ByteArray) = launchAction("导入扩展包失败。", { p: ParsedQiYiPack ->
        val missing = p.manifest.requiredSecrets.filter { !repository.hasVaultSecretValue(it) }
        val secNote = if (missing.isNotEmpty()) "；请到凭据库补充：${missing.joinToString()}" else ""
        notify("已导入扩展包：技能 ${p.skills.size}、HTTP 工具 ${p.httpTools.size}、小应用 ${p.miniApps.size}、主题 ${p.themes.size}$secNote")
    }) { repository.importWorkshopPackZip(bytes) }

    fun scanAuthorizedDirectoriesForWorkshop(appContext: Context) =
        launchAction("扫描工坊目录失败。", { msg -> notify(msg) }) { repository.scanAuthorizedDirectoriesForWorkshop(appContext) }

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
        maxAgentRounds: Int? = null, criticEnabled: Boolean? = null,
        backgroundTasksEnabled: Boolean? = null, autoCompactContext: Boolean? = null
    ) = launchAction("更新 Agent 配置失败。") {
        repository.setAgentTuningSettings(maxAgentRounds, criticEnabled, backgroundTasksEnabled, autoCompactContext)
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

    fun observeSshConversationMessages(convId: String): kotlinx.coroutines.flow.Flow<List<MessageEntity>> =
        repository.observeMessages(convId)

    fun observeConversationVersionSummaries(convId: String): kotlinx.coroutines.flow.Flow<Map<Long, MessageVersionSummary>> =
        repository.observeMessageVersionSummaries(convId)

    private fun launchSshOpsTurn(
        userText: String,
        subjectLabel: String,
        failLabel: String,
        onFeedback: ((String) -> Unit)?,
        ensureConv: suspend (personaId: String) -> String,
        buildTurnNote: () -> String
    ) {
        val clean = userText.trim()
        if (clean.isEmpty()) return
        val emitMsg: (String) -> Unit = { m -> onFeedback?.invoke(m); notify(m) }
        viewModelScope.launch {
            runCatching {
                val persona = repository.getActiveOrDefaultPersona()
                require(repository.effectiveModelFor(persona).isNotBlank()) { "请先在「设置」中配置默认模型 ID 与 API Key。" }
                val convId = ensureConv(persona.id)
                if (generationManager.isGenerating(convId)) {
                    emitMsg("${subjectLabel}正在回复中，请稍候或先停止生成。")
                    return@launch
                }
                repository.saveUserMessage(convId, clean)
                val started = generationManager.startResponderQueue(
                    convId = convId,
                    responderIds = listOf(persona.id),
                    latestQuery = clean,
                    isGroupChat = false,
                    turnContextNote = buildTurnNote()
                )
                if (!started) emitMsg("${subjectLabel}忙碌，未开始新回复。")
            }.onFailure { emitMsg(it.message ?: failLabel) }
        }
    }

    fun sendSshAgentMessage(
        host: com.qiyi.companion.data.ssh.SshHostProfile,
        userText: String,
        metricsSummary: String = "",
        recentManualLogs: String = "",
        onFeedback: ((String) -> Unit)? = null
    ) = launchSshOpsTurn(
        userText = userText,
        subjectLabel = "当前主机 AI ",
        failLabel = "启动 SSH AI 运维失败。",
        onFeedback = onFeedback,
        ensureConv = { repository.ensureSshOpsConversation(host, it) },
        buildTurnNote = {
            com.qiyi.companion.data.ssh.SshContextPrompt.buildSingleHostTurnContext(
                host = host, metricsSummary = metricsSummary, recentManualLogs = recentManualLogs
            )
        }
    )

    fun sendSshMultiHostAgentMessage(
        hosts: List<com.qiyi.companion.data.ssh.SshHostProfile>,
        userText: String,
        metricsSummaryByHost: Map<String, String> = emptyMap(),
        onFeedback: ((String) -> Unit)? = null
    ) = launchSshOpsTurn(
        userText = userText,
        subjectLabel = "跨主机 AI 运维",
        failLabel = "启动跨主机 AI 运维失败。",
        onFeedback = onFeedback,
        ensureConv = { repository.ensureSshMultiHostConversation(it) },
        buildTurnNote = {
            com.qiyi.companion.data.ssh.SshContextPrompt.buildMultiHostTurnContext(
                hosts = hosts, metricsSummaryByHost = metricsSummaryByHost
            )
        }
    )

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
        launchAction("归档运维记录失败。", { doc -> notify("已归档至书阁：《${doc.title}》（${doc.chunkCount} 切片）") }) {
            val md = com.qiyi.companion.data.ssh.SshCommandHistoryStore.buildMarkdownArchive(
                hostAlias = host.alias,
                hostEndpoint = "${host.username}@${host.host}:${host.port}",
                records = records.take(60)
            )
            val dateStr = com.qiyi.companion.data.diary.DiaryJournalStore.dateKeyFor()
            repository.importKnowledgeDocument("SSH 运维复盘 · ${host.alias} ($dateStr)", md, sourceName = "ssh_ops_archive")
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
        runAction("保存 SSH 主机失败。", { saved -> notify("已保存 SSH 主机「${saved.alias}」"); onSaved() }) {
            store.saveHost(id, alias, host, port, username, authType, tags, note, password, privateKey, passphrase)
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

    private suspend fun <T> withSshEngine(block: suspend (com.qiyi.companion.data.ssh.SshClientEngine) -> T): Result<T> {
        val engine = repository.sshClientEngine ?: return Result.failure(IllegalStateException("SSH 引擎未初始化。"))
        return runCatching { block(engine) }
    }

    suspend fun execSshCommand(profile: com.qiyi.companion.data.ssh.SshHostProfile, command: String): Result<com.qiyi.companion.data.ssh.SshExecResult> {
        val (risk, _) = com.qiyi.companion.data.ssh.SshClientEngine.classifyCommand(command)
        return withSshEngine { it.execCommand(profile, command) }.onSuccess { res ->
            repository.sshCommandHistoryStore?.record(
                profile.id, profile.alias, res.command, "manual", risk, res.exitCode, res.durationMs, res.stdout, res.stderr
            )
        }
    }

    suspend fun collectSshHostHealth(profile: com.qiyi.companion.data.ssh.SshHostProfile): Result<com.qiyi.companion.data.ssh.SshExecResult> =
        withSshEngine { it.collectHostHealth(profile) }.onSuccess { res ->
            repository.sshCommandHistoryStore?.record(
                profile.id, profile.alias, "[一键健康巡检]", "manual",
                com.qiyi.companion.data.ssh.SshCommandRisk.SAFE, res.exitCode, res.durationMs, res.stdout, res.stderr
            )
        }

    suspend fun fetchSshHostMetrics(profile: com.qiyi.companion.data.ssh.SshHostProfile): Result<com.qiyi.companion.data.ssh.SshHostMetrics> =
        withSshEngine { it.fetchHostMetrics(profile) }

    suspend fun readSshRemoteFile(profile: com.qiyi.companion.data.ssh.SshHostProfile, remotePath: String): Result<String> =
        withSshEngine { it.readRemoteFile(profile, remotePath) }

    // --- 流光日记 / 每日回响 (v1.6.0) ---
    val diaryEntries: StateFlow<List<com.qiyi.companion.data.diary.DiaryEntry>> =
        repository.diaryJournalStore?.entries ?: MutableStateFlow(emptyList())

    private val _isGeneratingDiary = MutableStateFlow(false)
    val isGeneratingDiary: StateFlow<Boolean> = _isGeneratingDiary.asStateFlow()

    fun generateDailyEcho(dateKey: String = com.qiyi.companion.data.diary.DiaryJournalStore.dateKeyFor()) =
        launchBusy(_isGeneratingDiary, "生成流光日记失败。", onSuccess = { entry ->
            notify("已生成「${entry.title}」")
        }) { repository.generateDailyEcho(dateKey) }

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

    fun generateFlashcardsFromDocument(docId: String) =
        launchBusy(_isGeneratingFlashcards, "生成闪卡失败。", onSuccess = { count ->
            notify(if (count > 0) "已从文档生成 $count 张复习闪卡！" else "未产生新的不重复闪卡。")
        }) { repository.generateFlashcardsFromDocument(docId) }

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

    fun getSavedLanSyncToken(): String =
        repository.lanSyncEngine?.getSavedPairingToken().orEmpty()

    fun saveLanSyncToken(token: String) {
        repository.lanSyncEngine?.savePairingToken(token)
    }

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

    // --- 应用内版本更新 (In-App Update) ---
    fun currentAppVersionName(): String = updateManager?.currentVersionName ?: com.qiyi.companion.BuildConfig.VERSION_NAME
    fun currentAppVersionCode(): Long = updateManager?.currentVersionCode ?: com.qiyi.companion.BuildConfig.VERSION_CODE.toLong()
    fun currentUpdateChannel(): String = updateManager?.updateChannel ?: com.qiyi.companion.BuildConfig.UPDATE_CHANNEL
    fun defaultUpdateManifestUrl(): String = updateManager?.defaultManifestUrl ?: com.qiyi.companion.BuildConfig.DEFAULT_UPDATE_MANIFEST_URL
    fun isUpdateSourceConfigured(): Boolean = updateManager?.isUpdateSourceConfigured() ?: false
    fun hasBuiltInUpdateToken(): Boolean = updateManager?.hasBuiltInUpdateToken() ?: false

    fun checkForAppUpdate(manual: Boolean = true) {
        updateManager?.checkForUpdate(manual)
    }

    fun startAppUpdateDownload(background: Boolean = false) {
        updateManager?.startDownload(background)
    }

    fun moveAppUpdateToBackground() {
        updateManager?.moveToBackground()
    }

    fun bringAppUpdateToForeground() {
        updateManager?.bringToForeground()
    }

    fun cancelAppUpdateDownload() {
        updateManager?.cancelDownload()
    }

    fun ignoreAppUpdate() {
        updateManager?.ignoreCurrentUpdate()
    }

    fun dismissAppUpdateDialog() {
        updateManager?.dismissDialog()
    }

    fun canRequestPackageInstalls(): Boolean =
        updateManager?.canRequestPackageInstalls() ?: false

    fun createUnknownSourcesSettingsIntent(): Intent? =
        updateManager?.createUnknownSourcesSettingsIntent()

    fun createInstallApkIntent(apkFile: File): Intent? =
        updateManager?.createInstallApkIntent(apkFile)

    fun setAppUpdateSettings(
        autoCheckUpdates: Boolean? = null,
        customManifestUrl: String? = null,
        newAccessToken: String? = null,
        clearAccessToken: Boolean = false
    ) {
        updateManager?.updateSettings(
            autoCheckUpdates = autoCheckUpdates,
            customManifestUrl = customManifestUrl,
            newAccessToken = newAccessToken,
            clearAccessToken = clearAccessToken
        )
    }

    fun notify(message: String) {
        _notices.tryEmit(message)
    }

    override fun onCleared() {
        cloudTtsPlayer.purgeCache()
        super.onCleared()
    }

    companion object {
        fun factory(
            repository: QiYiRepository,
            musicPlayer: MusicPlayerController,
            generationManager: ChatGenerationManager,
            updateManager: AppUpdateManager? = null
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return QiYiViewModel(repository, musicPlayer, generationManager, updateManager) as T
                }
            }
    }
}
