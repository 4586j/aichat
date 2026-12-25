package com.qiyi.companion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.qiyi.companion.data.agent.overlay.QiYiFloatingOrbService
import com.qiyi.companion.data.document.ChatAttachmentResult
import com.qiyi.companion.data.document.DocumentTextExtractor
import com.qiyi.companion.data.media.AvatarImageHelper
import com.qiyi.companion.data.workshop.MiniAppManager
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qiyi.companion.data.db.MiniAppEntity
import com.qiyi.companion.data.media.MusicPlaybackState
import com.qiyi.companion.data.update.AppUpdateState
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.onboarding.OnboardingWizardDialog
import com.qiyi.companion.ui.screens.AppUpdateDialog
import com.qiyi.companion.ui.screens.AppUpdateStatusBanner
import com.qiyi.companion.ui.screens.ChatScreen
import com.qiyi.companion.ui.screens.CreateGroupChatDialog
import com.qiyi.companion.ui.screens.HiddenVaultDialog
import com.qiyi.companion.ui.screens.HistoryDrawerContent
import com.qiyi.companion.ui.screens.LibraryScreen
import com.qiyi.companion.ui.screens.MailDraftSheet
import com.qiyi.companion.ui.screens.MiniAppRunnerDialog
import com.qiyi.companion.ui.screens.MusicAndStickerSheet
import com.qiyi.companion.ui.screens.PersonasScreen
import com.qiyi.companion.ui.screens.SettingsScreen
import com.qiyi.companion.ui.screens.SshOpsDialog
import com.qiyi.companion.ui.screens.UsageSheet
import com.qiyi.companion.ui.screens.WorkshopScreen
import com.qiyi.companion.ui.theme.IosSquircleShape
import com.qiyi.companion.ui.theme.LiquidGlassSegmentedControl
import com.qiyi.companion.ui.theme.LiquidGlassSurface
import com.qiyi.companion.ui.theme.LocalGardenColors
import com.qiyi.companion.ui.theme.QiYiGardenTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface IncomingSharePayload {
    data class TextOrUrl(val text: String, val url: String?) : IncomingSharePayload
    data class ImageUri(val uri: Uri) : IncomingSharePayload
    data class MultipleImages(val uris: List<Uri>) : IncomingSharePayload
    data class AudioUri(val uri: Uri) : IncomingSharePayload
    data class DocumentUri(val uri: Uri) : IncomingSharePayload
}

class MainActivity : ComponentActivity() {
    private val pendingMiniAppSlug = MutableStateFlow<String?>(null)
    private val pendingSharePayload = MutableStateFlow<IncomingSharePayload?>(null)
    private val pendingLaunchTab = MutableStateFlow<Int?>(null)
    private val pendingVoiceTrigger = MutableStateFlow(0)
    private val pendingOpenUpdateDialog = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeLaunchIntent(intent)
        val app = application as QiYiApplication
        setContent {
            val viewModel: QiYiViewModel = viewModel(
                factory = QiYiViewModel.factory(
                    app.repository,
                    app.musicPlayer,
                    app.generationManager,
                    app.appUpdateManager
                )
            )
            androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                viewModel.flushDrafts()
            }
            val launchSlug by pendingMiniAppSlug.collectAsStateWithLifecycle()
            val sharePayload by pendingSharePayload.collectAsStateWithLifecycle()
            val launchTab by pendingLaunchTab.collectAsStateWithLifecycle()
            val voiceTrigger by pendingVoiceTrigger.collectAsStateWithLifecycle()
            val openUpdateDialog by pendingOpenUpdateDialog.collectAsStateWithLifecycle()
            QiYiAppRoot(
                viewModel = viewModel,
                launchMiniAppSlug = launchSlug,
                onConsumeLaunchMiniApp = { pendingMiniAppSlug.value = null },
                incomingShare = sharePayload,
                onConsumeIncomingShare = { pendingSharePayload.value = null },
                launchTab = launchTab,
                onConsumeLaunchTab = { pendingLaunchTab.value = null },
                voiceTriggerToken = voiceTrigger,
                openUpdateDialogTrigger = openUpdateDialog,
                onConsumeOpenUpdateDialog = { pendingOpenUpdateDialog.value = false }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeLaunchIntent(intent)
    }

