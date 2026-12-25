package com.qiyi.companion.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.agent.a11y.QiYiAccessibilityService
import com.qiyi.companion.data.agent.overlay.QiYiFloatingOrbService
import com.qiyi.companion.data.backup.BackupArchiveEngine
import com.qiyi.companion.data.backup.BackupImportFormat
import com.qiyi.companion.data.media.TtsProviderPreset
import com.qiyi.companion.data.backup.BackupInspection
import com.qiyi.companion.data.media.AvatarImageHelper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import com.qiyi.companion.data.prefs.GardenThemeMode
import com.qiyi.companion.data.update.AppUpdateState
import com.qiyi.companion.data.update.UpdateValidator
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.theme.GardenChoiceChip
import com.qiyi.companion.ui.theme.GardenFormField
import com.qiyi.companion.ui.theme.GardenSealAvatar
import com.qiyi.companion.ui.theme.GardenSecretKeyField
import com.qiyi.companion.ui.theme.GardenTagPill
import com.qiyi.companion.ui.theme.GardenWindowButton
import com.qiyi.companion.ui.theme.IosSquircleShape
import com.qiyi.companion.ui.theme.LiquidGlassSegmentedControl
import com.qiyi.companion.ui.theme.LocalGardenColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val UserAvatarPresets = listOf("我", "🍵", "🌙", "🌿", "📚", "🖋️", "☁️", "✨")
private val SettingsWindowPresets = listOf(
    0 to "自动",
    32_000 to "32K",
    64_000 to "64K",
    128_000 to "128K",
    200_000 to "200K",
    1_000_000 to "1M"
)

