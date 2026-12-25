package com.qiyi.companion

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.qiyi.companion.data.QiYiRepository
import com.qiyi.companion.data.agent.AgentMemoryAndHistoryTools
import com.qiyi.companion.data.agent.AppLauncherEngine
import com.qiyi.companion.data.agent.CodeSandboxEngine
import com.qiyi.companion.data.agent.DeviceToolDispatcher
import com.qiyi.companion.data.agent.SafFileWorkspaceEngine
import com.qiyi.companion.data.agent.ScheduledTaskScheduler
import com.qiyi.companion.data.agent.SubAgentRunner
import com.qiyi.companion.data.agent.SystemActionEngine
import com.qiyi.companion.data.agent.WebSearchEngine
import com.qiyi.companion.data.chat.ChatGenerationManager
import com.qiyi.companion.data.db.QiYiDatabase
import com.qiyi.companion.data.diary.DiaryJournalStore
import com.qiyi.companion.data.extensions.McpClientManager
import com.qiyi.companion.data.extensions.SkillRegistry
import com.qiyi.companion.data.knowledge.FlashcardStore
import com.qiyi.companion.data.knowledge.WebClipper
import com.qiyi.companion.data.media.MusicPlayerController
import com.qiyi.companion.data.network.OpenAiClient
import com.qiyi.companion.data.prefs.SecurePreferences
import com.qiyi.companion.data.ssh.SshAgentTools
import com.qiyi.companion.data.ssh.SshClientEngine
import com.qiyi.companion.data.ssh.SshCommandHistoryStore
import com.qiyi.companion.data.ssh.SshHostStore
import com.qiyi.companion.data.sync.LanSyncEngine
import com.qiyi.companion.data.update.AppUpdateManager
import com.qiyi.companion.data.vault.HiddenVaultManager
import com.qiyi.companion.data.workshop.CustomHttpToolEngine
import java.io.File
import java.util.concurrent.CountDownLatch
import com.qiyi.companion.data.workshop.ExtensionRevisionManager
import com.qiyi.companion.data.workshop.MiniAppManager
import com.qiyi.companion.data.workshop.SecretVaultManager
import com.qiyi.companion.data.workshop.SelfExtensionMetaTools
import com.qiyi.companion.ui.chat.ChatBitmapCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class QiYiApplication : Application() {
    private val appIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val vaultSeedLatch = CountDownLatch(1)

    val database: QiYiDatabase by lazy { QiYiDatabase.getInstance(this) }
    val securePreferences: SecurePreferences by lazy { SecurePreferences(this) }
    val openAiClient: OpenAiClient by lazy { OpenAiClient() }
    val webClipper: WebClipper by lazy { WebClipper() }
    val webSearchEngine: WebSearchEngine by lazy { WebSearchEngine(securePreferences, webClipper) }
    val codeSandboxEngine: CodeSandboxEngine by lazy { CodeSandboxEngine(this) }
    val subAgentRunner: SubAgentRunner by lazy { SubAgentRunner(openAiClient) }
    val musicPlayer: MusicPlayerController by lazy { MusicPlayerController(this) }
    val fileWorkspace: SafFileWorkspaceEngine by lazy { SafFileWorkspaceEngine(this, database) }
    val appLauncher: AppLauncherEngine by lazy { AppLauncherEngine(this) }
    val systemActions: SystemActionEngine by lazy { SystemActionEngine(this) }
    val skillRegistry: SkillRegistry by lazy { SkillRegistry(database, securePreferences) }
    val mcpClientManager: McpClientManager by lazy { McpClientManager(database, securePreferences) }
    val revisionManager: ExtensionRevisionManager by lazy { ExtensionRevisionManager(database) }
    val secretVaultManager: SecretVaultManager by lazy { SecretVaultManager(database, securePreferences) }
    val sshHostStore: SshHostStore by lazy { SshHostStore(this, securePreferences) }
    val sshCommandHistoryStore: SshCommandHistoryStore by lazy { SshCommandHistoryStore(this) }
    val sshClientEngine: SshClientEngine by lazy { SshClientEngine(sshHostStore) }
    val sshAgentTools: SshAgentTools by lazy { SshAgentTools(sshHostStore, sshClientEngine, sshCommandHistoryStore) }
    val diaryJournalStore: DiaryJournalStore by lazy { DiaryJournalStore(this) }
    val flashcardStore: FlashcardStore by lazy { FlashcardStore(this) }
    val hiddenVaultManager: HiddenVaultManager by lazy {
        HiddenVaultManager(
            vaultDir = File(filesDir, "vaults"),
            stagingDir = File(filesDir, "vaults-staging"),
            awaitExternalSeed = { runCatching { vaultSeedLatch.await() } }
        )
    }

    private fun seedBundledVaultAssets(vaultDir: File) {
        val bundled = runCatching { assets.list("vaults").orEmpty() }.getOrDefault(emptyArray())
        if (bundled.isEmpty()) return
        vaultDir.mkdirs()
        val hashFile = File(vaultDir, ".seed-hashes.properties")
        val seedHashes = java.util.Properties().apply {
            if (hashFile.isFile) runCatching { hashFile.inputStream().use(::load) }
        }
        var hashesDirty = false

        fun sha256Hex(stream: java.io.InputStream): String {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(8192)
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        for (name in bundled) {
            if (!name.endsWith(".vault.enc")) continue
            val target = File(vaultDir, name)
            runCatching {
                val assetHash = assets.open("vaults/$name").use(::sha256Hex)
                val lastSeededHash = seedHashes.getProperty(name)
                val shouldCopy = when {
                    !target.exists() || target.length() == 0L -> true
                    // Safe upgrade: refresh ONLY if user has never mutated target since last seed
                    lastSeededHash != null && assetHash != lastSeededHash -> {
                        val currentHash = target.inputStream().use(::sha256Hex)
                        currentHash == lastSeededHash
                    }
                    else -> false
                }
                if (shouldCopy) {
                    val tmp = File(vaultDir, "$name.seed.tmp")
                    assets.open("vaults/$name").use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    }
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    seedHashes.setProperty(name, assetHash)
                    hashesDirty = true
                }
            }
        }
        if (hashesDirty) {
            runCatching { hashFile.outputStream().use { seedHashes.store(it, "bundled-vault-sha256") } }
        }
    }
    val lanSyncEngine: LanSyncEngine by lazy {
        LanSyncEngine(this, database, diaryJournalStore) { title, raw, src ->
            repository.importKnowledgeDocument(title, raw, src)
        }
    }
    val customHttpToolEngine: CustomHttpToolEngine by lazy {
        CustomHttpToolEngine(database, securePreferences, secretVaultManager, revisionManager)
    }
    val miniAppManager: MiniAppManager by lazy { MiniAppManager(database, securePreferences, revisionManager) }
    val selfExtensionMetaTools: SelfExtensionMetaTools by lazy {
        SelfExtensionMetaTools(database, securePreferences, revisionManager, customHttpToolEngine, miniAppManager)
    }
    val agentMemoryAndHistoryTools: AgentMemoryAndHistoryTools by lazy {
        AgentMemoryAndHistoryTools(database) { title, raw, src ->
            val doc = repository.importKnowledgeDocument(title, raw, src)
            "已归档写入本地书阁：《${doc.title}》（${doc.chunkCount} 段，共 ${doc.charCount} 字）"
        }
    }
    val deviceToolDispatcher: DeviceToolDispatcher by lazy {
        DeviceToolDispatcher(
            appContext = this,
            db = database,
            prefs = securePreferences,
            fileWorkspace = fileWorkspace,
            appLauncher = appLauncher,
            systemActions = systemActions
        )
    }
    val repository: QiYiRepository by lazy {
        QiYiRepository(
            db = database,
            prefs = securePreferences,
            client = openAiClient,
            webClipper = webClipper,
            deviceToolDispatcher = deviceToolDispatcher,
            appFilesDir = filesDir,
            musicPlayer = musicPlayer,
            skillRegistry = skillRegistry,
            mcpClientManager = mcpClientManager,
            revisionManager = revisionManager,
            secretVaultManager = secretVaultManager,
            customHttpToolEngine = customHttpToolEngine,
            miniAppManager = miniAppManager,
            selfExtensionMetaTools = selfExtensionMetaTools,
            appContext = this,
            webSearchEngine = webSearchEngine,
            agentMemoryTools = agentMemoryAndHistoryTools,
            codeSandboxEngine = codeSandboxEngine,
            subAgentRunner = subAgentRunner,
            sshHostStore = sshHostStore,
            sshClientEngine = sshClientEngine,
            sshAgentTools = sshAgentTools,
            sshCommandHistoryStore = sshCommandHistoryStore,
            diaryJournalStore = diaryJournalStore,
            flashcardStore = flashcardStore,
            lanSyncEngine = lanSyncEngine,
            hiddenVaultManager = hiddenVaultManager
        )
    }
    val generationManager: ChatGenerationManager by lazy { ChatGenerationManager(this, repository) }
    val appUpdateManager: AppUpdateManager by lazy { AppUpdateManager(this, securePreferences) }

    override fun onCreate() {
        super.onCreate()
        securePreferences.onAppLaunchStarted()
        ScheduledTaskScheduler.ensureNotificationChannel(this)
        appIoScope.launch {
            // Seed bundled encrypted vault assets strictly off the main thread so first launch never janks
            try {
                seedBundledVaultAssets(File(filesDir, "vaults"))
            } finally {
                vaultSeedLatch.countDown()
            }
            // Warm up auxiliary SharedPreferences JSON stores off the main thread
            runCatching { appUpdateManager.cleanupObsoleteApksAsync() }
            runCatching { diaryJournalStore.ensureLoaded() }
            runCatching { flashcardStore.ensureLoaded() }
            runCatching { sshHostStore.ensureLoaded() }
            runCatching { sshCommandHistoryStore.ensureLoaded() }
            runCatching {
                val tasks = database.scheduledTaskDao().listAll()
                ScheduledTaskScheduler.sync(
                    this@QiYiApplication,
                    tasks,
                    securePreferences.settings.value.backgroundTasksEnabled
                )
            }
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                isForeground = startedActivities > 0
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                isForeground = startedActivities > 0
                if (!isForeground) {
                    appIoScope.launch {
                        runCatching { hiddenVaultManager.flushAll() }
                    }
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        ChatBitmapCache.trim(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        ChatBitmapCache.clearAll()
        com.qiyi.companion.ui.theme.GardenMarkdownParser.clearParseCache()
    }

    companion object {
        @Volatile
        private var startedActivities: Int = 0

        @Volatile
        var isForeground: Boolean = false
            private set
    }
}