    @Suppress("DEPRECATION")
    private fun consumeLaunchIntent(intent: Intent?) {
        if (intent == null) return
        val slug = intent.getStringExtra(EXTRA_LAUNCH_MINIAPP_SLUG)?.trim().orEmpty()
        if (slug.isNotEmpty()) {
            pendingMiniAppSlug.value = slug
        }
        val tab = intent.getIntExtra(EXTRA_LAUNCH_TAB, -1)
        if (tab in 0..4) {
            pendingLaunchTab.value = tab
        }
        if (intent.getBooleanExtra(EXTRA_LAUNCH_VOICE_INPUT, false)) {
            pendingLaunchTab.value = 0
            pendingVoiceTrigger.value = pendingVoiceTrigger.value + 1
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_UPDATE_DIALOG, false)) {
            pendingOpenUpdateDialog.value = true
        }
        if (intent.action == Intent.ACTION_SEND) {
            val mime = intent.type.orEmpty().lowercase()
            if (mime.startsWith("text/")) {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                if (sharedText.isNotEmpty()) {
                    pendingSharePayload.value = IncomingSharePayload.TextOrUrl(
                        text = sharedText,
                        url = extractFirstHttpUrl(sharedText)
                    )
                }
            } else {
                val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (streamUri != null) {
                    pendingSharePayload.value = when {
                        mime.startsWith("image/") -> IncomingSharePayload.ImageUri(streamUri)
                        mime.startsWith("audio/") -> IncomingSharePayload.AudioUri(streamUri)
                        else -> IncomingSharePayload.DocumentUri(streamUri)
                    }
                }
            }
        } else if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val mime = intent.type.orEmpty().lowercase()
            if (mime.startsWith("image/")) {
                val uris: List<Uri> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                } else {
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                }.take(6)
                if (uris.isNotEmpty()) {
                    pendingSharePayload.value = if (uris.size == 1) {
                        IncomingSharePayload.ImageUri(uris.first())
                    } else {
                        IncomingSharePayload.MultipleImages(uris)
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_LAUNCH_MINIAPP_SLUG = "launch_miniapp_slug"
        const val EXTRA_LAUNCH_TAB = "launch_tab"
        const val EXTRA_LAUNCH_VOICE_INPUT = "launch_voice_input"
        const val EXTRA_OPEN_UPDATE_DIALOG = "open_update_dialog"

        private val HTTP_URL_REGEX = Regex("""https?://[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+""", RegexOption.IGNORE_CASE)

        fun extractFirstHttpUrl(raw: String): String? =
            HTTP_URL_REGEX.find(raw)?.value?.trimEnd(')', ']', '>', ',', '.', ';', '!', '?')
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QiYiAppRoot(
    viewModel: QiYiViewModel,
    launchMiniAppSlug: String? = null,
    onConsumeLaunchMiniApp: () -> Unit = {},
    incomingShare: IncomingSharePayload? = null,
    onConsumeIncomingShare: () -> Unit = {},
    launchTab: Int? = null,
    onConsumeLaunchTab: () -> Unit = {},
    voiceTriggerToken: Int = 0,
    openUpdateDialogTrigger: Boolean = false,
    onConsumeOpenUpdateDialog: () -> Unit = {}
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val activeCustomTheme by viewModel.activeCustomTheme.collectAsStateWithLifecycle()
    val miniApps by viewModel.miniApps.collectAsStateWithLifecycle()
    val personas by viewModel.personas.collectAsStateWithLifecycle()
    val unlockedVaults by viewModel.unlockedVaults.collectAsStateWithLifecycle()
    val musicState by viewModel.musicState.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var activeMiniApp by remember { mutableStateOf<MiniAppEntity?>(null) }
    var showMusicSheet by remember { mutableStateOf(false) }
    var showUsageSheet by remember { mutableStateOf(false) }
    var showMailSheet by remember { mutableStateOf(false) }
    var showGroupDialog by remember { mutableStateOf(false) }
    var showHiddenVaultDialog by remember { mutableStateOf(false) }
    var showSshFromDrawer by remember { mutableStateOf(false) }
    var drawerSshHostId by remember { mutableStateOf<String?>(null) }
    var mailInitialBody by remember { mutableStateOf("") }
    var mailInitialSubject by remember { mutableStateOf("") }
    var pendingExportMd by remember { mutableStateOf<String?>(null) }
    var pendingInstallApk by remember { mutableStateOf<java.io.File?>(null) }
    var showUnknownSourcesDialog by remember { mutableStateOf(false) }

    fun triggerApkInstall(apkFile: java.io.File) {
        if (!apkFile.isFile) {
            viewModel.notify("安装包缓存已失效，请重新下载更新。")
            viewModel.checkForAppUpdate(manual = true)
            return
        }
        if (!viewModel.canRequestPackageInstalls()) {
            pendingInstallApk = apkFile
            showUnknownSourcesDialog = true
            return
        }
        val intent = viewModel.createInstallApkIntent(apkFile) ?: return
        runCatching { context.startActivity(intent) }
            .onFailure { viewModel.notify("无法唤起系统安装器：${it.message ?: "未知错误"}") }
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val apk = pendingInstallApk
        if (apk != null && viewModel.canRequestPackageInstalls()) {
            pendingInstallApk = null
            triggerApkInstall(apk)
        } else if (apk != null) {
            viewModel.notify("尚未开启「允许安装未知应用」权限，开启后再点立即安装即可。")
        }
    }

    val exportMdLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        val md = pendingExportMd
        pendingExportMd = null
        if (uri == null || md == null) return@rememberLauncherForActivityResult
        coroutineScope.launch(Dispatchers.IO) {
            val result = runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(md) }
                    ?: throw IllegalStateException("无法写入 Markdown 文件。")
            }
            withContext(Dispatchers.Main) {
                result.onSuccess {
                    viewModel.notify("对话已导出为 Markdown 文件。")
                }.onFailure {
                    viewModel.notify(it.message ?: "导出对话失败。")
                }
            }
        }
    }