@Composable
fun SettingsScreen(
    viewModel: QiYiViewModel,
    modifier: Modifier = Modifier
) {
    val garden = LocalGardenColors.current
    // 0 = 我的 (Profile, Theme, Local Data & Backup), 1 = 设置 (Model, Music, Chat Preferences)
    var subTab by rememberSaveable { mutableIntStateOf(0) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(garden.paper)
    ) {
        // iOS 26 Liquid Glass Segmented Control: 「我的」 vs 「设置」
        LiquidGlassSegmentedControl(
            labels = listOf("我的", "设置"),
            icons = listOf(Icons.Default.Person, Icons.Default.Tune),
            selectedIndex = subTab,
            onSelect = { subTab = it },
            height = 42.dp,
            fontSize = 14.sp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        )

        if (subTab == 0) {
            SettingsProfileTab(
                viewModel = viewModel,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        } else {
            SettingsPreferencesTab(
                viewModel = viewModel,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        }
    }
}

@Composable
private fun SettingsProfileTab(
    viewModel: QiYiViewModel,
    modifier: Modifier = Modifier
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isBackupBusy by viewModel.isBackupBusy.collectAsStateWithLifecycle()
    val personas by viewModel.personas.collectAsStateWithLifecycle()
    val conversations by viewModel.allConversations.collectAsStateWithLifecycle()
    val docs by viewModel.knowledgeDocuments.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val garden = LocalGardenColors.current

    var pendingExportArchive by remember { mutableStateOf(true) }
    var pendingExportPassphrase by remember { mutableStateOf<String?>(null) }

    val exportArchiveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val pass = pendingExportPassphrase
        pendingExportPassphrase = null
        if (uri == null) return@rememberLauncherForActivityResult
        viewModel.exportBackupToStream(fullArchive = true, passphrase = pass) {
            context.contentResolver.openOutputStream(uri)
        }
    }

    val exportJsonBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val pass = pendingExportPassphrase
        pendingExportPassphrase = null
        if (uri == null) return@rememberLauncherForActivityResult
        viewModel.exportBackupToStream(fullArchive = false, passphrase = pass) {
            context.contentResolver.openOutputStream(uri)
        }
    }

    var pendingEncryptedImport by remember { mutableStateOf<Pair<File, BackupInspection>?>(null) }
    var importPassphraseInput by remember { mutableStateOf("") }
    var showExportPassphraseDialog by remember { mutableStateOf(false) }
    var exportPassphraseInput by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose {
            pendingEncryptedImport?.first?.let { f -> runCatching { f.delete() } }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch(Dispatchers.IO) {
            val stagedFile = File(context.cacheDir, "backup_import_${UUID.randomUUID()}.tmp")
            val inspected = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    BackupArchiveEngine.copyStreamBounded(input, stagedFile)
                } ?: throw IllegalStateException("无法打开所选备份文件。")
                BackupArchiveEngine.inspectBackupFile(stagedFile)
            }
            withContext(Dispatchers.Main) {
                inspected.onSuccess { info ->
                    if (info.format == BackupImportFormat.ENCRYPTED_ARCHIVE ||
                        info.format == BackupImportFormat.ENCRYPTED_JSON
                    ) {
                        pendingEncryptedImport?.first?.let { old -> runCatching { old.delete() } }
                        importPassphraseInput = ""
                        pendingEncryptedImport = stagedFile to info
                    } else {
                        viewModel.importBackupFile(stagedFile, passphrase = null) {
                            runCatching { stagedFile.delete() }
                        }
                    }
                }.onFailure { err ->
                    runCatching { stagedFile.delete() }
                    viewModel.notify(err.message ?: "读取备份文件失败。")
                }
            }
        }
    }

    val userAvatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch(Dispatchers.IO) {
            val result = runCatching { AvatarImageHelper.saveSquareAvatar(context, uri, "user_avatar") }
            withContext(Dispatchers.Main) {
                result.onSuccess { path -> viewModel.setUserAvatar(path) }
                    .onFailure { viewModel.notify(it.message ?: "上传头像失败。") }
            }
        }
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "profile_overview") {
            // =========================================================
            // 「我的」: 个人主页、头像、园林外观与本地数据管理
            // =========================================================
            Surface(
                modifier = Modifier.fillMaxWidth(),
                    shape = IosSquircleShape(26.dp),
                    color = garden.paperCard,
                    shadowElevation = 1.dp,
                    border = BorderStroke(0.7.dp, garden.lineSoft)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            GardenSealAvatar(
                                label = settings.userAvatar.ifBlank { "我" },
                                size = 62.dp,
                                isUser = true
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "我的栖忆",
                                        fontFamily = FontFamily.Serif,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = garden.ink
                                    )
                                    GardenTagPill(
                                        text = "本地优先",
                                        accent = garden.bamboo,
                                        background = garden.bambooSoft
                                    )
                                }
                                Text(
                                    text = if (AvatarImageHelper.isImageAvatar(settings.userAvatar)) {
                                        "自定义相册头像 · 所有数据仅存本机"
                                    } else {
                                        "印章文字头像 · 所有数据仅存本机"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GardenWindowButton(
                                text = "上传本地头像",
                                primary = true,
                                onClick = { userAvatarPicker.launch("image/*") }
                            )
                            if (AvatarImageHelper.isImageAvatar(settings.userAvatar)) {
                                GardenWindowButton(
                                    text = "改回文字",
                                    onClick = { viewModel.setUserAvatar("我") }
                                )
                            }
                        }

                        // Quick Avatar Presets
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            UserAvatarPresets.forEach { preset ->
                                val current = settings.userAvatar.ifBlank { "我" }
                                val selected = current == preset
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { viewModel.setUserAvatar(preset) },
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) garden.bambooSoft else garden.paper,
                                    border = BorderStroke(
                                        0.8.dp,
                                        if (selected) garden.bamboo else garden.lineSoft
                                    )
                                ) {
                                    Text(
                                        text = preset,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) garden.bamboo else garden.ink,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = garden.lineSoft)

                        // Local Personal Stats Grid
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ProfileStatBubble("角色", personas.size.toString(), Modifier.weight(1f))
                            ProfileStatBubble("会话", conversations.size.toString(), Modifier.weight(1f))
                            ProfileStatBubble("书阁", docs.size.toString(), Modifier.weight(1f))
                            ProfileStatBubble("记忆", memories.size.toString(), Modifier.weight(1f))
                        }
                    }
                }
        }

        item(key = "profile_themes") {
                // Classical Garden 3 Themes
                SettingsCard(
                    badge = "外观",
                    title = "古典园林主题",
                    subtitle = "柔和令牌驱动，夜雨模式护眼无刺眼白底"
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GardenThemeMode.entries.forEach { mode ->
                            val selected = settings.themeMode == mode
                            val (bgSwatch, accentSwatch) = when (mode) {
                                GardenThemeMode.SPRING -> Color(0xFFF4EFE4) to Color(0xFF2E5E4E)
                                GardenThemeMode.AUTUMN -> Color(0xFFF5E9D6) to Color(0xFF8C462B)
                                GardenThemeMode.NIGHT -> Color(0xFF161D1E) to Color(0xFF69B8AE)
                            }
                            val themeCardShape = remember { IosSquircleShape(18.dp) }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(themeCardShape)
                                    .clickable { viewModel.setThemeMode(mode) },
                                shape = themeCardShape,
                                color = if (selected) garden.bambooSoft else garden.paper,
                                border = BorderStroke(
                                    if (selected) 1.3.dp else 0.7.dp,
                                    if (selected) garden.bamboo else garden.lineSoft
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(bgSwatch)
                                            .border(2.dp, accentSwatch, CircleShape)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = mode.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = garden.ink
                                        )
                                        Text(
                                            text = mode.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = garden.muted
                                        )
                                    }
                                    if (selected) {
                                        GardenTagPill(
                                            text = "使用中",
                                            accent = garden.bamboo,
                                            background = garden.paperCard
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = garden.lineSoft)
                    Spacer(Modifier.height(10.dp))

                    // Font Size Scale Selector
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "阅读字号",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = garden.ink
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("compact" to "紧凑", "standard" to "标准", "large" to "舒展大字").forEach { (key, label) ->
                                GardenChoiceChip(
                                    label = label,
                                    selected = settings.fontScalePreset == key,
                                    onClick = { viewModel.setFontScalePreset(key) }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    // Four-Season Composer Atmosphere Selector
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "对话框四季景致",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = garden.ink
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "auto" to "自动随节气",
                                "spring" to "春 · 落花",
                                "summer" to "夏 · 细雨",
                                "autumn" to "秋 · 落叶",
                                "winter" to "冬 · 飞雪",
                                "off" to "关闭"
                            ).forEach { (key, label) ->
                                GardenChoiceChip(
                                    label = label,
                                    selected = settings.composerSeasonMode == key,
                                    onClick = { viewModel.setComposerSeasonMode(key) }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    SettingsToggleRow(
                        title = "轻触觉反馈 (Haptic)",
                        subtitle = "发送消息、语音启停与任务打钩时给予细腻震动反馈",
                        checked = settings.hapticFeedbackEnabled,
                        onCheckedChange = { viewModel.setHapticFeedbackEnabled(it) }
                    )
                }
        }

        item(key = "profile_backup") {
                // Zero-Secret Full Backup & Restore
                val daysSinceBackup = if (settings.lastBackupAt > 0L) {
                    ((System.currentTimeMillis() - settings.lastBackupAt) / (24L * 3600L * 1000L)).toInt().coerceAtLeast(0)
                } else {
                    -1
                }
                SettingsCard(
                    badge = "数据",
                    title = "本地整库备份与恢复",
                    subtitle = "换机迁移必备 · 可选 AES-GCM 口令加密 · 不含任何 API Key",
                    trailingBadge = when {
                        daysSinceBackup < 0 -> "尚未备份"
                        daysSinceBackup >= 14 -> "已 ${daysSinceBackup} 天未备份"
                        else -> "已备份"
                    }
                ) {
                    Text(
                        text = if (daysSinceBackup >= 0) {
                            "距上次整库备份：$daysSinceBackup 天前。导出或恢复本地所有角色、聊天记录、知识库文档、长期记忆与造物工坊资产。"
                        } else {
                            "建议定期导出本地整库备份以防换机丢失。支持可选口令加密（PBKDF2 + AES-GCM），API Key 仅留在系统 Keystore，绝不写入备份文件。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (daysSinceBackup < 0 || daysSinceBackup >= 14) garden.cinnabar else garden.muted
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        GardenWindowButton(
                            text = if (isBackupBusy) "处理中…" else "导出整库备份",
                            primary = true,
                            enabled = !isBackupBusy,
                            onClick = {
                                exportPassphraseInput = ""
                                pendingExportArchive = true
                                showExportPassphraseDialog = true
                            },
                            modifier = Modifier.weight(1f)
                        )
                        GardenWindowButton(
                            text = "导入备份恢复",
                            enabled = !isBackupBusy,
                            onClick = { importBackupLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
        }
    }

    if (showExportPassphraseDialog) {
                    AlertDialog(
                        onDismissRequest = { showExportPassphraseDialog = false },
                        containerColor = garden.paperCard,
                        title = { Text("导出整库备份", style = MaterialTheme.typography.titleSmall, color = garden.ink) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = pendingExportArchive,
                                        onClick = { pendingExportArchive = true },
                                        label = { Text("完整归档 .qiyi") }
                                    )
                                    FilterChip(
                                        selected = !pendingExportArchive,
                                        onClick = { pendingExportArchive = false },
                                        label = { Text("轻量快照 .json") }
                                    )
                                }
                                Text(
                                    text = if (pendingExportArchive) {
                                        "完整归档包含数据库、流光日记、书阁标签、聊天图片、角色头像与主题背景，并附 SHA-256 完整性校验。API Key 绝不写入。"
                                    } else {
                                        "轻量快照仅导出文字数据、日记、记忆与配置（不含本地图片与背景），体积小且兼容旧版。"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = garden.muted
                                )
                                OutlinedTextField(
                                    value = exportPassphraseInput,
                                    onValueChange = { exportPassphraseInput = it },
                                    label = { Text("加密口令（可选，≥4 位）") },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    val pass = exportPassphraseInput.trim()
                                    if (pass.isNotEmpty() && pass.length < 4) {
                                        viewModel.notify("加密口令至少需要 4 位字符，或留空以明文导出。")
                                        return@TextButton
                                    }
                                    showExportPassphraseDialog = false
                                    val dateTag = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                                    val encSuffix = if (pass.isNotEmpty()) "-encrypted" else ""
                                    pendingExportPassphrase = pass.ifEmpty { null }
                                    if (pendingExportArchive) {
                                        exportArchiveLauncher.launch("qiyi-backup-$dateTag$encSuffix.qiyi")
                                    } else {
                                        exportJsonBackupLauncher.launch("qiyi-backup-$dateTag$encSuffix.json")
                                    }
                                }
                            ) { Text("选择保存位置", color = garden.bamboo) }
                        },
                        dismissButton = {
                            TextButton(onClick = { showExportPassphraseDialog = false }) { Text("取消") }
                        }
                    )
                }

                pendingEncryptedImport?.let { (stagedFile, inspection) ->
                    val counts = inspection.manifest?.counts
                    AlertDialog(
                        onDismissRequest = {
                            pendingEncryptedImport = null
                            runCatching { stagedFile.delete() }
                        },
                        containerColor = garden.paperCard,
                        title = { Text("输入备份解密口令", style = MaterialTheme.typography.titleSmall, color = garden.ink) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = if (counts != null) {
                                        "检测到加密归档包（含 ${counts.conversations} 段对话 · ${counts.memories} 条记忆 · ${counts.diaries} 篇日记 · ${counts.mediaFiles} 个媒体文件），请输入导出时设置的口令。"
                                    } else {
                                        "检测到 AES-GCM 加密备份文件，请输入导出时设置的口令。"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = garden.muted
                                )
                                OutlinedTextField(
                                    value = importPassphraseInput,
                                    onValueChange = { importPassphraseInput = it },
                                    label = { Text("解密口令") },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                enabled = !isBackupBusy && importPassphraseInput.trim().isNotEmpty(),
                                onClick = {
                                    val pass = importPassphraseInput.trim()
                                    viewModel.importBackupFile(stagedFile, passphrase = pass) { res ->
                                        if (res.isSuccess) {
                                            pendingEncryptedImport = null
                                            runCatching { stagedFile.delete() }
                                        }
                                    }
                                }
                            ) { Text(if (isBackupBusy) "解密恢复中…" else "解密并恢复", color = garden.bamboo) }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    pendingEncryptedImport = null
                                    runCatching { stagedFile.delete() }
                                }
                            ) { Text("取消") }
                        }
                    )
                }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPreferencesTab(
    viewModel: QiYiViewModel,
    modifier: Modifier = Modifier
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val availableModels by viewModel.availableModels.collectAsStateWithLifecycle()
    val isFetchingModels by viewModel.isFetchingModels.collectAsStateWithLifecycle()
    val isTestingConnection by viewModel.isTestingConnection.collectAsStateWithLifecycle()
    val authorizedDirs by viewModel.authorizedDirectories.collectAsStateWithLifecycle()
    val fileSnapshots by viewModel.fileSnapshots.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val auditLogs by viewModel.agentAuditLogs.collectAsStateWithLifecycle()
    val agentSkills by viewModel.agentSkills.collectAsStateWithLifecycle()
    val mcpServers by viewModel.mcpServers.collectAsStateWithLifecycle()
    val mcpCachedTools by viewModel.mcpCachedTools.collectAsStateWithLifecycle()
    val a11yRunning by QiYiAccessibilityService.serviceRunning.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val garden = LocalGardenColors.current

    var statusRefreshTick by remember { mutableIntStateOf(0) }
    var showRestrictedGuide by rememberSaveable { mutableStateOf(false) }
    var showAuditLogs by rememberSaveable { mutableStateOf(false) }
    var showExtensionsSheet by rememberSaveable { mutableStateOf(false) }

    // Offload PackageManager / Settings.Secure / Overlay Binder IPC completely off the Compose main thread
    var installedAppsCount by remember { mutableIntStateOf(0) }
    var isA11yEnabled by remember { mutableStateOf(a11yRunning) }
    var hasOverlayPermission by remember { mutableStateOf(false) }
    LaunchedEffect(statusRefreshTick, a11yRunning) {
        val (appsCount, a11yOk, overlayOk) = withContext(Dispatchers.IO) {
            Triple(
                viewModel.listInstalledAppsCount(),
                a11yRunning || QiYiAccessibilityService.isEnabledInSettings(context),
                Settings.canDrawOverlays(context)
            )
        }
        installedAppsCount = appsCount
        isA11yEnabled = a11yOk
        hasOverlayPermission = overlayOk
    }

    val pickAuthorizedDirLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.addAuthorizedDirectory(treeUri)
        }
    }

    var baseUrl by rememberSaveable { mutableStateOf(settings.baseUrl) }
    var defaultModel by rememberSaveable { mutableStateOf(settings.defaultModel) }
    var embeddingModel by rememberSaveable { mutableStateOf(settings.embeddingModel) }
    var apiKeyInput by remember { mutableStateOf("") }
    var clearApiKey by remember { mutableStateOf(false) }
    var syncedBaseUrl by remember { mutableStateOf(settings.baseUrl) }
    var syncedDefaultModel by remember { mutableStateOf(settings.defaultModel) }
    var syncedEmbeddingModel by remember { mutableStateOf(settings.embeddingModel) }

    var musicBaseUrl by rememberSaveable { mutableStateOf(settings.musicBaseUrl) }
    var musicSource by rememberSaveable { mutableStateOf(settings.musicSource) }
    var musicKeyInput by remember { mutableStateOf("") }
    var clearMusicKey by remember { mutableStateOf(false) }
    var syncedMusicBaseUrl by remember { mutableStateOf(settings.musicBaseUrl) }
    var syncedMusicSource by remember { mutableStateOf(settings.musicSource) }

    LaunchedEffect(settings.baseUrl, settings.defaultModel, settings.embeddingModel) {
        if (baseUrl == syncedBaseUrl) baseUrl = settings.baseUrl
        if (defaultModel == syncedDefaultModel) defaultModel = settings.defaultModel
        if (embeddingModel == syncedEmbeddingModel) embeddingModel = settings.embeddingModel
        syncedBaseUrl = settings.baseUrl
        syncedDefaultModel = settings.defaultModel
        syncedEmbeddingModel = settings.embeddingModel
    }

    LaunchedEffect(settings.musicBaseUrl, settings.musicSource) {
        if (musicBaseUrl == syncedMusicBaseUrl) musicBaseUrl = settings.musicBaseUrl
        if (musicSource == syncedMusicSource) musicSource = settings.musicSource
        syncedMusicBaseUrl = settings.musicBaseUrl
        syncedMusicSource = settings.musicSource
    }

    val modelDirty = baseUrl.trim().trimEnd('/') != settings.baseUrl ||
        defaultModel.trim() != settings.defaultModel ||
        embeddingModel.trim() != settings.embeddingModel ||
        apiKeyInput.isNotBlank() ||
        clearApiKey

    val musicDirty = musicBaseUrl.trim().trimEnd('/') != settings.musicBaseUrl ||
        musicSource.trim().ifEmpty { "local" } != settings.musicSource ||
        musicKeyInput.isNotBlank() ||
        clearMusicKey

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "sec_01_model") {
                // =========================================================
                // 「设置」: 模型连接、音乐服务、对话联动与上下文偏好
                // =========================================================
                SettingsCard(
                    badge = "01",
                    title = "模型连接与凭据安全",
                    subtitle = "直连 OpenAI 兼容接口，API Key 仅加密存于 Android Keystore",
                    trailingBadge = if (modelDirty) "有未保存修改" else null
                ) {
                    var showSaveProfileDialog by remember { mutableStateOf(false) }
                    var newProfileName by remember { mutableStateOf("") }

                    // Multi-Provider Profiles Quick Bar
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "服务商预设（一键切换）",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = garden.ink
                            )
                            TextButton(onClick = {
                                newProfileName = ""
                                showSaveProfileDialog = true
                            }) {
                                Text("+ 存为新预设", style = MaterialTheme.typography.labelSmall, color = garden.bamboo)
                            }
                        }
                        if (settings.modelProfiles.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                settings.modelProfiles.forEach { profile ->
                                    val active = profile.id == settings.activeProfileId ||
                                        (settings.activeProfileId.isBlank() && profile.baseUrl == settings.baseUrl && profile.defaultModel == settings.defaultModel)
                                    Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable { viewModel.activateModelProfile(profile.id) },
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (active) garden.bamboo else garden.paper,
                                        border = BorderStroke(0.8.dp, if (active) garden.bamboo else garden.lineSoft)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Text(
                                                text = profile.name,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (active) garden.paperCard else garden.ink,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                            if (settings.modelProfiles.size > 1) {
                                                Text(
                                                    text = "×",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (active) garden.paperCard.copy(alpha = 0.85f) else garden.muted,
                                                    modifier = Modifier.clickable { viewModel.deleteModelProfile(profile.id) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (showSaveProfileDialog) {
                        AlertDialog(
                            onDismissRequest = { showSaveProfileDialog = false },
                            containerColor = garden.paperCard,
                            title = { Text("保存为服务商预设", style = MaterialTheme.typography.titleSmall, color = garden.ink) },
                            text = {
                                OutlinedTextField(
                                    value = newProfileName,
                                    onValueChange = { newProfileName = it },
                                    label = { Text("预设名称（如 DeepSeek / 本地 Ollama）") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        viewModel.upsertModelProfile(
                                            existingId = null,
                                            name = newProfileName.ifBlank { defaultModel.ifBlank { "自定义预设" } },
                                            baseUrl = baseUrl,
                                            defaultModel = defaultModel,
                                            embeddingModel = embeddingModel,
                                            newApiKey = apiKeyInput.ifBlank { null },
                                            clearApiKey = clearApiKey,
                                            activate = true
                                        )
                                        apiKeyInput = ""
                                        clearApiKey = false
                                        showSaveProfileDialog = false
                                    }
                                ) { Text("保存并启用", color = garden.bamboo) }
                            },
                            dismissButton = {
                                TextButton(onClick = { showSaveProfileDialog = false }) { Text("取消") }
                            }
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    val fieldShape = RoundedCornerShape(14.dp)
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Base URL") },
                        placeholder = { Text("https://api.openai.com/v1") },
                        singleLine = true,
                        shape = fieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = defaultModel,
                        onValueChange = { defaultModel = it },
                        label = { Text("默认模型 ID") },
                        placeholder = { Text("例如 deepseek-chat / gpt-4o-mini / qwen-plus") },
                        singleLine = true,
                        shape = fieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = embeddingModel,
                        onValueChange = { embeddingModel = it },
                        label = { Text("向量检索模型 ID（可选，用于 RRF 混合检索）") },
                        placeholder = { Text("例如 text-embedding-3-small / bge-m3（留空则纯离线词法检索）") },
                        singleLine = true,
                        shape = fieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { viewModel.fetchModels(baseUrl, apiKeyInput.ifBlank { null }) },
                            enabled = !isFetchingModels
                        ) {
                            Text(if (isFetchingModels) "正在获取模型列表…" else "获取可用模型")
                        }
                        Text(
                            text = if (settings.hasApiKey) "Keystore：已保存密钥" else "Keystore：未设置密钥",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (settings.hasApiKey) garden.bamboo else garden.muted
                        )
                    }
                    if (availableModels.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            availableModels.take(15).forEach { candidate ->
                                FilterChip(
                                    selected = defaultModel == candidate,
                                    onClick = { defaultModel = candidate },
                                    shape = RoundedCornerShape(999.dp),
                                    label = { Text(candidate, maxLines = 1) }
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    GardenSecretKeyField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        hasSavedKey = settings.hasApiKey,
                        clearKey = clearApiKey,
                        onClearKeyChange = { clearApiKey = it },
                        labelWhenSaved = "更换 API Key（留空保持不变）",
                        labelWhenEmpty = "API Key",
                        clearLabel = "保存时清除已存储的 API Key",
                        shape = fieldShape
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        GardenWindowButton(
                            text = "保存设置",
                            primary = true,
                            onClick = {
                                viewModel.saveModelSettings(
                                    baseUrl = baseUrl,
                                    defaultModel = defaultModel,
                                    newApiKey = apiKeyInput.ifBlank { null },
                                    clearApiKey = clearApiKey,
                                    embeddingModel = embeddingModel
                                )
                                apiKeyInput = ""
                                clearApiKey = false
                            },
                            modifier = Modifier.weight(1f)
                        )
                        GardenWindowButton(
                            text = if (isTestingConnection) "测试中…" else "测试连接",
                            enabled = !isTestingConnection,
                            onClick = {
                                viewModel.testModelConnection(
                                    baseUrl = baseUrl,
                                    apiKey = apiKeyInput.ifBlank { null },
                                    model = defaultModel
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
        }

        item(key = "sec_01_5_stt") {
                // Section 01.5: Speech-to-Text (Whisper / SenseVoice) for all Android phones including vivo/Huawei/Xiaomi
                SettingsCard(
                    badge = "语音",
                    title = "语音转文字 (STT / SenseVoice / Whisper)",
                    subtitle = "vivo / 华为 / 小米等无 Google 语音机型推荐配置 · 本地录音直传接口，不依赖系统语音服务"
                ) {
                    var sttBaseUrlInput by remember(settings.sttBaseUrl) { mutableStateOf(settings.sttBaseUrl) }
                    var sttModelInput by remember(settings.sttModel) { mutableStateOf(settings.sttModel) }
                    var sttKeyInput by remember { mutableStateOf("") }
                    var clearSttKey by remember { mutableStateOf(false) }
                    val sttFieldShape = RoundedCornerShape(14.dp)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            Triple("硅基流动 SenseVoice (免费)", "https://api.siliconflow.cn/v1", "FunAudioLLM/SenseVoiceSmall"),
                            Triple("OpenAI Whisper", "", "whisper-1"),
                            Triple("Groq Whisper", "https://api.groq.com/openai/v1", "whisper-large-v3-turbo")
                        ).forEach { (label, presetUrl, presetModel) ->
                            GardenChoiceChip(
                                label = label,
                                selected = sttModelInput == presetModel,
                                softStyle = true,
                                onClick = {
                                    sttBaseUrlInput = presetUrl
                                    sttModelInput = presetModel
                                }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = sttModelInput,
                        onValueChange = { sttModelInput = it },
                        label = { Text("语音转文字模型 ID（填写即启用本地录音转写）") },
                        placeholder = { Text("例如 FunAudioLLM/SenseVoiceSmall 或 whisper-1") },
                        singleLine = true,
                        shape = sttFieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = sttBaseUrlInput,
                        onValueChange = { sttBaseUrlInput = it },
                        label = { Text("STT Base URL（可选，留空自动复用上方主接口）") },
                        placeholder = { Text("例如 https://api.siliconflow.cn/v1") },
                        singleLine = true,
                        shape = sttFieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    GardenSecretKeyField(
                        value = sttKeyInput,
                        onValueChange = { sttKeyInput = it },
                        hasSavedKey = settings.hasSttApiKey,
                        clearKey = clearSttKey,
                        onClearKeyChange = { clearSttKey = it },
                        labelWhenSaved = "更换独立 STT API Key（留空保持不变）",
                        labelWhenEmpty = "独立 STT API Key（可选，留空复用主 Key）",
                        clearLabel = "保存时清除独立 STT API Key（改回复用主 Key）",
                        shape = sttFieldShape
                    )
                    Spacer(Modifier.height(10.dp))
                    GardenWindowButton(
                        text = "保存语音转文字设置",
                        primary = true,
                        onClick = {
                            viewModel.saveSttSettings(
                                baseUrl = sttBaseUrlInput,
                                model = sttModelInput,
                                newApiKey = sttKeyInput.ifBlank { null },
                                clearApiKey = clearSttKey
                            )
                            sttKeyInput = ""
                            clearSttKey = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
        }

        item(key = "sec_01_6_tts") {
                // Section 01.6: Cloud Voice-Cloning TTS (SiliconFlow / MiniMax / Fish Audio / OpenAI) + Dual Voice Modes
                SettingsCard(
                    badge = "声音复刻",
                    title = "云端声音复刻与语音播报 (TTS)",
                    subtitle = "预设支持硅基流动 CosyVoice2 / MiniMax 海螺 / Fish Audio / OpenAI 兼容 · 支持普通模式与微信绿色纯语音条模式"
                ) {
                    var ttsProvider by remember(settings.ttsProvider) { mutableStateOf(settings.ttsProvider) }
                    var ttsBaseUrl by remember(settings.ttsBaseUrl) { mutableStateOf(settings.ttsBaseUrl) }
                    var ttsModel by remember(settings.ttsModel) { mutableStateOf(settings.ttsModel) }
                    var ttsDefaultVoice by remember(settings.ttsDefaultVoice) { mutableStateOf(settings.ttsDefaultVoice) }
                    var ttsSpeedText by remember(settings.ttsSpeed) { mutableStateOf(String.format(java.util.Locale.US, "%.2f", settings.ttsSpeed)) }
                    var ttsVoiceMode by remember(settings.ttsVoiceMode) { mutableStateOf(settings.ttsVoiceMode) }
                    var ttsAutoPlay by remember(settings.ttsAutoPlay) { mutableStateOf(settings.ttsAutoPlay) }
                    var ttsKeyInput by remember { mutableStateOf("") }
                    var clearTtsKey by remember { mutableStateOf(false) }
                    val ttsFieldShape = RoundedCornerShape(14.dp)
                    val activePreset = TtsProviderPreset.fromKey(ttsProvider)

                    Text("选择云端语音服务商预设", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TtsProviderPreset.entries.forEach { preset ->
                            GardenChoiceChip(
                                label = preset.label,
                                selected = ttsProvider == preset.key,
                                softStyle = true,
                                onClick = {
                                    ttsProvider = preset.key
                                    ttsBaseUrl = preset.defaultBaseUrl
                                    ttsModel = preset.defaultModel
                                }
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text("对话语音展示模式（也可在聊天顶栏一键切换）", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "normal" to "普通模式（文字 + 🔊点播）",
                            "voice_only" to "纯语音（微信绿色语音条）"
                        ).forEach { (modeKey, modeLabel) ->
                            val selected = ttsVoiceMode == modeKey
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { ttsVoiceMode = modeKey },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) garden.bambooSoft else garden.paper,
                                border = BorderStroke(0.9.dp, if (selected) garden.bamboo else garden.lineSoft)
                            ) {
                                Text(
                                    text = modeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) garden.bamboo else garden.ink,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = ttsBaseUrl,
                        onValueChange = { ttsBaseUrl = it },
                        label = { Text("TTS 接口地址 (Base URL)") },
                        placeholder = { Text(activePreset.defaultBaseUrl) },
                        singleLine = true,
                        shape = ttsFieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = ttsModel,
                            onValueChange = { ttsModel = it },
                            label = { Text("语音模型") },
                            placeholder = { Text(activePreset.defaultModel) },
                            singleLine = true,
                            shape = ttsFieldShape,
                            modifier = Modifier.weight(1.6f)
                        )
                        OutlinedTextField(
                            value = ttsSpeedText,
                            onValueChange = { ttsSpeedText = it },
                            label = { Text("语速") },
                            placeholder = { Text("1.0") },
                            singleLine = true,
                            shape = ttsFieldShape,
                            modifier = Modifier.weight(0.8f)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = ttsDefaultVoice,
                        onValueChange = { ttsDefaultVoice = it },
                        label = { Text("全局默认音色 ID（角色单独填了专属音色时优先用角色的）") },
                        placeholder = { Text(activePreset.voiceIdHint) },
                        singleLine = true,
                        shape = ttsFieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    GardenSecretKeyField(
                        value = ttsKeyInput,
                        onValueChange = { ttsKeyInput = it },
                        hasSavedKey = settings.hasTtsApiKey,
                        clearKey = clearTtsKey,
                        onClearKeyChange = { clearTtsKey = it },
                        labelWhenSaved = "更换 TTS API Key（已加密保存，留空保持）",
                        labelWhenEmpty = "TTS API Key（仅存于 Android Keystore）",
                        clearLabel = "保存时清除已保存的 TTS API Key",
                        shape = ttsFieldShape
                    )
                    Spacer(Modifier.height(4.dp))
                    SettingsToggleRow(
                        title = "收到新回复自动发声",
                        subtitle = "开启后对方每发完一条新消息都会自动播放复刻声音",
                        checked = ttsAutoPlay,
                        onCheckedChange = { ttsAutoPlay = it }
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GardenWindowButton(
                            text = "保存语音配置",
                            primary = true,
                            onClick = {
                                val parsedSpeed = ttsSpeedText.trim().toFloatOrNull()?.coerceIn(0.5f, 2.0f) ?: 1.0f
                                viewModel.saveTtsSettings(
                                    provider = ttsProvider,
                                    baseUrl = ttsBaseUrl,
                                    model = ttsModel,
                                    defaultVoice = ttsDefaultVoice,
                                    speed = parsedSpeed,
                                    voiceMode = ttsVoiceMode,
                                    autoPlay = ttsAutoPlay,
                                    newApiKey = ttsKeyInput.ifBlank { null },
                                    clearApiKey = clearTtsKey
                                )
                                ttsKeyInput = ""
                                clearTtsKey = false
                            },
                            modifier = Modifier.weight(1f)
                        )
                        GardenWindowButton(
                            text = "保存并试听",
                            primary = false,
                            onClick = {
                                val parsedSpeed = ttsSpeedText.trim().toFloatOrNull()?.coerceIn(0.5f, 2.0f) ?: 1.0f
                                viewModel.saveTtsSettings(
                                    provider = ttsProvider,
                                    baseUrl = ttsBaseUrl,
                                    model = ttsModel,
                                    defaultVoice = ttsDefaultVoice,
                                    speed = parsedSpeed,
                                    voiceMode = ttsVoiceMode,
                                    autoPlay = ttsAutoPlay,
                                    newApiKey = ttsKeyInput.ifBlank { null },
                                    clearApiKey = clearTtsKey,
                                    silent = true
                                )
                                ttsKeyInput = ""
                                clearTtsKey = false
                                viewModel.testCloudTts()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
        }

        item(key = "sec_02_music") {
                // Section 02: Optional Compatible Music Service
                SettingsCard(
                    badge = "02",
                    title = "音乐服务配置（可选）",
                    subtitle = "不填则纯离线播放本地曲库；填写兼容音乐 API 地址可在线搜歌",
                    trailingBadge = if (musicDirty) "有未保存修改" else null
                ) {
                    val fieldShape = RoundedCornerShape(14.dp)
                    OutlinedTextField(
                        value = musicBaseUrl,
                        onValueChange = { musicBaseUrl = it },
                        label = { Text("音乐服务 Base URL") },
                        placeholder = { Text("例如 https://123.60.216.193/qiyi-music") },
                        singleLine = true,
                        shape = fieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("local" to "仅本地", "netease" to "网易源", "qq" to "QQ源").forEach { (key, label) ->
                            GardenChoiceChip(label = label, selected = musicSource == key, onClick = { musicSource = key })
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    GardenSecretKeyField(
                        value = musicKeyInput,
                        onValueChange = { musicKeyInput = it },
                        hasSavedKey = settings.hasMusicApiKey,
                        clearKey = clearMusicKey,
                        onClearKeyChange = { clearMusicKey = it },
                        labelWhenSaved = "更换音乐服务 Key（留空保持不变）",
                        labelWhenEmpty = "音乐服务 API Key（可选）",
                        clearLabel = "保存时清除音乐服务 Key",
                        shape = fieldShape
                    )
                    Spacer(Modifier.height(10.dp))
                    GardenWindowButton(
                        text = "保存音乐服务配置",
                        primary = true,
                        onClick = {
                            viewModel.saveMusicServiceSettings(musicBaseUrl, musicSource, musicKeyInput.ifBlank { null }, clearMusicKey)
                            musicKeyInput = ""
                            clearMusicKey = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
        }

        item(key = "sec_03_linkage") {
                // Section 03: Conversation Linkage & Context Preferences
                SettingsCard(
                    badge = "03",
                    title = "对话与上下文偏好",
                    subtitle = "管理回复联动开关与默认上下文窗口上限"
                ) {
                    SettingsToggleRow(
                        title = "音乐点播联动",
                        subtitle = "说「放一首…」自动检索并播放曲库",
                        checked = settings.musicEnabled,
                        onCheckedChange = { viewModel.setLinkageFlags(musicEnabled = it) }
                    )
                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 6.dp))
                    SettingsToggleRow(
                        title = "「小叶」表情包联动",
                        subtitle = "按回复语气自然附带原创矢量表情",
                        checked = settings.stickerEnabled,
                        onCheckedChange = { viewModel.setLinkageFlags(stickerEnabled = it) }
                    )
                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 6.dp))
                    SettingsToggleRow(
                        title = "智能工具调用 (ReAct)",
                        subtitle = "自动启用联网搜索、计算器、记忆、沙箱、子代理与文档导出",
                        checked = settings.toolsEnabled,
                        onCheckedChange = { viewModel.setLinkageFlags(toolsEnabled = it) }
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "最大推理轮数 (${settings.maxAgentRounds} 轮)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = garden.ink
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0 to "0 (直答)", 8 to "8 轮", 15 to "15 轮", 25 to "25 轮", 50 to "50 轮").forEach { (rounds, label) ->
                            GardenChoiceChip(
                                label = label,
                                selected = settings.maxAgentRounds == rounds,
                                onClick = { viewModel.setAgentTuningSettings(maxAgentRounds = rounds) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    SettingsToggleRow(
                        title = "回答质量自检 (Intent Critic)",
                        subtitle = "多工具或长回复完成后自动核查并纠正偏差",
                        checked = settings.criticEnabled,
                        onCheckedChange = { viewModel.setAgentTuningSettings(criticEnabled = it) }
                    )
                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 6.dp))
                    SettingsToggleRow(
                        title = "后台定时任务调度 (JobScheduler)",
                        subtitle = "退居后台/重启后仍按周期运行任务并推送简报通知",
                        checked = settings.backgroundTasksEnabled,
                        onCheckedChange = { viewModel.setAgentTuningSettings(backgroundTasksEnabled = it) }
                    )
                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 6.dp))
                    SettingsToggleRow(
                        title = "主动轻续聊提醒（纯本地）",
                        subtitle = "结合近 7 天计划/事件记忆在新对话轻声续聊，零额外模型消耗",
                        checked = settings.proactiveCompanionEnabled,
                        onCheckedChange = { viewModel.setCompanionCareSettings(proactiveEnabled = it) }
                    )
                    if (settings.proactiveCompanionEnabled) {
                        Spacer(Modifier.height(6.dp))
                        SettingsToggleRow(
                            title = "免打扰时段（${settings.quietStartHour}:00 - ${settings.quietEndHour}:00）",
                            subtitle = "夜间休息时段不展示主动续聊提醒卡片",
                            checked = settings.quietHoursEnabled,
                            onCheckedChange = { viewModel.setCompanionCareSettings(quietHoursEnabled = it) }
                        )
                        if (settings.quietHoursEnabled) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    Triple(22, 8, "22:00 - 08:00"),
                                    Triple(23, 8, "23:00 - 08:00"),
                                    Triple(0, 7, "00:00 - 07:00")
                                ).forEach { (startH, endH, label) ->
                                    val selected = settings.quietStartHour == startH && settings.quietEndHour == endH
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            viewModel.setCompanionCareSettings(
                                                quietStartHour = startH,
                                                quietEndHour = endH
                                            )
                                        },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 6.dp))
                    run {
                        var nickDraft by remember(settings.userNickname) { mutableStateOf(settings.userNickname) }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = nickDraft,
                                onValueChange = { nickDraft = it.take(24) },
                                label = { Text("伙伴对我的称呼（可选）") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                enabled = nickDraft.trim() != settings.userNickname,
                                onClick = { viewModel.setUserNickname(nickDraft) }
                            ) {
                                Text("保存", color = garden.bamboo)
                            }
                        }
                    }
                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 6.dp))
                    run {
                        var agentPromptDraft by remember(settings.agentSystemPrompt) { mutableStateOf(settings.agentSystemPrompt) }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = agentPromptDraft,
                                onValueChange = { agentPromptDraft = it.take(2000) },
                                label = { Text("Agent 专属工作提示词（选填）") },
                                placeholder = { Text("留空用内置干活提示词；单聊 Agent 不再受陪伴人设语气影响") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "仅作用于单聊 Agent 模式；陪伴与群聊仍保留原人设",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    enabled = agentPromptDraft.trim() != settings.agentSystemPrompt,
                                    onClick = { viewModel.setAgentSystemPrompt(agentPromptDraft) }
                                ) {
                                    Text("保存", color = garden.bamboo)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 6.dp))
                    SettingsToggleRow(
                        title = "长对话自动上下文压缩",
                        subtitle = "上下文占用达 75% 或接近 36 条窗口边界时，自动折叠早期对话为结构化交接摘要（保留近 6 条原文）",
                        checked = settings.autoCompactContext,
                        onCheckedChange = { viewModel.setAgentTuningSettings(autoCompactContext = it) }
                    )
                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 10.dp))
                    Text(
                        text = "联网搜索引擎 (Web Search)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = garden.ink
                    )
                    Spacer(Modifier.height(6.dp))
                    var searchEndpointInput by remember(settings.webSearchEndpoint) { mutableStateOf(settings.webSearchEndpoint) }
                    var searchApiKeyInput by remember { mutableStateOf("") }
                    var testingSearch by remember { mutableStateOf(false) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "auto" to "自动免配",
                            "tavily" to "Tavily",
                            "brave" to "Brave",
                            "bocha" to "博查 Bocha",
                            "searxng" to "SearXNG",
                            "disabled" to "关闭"
                        ).forEach { (key, label) ->
                            GardenChoiceChip(
                                label = label,
                                selected = settings.webSearchProvider == key,
                                onClick = { viewModel.saveWebSearchSettings(key, searchEndpointInput, null, false) }
                            )
                        }
                    }
                    if (settings.webSearchProvider == "searxng") {
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = searchEndpointInput,
                            onValueChange = { searchEndpointInput = it },
                            label = { Text("SearXNG 实例地址（https://...）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (settings.webSearchProvider in setOf("tavily", "brave", "bocha")) {
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = searchApiKeyInput,
                            onValueChange = { searchApiKeyInput = it },
                            label = { Text(if (settings.hasWebSearchApiKey) "Search API Key（已加密，留空保留）" else "Search API Key") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (settings.webSearchProvider != "disabled") {
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GardenWindowButton(
                                text = "保存搜索配置",
                                primary = true,
                                onClick = {
                                    viewModel.saveWebSearchSettings(
                                        settings.webSearchProvider,
                                        searchEndpointInput,
                                        searchApiKeyInput.takeIf { it.isNotBlank() },
                                        false
                                    )
                                    searchApiKeyInput = ""
                                }
                            )
                            GardenWindowButton(
                                text = if (testingSearch) "测试中…" else "测试搜索",
                                primary = false,
                                enabled = !testingSearch,
                                onClick = {
                                    testingSearch = true
                                    coroutineScope.launch {
                                        val res = viewModel.testWebSearch(
                                            settings.webSearchProvider,
                                            searchEndpointInput,
                                            searchApiKeyInput.takeIf { it.isNotBlank() }
                                        )
                                        res.onSuccess { list ->
                                            viewModel.notify("联网搜索正常，返回 ${list.size} 条结果（首条：${list.firstOrNull()?.title?.take(20).orEmpty()}）")
                                        }.onFailure { err ->
                                            viewModel.notify("测试失败：${err.message}")
                                        }
                                        testingSearch = false
                                    }
                                }
                            )
                        }
                    }
                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 10.dp))
                    Text(
                        text = "默认上下文窗口上限",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = garden.ink
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SettingsWindowPresets.forEach { (limitVal, label) ->
                            GardenChoiceChip(
                                label = label,
                                selected = settings.contextWindowOverride == limitVal,
                                onClick = { viewModel.setContextWindowOverride(limitVal) }
                            )
                        }
                    }
                }
        }

        item(key = "sec_04_device_agent") {
                // Section 04: Phone Control Agent & Permission Sandbox (Phase 1 + Phase 2)
                SettingsCard(
                    badge = "04",
                    title = "手机助理与权限沙箱",
                    subtitle = "原生 API / SAF 白名单目录优先；可选无障碍读屏与玉印悬浮球（严禁自动发送与支付）"
                ) {
                    SettingsToggleRow(
                        title = "启用手机助理能力",
                        subtitle = "允许望舒调用授权目录文件、打开应用、闹钟日程与消息草稿工具",
                        checked = settings.deviceAgentEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.setDeviceAgentSettings(enabled = enabled)
                            if (enabled && !settings.toolsEnabled) {
                                viewModel.setLinkageFlags(toolsEnabled = true)
                            }
                        }
                    )

                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "安全审批策略",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = garden.ink
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "standard" to "标准模式（推荐）",
                            "strict" to "严格模式（全确认）"
                        ).forEach { (modeKey, label) ->
                            GardenChoiceChip(
                                label = label,
                                selected = settings.deviceSecurityMode == modeKey,
                                onClick = { viewModel.setDeviceAgentSettings(securityMode = modeKey) }
                            )
                        }
                    }

                    if (settings.deviceSecurityMode == "standard") {
                        Spacer(Modifier.height(8.dp))
                        SettingsToggleRow(
                            title = "标准模式下直接打开软件",
                            subtitle = "关闭后每次打开外部 App 也会弹出确认卡片；写/改/删文件始终强审批",
                            checked = settings.allowDirectAppLaunch,
                            onCheckedChange = { viewModel.setDeviceAgentSettings(allowDirectAppLaunch = it) }
                        )
                    }

                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 10.dp))

                    // Phase 1: SAF Whitelisted Folders & Installed Apps Summary
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "阶段一 · 授权文件夹白名单",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = garden.ink
                            )
                            Text(
                                text = "仅允许读写下方手动授权的目录（已识别桌面应用 $installedAppsCount 个）",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted
                            )
                        }
                        TextButton(onClick = { pickAuthorizedDirLauncher.launch(null) }) {
                            Text("+ 添加目录", color = garden.bamboo, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    if (authorizedDirs.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = IosSquircleShape(14.dp),
                            color = garden.paper,
                            border = BorderStroke(0.6.dp, garden.lineSoft)
                        ) {
                            Text(
                                text = "暂未添加授权文件夹。点击右上角「+ 添加目录」即可通过系统文件选择器授权（如 Documents/Notes）。",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            authorizedDirs.forEach { dir ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = IosSquircleShape(14.dp),
                                    color = garden.paper,
                                    border = BorderStroke(0.6.dp, garden.lineSoft)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = dir.alias,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = garden.ink
                                            )
                                            Text(
                                                text = dir.displayName,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = garden.muted
                                            )
                                        }
                                        TextButton(onClick = { viewModel.removeAuthorizedDirectory(dir.id) }) {
                                            Text("移除", color = garden.cinnabar, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 10.dp))

                    // Phase 2: Optional Accessibility + Floating Orb
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "阶段二 · 读屏与玉印悬浮球（可选）",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = garden.ink
                        )
                        TextButton(onClick = { statusRefreshTick++ }) {
                            Text("刷新状态", style = MaterialTheme.typography.labelSmall, color = garden.bamboo)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(IosSquircleShape(14.dp))
                                .clickable {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                    }
                                },
                            shape = IosSquircleShape(14.dp),
                            color = if (isA11yEnabled) garden.bambooSoft else garden.paper,
                            border = BorderStroke(0.7.dp, if (isA11yEnabled) garden.bamboo.copy(alpha = 0.4f) else garden.lineSoft)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = if (isA11yEnabled) "无障碍读屏 · 已开启" else "无障碍读屏 · 未开启",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isA11yEnabled) garden.bamboo else garden.ink
                                )
                                Text(
                                    text = "轻触前往系统设置开启",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted
                                )
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(IosSquircleShape(14.dp))
                                .clickable {
                                    runCatching {
                                        val intent = Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                        context.startActivity(intent)
                                    }
                                },
                            shape = IosSquircleShape(14.dp),
                            color = if (hasOverlayPermission) garden.bambooSoft else garden.paper,
                            border = BorderStroke(0.7.dp, if (hasOverlayPermission) garden.bamboo.copy(alpha = 0.4f) else garden.lineSoft)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = if (hasOverlayPermission) "悬浮窗权限 · 已授权" else "悬浮窗权限 · 未授权",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (hasOverlayPermission) garden.bamboo else garden.ink
                                )
                                Text(
                                    text = "轻触前往授予悬浮窗",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    SettingsToggleRow(
                        title = "开启古典玉印悬浮球",
                        subtitle = "在其他 App 中轻触悬浮球即可读屏总结、帮拟回复（填草稿不代发）或记入书阁",
                        checked = settings.floatingOrbEnabled,
                        onCheckedChange = { enableOrb ->
                            if (enableOrb) {
                                if (!Settings.canDrawOverlays(context)) {
                                    viewModel.notify("请先授予栖忆「悬浮窗」权限后再开启悬浮球。")
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}")
                                            )
                                        )
                                    }
                                    return@SettingsToggleRow
                                }
                                viewModel.setDeviceAgentSettings(floatingOrbEnabled = true)
                                QiYiFloatingOrbService.start(context)
                                viewModel.notify("玉印悬浮球已开启，可拖动贴边停靠。")
                            } else {
                                viewModel.setDeviceAgentSettings(floatingOrbEnabled = false)
                                QiYiFloatingOrbService.stop(context)
                                viewModel.notify("已关闭玉印悬浮球。")
                            }
                            statusRefreshTick++
                        }
                    )

                    TextButton(
                        onClick = { showRestrictedGuide = !showRestrictedGuide },
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Text(
                            text = if (showRestrictedGuide) "收起 Android 13+ 受限设置开启说明" else "无法开启无障碍？查看 Android 13+ 受限设置说明",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.bamboo
                        )
                    }
                    if (showRestrictedGuide) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = IosSquircleShape(14.dp),
                            color = garden.paper,
                            border = BorderStroke(0.6.dp, garden.lineSoft)
                        ) {
                            Text(
                                text = "Android 13 及以上系统对侧载安装包开启无障碍有额外保护：\n" +
                                    "1. 打开系统「设置 → 应用 → 栖忆」应用详情页；\n" +
                                    "2. 点击右上角「⋮」菜单，选择「允许受限设置」并验证锁屏密码；\n" +
                                    "3. 返回「无障碍 → 已下载的应用 → 栖忆手机助理」即可开启。\n" +
                                    "提示：本服务自动屏蔽银行/支付/密码框，且代码层严禁自动点击发送。",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.text,
                                lineHeight = 18.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = garden.lineSoft, modifier = Modifier.padding(vertical = 10.dp))

                    // Audit Log & 1-Click File Snapshot Undo
                    val snapshotById = remember(fileSnapshots) { fileSnapshots.associateBy { it.id } }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "操作审计与文件撤销（最近 ${auditLogs.size} 条）",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = garden.ink
                        )
                        Row {
                            if (auditLogs.isNotEmpty()) {
                                TextButton(onClick = { viewModel.clearAgentAuditLogs() }) {
                                    Text("清空", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                                }
                            }
                            TextButton(onClick = { showAuditLogs = !showAuditLogs }) {
                                Text(
                                    text = if (showAuditLogs) "收起" else "展开",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.bamboo
                                )
                            }
                        }
                    }

                    if (showAuditLogs) {
                        if (auditLogs.isEmpty()) {
                            Text(
                                text = "暂无手机助理操作记录。",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                auditLogs.take(20).forEach { log ->
                                    val snap = snapshotById[log.snapshotId]
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = IosSquircleShape(14.dp),
                                        color = garden.paper,
                                        border = BorderStroke(0.6.dp, garden.lineSoft)
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = log.toolName,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = garden.ink
                                                )
                                                Text(
                                                    text = "${log.riskLevel} · ${log.decision}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = when (log.decision) {
                                                        "approved", "auto" -> garden.bamboo
                                                        else -> garden.cinnabar
                                                    }
                                                )
                                            }
                                            if (log.resultSummary.isNotBlank()) {
                                                Spacer(Modifier.height(3.dp))
                                                Text(
                                                    text = log.resultSummary,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = garden.muted,
                                                    maxLines = 2
                                                )
                                            }
                                            if (snap != null) {
                                                Spacer(Modifier.height(4.dp))
                                                if (snap.restoredAt > 0L) {
                                                    Text(
                                                        text = "✓ 已撤销还原（${snap.relativePath}）",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = garden.bamboo
                                                    )
                                                } else {
                                                    TextButton(
                                                        onClick = { viewModel.restoreFileSnapshot(snap.id) }
                                                    ) {
                                                        Text(
                                                            text = "↶ 一键撤销文件改动（${snap.relativePath}）",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = garden.cinnabar,
                                                            fontWeight = FontWeight.SemiBold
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

        item(key = "sec_05_extensions") {
                // Section 05: Skill Packs & Remote MCP Extensions
                SettingsCard(
                    badge = "05",
                    title = "技能包 (Skill) 与 MCP 扩展",
                    subtitle = "导入 SKILL.md / .zip 按需加载工作流，并连接远程 Streamable HTTP / SSE MCP 工具服务"
                ) {
                    val enabledSkillsCount = agentSkills.count { it.enabled }
                    val enabledMcpCount = mcpServers.count { it.enabled }
                    val enabledMcpToolsCount = mcpCachedTools.count { it.enabled }
                    Text(
                        text = "当前已启用 $enabledSkillsCount 项技能（/slug 触发）、$enabledMcpCount 台远程 MCP 服务（共 $enabledMcpToolsCount 个可用工具）",
                        style = MaterialTheme.typography.bodySmall,
                        color = garden.text
                    )
                    Spacer(Modifier.height(10.dp))
                    GardenWindowButton(
                        text = "打开技能包与 MCP 扩展中心",
                        primary = true,
                        onClick = { showExtensionsSheet = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
        }

        item(key = "sec_06_app_update") {
                // Section 06: App Version & In-App Updates
                var showAdvancedUpdateSource by rememberSaveable { mutableStateOf(false) }
                var customUpdateUrlInput by remember(settings.customUpdateManifestUrl) {
                    mutableStateOf(settings.customUpdateManifestUrl)
                }
                var updateTokenInput by remember { mutableStateOf("") }
                var clearUpdateToken by remember { mutableStateOf(false) }
                val isVaultChannel = viewModel.currentUpdateChannel().equals("companionVault", ignoreCase = true)
                val channelDisplay = if (isVaultChannel) "私园版 (companionVault)" else "标准版 (standard)"
                val updateTrailingBadge = when (updateState) {
                    is AppUpdateState.Available, is AppUpdateState.ReadyToInstall -> "有新版本"
                    is AppUpdateState.Downloading -> "下载中"
                    is AppUpdateState.Verifying -> "校验中"
                    else -> null
                }
                SettingsCard(
                    badge = "06",
                    title = "版本与在线更新",
                    subtitle = "应用内直接检测、断点下载、SHA-256 与同源签名校验后无损覆盖升级",
                    trailingBadge = updateTrailingBadge
                ) {
                    val versionLine = "当前版本：v${viewModel.currentAppVersionName()} (#${viewModel.currentAppVersionCode()}) · $channelDisplay"
                    Text(
                        text = versionLine,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = garden.ink
                    )
                    val lastCheckText = if (settings.lastUpdateCheckAt > 0L) {
                        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                        "上次检查：${fmt.format(Date(settings.lastUpdateCheckAt))}"
                    } else {
                        "尚未检查过更新"
                    }
                    val sourceHint = when {
                        settings.customUpdateManifestUrl.isNotBlank() -> "当前更新源：自定义地址"
                        viewModel.defaultUpdateManifestUrl().isNotBlank() -> "当前更新源：内置官方渠道"
                        else -> "当前更新源：未配置（请展开下方填入 latest.json 地址）"
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "$lastCheckText · $sourceHint",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.muted
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsToggleRow(
                        title = "启动时自动检查新版本",
                        subtitle = "每 6 小时静默检查一次，仅发现新版本时弹窗提醒，不打扰离线使用",
                        checked = settings.autoCheckUpdates,
                        onCheckedChange = { enabled ->
                            viewModel.setAppUpdateSettings(autoCheckUpdates = enabled)
                        }
                    )
                    Spacer(Modifier.height(10.dp))
                    val updateButtonLabel = when (val s = updateState) {
                        is AppUpdateState.Checking -> "正在检查更新…"
                        is AppUpdateState.Downloading -> {
                            val pct = s.progress?.let { "${(it * 100f).toInt()}%" } ?: "…"
                            "正在后台下载（$pct）· 点击查看"
                        }
                        is AppUpdateState.Verifying -> "正在校验安装包…"
                        is AppUpdateState.ReadyToInstall -> "新版本 v${s.manifest.latestVersionName} 已就绪 · 点击安装"
                        is AppUpdateState.Available -> "发现新版本 v${s.manifest.latestVersionName} · 查看详情"
                        else -> "立即检查更新"
                    }
                    GardenWindowButton(
                        text = updateButtonLabel,
                        primary = true,
                        enabled = updateState !is AppUpdateState.Checking,
                        onClick = {
                            when (updateState) {
                                is AppUpdateState.Downloading,
                                is AppUpdateState.Verifying,
                                is AppUpdateState.ReadyToInstall -> viewModel.bringAppUpdateToForeground()
                                else -> viewModel.checkForAppUpdate(manual = true)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    TextButton(
                        onClick = { showAdvancedUpdateSource = !showAdvancedUpdateSource }
                    ) {
                        Text(
                            text = if (showAdvancedUpdateSource) "收起高级更新源配置" else "展开高级更新源配置（自建域名 / 私有口令）",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.bamboo
                        )
                    }
                    if (showAdvancedUpdateSource) {
                        val fieldShape = RoundedCornerShape(14.dp)
                        val defaultUrl = viewModel.defaultUpdateManifestUrl()
                        if (defaultUrl.isNotBlank()) {
                            Text(
                                text = "内置默认源：$defaultUrl",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.muted
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        OutlinedTextField(
                            value = customUpdateUrlInput,
                            onValueChange = { customUpdateUrlInput = it },
                            label = { Text("自定义更新清单 URL（留空使用内置源）") },
                            placeholder = {
                                Text(
                                    if (isVaultChannel) {
                                        "https://dl.yourdomain.com/qiyi/vault/latest.json"
                                    } else {
                                        "https://dl.yourdomain.com/qiyi/standard/latest.json"
                                    }
                                )
                            },
                            singleLine = true,
                            shape = fieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        val hasEffectiveToken = settings.hasUpdateAccessToken || viewModel.hasBuiltInUpdateToken()
                        GardenSecretKeyField(
                            value = updateTokenInput,
                            onValueChange = { updateTokenInput = it },
                            hasSavedKey = settings.hasUpdateAccessToken,
                            clearKey = clearUpdateToken,
                            onClearKeyChange = { clearUpdateToken = it },
                            labelWhenSaved = "更换私有更新口令（留空保持不变）",
                            labelWhenEmpty = if (viewModel.hasBuiltInUpdateToken()) {
                                "覆盖内置私有更新口令（可选，X-QiYi-Update-Token）"
                            } else {
                                "私有更新口令（可选，仅同源发送 X-QiYi-Update-Token）"
                            },
                            clearLabel = "保存时清除手动保存的更新口令",
                            shape = fieldShape
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (hasEffectiveToken) {
                                "状态：已配置私有更新口令（加密保存于 Android Keystore，仅发往同源更新域名）"
                            } else {
                                "提示：公网更新源强制 HTTPS；仅自定义局域网 IP 调试时允许 HTTP。"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GardenWindowButton(
                                text = "保存更新源",
                                primary = true,
                                onClick = {
                                    val candidate = customUpdateUrlInput.trim()
                                    if (candidate.isNotEmpty()) {
                                        val check = UpdateValidator.validateUrl(candidate, allowCleartextLocal = true)
                                        if (check.isFailure) {
                                            viewModel.notify(check.exceptionOrNull()?.message ?: "更新源 URL 无效。")
                                            return@GardenWindowButton
                                        }
                                    }
                                    viewModel.setAppUpdateSettings(
                                        customManifestUrl = candidate,
                                        newAccessToken = updateTokenInput.ifBlank { null },
                                        clearAccessToken = clearUpdateToken
                                    )
                                    updateTokenInput = ""
                                    clearUpdateToken = false
                                    viewModel.notify("更新源配置已保存。")
                                },
                                modifier = Modifier.weight(1f)
                            )
                            if (settings.customUpdateManifestUrl.isNotBlank()) {
                                GardenWindowButton(
                                    text = "恢复默认",
                                    primary = false,
                                    onClick = {
                                        customUpdateUrlInput = ""
                                        viewModel.setAppUpdateSettings(customManifestUrl = "")
                                        viewModel.notify("已恢复默认更新源。")
                                    }
                                )
                            }
                        }
                    }
                }
        }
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
}

@Composable
private fun ProfileStatBubble(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val garden = LocalGardenColors.current
    Surface(
        modifier = modifier,
        shape = IosSquircleShape(16.dp),
        color = garden.paper,
        border = BorderStroke(0.6.dp, garden.lineSoft)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                fontFamily = FontFamily.Serif,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = garden.bamboo
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = garden.muted
            )
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val garden = LocalGardenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = garden.ink, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = garden.muted)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsCard(
    badge: String,
    title: String,
    subtitle: String,
    trailingBadge: String? = null,
    content: @Composable () -> Unit
) {
    val garden = LocalGardenColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = IosSquircleShape(26.dp),
        color = garden.paperCard,
        shadowElevation = 0.8.dp,
        border = BorderStroke(0.7.dp, garden.lineSoft)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = garden.bambooSoft
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.bamboo,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = title,
                        fontFamily = FontFamily.Serif,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = garden.ink
                    )
                }
                if (trailingBadge != null) {
                    GardenTagPill(
                        text = trailingBadge,
                        accent = garden.cinnabar,
                        background = garden.cinnabarSoft
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = garden.muted
            )
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}