    val tabs = remember { listOf("对话", "人设", "书阁", "工坊", "设置") }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* optional grant for status-bar media & background reply notifications */ }

    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(4_000L)
        viewModel.markAppLaunchHealthy()
    }

    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(3_500L)
        viewModel.checkForAppUpdate(manual = false)
    }

    LaunchedEffect(openUpdateDialogTrigger) {
        if (openUpdateDialogTrigger) {
            viewModel.bringAppUpdateToForeground()
            onConsumeOpenUpdateDialog()
        }
    }

    LaunchedEffect(updateState) {
        val current = updateState
        if (current is AppUpdateState.UpToDate && current.manual) {
            viewModel.notify("当前已是最新版本（v${current.currentVersionName} · #${current.currentVersionCode}）。")
            viewModel.dismissAppUpdateDialog()
        }
    }

    LaunchedEffect(launchMiniAppSlug, miniApps) {
        val targetSlug = launchMiniAppSlug?.trim().orEmpty()
        if (targetSlug.isNotEmpty() && miniApps.isNotEmpty()) {
            val found = miniApps.firstOrNull { it.slug.equals(targetSlug, ignoreCase = true) }
            if (found != null) {
                activeMiniApp = found
            } else {
                viewModel.notify("未找到快捷方式对应的小应用「$targetSlug」。")
            }
            onConsumeLaunchMiniApp()
        }
    }

    val streamingByConv by viewModel.streamingByConversation.collectAsStateWithLifecycle()
    val scheduledTasks by viewModel.scheduledTasks.collectAsStateWithLifecycle()
    var notificationPrompted by rememberSaveable { mutableStateOf(false) }

    // Defer POST_NOTIFICATIONS prompt until background generation or scheduled tasks are actually active
    LaunchedEffect(streamingByConv.isNotEmpty(), settings.backgroundTasksEnabled, scheduledTasks.size, settings.onboardingCompleted) {
        if (notificationPrompted) return@LaunchedEffect
        val needsNotification = streamingByConv.isNotEmpty() ||
            (settings.onboardingCompleted && settings.backgroundTasksEnabled && scheduledTasks.any { it.enabled })
        if (!needsNotification) return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPrompted = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(launchTab) {
        val targetTab = launchTab ?: return@LaunchedEffect
        selectedTab = targetTab.coerceIn(0, 4)
        onConsumeLaunchTab()
    }

    LaunchedEffect(Unit) {
        viewModel.notices.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(settings.floatingOrbEnabled) {
        if (settings.floatingOrbEnabled) {
            if (Settings.canDrawOverlays(context)) {
                QiYiFloatingOrbService.start(context)
            } else {
                viewModel.setDeviceAgentSettings(floatingOrbEnabled = false)
            }
        }
    }

    val baseDensity = LocalDensity.current
    val fontScaleMultiplier = when (settings.fontScalePreset) {
        "compact" -> 0.90f
        "large" -> 1.14f
        else -> 1.00f
    }

    CompositionLocalProvider(
        LocalDensity provides Density(
            density = baseDensity.density,
            fontScale = baseDensity.fontScale * fontScaleMultiplier
        )
    ) {
        QiYiGardenTheme(
            themeMode = settings.themeMode,
            customTheme = activeCustomTheme,
            safeMode = settings.safeModeActive
        ) {
        val garden = LocalGardenColors.current

        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                ModalDrawerSheet(
                    drawerShape = RoundedCornerShape(topEnd = 26.dp, bottomEnd = 26.dp),
                    drawerContainerColor = garden.paperCard,
                    drawerContentColor = garden.text,
                    modifier = Modifier.width(304.dp)
                ) {
                    HistoryDrawerContent(
                        viewModel = viewModel,
                        onSelectConversationDone = {
                            selectedTab = 0
                            coroutineScope.launch { drawerState.close() }
                        },
                        onCreateGroupChat = {
                            selectedTab = 0
                            showGroupDialog = true
                        },
                        onCloseDrawer = {
                            coroutineScope.launch { drawerState.close() }
                        },
                        onOpenSshHost = { hostId ->
                            drawerSshHostId = hostId
                            showSshFromDrawer = true
                        }
                    )
                }
            }
        ) {
            Scaffold(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = {
                    SnackbarHost(snackbarHostState) { data ->
                        Snackbar(
                            snackbarData = data,
                            shape = IosSquircleShape(18.dp),
                            containerColor = garden.paperCard,
                            contentColor = garden.ink,
                            actionColor = garden.bamboo
                        )
                    }
                },
                topBar = {
                    GardenTopNavBar(
                        tabs = tabs,
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it },
                        onOpenHistoryDrawer = { coroutineScope.launch { drawerState.open() } },
                        musicState = musicState,
                        onToggleMusic = { viewModel.togglePlayPause() },
                        onOpenMusicSheet = { showMusicSheet = true },
                        onOpenUsage = { showUsageSheet = true },
                        onOpenMail = {
                            mailInitialSubject = ""
                            mailInitialBody = ""
                            showMailSheet = true
                        },
                        onExportChat = {
                            viewModel.exportActiveConversationMarkdown { fileName, md ->
                                pendingExportMd = md
                                exportMdLauncher.launch(fileName)
                            }
                        },
                        onNewChat = {
                            selectedTab = 0
                            viewModel.startNewConversation()
                        },
                        unlockedVaultCount = unlockedVaults.size,
                        onOpenHiddenVault = { showHiddenVaultDialog = true }
                    )
                }
            ) { innerPadding ->
                Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                    if (settings.safeModeActive) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            shape = IosSquircleShape(14.dp),
                            color = garden.cinnabarSoft,
                            border = BorderStroke(1.dp, garden.cinnabar)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "安全模式已启用：检测到连续异常启动，已暂停自定义主题与扩展加载。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.cinnabarDark,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "退出",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = garden.bamboo,
                                    modifier = Modifier
                                        .clickable { viewModel.exitSafeMode() }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    AppUpdateStatusBanner(
                        state = updateState,
                        onOpenDialog = { viewModel.bringAppUpdateToForeground() },
                        onInstallApk = ::triggerApkInstall
                    )
                    val tabStateHolder = rememberSaveableStateHolder()
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        tabStateHolder.SaveableStateProvider(key = selectedTab) {
                            when (selectedTab) {
                                0 -> ChatScreen(
                                    viewModel = viewModel,
                                    onWriteAsMail = { subject, body ->
                                        mailInitialSubject = subject
                                        mailInitialBody = body
                                        showMailSheet = true
                                    },
                                    onOpenGroupDialog = { showGroupDialog = true },
                                    onOpenMiniApp = { slug ->
                                        val found = miniApps.firstOrNull { it.slug.equals(slug, ignoreCase = true) }
                                        if (found != null) {
                                            activeMiniApp = found
                                        } else {
                                            viewModel.notify("未找到小应用「$slug」，可前往「工坊」查看。")
                                        }
                                    },
                                    voiceTriggerToken = voiceTriggerToken,
                                    modifier = Modifier.fillMaxSize()
                                )
                                1 -> PersonasScreen(
                                    viewModel = viewModel,
                                    onOpenChat = { selectedTab = 0 },
                                    modifier = Modifier.fillMaxSize()
                                )
                                2 -> LibraryScreen(
                                    viewModel = viewModel,
                                    modifier = Modifier.fillMaxSize()
                                )
                                3 -> WorkshopScreen(
                                    viewModel = viewModel,
                                    onOpenMiniApp = { activeMiniApp = it },
                                    modifier = Modifier.fillMaxSize()
                                )
                                else -> SettingsScreen(
                                    viewModel = viewModel,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }
        }

        activeMiniApp?.let { appToRun ->
            MiniAppRunnerDialog(
                miniApp = appToRun,
                viewModel = viewModel,
                onDismiss = { activeMiniApp = null },
                onRequestAiFix = { brokenApp, errors ->
                    activeMiniApp = null
                    selectedTab = 0
                    val fixPrompt = MiniAppManager.formatRuntimeErrorsForAiFix(
                        appName = brokenApp.name,
                        appSlug = brokenApp.slug,
                        errors = errors
                    )
                    viewModel.sendMessage(fixPrompt)
                }
            )
        }

        if (showMusicSheet) {
            val musicSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showMusicSheet = false },
                sheetState = musicSheetState,
                containerColor = garden.paperCard
            ) {
                MusicAndStickerSheet(viewModel = viewModel)
            }
        }

        if (showUsageSheet) {
            ModalBottomSheet(
                onDismissRequest = { showUsageSheet = false },
                containerColor = garden.paperCard
            ) {
                UsageSheet(viewModel = viewModel)
            }
        }

        if (showMailSheet) {
            ModalBottomSheet(
                onDismissRequest = { showMailSheet = false },
                containerColor = garden.paperCard
            ) {
                MailDraftSheet(
                    viewModel = viewModel,
                    initialBody = mailInitialBody,
                    initialSubject = mailInitialSubject
                )
            }
        }

        if (showGroupDialog) {
            CreateGroupChatDialog(
                personas = personas.filterNot { viewModel.isVaultPersona(it.id) },
                onDismiss = { showGroupDialog = false },
                onCreate = { selectedIds, title ->
                    showGroupDialog = false
                    selectedTab = 0
                    viewModel.createGroupConversation(selectedIds, title)
                }
            )
        }

        if (showHiddenVaultDialog) {
            HiddenVaultDialog(
                viewModel = viewModel,
                onDismiss = { showHiddenVaultDialog = false },
                onEnterPersonaChat = { personaId ->
                    showHiddenVaultDialog = false
                    viewModel.selectPersona(personaId)
                    selectedTab = 0
                },
                onOpenVaultKnowledge = { slotId ->
                    showHiddenVaultDialog = false
                    viewModel.setKnowledgeVaultScope(slotId)
                    selectedTab = 2
                }
            )
        }

        if (showSshFromDrawer) {
            SshOpsDialog(
                viewModel = viewModel,
                initialHostId = drawerSshHostId,
                onDismiss = { showSshFromDrawer = false }
            )
        }

        val shouldShowFirstRunOnboarding = !settings.onboardingCompleted &&
            settings.defaultModel.isBlank() &&
            !settings.hasApiKey &&
            personas.isNotEmpty()
        if (shouldShowFirstRunOnboarding) {
            OnboardingWizardDialog(
                viewModel = viewModel,
                personas = personas,
                onFinish = {}
            )
        }

        AppUpdateDialog(
            state = updateState,
            currentVersionName = viewModel.currentAppVersionName(),
            currentVersionCode = viewModel.currentAppVersionCode(),
            onStartDownload = { bg -> viewModel.startAppUpdateDownload(background = bg) },
            onMoveToBackground = { viewModel.moveAppUpdateToBackground() },
            onCancelDownload = { viewModel.cancelAppUpdateDownload() },
            onIgnoreVersion = { viewModel.ignoreAppUpdate() },
            onDismiss = { viewModel.dismissAppUpdateDialog() },
            onInstallApk = ::triggerApkInstall
        )

        if (showUnknownSourcesDialog) {
            AlertDialog(
                onDismissRequest = {
                    showUnknownSourcesDialog = false
                    pendingInstallApk = null
                },
                containerColor = garden.paperCard,
                title = {
                    Text(
                        text = "需要授权「安装未知应用」",
                        style = MaterialTheme.typography.titleSmall,
                        color = garden.ink
                    )
                },
                text = {
                    Text(
                        text = "新版本安装包已通过 SHA-256 与同源签名校验。Android 系统要求首次应用内升级前开启「允许来自此来源的应用」，开启后返回栖忆将自动继续安装。",
                        style = MaterialTheme.typography.bodySmall,
                        color = garden.text
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showUnknownSourcesDialog = false
                            val settingsIntent = viewModel.createUnknownSourcesSettingsIntent()
                            if (settingsIntent != null) {
                                runCatching { unknownSourcesLauncher.launch(settingsIntent) }
                                    .onFailure { viewModel.notify("无法打开系统权限设置页，请手动在系统设置中开启。") }
                            }
                        }
                    ) {
                        Text("去开启")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showUnknownSourcesDialog = false
                            pendingInstallApk = null
                        }
                    ) {
                        Text("取消", color = garden.muted)
                    }
                }
            )
        }

        incomingShare?.let { payload ->
            val previewDesc = when (payload) {
                is IncomingSharePayload.TextOrUrl -> if (payload.url != null) {
                    "检测到分享链接/文字：\n${payload.text.take(180)}"
                } else {
                    "检测到分享文本：\n${payload.text.take(180)}"
                }
                is IncomingSharePayload.ImageUri -> "检测到一张外部分享的图片，可发送给 AI 识别或提问。"
                is IncomingSharePayload.MultipleImages -> "检测到 ${payload.uris.size} 张外部分享的图片（单次最多 6 张），可批量挂载为对话附件供 AI 识别。"
                is IncomingSharePayload.AudioUri -> "检测到一段外部分享的音频文件，将通过「语音转文字 (STT)」转为文字后填入对话或收录入书阁。"
                is IncomingSharePayload.DocumentUri -> "检测到外部分享的文档，可作为对话附件或直接收录进「书阁」知识库。"
            }
            val canImportToLibrary = payload !is IncomingSharePayload.ImageUri && payload !is IncomingSharePayload.MultipleImages

            fun copySharedAudioToTempFile(uri: Uri): java.io.File {
                val dir = java.io.File(context.cacheDir, "voice_recordings").apply { mkdirs() }
                val rawName = AvatarImageHelper.queryDisplayName(context, uri, "shared_audio.m4a")
                val ext = rawName.substringAfterLast('.', "m4a").lowercase().takeIf { it.length in 2..5 } ?: "m4a"
                val outFile = java.io.File(dir, "shared_${System.currentTimeMillis()}.$ext")
                val maxBytes = 25L * 1024L * 1024L
                context.contentResolver.openInputStream(uri)?.use { input ->
                    outFile.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            require(total <= maxBytes) { "音频文件超过 25MB 上限。" }
                            out.write(buf, 0, n)
                        }
                    }
                } ?: throw IllegalStateException("无法读取分享的音频文件。")
                return outFile
            }

            AlertDialog(
                onDismissRequest = onConsumeIncomingShare,
                containerColor = garden.paperCard,
                title = { Text("收到外部分享内容", style = MaterialTheme.typography.titleSmall, color = garden.ink) },
                text = { Text(previewDesc, style = MaterialTheme.typography.bodySmall, color = garden.text) },
                confirmButton = {
                    Button(
                        onClick = {
                            onConsumeIncomingShare()
                            val targetDraft = viewModel.currentDraftScopeKey()
                            selectedTab = 0
                            when (payload) {
                                is IncomingSharePayload.TextOrUrl -> {
                                    viewModel.updateDraftText(payload.text, targetDraft)
                                    viewModel.notify("已填入对话草稿箱，可补充提问后发送。")
                                }
                                is IncomingSharePayload.ImageUri -> {
                                    coroutineScope.launch(Dispatchers.IO) {
                                        val res = runCatching { AvatarImageHelper.encodeChatImageFromUri(context, payload.uri, maxDim = 1280) }
                                        withContext(Dispatchers.Main) {
                                            res.onSuccess { (imgName, dataUri, localPath) ->
                                                viewModel.addDraftImage(imgName, dataUri, localPath, targetDraft)
                                                viewModel.notify("已将分享图片添加为对话附件。")
                                            }.onFailure { viewModel.notify(it.message ?: "读取分享图片失败。") }
                                        }
                                    }
                                }
                                is IncomingSharePayload.MultipleImages -> {
                                    coroutineScope.launch(Dispatchers.IO) {
                                        var okCount = 0
                                        for (u in payload.uris) {
                                            val encoded = runCatching { AvatarImageHelper.encodeChatImageFromUri(context, u, maxDim = 1280) }.getOrNull()
                                            if (encoded != null) {
                                                withContext(Dispatchers.Main) {
                                                    viewModel.addDraftImage(encoded.first, encoded.second, encoded.third, targetDraft)
                                                }
                                                okCount++
                                            }
                                        }
                                        withContext(Dispatchers.Main) {
                                            viewModel.notify(if (okCount > 0) "已批量添加 $okCount 张分享图片为对话附件。" else "读取分享图片失败。")
                                        }
                                    }
                                }
                                is IncomingSharePayload.AudioUri -> {
                                    if (settings.sttModel.isBlank()) {
                                        viewModel.notify("请先在「设置 → 语音转文字 (STT)」配置转写模型（如 SenseVoiceSmall / whisper-1）。")
                                        return@Button
                                    }
                                    viewModel.notify("正在转写分享的音频文件…")
                                    coroutineScope.launch(Dispatchers.IO) {
                                        val res = runCatching {
                                            val f = copySharedAudioToTempFile(payload.uri)
                                            viewModel.transcribeRecordedAudio(f).getOrThrow()
                                        }
                                        withContext(Dispatchers.Main) {
                                            res.onSuccess { text ->
                                                if (text.isNotBlank()) {
                                                    viewModel.updateDraftText(text, targetDraft)
                                                    viewModel.notify("音频转写完成，已填入对话草稿箱。")
                                                } else {
                                                    viewModel.notify("未从音频中识别出有效文字。")
                                                }
                                            }.onFailure { viewModel.notify(it.message ?: "音频转写失败。") }
                                        }
                                    }
                                }
                                is IncomingSharePayload.DocumentUri -> {
                                    coroutineScope.launch(Dispatchers.IO) {
                                        val res = runCatching { DocumentTextExtractor.extractForChatAttachment(context, payload.uri, maxChars = 24_000) }
                                        withContext(Dispatchers.Main) {
                                            res.onSuccess { att ->
                                                when (att) {
                                                    is ChatAttachmentResult.TextDocument -> {
                                                        viewModel.addDraftAttachment(att.displayName, att.content, targetDraft)
                                                        viewModel.notify("已将分享文档添加为对话附件。")
                                                    }
                                                    is ChatAttachmentResult.ScannedPdfImages -> {
                                                        att.renderedPages.forEach { (n, d, p) -> viewModel.addDraftImage(n, d, p, targetDraft) }
                                                        viewModel.notify("扫描版 PDF 已转前 ${att.renderedPages.size} 页图片附件。")
                                                    }
                                                }
                                            }.onFailure { viewModel.notify(it.message ?: "读取分享文档失败。") }
                                        }
                                    }
                                }
                            }
                        }
                    ) { Text("发给 AI 对话") }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (canImportToLibrary) {
                            TextButton(
                                onClick = {
                                    onConsumeIncomingShare()
                                    when (payload) {
                                        is IncomingSharePayload.TextOrUrl -> {
                                            if (payload.url != null) {
                                                viewModel.clipWebPage(payload.url)
                                            } else {
                                                val title = "分享摘录：" + payload.text.replace(Regex("\\s+"), " ").take(20)
                                                viewModel.importKnowledgeDocument(title, payload.text, "系统分享")
                                            }
                                            selectedTab = 2
                                        }
                                        is IncomingSharePayload.AudioUri -> {
                                            if (settings.sttModel.isBlank()) {
                                                viewModel.notify("请先在「设置 → 语音转文字 (STT)」配置转写模型。")
                                                return@TextButton
                                            }
                                            viewModel.notify("正在转写音频并收录入书阁…")
                                            coroutineScope.launch(Dispatchers.IO) {
                                                val res = runCatching {
                                                    val rawName = AvatarImageHelper.queryDisplayName(context, payload.uri, "语音转写")
                                                    val f = copySharedAudioToTempFile(payload.uri)
                                                    val text = viewModel.transcribeRecordedAudio(f).getOrThrow()
                                                    rawName.substringBeforeLast('.').ifBlank { rawName } to text
                                                }
                                                withContext(Dispatchers.Main) {
                                                    res.onSuccess { (title, text) ->
                                                        if (text.isNotBlank()) {
                                                            viewModel.importKnowledgeDocument(title, text, "音频转写")
                                                            selectedTab = 2
                                                        } else {
                                                            viewModel.notify("未从音频中识别出有效文字。")
                                                        }
                                                    }.onFailure { viewModel.notify(it.message ?: "音频转写失败。") }
                                                }
                                            }
                                        }
                                        is IncomingSharePayload.DocumentUri -> {
                                            coroutineScope.launch(Dispatchers.IO) {
                                                val res = runCatching {
                                                    DocumentTextExtractor.extractTextFromUri(context, payload.uri, maxChars = 400_000, fallbackName = "分享文档.txt")
                                                }
                                                withContext(Dispatchers.Main) {
                                                    res.onSuccess { (name, text) ->
                                                        val title = name.substringBeforeLast('.').ifBlank { name }
                                                        viewModel.importKnowledgeDocument(title, text, name)
                                                        selectedTab = 2
                                                    }.onFailure { viewModel.notify(it.message ?: "收录分享文档失败。") }
                                                }
                                            }
                                        }
                                        is IncomingSharePayload.ImageUri,
                                        is IncomingSharePayload.MultipleImages -> Unit
                                    }
                                }
                            ) { Text("收入书阁", color = garden.bamboo) }
                        }
                        TextButton(onClick = onConsumeIncomingShare) { Text("取消") }
                    }
                }
            )
        }
        }
    }
}

/**
 * Top classical garden header:
 * - Left: clickable 「历史」/「栖忆」 plaque that opens the left slide-out folder history drawer
 * - Right: 5 classical window tabs (对话 / 人设 / 书阁 / 任务 / 设置)
 * - Row 2 (Utility Strip): compact status/music ticker + 导出 / 新建 (on Chat tab) + 用量 / 邮件 / 音乐
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GardenTopNavBar(
    tabs: List<String>,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onOpenHistoryDrawer: () -> Unit,
    musicState: MusicPlaybackState,
    onToggleMusic: () -> Unit,
    onOpenMusicSheet: () -> Unit,
    onOpenUsage: () -> Unit,
    onOpenMail: () -> Unit,
    onExportChat: () -> Unit,
    onNewChat: () -> Unit,
    unlockedVaultCount: Int = 0,
    onOpenHiddenVault: () -> Unit = {}
) {
    val garden = LocalGardenColors.current
    val haptic = LocalHapticFeedback.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(garden.paper)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Left Liquid Glass 「☰ 历史」 Pill
            LiquidGlassSurface(
                modifier = Modifier.height(38.dp),
                shape = RoundedCornerShape(999.dp),
                elevation = 3.dp,
                onClick = onOpenHistoryDrawer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Menu,
                        contentDescription = "打开历史会话目录",
                        tint = garden.bamboo,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "历史",
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        letterSpacing = 0.4.sp,
                        color = garden.ink
                    )
                }
            }

            // iOS 26 Liquid Glass Sliding Segmented Selector for 5 Navigation Tabs
            LiquidGlassSegmentedControl(
                labels = tabs,
                selectedIndex = selectedTab,
                onSelect = onSelectTab,
                modifier = Modifier.weight(1f),
                height = 38.dp,
                fontSize = 12.5.sp
            )
        }

        // Whisper-soft divider
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.7.dp)
                .background(garden.lineSoft)
        )

        // Compact Utility Strip (状态/音乐 + 导出/新建 + 用量/邮件/音乐)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(garden.paperCard)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .combinedClickable(
                        onClick = {
                            if (musicState.currentTrack != null) onOpenMusicSheet()
                        },
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onOpenHiddenVault()
                        }
                    )
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (musicState.currentTrack != null) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .combinedClickable(
                                onClick = onOpenMusicSheet,
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onOpenHiddenVault()
                                }
                            ),
                        shape = RoundedCornerShape(999.dp),
                        color = garden.bambooSoft,
                        border = BorderStroke(0.7.dp, garden.lineStrong)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (musicState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "播放暂停",
                                tint = garden.cinnabar,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable(onClick = onToggleMusic)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = musicState.currentTrack.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(garden.bamboo)
                    )
                    Text(
                        text = "栖忆 · ${tabs.getOrElse(selectedTab) { "对话" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectedTab == 0) {
                    CompactUtilityTextButton(
                        text = "导出",
                        icon = Icons.Default.FileDownload,
                        primary = false,
                        onClick = onExportChat
                    )
                    CompactUtilityTextButton(
                        text = "新建",
                        icon = Icons.Default.AddComment,
                        primary = true,
                        onClick = onNewChat
                    )
                }
                if (unlockedVaultCount > 0) {
                    UtilityIconButton(
                        icon = Icons.Default.LockOpen,
                        contentDescription = "隐藏空间（已解锁 $unlockedVaultCount）",
                        active = true,
                        onClick = onOpenHiddenVault
                    )
                }
                UtilityIconButton(Icons.Default.BarChart, "用量", onOpenUsage)
                UtilityIconButton(Icons.Default.MailOutline, "邮件", onOpenMail)
                UtilityIconButton(
                    icon = Icons.Default.MusicNote,
                    contentDescription = "音乐",
                    active = musicState.isPlaying,
                    onClick = onOpenMusicSheet
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.8.dp)
                .background(garden.lineSoft)
        )
    }
}

@Composable
private fun CompactUtilityTextButton(
    text: String,
    icon: ImageVector,
    primary: Boolean,
    onClick: () -> Unit
) {
    val garden = LocalGardenColors.current
    LiquidGlassSurface(
        modifier = Modifier.height(31.dp),
        shape = RoundedCornerShape(999.dp),
        tinted = primary,
        elevation = if (primary) 3.dp else 2.dp,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = text,
                tint = if (primary) garden.paperCard else garden.bamboo,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = text,
                fontFamily = FontFamily.Serif,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) garden.paperCard else garden.ink
            )
        }
    }
}

@Composable
private fun UtilityIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    active: Boolean = false
) {
    val garden = LocalGardenColors.current
    LiquidGlassSurface(
        modifier = Modifier.size(31.dp),
        shape = CircleShape,
        tinted = active,
        accentColor = if (active) garden.cinnabar else null,
        elevation = 2.dp,
        onClick = onClick
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) garden.paperCard else garden.ink,
            modifier = Modifier.size(16.dp)
        )
    }
}
